package app.fresence.client.delivery

import app.fresence.client.rooms.InvitePolicy
import app.fresence.client.rooms.LogEvent
import app.fresence.client.rooms.PolicyMember
import app.fresence.client.rooms.ROOM_POLICY_KIND
import app.fresence.client.rooms.Role
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.toEntry
import app.fresence.client.runtime.ServerClock
import app.fresence.mls.GroupExtension
import app.fresence.mls.Processed
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Hidden
import fresence.content.v1.Tombstone
import fresence.local.v1.GroupRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

// One caller starts this many steps after the other at most, enough for each to pass the other between a check and its edit.
private const val STEPS = 12

private fun batch(vararg names: String) =
    Forwards(names.map { Forwarded(author = it.encodeUtf8(), seq = 1, first_seq = 1, content = Content(card = Card(name = it))) })

private val Rig.room: ByteString get() = group.toByteString()

private fun Rig.queuedNames(): List<List<String?>> = outbox.state.value.writes.map { row ->
    checkNotNull(Content.ADAPTER.decode(row.content).forwards).items.map { it.content?.card?.name }
}

private suspend fun Rig.logQueuedRowsAsOwn() {
    val own = crypto.standing(group).members.single()
    val intake = ContentIntake(env.log, content, valid = { true }, isAccountGroup = { false })
    outbox.state.value.writes.forEachIndexed { i, row ->
        val event = LogEvent(10L + i, Instant.fromEpochMilliseconds(0), Processed.OwnMessage(own, row.content.toByteArray()))
        mls.writeRows(intake.rows(group, event))
    }
}

private fun Rig.echoRows(): Int = mls.rows("content_echo").size

class ForwardOutboxTest {
    @Test
    fun `two batches of one forward stay two rows and leave under two slots`() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora"), batch("Olga")))
        assertEquals(listOf(listOf<String?>("Nora"), listOf("Olga")), rig.queuedNames())

        val loop = launch { writer.run() }
        advanceUntilIdle()
        loop.cancel()

