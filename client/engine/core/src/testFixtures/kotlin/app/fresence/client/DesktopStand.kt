package app.fresence.client

import app.fresence.client.delivery.ContentStore
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.seconds

private val OWN_READERS = setOf("card", "section")

// The headless tools/run/desktop of a stand (DEV_DESKTOP_DISPLAY) as a member the test reads from its own files: the content
// rows of mls.db, opened with state.key. The desktop writes a changed file at most SYNC_WRITE_DELAY after the change, so
// this lags the model.
class DesktopStand(private val harness: NextHarness) {
    private val repo = File(checkNotNull(System.getProperty("fresence.test-env"))).parentFile.parentFile.parentFile
    private val state = run {
        val display = System.getenv("DEV_DESKTOP_DISPLAY")?.removePrefix(":") ?: "99"
        File(repo, "unsynced/desktop").let { if (display == "99") it else File(it, "display-$display") }.resolve("core/state/fresence")
    }
    private val cipher = { name: String ->
        val key = Base64.getDecoder().decode(File(state, "state.key").readText().trim())
        AesGcmCipher("fresence/$name/v1".encodeToByteArray()) { SecretKeySpec(key, "AES") }
    }

    fun link(invite: String) {
        val process = ProcessBuilder(File(repo, "tools/run/desktop").path, "link", invite)
            .directory(repo)
            .redirectErrorStream(true)
            .also { it.environment().remove("TMPDIR") }
            .start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "tools/run/desktop link failed: $out" }
    }

    // The live objects of the room in log order; null while the file is missing.
    fun entries(room: RoomId): List<FeedEntry>? {
        val file = File(state, "mls.db")
        if (!file.exists()) return null
        val log = RecordingLogger()
        val store = ContentStore(MlsStore(file, cipher("mls"), log), log)
        return store.all(room.bytes).filter { it.content.tombstone == null && it.key !in OWN_READERS }.sortedBy { it.seq }.map {
            FeedEntry(
                author = it.author,
                slot = it.key.encodeUtf8(),
                seq = it.seq,
                firstSeq = it.seq,
                receivedAt = it.receivedAt,
                firstReceivedAt = it.receivedAt,
                content = it.content,
                pending = false,
            )
        }
    }

    suspend fun await(room: RoomId, what: String, done: (List<FeedEntry>) -> Boolean) {
        withContext(Dispatchers.IO) {
            harness.awaitOutside("desktop feed of ${room.bytes.hex()}, want $what", 90.seconds, { entries(room) }) { it != null && done(it) }
        }
    }
}
