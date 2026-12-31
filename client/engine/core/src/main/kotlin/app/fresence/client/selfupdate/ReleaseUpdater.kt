package app.fresence.client.selfupdate

import app.fresence.client.rpc.await
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Serial
import app.fresence.client.runtime.catchNonCancel
import app.fresence.mls.ed25519Verify
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.HashingSink
import okio.HashingSource
import okio.blackholeSink
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

const val GITHUB = "https://github.com"

private const val REPO = "ug3n/Fresence"
private const val CHECKSUMS_NAME = "checksums.txt"
private const val SIGNATURE_NAME = "$CHECKSUMS_NAME.sig"
private const val RELEASE_DOWNLOADS = "/releases/download/"
private const val SIGNATURE_SIZE = 64
private const val MAX_CHECKSUMS = 1L shl 20
private const val HTTP_OK = 200
private const val HTTP_MOVED = 301
private const val HTTP_FOUND = 302

// public-release.yml appends "release  <tag>" to checksums.txt, so the signature also covers the tag.
private const val RELEASE_TAG_FIELD = "release"

// public-release.yml also signs "floor  <version>": the oldest installed version that may take this release.
private const val FLOOR_FIELD = "floor"

// Public half of the FRESENCE_RELEASE_KEY secret that public-release.yml signs checksums.txt.sig with.
private const val RELEASE_PUBLIC_KEY_B64 = "NjwJv7b0UNifT19wenVYSLlJQgBcWCUlU7v4Z4iLUrw="

val RELEASE_PUBLIC_KEY: ByteArray = Base64.getDecoder().decode(RELEASE_PUBLIC_KEY_B64)

class ReleaseAsset(val name: String, val minBytes: Long, val maxBytes: Long, val localName: (version: String) -> String)

// Package installers cache what they parsed by content URI, so every release needs its own file name.
val ANDROID_APK = ReleaseAsset("fresence-android.apk", minBytes = 1L shl 20, maxBytes = 64L shl 20) { "fresence-$it.apk" }

fun interface ReleaseInstaller {
    fun install(file: File, version: String)

    // An installer that consumes the file answers for it here, or the release is downloaded again.
    fun holds(version: String): Boolean = false
}

class UpdateException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class DetachedUpdater(private val updater: Updater, private val env: CoreEnv) : Updater by updater {
    private val latestRun = MutableStateFlow<Deferred<String>?>(null)

    override val running: Boolean get() = latestRun.value?.isCompleted == false

    override suspend fun update(): String {
        val mine = env.scope.async(env.dispatchers.default, CoroutineStart.LAZY) { logged() }
        val run = checkNotNull(latestRun.updateAndGet { if (it != null && !it.isCompleted) it else mine })
        if (run !== mine) mine.cancel()
        return run.await()
    }

    private suspend fun logged(): String = catchNonCancel({ e ->
        env.log.warn("update_failed", cause = e)
        throw e
    }) { updater.update() }
}

