package app.fresence.client.media

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.crypto.instantOf
import app.fresence.client.delivery.Network
import app.fresence.client.joinAndWait
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.runtime.SystemClock
import app.fresence.client.scenario
import app.fresence.client.store.UPLOAD_DIR
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.LocalFile
import app.fresence.model.MAX_POSTS
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.REASON_POST_LIMIT
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.WidgetState
import app.fresence.model.isWithdrawn
import app.fresence.model.resolveCard
import fresence.content.v1.Layout
import fresence.content.v1.PhotosTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.ForwardingSink
import okio.buffer
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val MIB = 1 shl 20
private const val ACCOUNT_QUOTA = 16 * MIB
private val TTL = 1.days
private val pace = TestPace()
private const val MAX_OPEN_UPLOADS = 4
private val TICK = 500.milliseconds

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private class LateDispatcher(private val by: Duration) : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        CompletableFuture.delayedExecutor(by.inWholeMilliseconds, TimeUnit.MILLISECONDS, Dispatchers.IO.asExecutor()).execute(block)
    }
}

private suspend fun TestDevice.me() = checkNotNull(awaitModel { it.me != null }.me)

// SOI, a SOF0 header of the given size, then noise: what photoFormat reads and nothing a decoder would accept.
private fun jpeg(size: Int, width: Int = 640, height: Int = 480, seed: Int = 1): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
        (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    return head + Random(seed).nextBytes(size - head.size)
}

private fun file(bytes: ByteArray): LocalFile =
    LocalFile(File.createTempFile("fresence-media", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(bytes) }.path)

private fun AppModel.items(room: RoomId): List<MediaItem> = media.items[room].orEmpty()

private class Behind(private val by: Duration) : CoreClock {
    override fun now() = SystemClock.now() - by

    override fun monotonic() = SystemClock.monotonic()
}

private suspend fun TestDevice.read(item: MediaItem): ByteArray = withContext(Dispatchers.IO) { openMedia(item.ref).source.buffer().readByteArray() }

private suspend fun TestDevice.waitItems(room: RoomId, count: Int): List<MediaItem> = awaitModel { it.items(room).size == count }.items(room)

private suspend fun TestDevice.awaitRooms(rooms: List<RoomId>) = awaitModel("the rooms of the account") { m -> rooms.all { r -> m.rooms.any { it.id == r } } }

private suspend fun TestDevice.awaitMediaOpsDrained() {
    core.stores.outbox.state.awaitWhere(AWAIT_CEILING, "the media ops to drain", { "media_ops ${it.media_ops}" }) { it.media_ops.isEmpty() }
}

private fun TestDevice.cardPosts(model: AppModel, room: RoomId): Set<String>? {
    val me = model.me ?: return null
    val card = model.cards[room]?.get(me.account) ?: return null
    val view = resolveCard(card.card, me.devices.map { it.id }.toSet(), card.elements, core.serverClock.now())
    return (view.row.singleOrNull()?.state as? WidgetState.Shown)?.elements?.keys
}

private class Refusal(val retryAfter: String?)

private class BusyUploads(private val refuse: (method: String, nth: Int) -> Refusal?) : Interceptor {
    private val seen = ConcurrentHashMap<String, Int>()
    val refused = AtomicInteger()

    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val refusal = request.takeIf { it.url.encodedPath.startsWith(UPLOADS_PATH) }
            ?.let { refuse(it.method, checkNotNull(seen.merge(it.method, 1, Int::plus))) }
            ?: return chain.proceed(request)
        refused.incrementAndGet()
        val body = if (request.method == "HEAD") "" else "media_upload_rate_limited\n"
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(429).message("busy")
            .body(body.toResponseBody("text/plain".toMediaType()))
        refusal.retryAfter?.let { response.header("Retry-After", it) }
        return response.build()
    }
}

private class LostCompletion : Interceptor {
    private val lost = AtomicInteger()

    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "PATCH" || lost.getAndIncrement() > 0) return chain.proceed(request)
        val end = checkNotNull(request.header("Upload-Offset")).toLong() + checkNotNull(request.body).contentLength()
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(204).message("No Content")
            .header("Upload-Offset", end.toString()).body("".toResponseBody(null)).build()
    }
}

private fun Interceptor.Chain.sendingChunks(write: (body: RequestBody, sink: BufferedSink) -> Unit): Response {
    val request = request()
    val body = request.body.takeIf { request.method == "PATCH" } ?: return proceed(request)
    val wrapped = object : RequestBody() {
        override fun contentType() = body.contentType()

        override fun contentLength() = body.contentLength()

        override fun writeTo(sink: BufferedSink) = write(body, sink)
    }
    return proceed(request.newBuilder().method(request.method, wrapped).build())
}

private fun AppModel.sending(): UploadStatus.Uploading? = media.uploads.firstNotNullOfOrNull { it.status as? UploadStatus.Uploading }

// The upload line as the model showed it, timed on the pace.
private class ShownLine {
    val samples = ConcurrentLinkedQueue<Pair<Duration, AppModel>>()
    private val moves = LinkedBlockingQueue<Long>()
    private val seen = MutableStateFlow(0)

    fun watch(scope: CoroutineScope, device: TestDevice) = scope.launch(Dispatchers.Default) {
        var last: Long? = null
        device.model.collect { model ->
            samples.add(pace.now() to model)
            seen.update { it + 1 }
            val sent = model.sending()?.sent ?: return@collect
            if (sent != last) moves.add(sent)
            last = sent
        }
    }

    fun sent(): List<Long> = samples.mapNotNull { it.second.sending()?.sent }

    // The watcher runs behind the model, so a test waits for it before reading the end of a line.
    suspend fun awaitDelivered(room: RoomId, count: Int) = withTimeout(30.seconds) {
        seen.first { samples.any { it.second.media.uploads.isEmpty() && it.second.items(room).size == count } }
    }

    // Each tick ends when the line moved, or when it evidently stands.
    fun pass(time: Duration) {
        var left = time
        while (left > Duration.ZERO) {
            val step = minOf(left, TICK)
            moves.clear()
            pace.advance(step)
            nextMove()
            left -= step
        }
    }

    fun standsStill(): List<Long> {
        while (nextMove() != null) Unit
        val stood = sent()
        pace.advance(5.seconds)
        assertNull(nextMove(), "moved with no chunk in flight after $stood")
        return stood
    }

    private fun nextMove(): Long? = moves.poll(500, TimeUnit.MILLISECONDS)
}

private class SlowUpstream(private val line: ShownLine) : Interceptor {
    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response = chain.sendingChunks { body, sink ->
        val whole = Buffer().also(body::writeTo)
        val quarter = whole.size / 4
        repeat(3) {
            sink.write(whole, quarter)
            sink.flush()
            line.pass(TICK)
        }
        sink.writeAll(whole)
    }
}

// How a socket on a 220 kbit/s uplink takes a body from its writer: a full buffer at once, then lumps far apart.
private class LumpyUplink(private val line: ShownLine) : Interceptor {
    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response = chain.sendingChunks { body, sink ->
        var room = 40L * 1024
        val socket = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                var left = byteCount
                while (left > 0) {
                    if (room == 0L) {
                        line.pass(2750.milliseconds)
                        room = 72L * 1024
                    }
                    val piece = minOf(room, left)
                    super.write(source, piece)
                    super.flush()
                    room -= piece
                    left -= piece
                }
            }
        }.buffer()
        body.writeTo(socket)
        socket.flush()
    }
}

