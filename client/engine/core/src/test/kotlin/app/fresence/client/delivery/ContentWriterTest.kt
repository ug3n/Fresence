package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningDeviceKey
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.feed.newestOwn
import app.fresence.client.identity.AccountWrite
import app.fresence.client.identity.QueueMoved
import app.fresence.client.rooms.GatedRoomService
import app.fresence.client.rooms.LogEvent
import app.fresence.client.rpc.DeviceSigner
import app.fresence.client.rpc.REASON_EPOCH_MOVED
import app.fresence.client.rpc.REASON_LOG_MOVED
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.TokenCache
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.KeyStore
import app.fresence.client.store.MlsStore
import app.fresence.client.store.OutboxStore
import app.fresence.client.tempDir
import app.fresence.client.testDispatcher
import app.fresence.client.testEnv
import app.fresence.client.unconfirmedPostsOf
import app.fresence.mls.CommitIntent
import app.fresence.mls.CommitView
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import app.fresence.model.PendingKind
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.AccountContent
import fresence.content.v1.AccountEntry
import fresence.content.v1.Avatar
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Forwards
import fresence.content.v1.Hidden
import fresence.content.v1.Incognito
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.PrivateContent
import fresence.content.v1.SavedCard
import fresence.content.v1.SectionContent
import fresence.content.v1.Sticker
import fresence.content.v1.TileTouches
import fresence.content.v1.Tombstone
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.ChallengeResponse
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import fresence.local.v1.ContentWrite
import fresence.local.v1.WantedMedia
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import java.io.File
import java.lang.reflect.Proxy
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val RETRY_SEED = 1
private const val COMMIT_SEQ = 9L
private val key = aesKey()
private val groupId = ByteArray(32) { 7 }
private val other = ByteArray(32) { 8 }.toByteString()
private val ownAccount = AccountId("alice".encodeToByteArray().copyOf(32).toByteString())

private fun epochMoved(): GrpcException = aborted(REASON_EPOCH_MOVED)

private fun aborted(reason: String): GrpcException = refusedWith(GrpcStatus.ABORTED, reason)

private fun roomFull(): GrpcException = refusedWith(GrpcStatus.RESOURCE_EXHAUSTED, "room_log_quota")

private fun serverFull(): GrpcException = refusedWith(GrpcStatus.RESOURCE_EXHAUSTED, "room_log_server_quota")

internal fun refusedWith(status: GrpcStatus, reason: String): GrpcException {
    val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence"))
    return GrpcException(status, "x", Status(code = status.code, details = listOf(info)).encode(), null)
}

private val post = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8()))

private val sectionOfPost = Content(section = SectionContent(elements = listOf(post)))

private fun card(name: String) = Content(card = Card(name = name))

private fun Content.cardName() = card?.name

private fun mainCard(card: Card) = Content(account = AccountEntry(name = "main_card", content = AccountContent(main_card = card)))

private fun renamed(from: Card, name: String) = AccountWrite(mainCard(from.copy(name = name)), baseCard = from)

internal object AcceptAll : GroupRules {
    override fun commit(commit: CommitView) = Verdict.Accept

    override fun welcome(welcome: WelcomeView) = Verdict.Accept

    override fun application(sender: Leaf) = Verdict.Accept
}

internal class Rig(scope: TestScope) {
    val group = groupId
    private val dispatcher = scope.testDispatcher()
    val problems = RecordingLogger()
    val env = scope.testEnv(problems)
    val sendFailure = arrayOfNulls<Throwable>(1)
    var failOnce: Throwable? = null
    var failOnSend = 1
    var sends = 0
    var hold = CompletableDeferred(Unit)
    var duringSignIn: suspend () -> Unit = {}
    private var lastSent: ContentWrite? = null
    val cryptoFailure = arrayOfNulls<Exception>(1)
    val sentNames = mutableListOf<String?>()
    val sentSlots = mutableListOf<ByteString>()
    val departed = mutableListOf<Content>()
    val requests = mutableListOf<SendMessageRequest>()
    var accountGroup = false
    var signedIn = true
    var catchUps: suspend (Collection<ByteString>) -> Unit = { echoLastSent() }
    var unreadPosts = emptySet<String>()
    val mls = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, env.log)
    private val outboxFile = File(tempDir(), "outbox.pb")
    fun storedOutbox() = OutboxStore(env, FileStateStore(outboxFile, AesGcmCipher("fresence/outbox/v1".encodeToByteArray()) { key }, env.log))
    val outbox = storedOutbox()
    val content = ContentStore(mls, env.log)
    val crypto = MlsCrypto.open(
        ownAccount.bytes.toByteArray(),
        SigningDeviceKey(SigningKey.generate(SecureRandomSource())),
        emptyList(),
        mls,
        dispatcher,
    )

    private val rooms = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(RoomServiceClient::class.java)) { _, method, _ ->
        check(method.name == "SendMessage") { method.name }
        val call = GrpcCall<SendMessageRequest, SendMessageResponse> {
            sends++
            failOnce?.takeIf { sends >= failOnSend }?.let {
                failOnce = null
                throw it
            }
            sendFailure[0]?.let { throw it }
            outbox.state.value.writes.lastOrNull()?.let { lastSent = it }
            sentNames += outbox.state.value.writes.lastOrNull()?.let { Content.ADAPTER.decode(it.content).cardName() }
            SendMessageResponse()
        }
        object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
            override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                outbox.state.value.writes.lastOrNull()?.let { departed += Content.ADAPTER.decode(it.content) }
                hold.await()
                sentSlots += request.slot
                requests += request
                return call.execute(request)
            }
        }
    } as RoomServiceClient

    private val sessions = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SessionServiceClient::class.java)) { _, method, _ ->
        when (method.name) {
            "Challenge" -> object : GrpcCall<ChallengeRequest, ChallengeResponse> by GrpcCall<ChallengeRequest, ChallengeResponse>({ ChallengeResponse() }) {
                override suspend fun execute(request: ChallengeRequest) = ChallengeResponse().also { duringSignIn() }
            }
            "SignIn" -> GrpcCall<SignInRequest, SignInResponse> { SignInResponse(token = "next", expires_at = wireOf(TestEpoch + 1.days)) }
            else -> error(method.name)
        }
    } as SessionServiceClient

    private val tokens = TokenCache(env.clock as TestClock).apply { set("token", TestEpoch + 1.days) }

    val session = Session(
        env,
        sessions,
        KeyStore(env, FileStateStore(File(tempDir(), "keys.pb"), AesGcmCipher("fresence/keys/v1".encodeToByteArray()) { key }, env.log)),
        "http://127.0.0.1:1",
        object : DeviceSigner {
            override val deviceId: ByteString = "device".encodeUtf8()

            override fun sign(message: ByteString): ByteString = message
        },
        tokens,
    )

    suspend fun start() {
        crypto.createGroup(groupId)
    }

    // A second member joins and proposes to leave; this device has read the proposal and not committed it.
    suspend fun receiveLeaveProposal() {
        val bob = addPeer()
        crypto.process(groupId, 2, bob.proposeLeave(groupId).wire, AcceptAll)
    }

    suspend fun addPeer(): MlsCrypto {
        val bob = MlsCrypto.open(
            "bob".encodeToByteArray().copyOf(32),
            SigningDeviceKey(SigningKey.generate(SecureRandomSource())),
            emptyList(),
            MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, env.log),
            dispatcher,
        )
        val added = crypto.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        crypto.process(groupId, 1, added.commit, AcceptAll)
        bob.join(checkNotNull(added.welcome), 0, AcceptAll)
        return bob
    }

    suspend fun commitProposals() {
        if (crypto.pendingProposals(groupId).isEmpty()) return
        val committed = crypto.commit(groupId, CommitIntent(add = emptyList(), remove = emptyList(), extensions = null, updatePath = true))
        crypto.process(groupId, 3, committed.commit, AcceptAll)
    }

    private fun cryptoOrFail(): MlsCrypto {
        cryptoFailure[0]?.let { throw it }
        return crypto
    }

    suspend fun echoLastSent() {
        val row = lastSent ?: return
        val key = objectKey(Content.ADAPTER.decode(row.content)) ?: return
        mls.writeRows(listOf(content.stageEcho(row.group, key, row.content)))
        // Reading an own entry uses up the plaintext kept for it.
        crypto.discard(group, emptyList()) { requests.lastOrNull()?.message?.toByteArray() }
    }

    private fun knownAccountGroup(): ByteString? = when {
        !signedIn -> null
        accountGroup -> group.toByteString()
        else -> "account".encodeUtf8()
    }

    private val logs = OwnLogs { groups, posts ->
        catchUps(groups)
        unreadPosts intersect posts
    }

    fun writer(stillLive: suspend (ByteString, Forwards) -> Forwards = { _, queued -> queued }) = ContentWriter(
        env, GatedRoomService(rooms, mls), session, ::cryptoOrFail, outbox, logs, Reconnect(), content,
        { "slot key".encodeUtf8() }, ::knownAccountGroup, ServerClock(env.clock), stillLive = stillLive, random = Random(RETRY_SEED),
    )

    suspend fun wantPost(element: Element, room: ByteString) {
        outbox.edit { it.copy(media = listOf(WantedMedia(key = element.id, element = element, rooms = listOf(room)))) }
    }

    fun rows(): List<String?> = outbox.state.value.writes.map { Content.ADAPTER.decode(it.content).cardName() }

    fun read(seq: Long, content: Content, mine: Boolean = false) {
        val intake = ContentIntake(env.log, this.content, valid = { true }, isAccountGroup = { accountGroup })
        val sender = Leaf(index = 1u, account = ownAccount.bytes.toByteArray(), key = ownAccount.bytes.toByteArray())
        val processed = if (mine) Processed.OwnMessage(sender, content.encode()) else Processed.Application(sender, content.encode())
        mls.writeRows(intake.rows(group, LogEvent(seq, Instant.fromEpochMilliseconds(seq), processed)))
    }

    suspend fun readOwn(seq: Long, request: SendMessageRequest, writer: ContentWriter? = null) = readOwnRun(seq, listOf(request), writer)

    suspend fun commitAnEmptyChange() {
        val committed = crypto.commit(groupId, CommitIntent(add = emptyList(), remove = emptyList(), extensions = null, updatePath = true))
        crypto.process(groupId, COMMIT_SEQ, committed.commit, AcceptAll)
    }

    // One run of the log: the intake hears of the entries once the whole run, `then` included, is processed.
    suspend fun readOwnRun(from: Long, requests: List<SendMessageRequest>, writer: ContentWriter?, then: suspend Rig.() -> Unit = {}) {
        val intake = ContentIntake(
            env.log,
            content,
            valid = { true },
            isAccountGroup = { accountGroup },
            confirmed = { group, own -> writer?.confirmed(group, own) },
        )
        fun event(seq: Long, processed: Processed) = LogEvent(seq, Instant.fromEpochMilliseconds(seq), processed)
        val events = requests.mapIndexed { i, request ->
            val seq = from + i
            event(seq, crypto.process(group, seq, request.message.toByteArray(), AcceptAll) { processed, _ -> intake.rows(group, event(seq, processed)) })
        }
        then()
        intake.applied(group, events)
    }

    suspend fun copyOfTheOnlyObject(): Content {
        writer().repeat(content.all(group.toByteString()).single())
        return Content.ADAPTER.decode(outbox.state.value.writes.single().content)
    }
}