        assertEquals(listOf(16, 16), rig.sentSlots.map { it.size })
        assertEquals(2, rig.sentSlots.distinct().size)
    }

    @Test
    fun `a newer forward takes the place of the older one in the outbox and on the server`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))
        val loop = launch { writer.run() }
        advanceUntilIdle()

        writer.forward(rig.room, listOf(batch("Nora", "Olga")))
        assertEquals(listOf(listOf<String?>("Nora", "Olga")), rig.queuedNames())
        advanceUntilIdle()
        loop.cancel()

        assertEquals(2, rig.sentSlots.size)
        assertEquals(1, rig.sentSlots.distinct().size)
    }

    @Test
    fun `a forward asked again after it was posted is sent again though nothing in it changed`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))
        val loop = launch { writer.run() }
        advanceUntilIdle()

        writer.forward(rig.room, listOf(batch("Nora")))
        advanceUntilIdle()
        loop.cancel()

        assertEquals(2, rig.sends)
    }

    @Test
    fun `a forward asked again while its first copy is on the way is sent again`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.hold = CompletableDeferred()
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))
        val loop = launch { writer.run() }
        advanceUntilIdle()

        val again = launch { writer.forward(rig.room, listOf(batch("Nora"))) }
        advanceUntilIdle()
        rig.hold.complete(Unit)
        advanceUntilIdle()
        again.join()
        loop.cancel()

        assertEquals(2, rig.sends)
    }

    @Test
    fun `a forward asked again while the echo of its first copy takes the row stays queued`() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))

        repeat(STEPS) { steps ->
            rig.logQueuedRowsAsOwn()
            launch { writer.forward(rig.room, listOf(batch("Nora"))) }
            launch {
                repeat(steps) { yield() }
                writer.dropEchoed(rig.group)
            }
            advanceUntilIdle()

            assertEquals(listOf(listOf<String?>("Nora")), rig.queuedNames())
        }
    }

    @Test
    fun `a forward asked again while the sender finds the echo of its first copy is sent`() = runTest {
        repeat(STEPS) { steps ->
            val rig = Rig(this).also { it.start() }
            val writer = rig.writer()
            writer.forward(rig.room, listOf(batch("Nora")))
            rig.logQueuedRowsAsOwn()
            var asked = false
            rig.catchUps = {
                if (!asked) {
                    asked = true
                    launch(start = CoroutineStart.UNDISPATCHED) { writer.forward(rig.room, listOf(batch("Nora"))) }
                    repeat(steps) { yield() }
                }
            }

            val loop = launch { writer.run() }
            advanceUntilIdle()
            loop.cancel()

            assertTrue(rig.sends > 0, "the forward left the outbox unsent, $steps steps apart")
        }
    }

    @Test
    fun `a shorter forward leaves no batch of the longer one in the outbox`() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora"), batch("Olga")))

        writer.forward(rig.room, listOf(batch("Nora", "Pavel")))

        assertEquals(listOf(listOf<String?>("Nora", "Pavel")), rig.queuedNames())
    }

    @Test
    fun `a forward the log held before a kill is not sent again and leaves no echo and no object`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.writer().forward(rig.room, listOf(batch("Nora"), batch("Olga")))
        rig.logQueuedRowsAsOwn()

        val loop = launch { rig.writer().run() }
        advanceUntilIdle()
        loop.cancel()

        assertEquals(0, rig.sends)
        assertEquals(emptyList(), rig.queuedNames())
        assertEquals(0, rig.echoRows())
        assertEquals(emptyList(), rig.content.all(rig.room).map { it.key })
    }

    @Test
    fun `a posted forward whose row outlived its log entry goes with the next read`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = { if (rig.sends > 0) rig.logQueuedRowsAsOwn() }
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))

        val loop = launch { writer.run() }
        advanceUntilIdle()
        loop.cancel()

        assertEquals(1, rig.sends)
        assertEquals(emptyList(), rig.queuedNames())
        assertEquals(0, rig.echoRows())
    }

    @Test
    fun `the echo of a forward goes when the log confirms it`() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        writer.forward(rig.room, listOf(batch("Nora")))
        val sent = rig.outbox.state.value.writes.single().content
        rig.logQueuedRowsAsOwn()

        writer.confirmed(rig.group, sent.toByteArray())

        assertEquals(emptyList(), rig.queuedNames())
        assertEquals(0, rig.echoRows())
    }

    @Test
    fun `an echo of a forward left by a kill after its row went is swept at the start`() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.writer().forward(rig.room, listOf(batch("Nora")))
        rig.logQueuedRowsAsOwn()
        rig.outbox.edit { it.copy(writes = emptyList()) }

        val loop = launch { rig.writer().run() }
        advanceUntilIdle()
        loop.cancel()

        assertEquals(0, rig.echoRows())
    }

    @Test
    fun `an object deleted while the batch waits in the outbox does not leave`() = runTest {
        val rig = Rig(this)
        val me = "me".encodeUtf8()
        val bob = "alice".encodeToByteArray().copyOf(32).toByteString()
        val policy = RoomPolicy("Home", listOf(PolicyMember(bob, Role.ADMIN, 0)), InvitePolicy.ADMINS, emptyList())
        rig.crypto.createGroup(rig.group, listOf(GroupExtension(ROOM_POLICY_KIND, policy.encode())))
        val card = Content(card = Card(name = "Bob"))
        val hidden = Content(hidden = Hidden())
        fun write(key: String, seq: Long, content: Content) =
            rig.content.put(rig.room, AccountId(bob), DeviceId(ByteString.EMPTY), key, seq, Instant.fromEpochMilliseconds(seq), content)
        write("card", 5, card)
        write("hidden", 6, hidden)
        val source = ForwardSource(rig.content, { AccountId(me) }, { rig.crypto }, ServerClock(rig.env.clock))
        val writer = rig.writer(source::current)
        rig.sendFailure[0] = ClientError.Offline
        writer.forward(rig.room, listOf(Forwards(source.live(rig.room))))
        write("card", 7, Content(tombstone = Tombstone(removed = card)))
        rig.sendFailure[0] = null

        val loop = launch { writer.run() }
        advanceUntilIdle()
        loop.cancel()

        assertEquals(listOf(listOf<Content?>(hidden)), rig.departed.map { left -> left.forwards?.items.orEmpty().map { it.content } })
    }

    @Test
    fun `a store without the own add fields owes no forward`() {
        assertNull(GroupRow(last_add_seq = 9).toEntry(null, null, emptyList()).forwardsOwed)
        assertNotNull(GroupRow(last_add_seq = 9, own_add_seq = 9).toEntry(null, null, emptyList()).forwardsOwed)
    }
}