private class AnsweredAfter(private val line: ShownLine, private val time: Duration) : Interceptor {
    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        if (chain.request().method == "PATCH") line.pass(time)
        return chain.proceed(chain.request())
    }
}

// The first chunk is refused as busy after a while, the second is cut after a while; each retry waits for the test.
private class StalledUploads(private val line: ShownLine) : Interceptor {
    private val chunks = AtomicInteger()
    val retries = LinkedBlockingQueue<Int>()
    val resume = LinkedBlockingQueue<Unit>()

    fun wrap(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method == "HEAD" && chunks.get() in 1..2) {
            retries.add(chunks.get())
            resume.poll(30, TimeUnit.SECONDS)
        }
        val nth = if (request.method == "PATCH") chunks.incrementAndGet() else 0
        if (nth != 1 && nth != 2) return chain.proceed(request)
        line.pass(1500.milliseconds)
        if (nth == 2) throw IOException("cut")
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(429).message("busy")
            .header("Retry-After", "1")
            .body("media_upload_rate_limited\n".toResponseBody("text/plain".toMediaType())).build()
    }
}

private fun assertUploadLine(samples: List<Pair<Duration, UploadStatus.Uploading>>, gone: Duration) {
    val line = samples.map { it.second.sent }
    assertEquals(0, line.first(), "$line")
    assertEquals(line.sorted(), line)
    assertTrue(samples.all { (_, s) -> s.sent == s.total || s.sent <= s.total * 95 / 100 }, "full before the server answered: $line")
    var moved = samples.first()
    samples.forEach { sample ->
        if (sample.second.sent >= moved.second.sent + sample.second.total / 100) {
            assertTrue(sample.first - moved.first <= 2.seconds, "stood ${sample.first - moved.first} at ${moved.second.sent}: $line")
            moved = sample
        }
    }
    assertTrue(gone - moved.first <= 2.seconds, "stood ${gone - moved.first} before leaving at ${moved.second.sent}: $line")
}

class MediaScenarioTest {
    @Test
    fun aPhotoTheServerReceivedButDidNotStoreIsSentAgainAndNotPublishedWithoutItsBytes() = scenario {
        val ann = harness.device("Ann", wrapMediaHttp = LostCompletion()::wrap).also { it.createAccount("Ann") }
        val bob = harness.person("Bob")
        val room = ann.createRoom("Fault")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(100_000, seed = 11)

        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        assertContentEquals(bytes, bob.read(bob.waitItems(room, 1).single()))
        assertTrue("warn:media_upload_not_stored" in ann.log.events, ann.log.events.toString())
        ann.awaitModel { it.media.uploads.isEmpty() }
    }