private val retained = listOf(
    ClientError.Offline,
    ClientError.NotSent,
    ClientError.Gone(GoneReason.DeviceRevoked),
    ClientError.Failed("unknown"),
    ClientError.Failed("internal"),
    ClientError.Failed("cancelled"),
    ClientError.Failed("data_loss"),
    ClientError.Failed("conflict"),
    ClientError.Limit("rate_limited", 1.seconds),
    ClientError.Limit("welcome_quota", null),
    ClientError.Limit("proposal_quota", null),
    ClientError.Limit("invite_quota", null),
    ClientError.Limit("some_new_quota", 2.seconds),
    ClientError.UpgradeRequired("9.9.9"),
)

private val dropped = listOf(
    ClientError.Limit("too_large", null),
    ClientError.Limit("message_too_large", null),
    ClientError.Limit("room_log_quota", null),
    ClientError.Limit("room_quota", null),
    ClientError.Limit("join_request_quota", null),
    ClientError.Limit("some_new_quota", null),
    ClientError.Failed("invalid_argument"),
    ClientError.NotAllowed("forbidden"),
    ClientError.NotFound("not_found"),
)

@RunWith(SeededRunner::class)
class ContentWriterTest {
    @Test
    fun everyWriteOfAnObjectGoesIntoItsSlotAndANoteIntoNone() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val note = Content(note = Note(sticker = Sticker(id = "note".encodeUtf8())))
        val roomWrites = listOf(
            card("A"),
            card("B"),
            Content(tombstone = Tombstone(removed = card("B"))),
            Content(section = SectionContent()),
            Content(avatar = Avatar()),
            Content(hidden = Hidden()),
            note,
            Content(tombstone = Tombstone(removed = note)),
        )

        roomWrites.forEach { writer.write(groupId, it) }
        rig.accountGroup = true
        writer.write(groupId, Content(avatar = Avatar()))