// Self-update from the release files under /ug3n/Fresence/releases/ of the first reachable base: our own
// host mirrors them, GitHub is the fallback. The checksums are signed with the release key, so a base is
// trusted for availability only.
class ReleaseUpdater(
    private val http: OkHttpClient,
    private val dir: File,
    private val installer: ReleaseInstaller,
    private val currentVersion: String,
    private val io: CoroutineDispatcher,
    private val bases: List<String>,
    private val asset: ReleaseAsset = ANDROID_APK,
    private val publicKey: ByteArray = RELEASE_PUBLIC_KEY,
) : Updater {
    private val noRedirects = http.newBuilder().followRedirects(false).build()
    private val mutableDownload = MutableStateFlow<UpdateDownload?>(null)
    private val updating = Serial()

    override val download: StateFlow<UpdateDownload?> = mutableDownload.asStateFlow()

    override suspend fun update(): String = updating.run("update") {
        val release = latest()
        if (!isNewer(release.version, currentVersion)) return@run currentVersion
        if (withContext(io) { installer.holds(release.version) }) return@run release.version
        mutableDownload.update { UpdateDownload(0, null) }
        try {
            val file = firstReachable { fetchAsset(release.at(it)) { progress -> mutableDownload.update { progress } } }
            withContext(io) { installer.install(file, release.version) }
        } finally {
            mutableDownload.update { null }
        }
        release.version
    }

    suspend fun latest(): Release = firstReachable { latestAt(it) }

    private fun project(base: String) = "${base.trimEnd('/')}/$REPO"

    private fun Release.at(base: String) = Release(
        version = version,
        assetUrl = rebased(assetUrl, base),
        checksumsUrl = rebased(checksumsUrl, base),
        signatureUrl = rebased(signatureUrl, base),
    )

    private fun rebased(url: String, base: String) = "${project(base)}$RELEASE_DOWNLOADS" + url.substringAfter("/$REPO$RELEASE_DOWNLOADS")

    private suspend fun <T> firstReachable(attempt: suspend (base: String) -> T): T {
        val failures = mutableListOf<IOException>()
        for (base in bases.distinctBy { it.trimEnd('/') }) {
            try {
                return attempt(base)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                failures += e.at(base)
            }
        }
        throw failures.last().apply { failures.dropLast(1).forEach(::addSuppressed) }
    }

    private fun IOException.at(base: String): IOException {
        val text = "$base: $message"
        return if (this is UpdateException) UpdateException(text, this) else IOException(text, this)
    }

    // The web redirect from releases/latest carries the tag without the REST API rate limit,
    // which unauthenticated clients behind one address exhaust.
    private suspend fun latestAt(base: String): Release {
        val project = project(base)
        var latest = "$project/releases/latest"
        var (status, location) = head(latest)
        // GitHub answers for a renamed repository with 301 to its new releases/latest, then the 302.
        if (status == HTTP_MOVED && location != null) {
            latest = URI(latest).resolve(location).toString()
            head(latest).let { (movedStatus, movedLocation) ->
                status = movedStatus
                location = movedLocation
            }
        }
        if (status != HTTP_FOUND) throw UpdateException("release: status $status")
        if (location == null) throw UpdateException("release: redirect without a location")
        val tag = URI(latest).resolve(location).path.substringAfter("/releases/tag/", "")
        if (tag.isEmpty() || '/' in tag) throw UpdateException("release: no latest release at $location")
        val download = "$project$RELEASE_DOWNLOADS$tag"
        return Release(
            version = tag.removePrefix("v"),
            assetUrl = "$download/${asset.name}",
            checksumsUrl = "$download/$CHECKSUMS_NAME",
            signatureUrl = "$download/$SIGNATURE_NAME",
        ).also { verifiedChecksum(it) }
    }

    private suspend fun head(url: String): Pair<Int, String?> =
        noRedirects.newCall(Request.Builder().head().url(url).build()).await().use { it.code to it.header("Location") }

    private suspend fun fetchAsset(release: Release, progress: (UpdateDownload) -> Unit): File {
        val want = verifiedChecksum(release)
        val file = File(dir, asset.localName(release.version))
        if (withContext(io) { file.holdsVerified(want) }) return file
        withContext(io) {
            dir.deleteRecursively()
            if (!dir.mkdirs()) throw UpdateException("cannot create $dir")
        }
        get(release.assetUrl).use { resp ->
            val expected = resp.body.contentLength().takeIf { it > 0 }
            val (written, got) = withContext(io) { writeHashed(resp, file) { progress(UpdateDownload(it, expected)) } }
            when {
                written > asset.maxBytes -> throw UpdateException("release asset exceeds ${asset.maxBytes} bytes")
                written < asset.minBytes -> throw UpdateException("downloaded file looks truncated ($written bytes)")
                expected != null && expected != written -> throw UpdateException("incomplete download: got $written of $expected bytes")
                got != want -> throw UpdateException("checksum mismatch: got $got, want $want")
            }
        }
        return file
    }

    private fun File.holdsVerified(checksum: String): Boolean {
        if (!isFile || length() !in asset.minBytes..asset.maxBytes) return false
        val hashing = HashingSource.sha256(source())
        hashing.buffer().use { it.readAll(blackholeSink()) }
        return hashing.hash.hex() == checksum
    }

    private suspend fun writeHashed(resp: Response, file: File, onBytes: (Long) -> Unit): Pair<Long, String> {
        val source = resp.body.source()
        val hashing = HashingSink.sha256(file.sink())
        val limit = asset.maxBytes + 1
        var total = 0L
        hashing.buffer().use { out ->
            while (total < limit) {
                currentCoroutineContext().ensureActive()
                val n = source.read(out.buffer, minOf(DEFAULT_BUFFER_SIZE.toLong(), limit - total))
                if (n < 0) break
                out.emitCompleteSegments()
                total += n
                onBytes(total)
            }
        }
        return total to hashing.hash.hex()
    }

    private suspend fun verifiedChecksum(release: Release): String {
        val checksums = fetch(release.checksumsUrl, MAX_CHECKSUMS)
        val sig = fetch(release.signatureUrl, SIGNATURE_SIZE.toLong())
        if (sig.size != SIGNATURE_SIZE) throw UpdateException("$SIGNATURE_NAME has ${sig.size} bytes, want $SIGNATURE_SIZE")
        if (!ed25519Verify(publicKey, checksums, sig)) throw UpdateException("$CHECKSUMS_NAME: signature verification failed")
        val entries = checksums.decodeToString().lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.size == 2 }
            .toList()
        val signedTag = entries.firstOrNull { it[0] == RELEASE_TAG_FIELD }?.get(1)
        if (signedTag?.removePrefix("v") != release.version) {
            throw UpdateException("$CHECKSUMS_NAME: signed for release $signedTag, not ${release.version}")
        }
        val floor = entries.firstOrNull { it[0] == FLOOR_FIELD }?.get(1)?.removePrefix("v")
            ?: throw UpdateException("$CHECKSUMS_NAME: no $FLOOR_FIELD line")
        if (isNewer(currentVersion, floor)) throw UpdateException("$CHECKSUMS_NAME: floor $floor is older than the installed $currentVersion")
        return entries.firstOrNull { it[1].removePrefix("*") == release.assetName }
            ?.get(0)
            ?: throw UpdateException("$CHECKSUMS_NAME: ${release.assetName} not listed")
    }

    private suspend fun get(url: String): Response {
        val resp = http.newCall(Request.Builder().url(url).build()).await()
        if (resp.code != HTTP_OK) {
            resp.close()
            throw UpdateException("download $url: status ${resp.code}")
        }
        return resp
    }

    private suspend fun fetch(url: String, limit: Long): ByteArray {
        val body = get(url).use { resp ->
            withContext(io) {
                val source = resp.body.source()
                source.request(limit + 1)
                source.buffer.readByteArray(minOf(source.buffer.size, limit + 1))
            }
        }
        if (body.size > limit) throw UpdateException("$url exceeds $limit bytes")
        return body
    }
}