    @Test
    fun aPhotoRefusedForABusyServerGoesOutByItselfAfterTheWait() = scenario {
        val busy = BusyUploads { method, nth ->
            Refusal("1").takeIf { (method == "POST" && nth <= 2) || (method == "HEAD" && nth == 1) || (method == "PATCH" && nth in 2..3) }
        }
        val ann = harness.device("Ann", wrapMediaHttp = busy::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Busy")

        ann.post(file(jpeg(3 * MIB, seed = 8)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        val end = ann.awaitModel { m ->
            m.media.uploads.any { it.status is UploadStatus.Failed } || (m.media.uploads.isEmpty() && m.items(room).size == 1)
        }
        assertEquals(emptyList(), end.media.uploads)
        val waits = ann.log.fields("info:outbox_paused").map { it["wait_ms"] as Long }
        assertEquals(busy.refused.get(), waits.size)
        assertTrue(waits.all { it >= 1_000 }, waits.toString())
        assertTrue("info:media_upload_resumed" in ann.log.events, ann.log.events.toString())
        assertFalse("info:media_upload_restarted" in ann.log.events)
    }

    @Test
    fun aMissingOrAbsurdRetryAfterNeitherSpinsNorStallsAndTheWaitingUploadCanBeDeleted() = scenario {
        val told = listOf(null, "0", "-5", "soon", Long.MAX_VALUE.toString())
        val busy = BusyUploads { method, nth -> if (method == "POST" && nth <= told.size) Refusal(told[nth - 1]) else null }
        val ann = harness.device("Ann", wrapMediaHttp = busy::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Absurd")

        val id = ann.post(file(jpeg(2_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.log.awaitCount(told.size, "info:outbox_paused")

        val waits = ann.log.fields("info:outbox_paused").map { it["wait_ms"] as Long }
        assertTrue(waits[1] >= 1_000 && waits[2] >= 1_000, waits.toString())
        assertTrue(waits.last() in 60_000L..72_000L, waits.toString())
        val waiting = ann.awaitModel { it.media.uploads.isNotEmpty() }
        assertTrue(waiting.media.uploads.none { it.status is UploadStatus.Failed })
        ann.cancelUpload(id)
        ann.awaitModel { it.media.uploads.isEmpty() }
    }

    @Test
    fun aRestartDuringTheWaitSendsTheUploadAtOnce() = scenario {
        val busy = BusyUploads { method, _ -> Refusal("60").takeIf { method == "PATCH" } }
        val ann = harness.device("Ann", wrapMediaHttp = busy::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Restart")
        val upload = ann.post(file(jpeg(100_000, seed = 9)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.log.awaitCount(1, "info:outbox_paused")
        ann.stop()

        val restarted = harness.device("Ann", home = ann.home)

        val posted = restarted.awaitModel(30.seconds) { it.media.uploads.isEmpty() && it.items(room).size == 1 }
        assertEquals(posted.items(room).single().ref.id, posted.media.postIds[upload])
    }

    @Test
    fun aHeldPostReachesNobodyUntilReleasedAndThenArrivesWhole() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Held")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val kept = jpeg(40_000, seed = 21)

        val id = ann.postHeld(file(kept), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = true)
        ann.post(file(jpeg(30_000, seed = 22)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val first = bob.waitItems(room, 1).single()
        ann.releaseUpload(id)

        val released = bob.waitItems(room, 2).single { it.ref.id != first.ref.id }
        assertContentEquals(kept, bob.read(released))
    }

    @Test
    fun aPostStillHeldWhenTheAppClosedGoesOutOnTheNextStart() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Closed mid edit")
        val id = ann.postHeld(file(jpeg(100_000, seed = 23)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.stop()

        val restarted = harness.device("Ann", home = ann.home)

        val posted = restarted.awaitModel(30.seconds) { it.items(room).size == 1 }
        assertEquals(posted.items(room).single().ref.id, posted.media.postIds[id])
    }

    private class CutBy(private val cut: ByteArray) : ClipTrimmer {
        val asked = ConcurrentLinkedQueue<Triple<ClosedRange<Duration>, Boolean, Int>>()

        override suspend fun trim(clip: File, start: Duration, end: Duration, muted: Boolean, into: File) {
            asked += Triple(start..end, muted, clip.readBytes().contentHashCode())
            into.writeBytes(cut)
        }
    }

    private class Killed : ClipTrimmer {
        val begun = CompletableDeferred<Unit>()

        override suspend fun trim(clip: File, start: Duration, end: Duration, muted: Boolean, into: File) {
            into.writeBytes(byteArrayOf(1))
            begun.complete(Unit)
            awaitCancellation()
        }
    }

    private val whole = jpeg(60_000, seed = 26)
    private val cut = jpeg(20_000, seed = 27)
    private val failingTrimmer = ClipTrimmer { _, _, _, _, _ -> throw UnsatisfiedLinkError("no encoder") }

    private suspend fun TestDevice.sendsACut(room: RoomId): UploadId =
        postHeld(file(whole), MediaKind.KIND_CLIP, setOf(room), 1.hours, notify = true).also { sendTrimmed(it, 1.seconds, 3.seconds, muted = true) }

    private suspend fun TestDevice.closedMidTrim(room: RoomId, trimmer: Killed): UploadId {
        val id = sendsACut(room)
        withTimeout(30.seconds) { trimmer.begun.await() }
        stop()
        return id
    }

    private fun AppModel.trimFailed(id: UploadId) =
        media.uploads.singleOrNull { it.id == id }?.status == UploadStatus.Failed(ClientError.Failed(REASON_CLIP_TRIM_FAILED))

    private fun TestDevice.uploadFiles() = File(home.dir, UPLOAD_DIR).list().orEmpty().toList()

    @Test
    fun aClipWhoseTrimTheAppDiedInGoesOutTrimmedAndNeverWhole() = scenario {
        val killed = Killed()
        val ann = harness.device("Ann", trimmer = killed).also { it.createAccount("Ann") }
        val room = ann.createRoom("Closed mid trim")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.closedMidTrim(room, killed)
        for (left in listOf("ended", "undone.whole.mp4", "undone.cut.mp4", "undone.trimmed")) File(ann.home.dir, "$UPLOAD_DIR/$left").writeBytes(whole)
        val again = CutBy(cut)

        val restarted = harness.device("Ann", home = ann.home, trimmer = again)

        assertContentEquals(cut, bob.read(bob.waitItems(room, 1).single()))
        restarted.awaitModel { it.media.uploads.isEmpty() }
        assertEquals(listOf(Triple(1.seconds..3.seconds, true, whole.contentHashCode())), again.asked.toList())
        assertEquals(emptyList(), restarted.uploadFiles())
    }

    @Test
    fun aTrimThatFailsAfterARestartWaitsForRetryAndSendsNothing() = scenario {
        val killed = Killed()
        val ann = harness.device("Ann", trimmer = killed).also { it.createAccount("Ann") }
        val room = ann.createRoom("Failed trim")
        val id = ann.closedMidTrim(room, killed)

        val failing = harness.device("Ann", home = ann.home, trimmer = failingTrimmer)
        failing.awaitModel(30.seconds) { it.trimFailed(id) }
        failing.stop()
        val unasked = CutBy(cut)
        val waiting = harness.device("Ann", home = ann.home, trimmer = unasked)
        waiting.awaitModel(30.seconds) { it.trimFailed(id) }
        waiting.awaitRooms(listOf(room))
        val marker = waiting.post(file(jpeg(20_000, seed = 28)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val sent = waiting.awaitModel(30.seconds) { it.items(room).isNotEmpty() }
        assertEquals(listOf(sent.media.postIds[marker]), sent.items(room).map { it.ref.id })
        assertTrue(unasked.asked.isEmpty())

        waiting.retryUpload(id)

        val retried = waiting.waitItems(room, 2).single { it.ref.kind == MediaKind.KIND_CLIP }
        assertContentEquals(cut, waiting.read(retried))
    }

    private fun failsFirst(failures: Int): ClipTrimmer {
        val left = AtomicInteger(failures)
        val after = CutBy(cut)
        return ClipTrimmer { clip, start, end, muted, into ->
            if (left.getAndDecrement() > 0) throw UnsatisfiedLinkError("no encoder")
            after.trim(clip, start, end, muted, into)
        }
    }

    private fun TestDevice.row(id: UploadId) = model.value.pending.single { (it.target as? PendingTarget.Upload)?.id == id }

    @Test
    fun retryAtThePostLimitDoesNotAddAnEleventhPost() = scenario {
        val ann = harness.device("Ann", trimmer = failsFirst(2)).also { it.createAccount("Ann") }
        val room = ann.createRoom("Full")
        val (first, second) = List(2) { ann.sendsACut(room) }
        ann.awaitModel(30.seconds) { it.trimFailed(first) && it.trimFailed(second) }
        repeat(MAX_POSTS - 1) { ann.post(file(jpeg(20_000, seed = 40 + it)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
        ann.waitItems(room, MAX_POSTS - 1)

        ann.retryPending(ann.row(first))
        val refused = assertFailsWith<ClientError.Limit> { ann.retryUpload(second) }
        assertEquals(REASON_POST_LIMIT, refused.reason)
        ann.waitItems(room, MAX_POSTS)
        assertFailsWith<ClientError.Limit> { ann.retryPending(ann.row(second)) }
        assertTrue(ann.model.value.trimFailed(second))

        ann.deleteMedia(ann.model.value.items(room).first().ref.id)
        ann.waitItems(room, MAX_POSTS - 1)
        ann.retryUpload(second)
        ann.waitItems(room, MAX_POSTS)
    }

    @Test
    fun aFailedPostResentAtTheNextStartDoesNotAddAnEleventhPost() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Full")
        val id = ann.postHeld(file(jpeg(20_000, seed = 60)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val sealed = File(ann.home.dir, "$UPLOAD_DIR/${id.value}")
        val bytes = sealed.readBytes()
        sealed.delete()
        ann.releaseUpload(id)
        ann.awaitModel { it.media.uploads.singleOrNull()?.status is UploadStatus.Failed }
        repeat(MAX_POSTS) { ann.post(file(jpeg(20_000, seed = 61 + it)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
        ann.waitItems(room, MAX_POSTS)
        sealed.writeBytes(bytes)
        ann.stop()

        val restarted = harness.device("Ann", home = ann.home)

        val settled = restarted.awaitModel(30.seconds) { m ->
            m.items(room).size >= MAX_POSTS && m.media.uploads.all { it.status is UploadStatus.Failed }
        }
        val left = assertIs<UploadStatus.Failed>(settled.media.uploads.single().status)
        assertEquals(REASON_POST_LIMIT, assertIs<ClientError.Limit>(left.error).reason)
        assertEquals(MAX_POSTS, settled.items(room).size)
        assertIs<PendingState.Failed>(restarted.row(id).state)
    }

    @Test
    fun aStartThatCannotWriteTheOutboxLeavesTheTrimToRetry() = scenario {
        val killed = Killed()
        val ann = harness.device("Ann", trimmer = killed).also { it.createAccount("Ann") }
        val room = ann.createRoom("Full disk")
        val id = ann.closedMidTrim(room, killed)
        val again = CutBy(cut)
        val inTheWay = File(ann.home.dir, "outbox.pb.new/full").apply { mkdirs() }

        val restarted = harness.device("Ann", home = ann.home, trimmer = again)

        restarted.awaitModel(30.seconds) { it.trimFailed(id) }
        assertTrue(again.asked.isEmpty())
        inTheWay.parentFile.deleteRecursively()
        restarted.retryUpload(id)
        assertContentEquals(cut, restarted.read(restarted.waitItems(room, 1).single()))
    }

    @Test
    fun aCancelledTrimLeavesNoCopyOfTheClip() = scenario {
        val killed = Killed()
        val ann = harness.device("Ann", trimmer = killed).also { it.createAccount("Ann") }
        val room = ann.createRoom("Undone trim")
        val id = ann.sendsACut(room)
        withTimeout(30.seconds) { killed.begun.await() }

        ann.takeBackUpload(id)

        ann.awaitModel { it.media.uploads.isEmpty() }
        withTimeout(30.seconds) { while (ann.uploadFiles().isNotEmpty()) yield() }
        assertTrue(ann.model.value.items(room).isEmpty())
    }

    @Test
    fun aCancelledHeldPostLeavesNoSealedCopyAndStaysGoneAfterARestart() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Deleted in the editor")
        val id = ann.postHeld(file(jpeg(20_000, seed = 24)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        ann.cancelUpload(id)
        ann.stop()
        val restarted = harness.device("Ann", home = ann.home)
        restarted.awaitRooms(listOf(room))
        restarted.post(file(jpeg(20_000, seed = 25)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        assertEquals(1, restarted.waitItems(room, 1).size)
        assertFalse(File(ann.home.dir, "$UPLOAD_DIR/${id.value}").exists())
    }

    @Test
    fun aPostGoesToItsRoomsAndAMemberOfOnlyOneOfThemOpensIt() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val a = ann.createRoom("A")
        val b = ann.createRoom("B")
        val cleo = harness.person("Cleo")
        bob.joinAndWait(ann.invite(b, 1, TTL))
        cleo.joinAndWait(ann.invite(a, 1, TTL))
        val both = jpeg(40_000, seed = 1)
        val onlyA = jpeg(30_000, seed = 2)

        ann.post(file(both), MediaKind.KIND_PHOTO, setOf(a, b), 1.hours, notify = false)
        ann.post(file(onlyA), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = false)

        val inA = ann.waitItems(a, 2)
        val inB = bob.waitItems(b, 1).single()
        assertEquals(inB.ref.id, ann.waitItems(b, 1).single().ref.id)
        assertContentEquals(both, bob.read(inB))
        assertEquals(2, cleo.waitItems(a, 2).size)
        val hidden = inA.single { it.ref.id != inB.ref.id }
        assertFailsWith<ClientError.NotFound> { bob.read(hidden) }
        assertEquals(1, bob.awaitModel { true }.items(b).size)
        assertEquals(emptyList(), bob.awaitModel { true }.items(a))
        assertEquals(emptyList(), ann.awaitModel { it.media.uploads.isEmpty() }.media.uploads)
    }

    @Test
    fun aFriendsCardShowsThePhotoThroughMemberCardElements() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val account = ann.me().let { it.account }
        val device = ann.me().device
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = listOf(Widget(photos = PhotosTile()))))) }

        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        val model = bob.awaitModel { m ->
            val card = m.cards[room]?.get(account)
            card != null && card.card.layout?.row?.singleOrNull()?.photos != null &&
                card.elements[device]?.keys?.any { it.value.startsWith("photo:") } == true
        }
        val card = checkNotNull(model.cards[room]?.get(account))
        val view = resolveCard(card.card, setOf(device), card.elements, bob.core.serverClock.now())
        val shown = assertIs<WidgetState.Shown>(view.row.single().state)
        val item = bob.waitItems(room, 1).single()
        assertEquals(setOf("photo:${item.ref.id.bytes.hex()}"), shown.elements.keys)
        assertEquals(640, shown.elements.values.single().element.photo?.width)
    }

    @Test
    fun aPostedPhotoReachesTheRoomAsTheEncoderReturnedIt() = scenario {
        val calls = mutableListOf<Triple<Int, Int, Int>>()
        val original = jpeg(20_000, width = 4000, height = 3000, seed = 1)
        val encoded = javaClass.getResource("/photos/halves.avif")!!.readBytes()
        val ann = harness.device("Ann", photos = { image, maxSide, quality, _, format ->
            assertEquals(PhotoEncoding.AVIF, format)
            calls += Triple(image.size, maxSide, quality)
            encoded
        }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))

        ann.post(file(original), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        val item = bob.waitItems(room, 1).single()
        assertContentEquals(encoded, bob.read(item))
        assertEquals(listOf(Triple(original.size, 2048, 88)), calls)
    }

    @Test
    fun aPhotoThePlatformCannotDecodeIsRefused() = scenario {
        val ann = harness.device("Ann", photos = { _, _, _, _, _ -> null }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")

        val error = assertFailsWith<ClientError.Failed> { ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }

        assertEquals("photo_unreadable", error.reason)
        assertEquals(emptyList(), ann.awaitModel { true }.media.uploads)
    }

    @Test
    fun aSourceOverTheUploadLimitIsAcceptedWhenTheEncoderShrinksIt() = scenario {
        val encoded = jpeg(5_000, seed = 7)
        val ann = harness.device("Ann", photos = { _, _, _, _, _ -> encoded }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))

        ann.post(file(jpeg(20 * MIB)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        assertContentEquals(encoded, bob.read(bob.waitItems(room, 1).single()))
    }

    @Test
    fun aPostedPhotoCarriesTheThumbhashOfTheEncodedPhoto() = scenario {
        val encoded = jpeg(5_000, seed = 7)
        val hash = Random(3).nextBytes(25).toByteString()
        val hashed = mutableListOf<ByteArray>()
        val encoder = hashingEncoder(encoded) { photo ->
            hashed += photo
            hash
        }

        assertEquals(hash, postedPhoto(encoder).thumbhash)
        assertContentEquals(encoded, hashed.single())
    }

    @Test
    fun aPhotoWhoseThumbhashFailsIsStillPosted() = scenario {
        val encoder = hashingEncoder(jpeg(5_000, seed = 7)) { error("no decoder") }

        assertEquals(ByteString.EMPTY, postedPhoto(encoder).thumbhash)
    }

    private fun hashingEncoder(encoded: ByteArray, hash: (ByteArray) -> ByteString?) = object : PhotoEncoder {
        override fun encode(image: ByteArray, maxSide: Int, quality: Int, crop: CropRect?, format: PhotoEncoding): ByteArray = encoded

        override fun thumbhash(photo: ByteArray): ByteString? = hash(photo)
    }

    private suspend fun postedPhoto(encoder: PhotoEncoder): fresence.content.v1.Photo {
        val ann = harness.device("Ann", photos = encoder).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val account = ann.me().account
        val device = ann.me().device
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = listOf(Widget(photos = PhotosTile()))))) }

        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        val model = bob.awaitModel { m -> m.cards[room]?.get(account)?.elements?.get(device)?.values?.any { it.photo != null } == true }
        return checkNotNull(model.cards[room]?.get(account)?.elements?.get(device)?.values?.firstNotNullOfOrNull { it.photo })
    }

    @Test
    fun aClipWhoseFirstFrameCannotBeReadIsRefused() = scenario {
        val ann = harness.device("Ann", thumbnails = { null }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")

        val error = assertFailsWith<ClientError.Failed> {
            ann.post(file(Random(5).nextBytes(30_000)), MediaKind.KIND_CLIP, setOf(room), 1.hours, notify = false)
        }

        assertEquals("clip_unreadable", error.reason)
        assertEquals(emptyList(), ann.awaitModel { true }.media.uploads)
    }

    @Test
    fun aClipCarriesTheThumbhashThePlatformMade() = scenario {
        val hash = Random(3).nextBytes(25).toByteString()
        val ann = harness.device("Ann", thumbnails = { hash }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val account = ann.me().account
        val device = ann.me().device
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = listOf(Widget(photos = PhotosTile()))))) }

        ann.post(file(Random(5).nextBytes(30_000)), MediaKind.KIND_CLIP, setOf(room), 1.hours, notify = false)

        val model = bob.awaitModel { m -> m.cards[room]?.get(account)?.elements?.get(device)?.values?.any { it.clip != null } == true }
        val clip = checkNotNull(model.cards[room]?.get(account)?.elements?.get(device)?.values?.firstNotNullOfOrNull { it.clip })
        assertEquals(hash, clip.thumbhash)
    }

    @Test
    fun theUploadLineRisesWhileOneChunkIsStillBeingSent() = scenario {
        val line = ShownLine()
        val ann = harness.device("Ann", wrapMediaHttp = SlowUpstream(line)::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Clips")
        val watch = line.watch(this, ann)

        pace.held {
            ann.post(file(jpeg(900 * 1024)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            ann.waitItems(room, 1)
        }
        watch.cancel()

        val between = line.samples.mapNotNull { it.second.sending() }.filter { it.sent in 1 until it.total }
        val rising = between.map { it.sent }.distinct()
        assertTrue(rising.size >= 3, "one chunk gave $rising")
        assertEquals(rising.sorted(), rising)
        assertTrue(between.all { it.sent <= it.total * 95 / 100 }, "full before the server answered: $rising")
    }

    @Test
    fun theUploadLineOfEachQueuedPostKeepsMovingWhileTheSocketTakesLumps() = scenario {
        val line = ShownLine()
        val ann = harness.device("Ann", wrapMediaHttp = LumpyUplink(line)::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Clips")
        val watch = line.watch(this, ann)

        val posts = pace.held {
            val posts = listOf(1, 2).map { ann.post(file(jpeg(150 * 1024, seed = it)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
            line.awaitDelivered(room, 2)
            posts
        }
        watch.cancel()

        posts.forEach { id ->
            val queued = line.samples.map { (at, model) -> at to model.media.uploads.singleOrNull { it.id == id } }.dropWhile { it.second == null }
            val samples = queued.mapNotNull { (at, upload) -> (upload?.status as? UploadStatus.Uploading)?.let { at to it } }
            assertUploadLine(samples, gone = queued.first { it.second == null }.first)
        }
    }

    @Test
    fun theUploadLineStandsStillWhileNothingIsSentAndNeverFallsBack() = scenario {
        val shown = ShownLine()
        val stalled = StalledUploads(shown)
        val ann = harness.device("Ann", wrapMediaHttp = stalled::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Clips")
        val watch = shown.watch(this, ann)
        suspend fun awaitRetry() = withContext(Dispatchers.IO) { checkNotNull(stalled.retries.poll(30, TimeUnit.SECONDS)) }

        ann.post(file(jpeg(200 * 1024)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        awaitRetry()
        val busy = pace.held { shown.standsStill() }
        stalled.resume.add(Unit)
        awaitRetry()
        val cut = pace.held {
            val stood = shown.standsStill()
            stalled.resume.add(Unit)
            shown.awaitDelivered(room, 1)
            stood
        }
        watch.cancel()

        val line = shown.sent()
        assertTrue(busy.last() > 0, "$line")
        assertEquals(cut.last(), line[cut.size], "$line")
        assertEquals(line.sorted(), line)
    }

    @Test
    fun theUploadLineDoesNotLeapOnAnAnswerAndTheNextPostStartsAtTheMeasuredSpeed() = scenario {
        val line = ShownLine()
        val ann = harness.device("Ann", wrapMediaHttp = AnsweredAfter(line, 1.seconds)::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Clips")
        val watch = line.watch(this, ann)
        suspend fun sendAndTakeLine(seed: Int): List<Long> {
            val id = ann.post(file(jpeg(1536 * 1024, seed = seed)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            line.awaitDelivered(room, seed)
            val statuses = line.samples.mapNotNull { (_, model) -> model.media.uploads.singleOrNull { it.id == id }?.status }
            return statuses.filterIsInstance<UploadStatus.Uploading>().map { it.sent }.distinct().filter { it > 0 }
        }

        pace.held {
            val cold = sendAndTakeLine(1)
            val paced = sendAndTakeLine(2)
            ann.core.setNetwork(Network(available = true, metered = false, handle = 7))
            val moved = sendAndTakeLine(3)

            assertTrue(cold.first() < MIB / 4 && cold.none { it == MIB.toLong() }, "jumped to the answered offset: $cold")
            assertTrue(paced.first() > cold.first() * 2, "the second post started cold: $cold, then $paced")
            assertTrue(moved.first() < paced.first() / 2, "the speed outlived its network: $paced, then $moved")
        }
        watch.cancel()
    }

    @Test
    fun theUploadLineMovesWhenEveryChunkIsAnsweredBeforeATick() = scenario {
        val line = ShownLine()
        val ann = harness.device("Ann", wrapMediaHttp = AnsweredAfter(line, 400.milliseconds)::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Clips")
        val watch = line.watch(this, ann)

        pace.held {
            ann.post(file(jpeg(2560 * 1024)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            line.awaitDelivered(room, 1)
        }
        watch.cancel()

        val sent = line.sent()
        val between = line.samples.mapNotNull { it.second.sending() }.filter { it.sent in 1 until it.total }.map { it.sent }.distinct()
        assertTrue(between.size >= 2, "stood until the whole file was answered: $sent")
        assertTrue(between.first() < MIB / 4, "jumped to the answered offset: $sent")
        assertEquals(sent.sorted(), sent)
    }

    @Test
    fun aBrokenUploadResumesFromTheOffsetTheServerHolds() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Clips")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(10 * MIB, seed = 3)

        harness.cutAfterSending(4L * MIB)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        val item = bob.waitItems(room, 1).single()
        assertContentEquals(bytes, bob.read(item))
        assertTrue("info:media_upload_offline" in ann.log.events, ann.log.events.toString())
        assertTrue("info:media_upload_resumed" in ann.log.events, ann.log.events.toString())
        assertFalse("info:media_upload_restarted" in ann.log.events)
        assertEquals(emptyList(), ann.log.events.filter { it.startsWith("error:") })
    }

    @Test
    fun theQueueSurvivesARestartAndFinishesTheUpload() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Clips")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(8 * MIB, seed = 4)

        harness.cutAfterSending(3L * MIB)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.log.awaitCount(1, "info:media_upload_offline")
        ann.stop()

        val restarted = harness.device("Ann", home = ann.home)

        val item = bob.waitItems(room, 1).single()
        assertContentEquals(bytes, bob.read(item))
        assertTrue("info:media_upload_resumed" in restarted.log.events, restarted.log.events.toString())
    }

    @Test
    fun aPostSentOfflineStaysQueuedAndGoesOutOnceOnline() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(20_000)
        harness.setOffline(true)
        try {
            ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            ann.log.awaitCount(2, "info:media_upload_offline")
            val waiting = ann.awaitModel { it.media.uploads.isNotEmpty() }
            assertEquals(UploadStatus.Queued, waiting.media.uploads.single().status)
            harness.setOffline(false)
            assertContentEquals(bytes, bob.read(bob.waitItems(room, 1).single()))
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPostCutOffMidwayWaitsQueuedRatherThanSendingWhileOffline() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Clips")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(8 * MIB, seed = 4)
        try {
            pace.held {
                harness.cutAfterSending(3L * MIB)
                ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
                ann.log.awaitCount(1, "info:media_upload_offline")
                harness.setOffline(true)
            }
            ann.log.awaitCount(3, "info:media_upload_offline")
            // The model is derived after the queue has logged, so it is awaited and then watched across later retries.
            ann.awaitModel("queued while offline") { it.media.uploads.single().status == UploadStatus.Queued }
            val seen = ConcurrentLinkedQueue<UploadStatus>()
            val watch = launch(Dispatchers.Default) { ann.model.collect { m -> m.media.uploads.forEach { seen.add(it.status) } } }
            ann.log.awaitCount(6, "info:media_upload_offline")
            watch.cancel()
            assertEquals(setOf<UploadStatus>(UploadStatus.Queued), seen.toSet())
            harness.setOffline(false)
            assertContentEquals(bytes, bob.read(bob.waitItems(room, 1).single()))
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPostWhoseSealedFileCannotBeOpenedFailsAsUnreadableInsteadOfWaitingForever() = scenario {
        aDamagedQueuedPostFailsAndTheNextGoesOut { it.delete() }
    }

    @Test
    fun aPostWhoseSealedFileCannotBeReadToItsEndFailsAsUnreadableInsteadOfWaitingForever() = scenario {
        aDamagedQueuedPostFailsAndTheNextGoesOut { it.writeBytes(it.readBytes().copyOf(100)) }
    }

    private suspend fun aDamagedQueuedPostFailsAndTheNextGoesOut(damage: (File) -> Unit) {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val next = jpeg(20_000, seed = 9)
        try {
            harness.setOffline(true)
            val damaged = ann.post(file(jpeg(20_000, seed = 8)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            damage(File(ann.home.dir, "$UPLOAD_DIR/${damaged.value}"))
            ann.post(file(next), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            harness.setOffline(false)

            assertContentEquals(next, bob.read(bob.waitItems(room, 1).single()))
            val left = ann.awaitModel { it.media.uploads.singleOrNull()?.status is UploadStatus.Failed }.media.uploads.single()
            assertEquals(damaged, left.id)
            assertEquals(ClientError.Failed("media_unreadable"), (left.status as UploadStatus.Failed).error)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun uploadsTheServerCreatedButTheClientNeverLearnedAreDiscardedByTheirToken() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Clips")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(100_000, seed = 6)

        harness.dropCreatedReplies(MAX_OPEN_UPLOADS)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.log.awaitCount(1, "info:media_upload_offline")
        ann.stop()

        val restarted = harness.device("Ann", home = ann.home)

        val item = bob.waitItems(room, 1).single()
        assertContentEquals(bytes, bob.read(item))
        assertTrue("info:media_upload_token_discarded" in restarted.log.events, restarted.log.events.toString())
        assertEquals(emptyList(), restarted.log.events.filter { it.startsWith("error:") })
    }

    @Test
    fun anUploadOverTheQuotaIsALimitAndTheOthersStay() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Big")
        val big = file(jpeg(5 * MIB, seed = 5))

        repeat(4) { ann.post(big, MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }

        val model = ann.awaitModel { m -> m.media.uploads.singleOrNull()?.status is UploadStatus.Failed && m.items(room).size == 3 }
        val failed = assertIs<UploadStatus.Failed>(model.media.uploads.single().status)
        val limit = assertIs<ClientError.Limit>(failed.error)
        assertEquals("media_quota", limit.reason)
    }

    @Test
    fun anUploadOverTheQuotaNamesItsReasonAfterARestartAndGoesOutByItselfOnceSpaceIsFreed() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Full")
        val big = file(jpeg(5 * MIB, seed = 7))
        repeat(4) { ann.post(big, MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
        ann.awaitModel { m -> m.media.uploads.singleOrNull()?.status is UploadStatus.Failed && m.items(room).size == 3 }
        ann.stop()

        val back = harness.device("Ann again", home = ann.home)
        val held = back.awaitModel { m -> m.media.uploads.singleOrNull()?.status is UploadStatus.Failed && m.items(room).size == 3 }
        val row = assertIs<PendingState.Held>(held.pending.single { it.target is PendingTarget.Upload }.state)
        assertEquals("media_quota", row.error.reason)

        pace.held {
            back.deleteMedia(held.items(room).first().ref.id)
            back.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.items(room).size == 3 }
        }
    }

    @Test
    fun aPostWithAnUnknownRoomOrAnOverlongLifetimeIsRefusedBeforeAnythingIsSent() = scenario {
        val ann = harness.person("Ann")
        val rooms = (1..5).map { ann.createRoom("Room $it") }
        val sets = (1 until 32).map { mask -> rooms.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet() }
        val tiny = file(jpeg(2_000))

        val accepted = sets.map { ann.post(tiny, MediaKind.KIND_PHOTO, it, 1.hours, notify = false) }.toSet()

        assertEquals(sets.size, accepted.size)
        assertFailsWith<ClientError.NotFound> { ann.post(tiny, MediaKind.KIND_PHOTO, setOf(RoomId(ByteArray(32).toByteString())), 1.hours, notify = false) }
        assertFailsWith<ClientError.Failed> { ann.post(tiny, MediaKind.KIND_PHOTO, sets[0], 8.days, notify = false) }
        val left = ann.awaitModel { m -> m.media.uploads.all { it.status is UploadStatus.Failed } }.media.uploads
        assertEquals(sets.size - MAX_POSTS, left.size)
    }

    @Test
    fun anOwnersNotifyReachesTheViewerAndAViewerCannotDeleteThePost() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val upload = ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val posted = bob.waitItems(room, 1).single()
        assertNull(posted.notifyAt)
        ann.awaitModel { m -> m.media.uploads.isEmpty() }

        ann.notifyUpload(upload)

        val pinged = bob.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }.items(room).single()
        assertNotNull(pinged.notifyAt)
        assertFailsWith<ClientError.NotAllowed> { bob.deleteMedia(posted.ref.id) }
    }

    @Test
    fun aQuietPostAskedToNotifyWhileStillUploadingArrivesWithTheNotify() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val id = ann.post(file(jpeg(3 * MIB)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        ann.notifyUpload(id)

        bob.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }
    }

    @Test
    fun aQuietPostAskedToNotifyWhilePublishingStillNotifies() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val id = ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.awaitModel { id in it.media.postIds }

        ann.notifyUpload(id)

        bob.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }
    }

    @Test
    fun aPublishedQuietPostNotifiesByItsUploadAndCancellingTheUploadTakesItBack() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val id = ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        assertNull(bob.waitItems(room, 1).single().notifyAt)
        ann.awaitModel { it.media.uploads.isEmpty() }

        ann.notifyUpload(id)
        bob.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }

        ann.takeBackUpload(id)
        bob.waitItems(room, 0)
    }

    @Test
    fun aDeletedPostCannotBeOpenedAndLeavesTheRoom() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val item = bob.waitItems(room, 1).single()
        assertEquals(10_000, bob.read(item).size)
        bob.mediaOnScreen(setOf(item.ref.id))

        ann.deleteMedia(item.ref.id)

        assertFailsWith<ClientError.NotFound> { ann.read(item) }
        bob.waitItems(room, 0)
        assertFailsWith<ClientError.NotFound> { bob.read(item) }
    }

    @Test
    fun aNotifyFromThePostingDeviceAndADeleteFromAnotherOwnDeviceReachTheViewer() = scenario {
        val phone = harness.person("Ann")
        val room = phone.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(phone.invite(room, 1, TTL))
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the room on the new device") { m -> m.rooms.any { it.id == room && !it.joining } }
        val upload = desktop.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(room), 30.minutes, notify = false)
        val first = bob.waitItems(room, 1).single()
        phone.waitItems(room, 1)
        assertNull(first.notifyAt)
        desktop.awaitModel { m -> m.media.uploads.isEmpty() }

        desktop.notifyUpload(upload)
        bob.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }
        phone.awaitModel { m -> m.items(room).singleOrNull()?.notifyAt != null }

        phone.deleteMedia(first.ref.id)
        bob.waitItems(room, 0)
    }

    @Test
    fun theOwnerMovesAPostBetweenRoomsAndAnEmptySetDeletesIt() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val a = ann.createRoom("A")
        val b = ann.createRoom("B")
        val cleo = harness.person("Cleo")
        bob.joinAndWait(ann.invite(a, 1, TTL))
        cleo.joinAndWait(ann.invite(b, 1, TTL))
        ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = false)
        val item = bob.waitItems(a, 1).single()
        assertFailsWith<ClientError.NotFound> { bob.setMediaRooms(item.ref.id, setOf(a)) }

        ann.setMediaRooms(item.ref.id, setOf(b))

        assertEquals(item.ref.id, cleo.waitItems(b, 1).single().ref.id)
        bob.waitItems(a, 0)

        ann.setMediaRooms(item.ref.id, emptySet())

        cleo.waitItems(b, 0)
        assertFailsWith<ClientError.NotFound> { cleo.read(item) }
    }

    @Test
    fun aRoomTakenOffAPostFromAnotherOwnDeviceLosesItAndAnAddedOneGetsIt() = scenario {
        val phone = harness.person("Ann")
        val a = phone.createRoom("A")
        val b = phone.createRoom("B")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        bob.joinAndWait(phone.invite(a, 1, TTL))
        cleo.joinAndWait(phone.invite(b, 1, TTL))
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the room on the new device") { m -> m.rooms.any { it.id == a && !it.joining } }
        desktop.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = false)
        val item = bob.waitItems(a, 1).single()
        phone.waitItems(a, 1)

        phone.setMediaRooms(item.ref.id, setOf(b))

        assertEquals(item.ref.id, cleo.waitItems(b, 1).single().ref.id)
        bob.waitItems(a, 0)

        phone.setMediaRooms(item.ref.id, setOf(a, b))

        assertEquals(item.ref.id, bob.waitItems(a, 1).single().ref.id)
        assertEquals(item.ref.id, cleo.waitItems(b, 1).single().ref.id)
    }

    @Test
    fun aPostSurvivesAKillOneSecondAfterItReturns() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bytes = jpeg(20_000)
        ann.stop()
        val phone = harness.device("Ann", home = ann.home)
        phone.awaitModel { it.me != null }
        phone.awaitRooms(listOf(room))
        harness.setOffline(true)
        try {
            val upload = phone.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            phone.kill()
            val reopened = harness.device("Ann", home = phone.home)
            reopened.awaitModel { m -> m.media.uploads.any { it.id == upload } }
            harness.setOffline(false)
            assertContentEquals(bytes, bob.read(bob.waitItems(room, 1).single()))
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aCancelledUploadStaysCancelledAfterAKill() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        harness.setOffline(true)
        try {
            val upload = ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            ann.stop()
            val phone = harness.device("Ann", home = ann.home)
            phone.awaitModel { m -> m.media.uploads.any { it.id == upload } }
            phone.cancelUpload(upload)
            phone.kill()
            val reopened = harness.device("Ann", home = phone.home)
            reopened.awaitRooms(listOf(room))
            assertTrue(reopened.awaitModel { it.me != null }.media.uploads.isEmpty())
            harness.setOffline(false)
            val later = jpeg(30_000)
            reopened.post(file(later), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            assertContentEquals(later, bob.read(bob.waitItems(room, 1).single()))
            assertTrue(reopened.awaitModel { m -> m.media.uploads.isEmpty() }.media.uploads.isEmpty())
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun setRoomsAndNotifyMadeOfflineSurviveAKill() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val a = ann.createRoom("A")
        val b = ann.createRoom("B")
        bob.joinAndWait(ann.invite(a, 1, TTL))
        bob.joinAndWait(ann.invite(b, 1, TTL))
        val upload = ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = false)
        val item = bob.waitItems(a, 1).single()
        ann.awaitModel { m -> m.media.uploads.isEmpty() }
        ann.waitItems(a, 1)
        harness.setOffline(true)
        try {
            ann.setMediaRooms(item.ref.id, setOf(b))
            ann.notifyUpload(upload)
            ann.kill()
            val reopened = harness.device("Ann", home = ann.home)
            reopened.awaitModel { m -> m.items(a).isEmpty() && m.items(b).singleOrNull()?.notifyAt != null }
            harness.setOffline(false)
            assertNotNull(bob.awaitModel { m -> m.items(b).singleOrNull()?.notifyAt != null }.items(b).single().notifyAt)
            bob.waitItems(a, 0)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPostMovedAndNotifiedWhileOfflineShowsAsPendingAudienceAndNotifyUntilTheServerTakesThem() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val a = ann.createRoom("A")
        val b = ann.createRoom("B")
        bob.joinAndWait(ann.invite(a, 1, TTL))
        bob.joinAndWait(ann.invite(b, 1, TTL))
        val upload = ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = false)
        val item = bob.waitItems(a, 1).single()
        ann.awaitModel { m -> m.media.uploads.isEmpty() }
        harness.setOffline(true)
        try {
            ann.setMediaRooms(item.ref.id, setOf(b))
            ann.notifyUpload(upload)
            val queued = ann.awaitModel { m -> m.pending.any { it.kind == PendingKind.Audience } && m.pending.any { it.kind == PendingKind.Notify } }
            assertEquals(setOf(PendingKind.Audience, PendingKind.Notify), queued.pending.map { it.kind }.toSet())
            assertTrue(queued.pending.all { assertIs<PendingTarget.Media>(it.target).id == item.ref.id })
        } finally {
            harness.setOffline(false)
        }
        ann.awaitModel { m -> m.pending.isEmpty() }
        assertNotNull(bob.awaitModel { m -> m.items(b).singleOrNull()?.notifyAt != null }.items(b).single().notifyAt)
    }

    @Test
    fun aPostThatKeepsItsRoomsAndNotifyShowsNoPendingRow() = scenario {
        val ann = harness.person("Ann")
        val a = ann.createRoom("A")
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(a), 1.hours, notify = true)
        ann.awaitModel { m -> m.items(a).size == 1 }
        ann.awaitModel { m -> m.pending.isEmpty() }
    }

    @Test
    fun aPostDeletedOfflineLeavesTheCardAtOnceAndTheServerOnceOnline() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = listOf(Widget(photos = PhotosTile()))))) }
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val item = bob.waitItems(room, 1).single()
        ann.stop()
        val phone = harness.device("Ann", home = ann.home)
        phone.awaitModel { m -> phone.cardPosts(m, room)?.isNotEmpty() == true }
        harness.setOffline(true)
        try {
            phone.deleteMedia(item.ref.id)
            phone.awaitModel { m -> m.items(room).isEmpty() && phone.cardPosts(m, room)?.isEmpty() == true }
            phone.kill()
            val reopened = harness.device("Ann", home = phone.home)
            reopened.awaitModel { m -> m.items(room).isEmpty() && reopened.cardPosts(m, room)?.isEmpty() == true }
            harness.setOffline(false)
            bob.waitItems(room, 0)
            withTimeout(AWAIT_CEILING) {
                while (true) {
                    try {
                        bob.read(item)
                    } catch (_: ClientError.NotFound) {
                        break
                    }
                    yield()
                }
            }
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPostDeletedOnADeviceWhoseClockFellBehindLeavesTheCardAndTheRoom() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = listOf(Widget(photos = PhotosTile()))))) }
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val item = bob.waitItems(room, 1).single()
        ann.stop()
        harness.setOffline(true)
        try {
            val phone = harness.device("Ann", home = ann.home, clock = Behind(1.minutes))
            phone.awaitModel { m -> phone.cardPosts(m, room)?.isNotEmpty() == true }
            phone.deleteMedia(item.ref.id)
            phone.awaitModel { m -> m.items(room).isEmpty() && phone.cardPosts(m, room)?.isEmpty() == true }
            harness.setOffline(false)
            bob.waitItems(room, 0)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aDeletedOrMovedPostIsHiddenByAReleasedReaderWhoseClockIsBehind() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val home = ann.createRoom("Home")
        val work = ann.createRoom("Work")
        bob.joinAndWait(ann.invite(home, 1, TTL))
        repeat(2) { ann.post(file(jpeg(10_000)), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false) }
        val (deleted, moved) = bob.waitItems(home, 2).map { it.ref.id }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(ann)
        laptop.awaitModel("both posts on the other device") { m ->
            m.items(home).size == 2 && m.rooms.any { it.id == work && !it.joining }
        }
        harness.setOffline(true)
        try {
            laptop.deleteMedia(deleted)
            laptop.setMediaRooms(moved, setOf(work))

            val copies = laptop.core.stores.outbox.state.value.media.mapNotNull { it.element }.filter { it.isWithdrawn() }

            assertEquals(setOf(deleted.bytes, moved.bytes), copies.mapNotNull { it.photo?.media_id }.toSet())
            copies.forEach { copy ->
                val expires = instantOf(checkNotNull(copy.photo?.expires_at))
                val readerNow = instantOf(checkNotNull(copy.observed_at)) - 1.minutes
                assertTrue(readerNow >= expires, "shown until $expires by a reader at $readerNow")
            }
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aDeleteMadeOfflineReachesTheServerAtOnceWhenTheConnectionReturns() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 30.minutes, notify = false)
        val item = bob.waitItems(room, 1).single()
        harness.setOffline(true)
        try {
            ann.deleteMedia(item.ref.id)
            ann.log.awaitCount(4, "info:media_operation_offline")
            pace.held {
                harness.setOffline(false)
                ann.core.setNetwork(Network(available = true, metered = false))
                ann.awaitMediaOpsDrained()
            }
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun cancellingAnUploadInAnOfflinePauseStartsTheNextAtOnce() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        harness.setOffline(true)
        try {
            pace.held {
                val first = ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
                val second = ann.post(file(jpeg(20_000, seed = 2)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
                ann.log.awaitCount(1, "info:media_upload_offline")
                harness.setOffline(false)
                ann.cancelUpload(first)
                ann.awaitModel(10.seconds) { m -> m.media.uploads.none { it.id == second } }
            }
            bob.waitItems(room, 1)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aMissingPostDoesNotBlockLaterMediaChanges() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val phone = harness.device("phone")
        phone.joinAccountOf(ann)
        repeat(2) { ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
        val items = phone.waitItems(room, 2)
        bob.waitItems(room, 2)
        phone.stop()
        ann.deleteMedia(items.first().ref.id)
        bob.waitItems(room, 1)
        harness.setOffline(true)
        try {
            val offline = harness.device("phone", home = phone.home)
            offline.waitItems(room, 2)
            offline.deleteMedia(items.first().ref.id)
            offline.deleteMedia(items.last().ref.id)
            offline.kill()
            val reopened = harness.device("phone", home = phone.home)
            harness.setOffline(false)
            reopened.awaitMediaOpsDrained()
            reopened.waitItems(room, 0)
            bob.waitItems(room, 0)
            assertFailsWith<ClientError.NotFound> { bob.read(items.last()) }
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun everyLivePostOfAFriendIsFetchedWithNoScreen() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val photos = (1..3).map { jpeg(30_000, seed = it) }

        photos.forEach { ann.post(file(it), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }

        val model = bob.awaitModel { m -> m.items(room).size == photos.size && m.media.files.size == photos.size }
        val stored = model.items(room).map { File(checkNotNull(model.media.files[it.ref.id])).readBytes().toList() }
        assertEquals(photos.map { it.toList() }.toSet(), stored.toSet())
        assertEquals(photos.size, bob.home.mediaDir.listFiles().orEmpty().size)
        harness.setOffline(true)
        try {
            assertContentEquals(photos.first { it.toList() == stored.first() }, bob.read(model.items(room).first()))
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aColdStartOfflineKeepsEveryDownloadedFile() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        repeat(2) { ann.post(file(jpeg(20_000, seed = it + 1)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false) }
        val before = bob.awaitModel { m -> m.items(room).size == 2 && m.media.files.size == 2 }
        bob.stop()
        harness.setOffline(true)
        try {
            val cold = harness.device("Bob", home = bob.home)
            val after = cold.awaitModel { m -> m.items(room).size == 2 && m.media.files.size == 2 }
            assertEquals(before.media.files, after.media.files)
            assertTrue(after.media.files.values.all { File(it).isFile })
            assertEquals(2, cold.home.mediaDir.listFiles().orEmpty().size)
            assertEquals(20_000, cold.read(after.items(room).first()).size)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aColdStartOfflineOfAnAccountWithNoRoomsClearsTheStrayFiles() = scenario {
        val bob = harness.person("Bob")
        bob.stop()
        val stray = File(bob.home.mediaDir, "ab".repeat(16)).apply { parentFile.mkdirs() }
        stray.writeBytes(ByteArray(100))
        harness.setOffline(true)
        try {
            val cold = harness.device("Bob", home = bob.home)
            harness.awaitOutside("the stray file cleared", AWAIT_CEILING, { stray.exists() }) { !it }
            assertEquals(emptyList(), cold.home.mediaDir.listFiles().orEmpty().toList())
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aFileIsDeletedWhenItsPostExpiresOffline() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 2.seconds, notify = false)
        val fetched = bob.awaitModel { m -> m.items(room).size == 1 && m.media.files.size == 1 }
        val path = File(fetched.media.files.values.single())
        harness.setOffline(true)
        try {
            bob.awaitModel { m -> m.items(room).isEmpty() && m.media.files.isEmpty() }
            assertFalse(path.exists())
            assertEquals(emptyList(), bob.home.mediaDir.listFiles().orEmpty().toList())
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun anOwnPostKeepsItsFileAcrossAColdStartOffline() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bytes = jpeg(20_000, seed = 7)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.awaitModel { m -> m.items(room).size == 1 && m.media.uploads.isEmpty() && m.media.files.size == 1 }
        ann.stop()
        harness.setOffline(true)
        try {
            val slowDisk = CoreDispatchers(Dispatchers.Default, LateDispatcher(500.milliseconds))
            val cold = harness.device("Ann", home = ann.home, dispatchers = slowDisk)
            val item = cold.waitItems(room, 1).single()
            assertContentEquals(bytes, cold.read(item))
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun anOwnPostShownBeforeTheExchangePhotosAreReadOpensOffline() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bytes = jpeg(20_000, seed = 7)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        ann.awaitModel { m -> m.items(room).size == 1 && m.media.uploads.isEmpty() && m.media.files.size == 1 }
        ann.stop()
        harness.setOffline(true)
        try {
            val cold = harness.device("Ann", home = ann.home, wrapExchangePhotos = { emptyFlow() })
            assertContentEquals(bytes, cold.read(cold.waitItems(room, 1).single()))
        } finally {
            harness.setOffline(false)
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(extraEnv = mapOf("FRESENCE_MEDIA_ACCOUNT_QUOTA" to "$ACCOUNT_QUOTA"), pace = pace, quick = true)
    }
}