        val (card, renamed, deleted) = rig.sentSlots
        val slotted = rig.sentSlots.take(6)
        assertEquals(listOf(card, card), listOf(renamed, deleted), "one card, one slot")
        assertEquals(List(6) { 16 }, slotted.map { it.size })
        assertEquals(4, slotted.distinct().size, "card, section, avatar and hidden each have their own")
        assertEquals(List(2) { ByteString.EMPTY }, rig.sentSlots.drop(6).take(2), "notes")
        assertEquals(16, rig.sentSlots.last().size, "the account group")
    }

    @Test
    fun aTransientOrInDoubtFailureKeepsTheQueuedWriteAndTheCallerIsNotTold() = runTest {
        for (failure in retained) {
            val rig = Rig(this).also { it.start() }
            rig.cryptoFailure[0] = failure
            rig.writer().write(groupId, card("A"))
            assertEquals(listOf<String?>("A"), rig.rows(), "$failure keeps the row")
        }
    }

    @Test
    fun transientGrpcStatusesKeepTheQueuedWrite() = runTest {
        for (status in listOf(GrpcStatus.UNKNOWN, GrpcStatus.INTERNAL, GrpcStatus.CANCELLED, GrpcStatus.DATA_LOSS, GrpcStatus.ABORTED)) {
            val rig = Rig(this).also { it.start() }
            rig.sendFailure[0] = GrpcException(status, "x", null, null)
            rig.writer().write(groupId, card("A"))
            assertEquals(listOf<String?>("A"), rig.rows(), "$status keeps the row")
        }
    }

    @Test
    fun aSectionSentBeforeItsEchoIsReadStaysAQueuedRowThatCountsAsUnconfirmed() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { throw ClientError.Offline }
        val writer = rig.writer()
        rig.wantPost(post, groupId.toByteString())
        writer.writeOrThrow(groupId, sectionOfPost)
        rig.wantPost(post, other)
        backgroundScope.launch { writer.run() }
        advanceUntilIdle()
        runCurrent()
        assertEquals(1, rig.sends)
        assertEquals(1, writer.queued(groupId).size)
        val members = setOf(RoomId(groupId.toByteString()), RoomId(other))
        val rows = unconfirmedPostsOf(rig.outbox.state.value, { emptyMap() }, members, Instant.fromEpochSeconds(0), writer.acceptedSections.value)
        assertEquals(listOf(PendingKind.Audience), rows.map { it.kind })
    }

    @Test
    fun aPostTheServerTookStaysDeliveredWhenTheNextSectionReplacesItBeforeItsEcho() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { throw ClientError.Offline }
        val writer = rig.writer()
        val room = groupId.toByteString()
        rig.wantPost(post, room)
        writer.writeOrThrow(groupId, sectionOfPost)
        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        val next = Content(section = SectionContent(elements = listOf(post, Element(id = "status"))))
        assertFailsWith<ClientError.Offline> { writer.writeOrThrow(groupId, next) }
        runCurrent()
        fun rows() = unconfirmedPostsOf(rig.outbox.state.value, { emptyMap() }, setOf(RoomId(room)), Instant.fromEpochSeconds(0), writer.acceptedSections.value)
        assertEquals(1, writer.queued(groupId).size)
        assertEquals(emptyList(), rows())

        writer.confirmed(groupId, sectionOfPost.encode())
        runCurrent()
        assertEquals(emptyMap(), writer.acceptedSections.value, "the log shows it from here on")
    }

    @Test
    fun aSectionIsNotSentWhenItsPostIsMovedOutOfTheRoomWhileTheSendSignsInAgain() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.wantPost(post, groupId.toByteString())
        rig.failOnce = GrpcException(GrpcStatus.UNAUTHENTICATED, "token expired", null, null)
        rig.duringSignIn = { rig.wantPost(post, other) }
        writer.writeOrThrow(groupId, sectionOfPost)

        assertEquals(1, rig.sends, "only the attempt made while the post was meant for the room")
        assertEquals(1, rig.outbox.state.value.writes.size, "the refused attempt may be in the log, so the row waits for a read")
        backgroundScope.launch { writer.run() }
        advanceTimeBy(5.minutes)
        assertEquals(1, rig.sends)
        assertEquals(0, rig.outbox.state.value.writes.size)
    }

    @Test
    fun aSectionQueuedOfflineIsNotSentAfterItsPostWasMovedOutOfTheRoom() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.wantPost(post, groupId.toByteString())
        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        assertFailsWith<ClientError.Offline> { writer.writeOrThrow(groupId, sectionOfPost) }
        rig.sendFailure[0] = null
        rig.wantPost(post, other)
        backgroundScope.launch { writer.run() }
        advanceUntilIdle()
        runCurrent()
        assertEquals(1, rig.sends, "only the attempt made while the post was meant for the room")
        assertEquals(0, rig.rows().size)
    }

    @Test
    fun aQueuedSectionWaitsWhileItsPostMayHaveBeenTakenBackElsewhereAndANoteBehindItDoesNot() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.wantPost(post, groupId.toByteString())
        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        assertFailsWith<ClientError.Offline> { writer.writeOrThrow(groupId, sectionOfPost) }
        assertFailsWith<ClientError.Offline> { writer.writeOrThrow(groupId, sticker("note")) }
        rig.sendFailure[0] = null
        rig.unreadPosts = setOf(post.id)
        backgroundScope.launch { writer.run() }
        advanceTimeBy(5.minutes)
        assertEquals(3, rig.sends, "only the note leaves while a room of the post is unread")

        rig.unreadPosts = emptySet()
        advanceTimeBy(5.minutes)
        assertEquals(4, rig.sends)
    }

    @Test
    fun aRefusedPostWhoseRetryLostItsAnswerCountsAsReachedAndARefusedOneDoesNot() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val room = groupId.toByteString()
        rig.wantPost(post, room)
        rig.sendFailure[0] = roomFull()
        assertFailsWith<ClientError.Limit> { writer.writeOrThrow(groupId, sectionOfPost) }
        assertEquals(0, rig.rows().size, "a refused section is planned anew, never sent again")
        assertEquals(setOf(room), rig.outbox.state.value.roomsWithout(post.id, logged = emptySet()))
        assertEquals(emptySet(), rig.outbox.state.value.roomsWithout(post.id, logged = setOf(room)))

        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        assertFailsWith<ClientError.Offline> { writer.writeOrThrow(groupId, sectionOfPost) }
        assertEquals(emptySet(), rig.outbox.state.value.roomsWithout(post.id, logged = emptySet()))
    }

    @Test
    fun aSectionWriteThatCouldNotLeaveReachesTheCallerAndKeepsItsRow() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        assertFailsWith<ClientError> { rig.writer().writeOrThrow(groupId, card("A")) }
        assertEquals(listOf<String?>("A"), rig.rows())
    }

    @Test
    fun theSameWriteMadeAgainAfterAFailedSendKeepsOneRowAndPostsOnce() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.catchUps = { throw ClientError.Offline }
        writer.write(groupId, card("A"))
        writer.write(groupId, card("A"))
        assertEquals(listOf<String?>("A"), rig.rows())
        assertEquals(1, rig.sends)
    }

    @Test
    fun aRefusalThatProvesNothingWasStoredDropsTheRowAndReachesTheCaller() = runTest {
        for (failure in dropped) {
            val rig = Rig(this).also { it.start() }
            rig.cryptoFailure[0] = failure
            val thrown = assertFailsWith<ClientError>("$failure") { rig.writer().write(groupId, card("A")) }
            assertEquals(failure, thrown)
            assertEquals(emptyList(), rig.rows(), "$failure drops the row")
        }
    }

    @Test
    fun aJoinerStillGetsTheLoggedObjectWhileARefusedNewerWriteOfItWaitsForThePerson() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val refused = Content(hidden = Hidden())
        rig.failOnce = GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
        assertFailsWith<ClientError> { writer.write(groupId, refused) }
        assertEquals(1, rig.outbox.state.value.writes.size, "the person's write stays")
        assertEquals(emptyList(), writer.queued(groupId), "and is not taken for the current value")

        val author = AccountId("alice".encodeUtf8())
        val at = Instant.fromEpochSeconds(0)
        writer.repeat(Written(groupId.toByteString(), author, DeviceId(author.bytes), "hidden", 1, at, refused))
        backgroundScope.launch { writer.run() }
        advanceUntilIdle()
        runCurrent()

        assertEquals(2, rig.sends, "the restated object left, the refused write did not")
        assertEquals(listOf(true), rig.outbox.state.value.writes.map { it.refused != null })
    }

    @Test
    fun aRefusedWriteIsNotSentByTheResendLoopWokenWhileItsCallerSendsIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        backgroundScope.launch { writer.run() }
        rig.hold = CompletableDeferred()
        rig.failOnce = GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
        val write = async { runCatching { writer.write(groupId, card("A")) } }
        runCurrent()
        writer.wake()
        runCurrent()
        rig.hold.complete(Unit)

        assertIs<ClientError.Failed>(write.await().exceptionOrNull())
        runCurrent()
        assertEquals(1, rig.sends)
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aRefusedWriteIsNotPostedByAnIdenticalWriteWaitingToSendIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        rig.failOnce = GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
        val first = async { runCatching { writer.write(groupId, card("A")) } }
        runCurrent()
        val second = async { runCatching { writer.write(groupId, card("A")) } }
        runCurrent()
        rig.hold.complete(Unit)

        assertIs<ClientError.Failed>(first.await().exceptionOrNull())
        assertIs<ClientError.Failed>(second.await().exceptionOrNull())
        assertEquals(1, rig.sends)
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aWriteCancelledWhileSendingIsSentByTheResendLoop() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        backgroundScope.launch { writer.run() }
        rig.hold = CompletableDeferred()
        val write = launch { writer.write(groupId, card("A")) }
        runCurrent()
        writer.wake()
        runCurrent()
        rig.hold = CompletableDeferred(Unit)
        write.cancel()
        runCurrent()

        assertEquals(1, rig.sends)
    }

    @Test
    fun aWaitingStickerCancelledWhileAnotherWriteIsOnItsWayIsNeverSent() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        val card = launch { writer.write(groupId, card("A")) }
        runCurrent()
        val waiting = launch { writer.write(groupId, sticker("a")) }
        runCurrent()

        val cancel = launch { writer.discard { Content.ADAPTER.decode(it.content).note != null } }
        runCurrent()
        assertTrue(cancel.isCompleted, "cancel does not wait for another send")
        rig.hold.complete(Unit)
        card.join()
        waiting.join()

        assertEquals(listOf(card("A")), rig.departed)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aStickerCancelledAfterItsTryFailedOfflineLeavesAsARemovalOnly() = runTest {
        aStickerWithALostTryIsTakenBack(ClientError.Offline)
    }

    @Test
    fun aStickerCancelledAfterItsAnswerWasLostLeavesARemoval() = runTest {
        aStickerWithALostTryIsTakenBack(GrpcException(GrpcStatus.UNAVAILABLE, "gone"))
    }

    private suspend fun TestScope.aStickerWithALostTryIsTakenBack(failure: Throwable) {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.failOnce = failure
        writer.write(groupId, sticker("a"))
        rig.departed.clear()

        writer.discard { true }
        backgroundScope.launch { writer.run() }
        advanceUntilIdle()
        runCurrent()

        assertEquals(listOf(removalOf("a")), rig.departed)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aStickerCancelledDuringASendThatSucceedsIsFollowedByARemoval() = runTest {
        aStickerCancelledDuringItsSendIsTakenBack(failure = null)
    }

    @Test
    fun aStickerCancelledDuringASendThatFailsIsNotPutAgain() = runTest {
        aStickerCancelledDuringItsSendIsTakenBack(GrpcException(GrpcStatus.UNAVAILABLE, "gone"))
    }

    private suspend fun TestScope.aStickerCancelledDuringItsSendIsTakenBack(failure: Throwable?) {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { _ -> }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        rig.failOnce = failure
        val write = launch { writer.write(groupId, sticker("a")) }
        runCurrent()

        val cancel = launch { writer.discard { true } }
        runCurrent()
        assertTrue(cancel.isCompleted, "cancel does not wait for the send")
        rig.hold.complete(Unit)
        write.join()
        backgroundScope.launch { writer.run() }
        advanceUntilIdle()
        runCurrent()

        assertEquals(listOf(sticker("a"), removalOf("a")), rig.departed)
    }

    @Test
    fun aStickerSentBeforeARestartIsStillTakenBackByARemoval() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { _ -> }
        rig.writer().write(groupId, sticker("a"))

        val restarted = rig.writer()
        restarted.discard { true }
        backgroundScope.launch { restarted.run() }
        advanceUntilIdle()
        runCurrent()

        assertEquals(listOf(sticker("a"), removalOf("a")), rig.departed)
    }

    @Test
    fun aRemovalOfACancelledStickerDoesNotWaitOutTheBackoffOfItsSend() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.sendFailure[0] = ClientError.Offline
        writer.write(groupId, sticker("a"))
        backgroundScope.launch { writer.run() }
        runCurrent()
        rig.sendFailure[0] = null
        rig.departed.clear()

        writer.discard { true }
        runCurrent()

        assertEquals(listOf(removalOf("a")), rig.departed)
    }

    @Test
    fun aRemovalOnAFullServerSaysSoThroughEveryRetryUntilTheServerTakesIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val shown = mutableListOf<Map<ByteString, ClientError>>()
        backgroundScope.launch { writer.fullGroups.collect { shown += it } }
        rig.sendFailure[0] = serverFull()
        writer.write(groupId, removalOf("a"))
        backgroundScope.launch { writer.run() }
        advanceTimeBy(5.minutes)

        val full = mapOf(groupId.toByteString() to ClientError.Limit("room_log_server_quota", null))
        assertTrue(rig.requests.size > 1, "the removal was tried again by itself")
        assertEquals(listOf(emptyMap(), full), shown)

        rig.sendFailure[0] = null
        advanceTimeBy(1.hours)

        assertEquals(listOf(emptyMap(), full, emptyMap()), shown)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aRemovalOnAFullServerSentAgainByThePersonLeavesAtOnceAndOtherGroupsStillWait() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.crypto.createGroup(other.toByteArray())
        val writer = rig.writer()
        rig.sendFailure[0] = serverFull()
        writer.write(groupId, removalOf("a"))
        writer.write(other.toByteArray(), removalOf("b"))
        backgroundScope.launch { writer.run() }
        runCurrent()
        rig.sendFailure[0] = null
        rig.requests.clear()

        writer.sendAgain { it.group == groupId.toByteString() }
        runCurrent()

        assertEquals(listOf(groupId.toByteString()), rig.requests.map { it.group_id })
        assertEquals(setOf(other), writer.fullGroups.value.keys)
    }

    @Test
    fun aStickerAfterACancelledOneOnAFullServerIsNotCalledRefusedBeforeItIsTried() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.sendFailure[0] = serverFull()
        writer.write(groupId, removalOf("a"))
        val loop = backgroundScope.launch { writer.run() }
        runCurrent()
        assertEquals(setOf(groupId.toByteString()), writer.fullGroups.value.keys)
        writer.discard { true }
        rig.outbox.edit { it.copy(writes = emptyList()) }
        loop.cancel()

        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        writer.write(groupId, removalOf("b"))
        runCurrent()

        assertEquals(1, rig.rows().size)
        assertEquals(emptyMap(), writer.fullGroups.value)
    }

    @Test
    fun aStickerAfterADeletedPhotoOnAFullServerIsNotCalledRefusedBeforeItIsTried() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.wantPost(post, groupId.toByteString())
        rig.sendFailure[0] = serverFull()
        assertFailsWith<ClientError.Limit> { writer.writeOrThrow(groupId, sectionOfPost) }
        runCurrent()
        assertEquals(0, rig.rows().size)
        assertEquals(setOf(groupId.toByteString()), writer.fullGroups.value.keys)

        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)
        writer.write(groupId, removalOf("b"))
        runCurrent()

        assertEquals(1, rig.rows().size)
        assertEquals(emptyMap(), writer.fullGroups.value)
    }

    @Test
    fun aSecondRemovalOnAFullServerWaitsWithTheFirst() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.sendFailure[0] = serverFull()
        writer.write(groupId, removalOf("a"))
        backgroundScope.launch { writer.run() }
        runCurrent()
        rig.sendFailure[0] = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)

        writer.write(groupId, removalOf("b"))
        runCurrent()

        assertEquals(setOf(groupId.toByteString()), writer.fullGroups.value.keys)
    }

    @Test
    fun aWriteEchoedJustBeforeItsSendIsNotReportedAsReachingNobody() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.receiveLeaveProposal()
        val writer = rig.writer()
        rig.catchUps = { _ ->
            rig.commitProposals()
            writer.confirmed(groupId, card("A").encode())
        }

        assertTrue(writer.writeOrThrow(groupId, card("A")))

        assertEquals(0, rig.sends)
    }

    private fun sticker(id: String) = Content(note = Note(sticker = Sticker(id = id.encodeUtf8())))

    private fun removalOf(id: String) = Content(tombstone = Tombstone(removed = sticker(id)))

    @Test
    fun aWriteOfARemovedDeviceIsRefusedOnceAndNeverRetried() = runTest {
        aWriteTheServerPutsOutOfItsRoom(GrpcStatus.PERMISSION_DENIED, "device_removed")
    }

    @Test
    fun aWriteIntoARoomTheServerNoLongerHasSaysTheRoomIsGone() = runTest {
        aWriteTheServerPutsOutOfItsRoom(GrpcStatus.NOT_FOUND, "group_not_found")
    }

    private suspend fun TestScope.aWriteTheServerPutsOutOfItsRoom(status: GrpcStatus, reason: String) {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = refusedWith(status, reason)
        val thrown = assertFailsWith<ClientError.NotFound> { rig.writer().write(groupId, card("A")) }
        assertEquals(REASON_ROOM_NOT_FOUND, thrown.reason)
        assertEquals(1, rig.sends)
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aCryptoExceptionKeepsTheRowAndIsNotThrownToTheCaller() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.cryptoFailure[0] = MlsException.Retry()
        rig.writer().write(groupId, card("A"))
        assertEquals(listOf<String?>("A"), rig.rows())
    }

    @Test
    fun aCardEditedWhileTheServerRefusesTheDeviceIsSentOnceItIsAcceptedAgain() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = refusedWith(GrpcStatus.PERMISSION_DENIED, "device_revoked")
        val writer = rig.writer()
        writer.write(groupId, card("A"))
        backgroundScope.launch { writer.run() }
        advanceTimeBy(1.minutes)
        assertEquals(listOf<String?>("A"), rig.rows())
        assertEquals(1, rig.sends, "a refused device asks nothing more")

        rig.sendFailure[0] = null
        rig.session.signInAgain()
        advanceTimeBy(5.minutes)
        assertEquals(listOf<String?>("A"), rig.sentNames)
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aFailedMlsWriteKeepsTheQueuedRowsAndTheyAreSentLater() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.cryptoFailure[0] = MlsStateLost(RuntimeException("disk"))
        val writer = rig.writer()
        writer.write(groupId, card("A"))
        val loop = launch { writer.run() }
        advanceTimeBy(1.minutes)
        assertEquals(listOf<String?>("A"), rig.rows())

        rig.cryptoFailure[0] = null
        advanceTimeBy(1.minutes)

        assertEquals(listOf<String?>("A"), rig.sentNames)
        assertEquals(emptyList(), rig.rows())
        loop.cancel()
    }

    @Test
    fun aSentRowWhoseEchoWasStoredByARunCutShortGoesOnceTheDeviceIsLoadedAgain() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { _ -> }
        val writer = rig.writer()
        writer.write(groupId, card("A"))
        rig.echoLastSent()
        assertEquals(listOf<String?>("A"), rig.rows())

        ContentIntake(rig.env.log, rig.content, { true }, { false }, dropEchoed = writer::dropEchoed).reopened(groupId)

        assertEquals(emptyList(), rig.rows())
        assertEquals(emptyList(), rig.content.attempts())
    }

    @Test
    fun aRowWhoseEchoWasProcessedBeforeACrashIsNotSentAgainOverANewerWriteOfAnotherDevice() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = ClientError.Offline
        rig.writer().write(groupId, card("Mine"))
        val gid = groupId.toByteString()
        val mine = card("Mine")
        rig.mls.writeRows(listOf(rig.content.stageEcho(gid, "card", mine.encodeByteString())))
        rig.sendFailure[0] = null
        val restarted = rig.writer()
        val loop = launch { restarted.run() }
        advanceUntilIdle()

        assertEquals(emptyList(), rig.sentNames)
        assertEquals(emptyList(), rig.rows())
        loop.cancel()
    }

    @Test
    fun aWriteTheServerTookKeepsItsRowUntilItsEchoIsProcessed() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { _ -> }
        val writer = rig.writer()
        writer.write(groupId, card("A"))
        val loop = launch { writer.run() }
        advanceUntilIdle()

        assertEquals(listOf<String?>("A"), rig.rows())
        assertEquals(1, rig.sends)
        loop.cancel()
    }

    @Test
    fun aNewWriteOfAnObjectDropsItsEarlierEchoMarkSoItIsNotTakenForAnEcho() = runTest {
        val rig = Rig(this).also { it.start() }
        val gid = groupId.toByteString()
        rig.mls.writeRows(listOf(rig.content.stageEcho(gid, "card", card("A").encodeByteString())))
        rig.sendFailure[0] = ClientError.Offline
        rig.writer().write(groupId, card("A"))
        rig.sendFailure[0] = null
        val loop = launch { rig.writer().run() }
        advanceUntilIdle()

        assertEquals(listOf<String?>("A"), rig.sentNames)
        loop.cancel()
    }

    @Test
    fun aWriteSentAgainAfterAnotherValueOfTheSameObjectIsSentNotSkipped() = runTest {
        val rig = Rig(this).also { it.start() }
        val first = CompletableDeferred<Unit>()
        var calls = 0
        rig.catchUps = {
            if (calls++ == 0) first.await()
            rig.echoLastSent()
        }
        val writer = rig.writer()

        val a = launch { writer.write(groupId, card("A")) }
        advanceUntilIdle()
        writer.write(groupId, card("B"))
        writer.write(groupId, card("A"))
        first.complete(Unit)
        a.join()
        advanceUntilIdle()

        assertEquals(listOf<String?>("A", "B", "A"), rig.sentNames)
        assertTrue(rig.rows().isEmpty())
    }

    private suspend fun TestScope.sendQueuedAfterTheLogMoved(restating: AccountId?): List<String?> {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = ClientError.Offline
        val writer = rig.writer()
        writer.write(groupId, card("Old"), restating)
        val me = AccountId("me".encodeUtf8())
        rig.content.put(groupId.toByteString(), me, DeviceId(ByteString.EMPTY), "card", 5, Instant.fromEpochMilliseconds(0), card("Newer"))
        rig.sendFailure[0] = null
        val loop = launch { writer.run() }
        advanceUntilIdle()
        loop.cancel()
        return rig.sentNames
    }

    @Test
    fun aRestatingWriteQueuedWhileTheLogMovedPastItsBaseIsDroppedNotSent() = runTest {
        assertEquals(emptyList(), sendQueuedAfterTheLogMoved(AccountId("me".encodeUtf8())))
    }

    @Test
    fun aUserEditQueuedWhileTheLogMovedStillGoesOut() = runTest {
        assertEquals(listOf<String?>("Old"), sendQueuedAfterTheLogMoved(null))
    }

    @Test
    fun anEditQueuedBeforeAnOlderObjectIsRepeatedIsNotReplacedByIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.sendFailure[0] = ClientError.Offline
        writer.write(groupId, card("Edit"))
        val me = AccountId("me".encodeUtf8())
        val at = Instant.fromEpochMilliseconds(0)

        writer.repeat(Written(groupId.toByteString(), me, DeviceId(ByteString.EMPTY), "card", 1, at, card("Old")))

        rig.sendFailure[0] = null
        val loop = launch { writer.run() }
        advanceUntilIdle()
        loop.cancel()
        assertEquals(listOf<String?>("Edit"), rig.sentNames)
    }

    @Test
    fun touchesAreSentAgainAfterAnotherDeviceOfTheAccountWroteItsOwn() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val me = AccountId("me".encodeUtf8())
        val phone = DeviceId("phone".encodeUtf8())
        val at = Instant.fromEpochMilliseconds(0)
        val touches = Content(tile_touches = TileTouches(owner = me.bytes, tile = "pet"))
        val key = checkNotNull(objectKey(touches))
        rig.content.put(groupId.toByteString(), me, phone, key, 1, at, touches)
        rig.content.put(groupId.toByteString(), me, DeviceId("desk".encodeUtf8()), key, 2, at, touches)
        val loop = launch { writer.run() }

        writer.repeat(Written(groupId.toByteString(), me, phone, key, 1, at, touches))

        advanceUntilIdle()
        loop.cancel()
        assertEquals(1, rig.sends)
    }

    @Test
    fun anObjectChangedElsewhereAndNotYetReadIsNotSentAgain() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        val me = AccountId("me".encodeUtf8())
        val at = Instant.fromEpochMilliseconds(0)
        val logged = Written(groupId.toByteString(), me, DeviceId(ByteString.EMPTY), "card", 1, at, card("Old"))
        val loop = launch { writer.run() }
        writer.repeat(logged)
        advanceUntilIdle()
        rig.catchUps = { rig.content.put(groupId.toByteString(), me, DeviceId(ByteString.EMPTY), "card", 5, at, card("Newer")) }

        writer.repeat(logged)

        advanceUntilIdle()
        loop.cancel()
        assertEquals(listOf<String?>("Old"), rig.sentNames)
    }

    private class OldRecords(val rig: Rig, val writer: ContentWriter, val unconfirmed: MutableList<ByteString>) {
        val sentAtRead = mutableListOf<Int>()
        var onRead: () -> Unit = {}
    }

    private fun seenReport(code: String) = Content(account = AccountEntry(name = "feedback_seen", key = code, content = AccountContent()))

    // The records share a repeat rank, so they are sent in the order they were queued.
    private suspend fun TestScope.queuedOldRecords(): OldRecords {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val writer = rig.writer()
        repeat(5) { rig.read(it + 1L, seenReport("$it")) }
        rig.content.all(groupId.toByteString()).forEach { writer.repeat(it) }
        val records = OldRecords(rig, writer, rig.outbox.state.value.writes.map { it.content }.toMutableList())
        var confirmed = 0
        rig.catchUps = {
            records.sentAtRead += rig.sentNames.size
            records.onRead()
            records.unconfirmed.subList(confirmed, rig.sentNames.size).forEach { writer.confirmed(groupId, it.toByteArray()) }
            confirmed = rig.sentNames.size
        }
        return records
    }

    private fun TestScope.sendAll(records: OldRecords) {
        val loop = launch { records.writer.run() }
        advanceUntilIdle()
        loop.cancel()
    }

    @Test
    fun aLinkedDeviceGetsTheOldRecordsWithoutALogReadForEach() = runTest {
        val records = queuedOldRecords()

        sendAll(records)

        assertEquals(5, records.rig.sends)
        assertEquals(listOf(0, 5), records.sentAtRead)
        assertEquals(emptyList(), records.rig.outbox.state.value.writes)
    }

    @Test
    fun oldRecordsLeftAfterAFailedSendGoAfterAReadAndNoneTwice() = runTest {
        val records = queuedOldRecords()
        records.rig.failOnce = ClientError.Offline
        records.rig.failOnSend = 3

        sendAll(records)

        assertEquals(6, records.rig.sends)
        assertEquals(listOf(0, 2, 5), records.sentAtRead)
        assertEquals(emptyList(), records.rig.outbox.state.value.writes)
    }

    @Test
    fun anOldRecordASiblingChangedIsDroppedAndTheOthersGo() = runTest {
        val records = queuedOldRecords()
        val changed = records.unconfirmed.removeAt(2)
        val newer = Content.ADAPTER.decode(changed).copy(repeats_seq = 0)
        records.onRead = {
            val device = DeviceId(ownAccount.bytes)
            records.rig.content.put(groupId.toByteString(), ownAccount, device, checkNotNull(objectKey(newer)), 9, Instant.fromEpochMilliseconds(9), newer)
        }

        sendAll(records)

        assertEquals(4, records.rig.sends)
        assertEquals(emptyList(), records.rig.outbox.state.value.writes)
    }

    @Test
    fun aDeletedNoteStaysDeletedOnAnAddedDeviceWhenASiblingStillHoldsIt() = runTest {
        val note = Content(note = Note(sticker = Sticker(id = "note".encodeUtf8())))
        val healthy = Rig(this).also { it.start() }
        healthy.read(1, note)
        healthy.read(2, Content(tombstone = Tombstone(removed = note)))
        val copies = listOf(note.copy(repeats_seq = 1), healthy.copyOfTheOnlyObject())

        for (order in listOf(copies, copies.reversed())) {
            val added = Rig(this).also { it.start() }
            order.forEachIndexed { i, copy -> added.read(11L + i, copy) }
            assertNotNull(added.content.all(added.group.toByteString()).single().content.tombstone)
        }
    }

    @Test
    fun anEditStaysWhenASiblingsCopyOfTheOldObjectLandsAfterIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val copy = rig.apply { read(1, card("Old")) }.copyOfTheOnlyObject()
        rig.read(2, card("Edit"))

        rig.read(3, copy)

        assertEquals("Edit", rig.content.all(rig.group.toByteString()).single().content.card?.name)
    }

    @Test
    fun aCopyOfACopyOnADeviceThatNeverReadTheObjectStillYieldsToAnEditBetweenThem() = runTest {
        val added = Rig(this).also { it.start() }
        val first = Rig(this).also { it.start() }.apply { read(1, card("Old")) }.copyOfTheOnlyObject()
        val second = added.apply { read(3, first) }.copyOfTheOnlyObject()
        val reader = Rig(this).also { it.start() }
        reader.read(2, card("Edit"))

        reader.read(4, second)

        assertEquals("Old", added.content.all(added.group.toByteString()).single().content.card?.name)
        assertEquals("Edit", reader.content.all(reader.group.toByteString()).single().content.card?.name)
    }

    @Test
    fun anEditOnTopOfAQueuedCopyOfTheOldObjectKeepsWhatASiblingChangedMeanwhile() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.apply { read(1, card("Old")) }.copyOfTheOnlyObject()

        rig.read(2, card("Edit"))

        assertEquals("Edit", newestOwn(writer.queued(rig.group), rig.content.all(rig.group.toByteString()), ownAccount, "card")?.card?.name)
        assertEquals(setOf("card"), writer.queuedKeys(rig.group), "the joiner sync still sees it on its way")
    }

    @Test
    fun anObjectAnAddedDeviceKnowsOnlyFromACopyKeepsThePlaceOfItsFirstWrite() = runTest {
        val copy = Rig(this).also { it.start() }.apply { read(1, card("Old")) }.copyOfTheOnlyObject()
        val added = Rig(this).also { it.start() }

        added.read(3, copy)

        assertEquals(1, added.content.all(added.group.toByteString()).single().firstSeq)
    }

    @Test
    fun anObjectSentAgainAfterAnAddIsNoLongerOwedAndAnEditAfterItWins() = runTest {
        val rig = Rig(this).also { it.start() }
        val group = rig.group.toByteString()
        val copy = rig.apply { read(1, card("Old")) }.copyOfTheOnlyObject()
        val addSeq = 2L
        assertEquals(1, writtenBeforeTheAdd(rig.content.all(group), ownAccount, DeviceId(ownAccount.bytes), addSeq).size)

        rig.read(3, copy)

        assertEquals(emptyList(), writtenBeforeTheAdd(rig.content.all(group), ownAccount, DeviceId(ownAccount.bytes), addSeq))
        assertEquals(card("Old"), rig.content.all(group).single().content)
        rig.read(4, card("Edit"))
        assertEquals("Edit", rig.content.all(group).single().content.card?.name)
    }

    @Test
    fun aRestatingWriteMeetingAMovedEpochIsDroppedWhenTheCatchUpShowsANewerObject() = runTest {
        val rig = Rig(this).also { it.start() }
        val me = AccountId("me".encodeUtf8())
        rig.failOnce = epochMoved()
        rig.catchUps = { rig.content.put(groupId.toByteString(), me, DeviceId(ByteString.EMPTY), "card", 5, Instant.fromEpochMilliseconds(0), card("Newer")) }

        rig.writer().write(groupId, card("Old"), me)

        assertEquals(emptyList(), rig.sentNames)
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aRepeatForALinkedDeviceMeetingMovedEpochsInARowGoesOutWithoutTheOfflinePause() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, card("A"))
        rig.sendFailure[0] = epochMoved()
        rig.catchUps = {
            if (rig.sends >= 5) rig.sendFailure[0] = null
            rig.echoLastSent()
        }
        val writer = rig.writer()
        val running = launch { writer.run() }

        writer.repeat(rig.content.all(groupId.toByteString()).single())
        advanceTimeBy(3.seconds)

        assertEquals(listOf<String?>("A"), rig.sentNames)
        running.cancel()
    }

    @Test
    fun aRepeatToAGroupWhoseEpochNeverSettlesBacksOffInsteadOfSpinning() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, card("A"))
        rig.sendFailure[0] = epochMoved()
        val writer = rig.writer()
        val running = launch { writer.run() }

        writer.repeat(rig.content.all(groupId.toByteString()).single())
        advanceTimeBy(1.minutes)

        assertTrue(rig.sends in 8..48, "sends: ${rig.sends}")
        assertEquals(listOf<String?>("A"), rig.rows())
        running.cancel()
    }

    @Test
    fun aWriteMeetingAMovedEpochIsBuiltAgainAfterTheCatchUpAndSentOnce() = runTest {
        val rig = Rig(this).also { it.start() }
        var catchUps = 0
        rig.catchUps = {
            catchUps++
            rig.echoLastSent()
        }
        rig.failOnce = epochMoved()

        val writer = rig.writer()
        val sending = launch { writer.write(groupId, card("A")) }
        advanceUntilIdle()
        sending.join()

        assertEquals(2, rig.sends)
        assertEquals(listOf<String?>("A"), rig.sentNames)
        assertTrue(rig.rows().isEmpty())
        assertTrue(catchUps >= 2)
    }

    @Test
    fun aPendingLeaveProposalIsCommittedBeforeTheWriteInsteadOfBlockingIt() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.receiveLeaveProposal()
        val caughtUp = mutableListOf<List<ByteString>>()
        rig.catchUps = { groups ->
            caughtUp += groups.toList()
            rig.commitProposals()
            rig.echoLastSent()
        }

        rig.writer().write(groupId, card("A"))

        assertEquals(1, rig.sends)
        assertEquals(emptyList(), rig.rows())
        assertTrue(caughtUp.all { it == listOf(groupId.toByteString()) }, "only the written group is read: $caughtUp")
    }

    @Test
    fun aLeaveProposalThatCannotBeCommittedYetKeepsTheWriteAndNeverWedgesIt() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.receiveLeaveProposal()
        rig.catchUps = { _ -> }
        val writer = rig.writer()

        repeat(5) { writer.writeOrThrowNotSent(card("A")) }

        assertEquals(0, rig.sends)
        assertEquals(listOf<String?>("A"), rig.rows())
        assertEquals(emptyList(), (rig.env.log as RecordingLogger).fields("error:content_write_wedged"))
    }

    private suspend fun ContentWriter.writeOrThrowNotSent(content: Content) {
        assertEquals(ClientError.NotSent, assertFailsWith<ClientError> { writeOrThrow(groupId, content) })
    }

    @Test
    fun aCardEditRetriedAfterAMovedEpochKeepsTheEditASiblingMadeMeanwhile() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = Card(name = "Ann")
        val sibling = before.copy(incognito = Incognito(note = "away"))
        rig.read(1, mainCard(before))
        rig.catchUps = {
            if (rig.sends > 0) rig.read(2, mainCard(sibling))
            rig.echoLastSent()
        }
        rig.failOnce = epochMoved()

        rig.writer().writeAll(groupId, listOf(renamed(before, "Anna")))

        assertEquals(mainCard(sibling.copy(name = "Anna")), rig.departed.last())
        assertTrue(rig.rows().isEmpty())
    }

    @Test
    fun anUndoneCardEditMergedOnceTakesWhatASiblingRemovesAfterThat() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = Card(name = "Ann")
        val sent = before.copy(name = "Anna")
        rig.read(1, mainCard(before))
        rig.sendFailure[0] = ClientError.Offline
        val writer = rig.writer()
        rig.catchUps = {}
        writer.writeAll(groupId, listOf(AccountWrite(mainCard(before), baseCard = before)))
        rig.read(2, mainCard(sent), mine = true)
        rig.read(3, mainCard(sent.copy(incognito = Incognito(note = "away"))))
        rig.catchUps = {
            rig.sendFailure[0] = null
            if (rig.sends > 1) rig.read(4, mainCard(sent))
        }
        rig.failOnce = epochMoved()
        val loop = launch { writer.run() }
        advanceUntilIdle()

        assertEquals(listOf(before.copy(incognito = Incognito(note = "away")), before).map(::mainCard), rig.departed.takeLast(2))
        loop.cancel()
    }

    @Test
    fun anUndoSealedBeforeTheEarlierEditWasReadStaysOverASiblingsEdit() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = Card(name = "Ann")
        val sibling = Card(name = "Anna", incognito = Incognito(note = "away"))
        rig.read(1, mainCard(before))
        rig.catchUps = {
            if (rig.sends == 2) {
                rig.readOwn(2, rig.requests.first())
                rig.read(3, mainCard(sibling))
            }
        }
        rig.hold = CompletableDeferred()
        val writer = rig.writer()
        val edit = launch { writer.writeAll(groupId, listOf(renamed(before, "Anna"))) }
        runCurrent()
        val undo = launch { writer.writeAll(groupId, listOf(renamed(before, "Ann"))) }
        runCurrent()
        rig.sendFailure[0] = aborted(REASON_LOG_MOVED)
        rig.failOnce = ClientError.Offline
        rig.hold.complete(Unit)
        advanceUntilIdle()

        assertEquals(mainCard(sibling.copy(name = "Ann")), Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content))
        edit.join()
        undo.join()
    }

    @Test
    fun anUndoMadeWhileAnEarlierEditReadsTheLogStaysOverASiblingsEdit() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = Card(name = "Ann")
        val sent = mainCard(before.copy(name = "Anna"))
        rig.read(1, mainCard(before))
        val reads = List(2) { CompletableDeferred<Unit>() }
        var read = 0
        rig.catchUps = { reads.getOrNull(read++)?.await() }
        val writer = rig.writer()
        val replaced = launch { writer.writeAll(groupId, listOf(renamed(before, "Annab"))) }
        runCurrent()
        val undo = launch { writer.writeAll(groupId, listOf(renamed(before, "Ann"))) }
        runCurrent()
        rig.read(2, sent, mine = true)
        rig.read(3, mainCard(Card(name = "Anna", incognito = Incognito(note = "away"))))
        reads[0].complete(Unit)
        advanceUntilIdle()
        reads[1].complete(Unit)
        undo.join()
        replaced.join()

        assertEquals(listOf(mainCard(before.copy(incognito = Incognito(note = "away")))), rig.departed)
    }

    @Test
    fun aCardEditEqualToAnEarlierUnreadOneIsSentAfterTheOneBetweenThem() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = Card(name = "Ann")
        rig.read(1, mainCard(before))
        rig.catchUps = {}
        val writer = rig.writer()
        rig.sendFailure[0] = ClientError.Offline
        writer.writeAll(groupId, listOf(renamed(before, "Anna")))
        writer.writeAll(groupId, listOf(renamed(before, "Ann")))
        rig.outbox.edit { box -> box.copy(writes = listOf(box.writes.single().copy(content = mainCard(Card(name = "Anna")).encodeByteString()))) }
        rig.sendFailure[0] = null
        rig.catchUps = {
            if (rig.requests.size == 2) {
                rig.readOwn(2, rig.requests[0], writer)
                rig.readOwn(3, rig.requests[1], writer)
            }
        }

        val loop = launch { writer.run() }
        advanceUntilIdle()

        assertEquals(listOf("Anna", "Ann", "Anna").map { mainCard(Card(name = it)) }, rig.departed)
        loop.cancel()
    }

    @Test
    fun aSealedCardEditEqualToAnEarlierOneStaysWhenBothEarlierOnesAreReadWithACommit() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.addPeer()
        rig.accountGroup = true
        rig.catchUps = {}
        val before = Card(name = "Ann")
        rig.read(1, mainCard(before))
        val writer = rig.writer()
        rig.sendFailure[0] = ClientError.Offline
        for (name in listOf("Anna", "Ann", "Anna")) writer.writeAll(groupId, listOf(renamed(before, name)))

        rig.readOwnRun(2, rig.requests.take(2), writer) { commitAnEmptyChange() }

        assertEquals(mainCard(Card(name = "Anna")), Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content))
    }

    @Test
    fun anUndoQueuedOnceTheEarlierEditWasReadStaysOverASiblingsEdit() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        val before = Card(name = "Ann")
        rig.read(1, mainCard(before))
        val undo = AccountWrite(mainCard(before), base = 1, baseCard = before)
        rig.read(2, mainCard(before.copy(name = "Anna")), mine = true)
        rig.read(3, mainCard(Card(name = "Anna", incognito = Incognito(note = "away"))))

        rig.writer().writeAll(groupId, listOf(undo))

        assertEquals(listOf(mainCard(before.copy(incognito = Incognito(note = "away")))), rig.departed)
    }

    @Test
    fun anEditMadeOverAQueuedOneThatWasMergedSinceIsNotQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        val before = Card(name = "Ann")
        val writer = rig.writer()
        rig.sendFailure[0] = ClientError.Offline
        writer.writeAll(groupId, listOf(renamed(before, "Anna")))
        fun next(over: Content) = AccountWrite(mainCard(Card(name = "Annie")), baseCard = before, madeOver = over)

        val merged = mainCard(Card(name = "Anna", incognito = Incognito(note = "away")))
        assertFailsWith<QueueMoved> { writer.writeAll(groupId, listOf(next(merged))) }
        assertEquals(mainCard(Card(name = "Anna")), Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content))
        writer.writeAll(groupId, listOf(next(mainCard(Card(name = "Anna")))))

        assertEquals(mainCard(Card(name = "Annie")), Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content))
    }

    @Test
    fun aViewReadWhileTheEarlierEditArrivesShowsTheUndo() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        val before = Card(name = "Ann")
        val group = groupId.toByteString()
        rig.read(1, mainCard(before))
        rig.sendFailure[0] = ClientError.Offline
        val writer = rig.writer()
        writer.writeAll(groupId, listOf(AccountWrite(mainCard(before), base = 1, baseCard = before)))
        val objects = DeliveredAccountObjects(rig.content, writer)

        val waiting = objects.unsent(group).values.single()
        rig.read(2, mainCard(before.copy(name = "Anna")), mine = true)
        val shown = waiting.over(objects.logged(group).single())

        assertEquals(mainCard(before), shown?.content)
    }

    @Test
    fun aCardEditReadWhileTheMlsStateIsLostIsAnnouncedAndLeavesTheQueueOnceItIsLoaded() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        val before = Card(name = "Ann")
        val writer = rig.writer()
        writer.writeAll(groupId, listOf(renamed(before, "Anna")))
        val changed = async(start = CoroutineStart.UNDISPATCHED) { rig.content.changed.first() }

        rig.readOwnRun(2, rig.requests, writer) { cryptoFailure[0] = MlsStateLost(RuntimeException("disk")) }
        assertEquals(groupId.toByteString(), changed.await())
        assertEquals(1, rig.rows().size)
        rig.cryptoFailure[0] = null
        writer.dropEchoed(groupId)

        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aCardPutBackAfterItsOwnRemovalIsSent() = runTest {
        val room = "room"
        val card = Card(name = "Ann")
        val saved = SavedCard(name = "Work")
        fun roomCard(card: Card?) =
            Content(account = AccountEntry(name = "room_cards", key = room, content = card?.let { AccountContent(room_cards = mapOf(room to it)) }))
        fun savedCard(card: SavedCard?) =
            Content(account = AccountEntry(name = "saved_cards", key = room, private_content = card?.let { PrivateContent(saved_cards = mapOf(room to it)) }))
        val cases = listOf(
            AccountWrite(roomCard(card), base = 1, baseCard = card) to roomCard(null),
            AccountWrite(savedCard(saved), base = 1, baseSaved = saved) to savedCard(null),
        )
        for ((back, removal) in cases) {
            val rig = Rig(this).also { it.start() }
            rig.accountGroup = true
            rig.read(1, back.content)
            rig.catchUps = { rig.read(2, removal, mine = true) }

            rig.writer().writeAll(groupId, listOf(back))

            assertEquals(listOf(back.content), rig.departed)
        }
    }

    @Test
    fun aCardEditTheServerKeepsRefusingForAMovedLogStaysQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.sendFailure[0] = aborted(REASON_LOG_MOVED)

        rig.writer().writeAll(groupId, listOf(renamed(Card(name = "Ann"), "Anna")))

        assertEquals(4, rig.sends)
        assertEquals(1, rig.rows().size)
    }

    @Test
    fun onlyACardEditTellsTheServerHowFarTheLogWasRead() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()

        writer.write(groupId, card("A"))
        writer.writeAll(groupId, listOf(renamed(Card(name = "Ann"), "Anna")))

        assertEquals(listOf(null, rig.crypto.cursor(groupId)), rig.requests.map { it.read_seq })
    }
}
