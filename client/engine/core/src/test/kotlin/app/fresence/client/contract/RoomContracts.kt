package app.fresence.client.contract

import app.fresence.client.awaitModel
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.InviteSeq
import app.fresence.model.JoinResult
import app.fresence.model.LocalFile
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerId
import app.fresence.model.StickerStack
import app.fresence.model.stickerStacks
import okio.ByteString.Companion.toByteString
import org.junit.Assume.assumeTrue
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val KEYS_ARRIVE = 4.seconds

abstract class RoomAdminContract : ContractBase() {
    private suspend fun Scene.newcomer(link: String, name: String = "Bob"): Agent {
        val bob = fresh()
        bob.signUp(name)
        bob.join(link)
        timePasses(KEYS_ARRIVE)
        bob.awaitModel(SLOW) { m -> m.rooms.any { it.id == room && !it.joining } }
        return bob
    }

    @Test
    @Covers("createRoom")
    fun aNewRoomShowsUpNamedWithTheCreatorAsItsAdmin() = contract {
        signUp()
        val room = roomNamed("Home")

        val view = model.value.rooms.single { it.id == room }
        assertEquals("Home", view.name.value)
        assertEquals(listOf(model.value.me?.account), view.members.map { it.account })
    }

    @Test
    @Covers("createRoom")
    fun aBlankRoomNameIsRejectedAndNoRoomAppears() = contract {
        signUp()

        assertFailsWith<ClientError.Failed> { createRoom("  ") }

        assertTrue(model.value.rooms.isEmpty())
    }

    @Test
    @Covers("setRoomName")
    fun renamingARoomShowsTheNewName() = contract {
        signUp()
        val room = roomNamed("Home")

        setRoomName(room, "Flat")

        awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.name.value == "Flat" }
    }

    @Test
    @Covers("setRoomName")
    fun aBlankNewRoomNameIsRejectedAndTheNameStays() = contract {
        signUp()
        val room = roomNamed("Home")

        assertFailsWith<ClientError.Failed> { setRoomName(room, "  ") }

        assertEquals("Home", model.value.rooms.single { it.id == room }.name.value)
    }

    @Test
    @Covers("setRoomName")
    fun aMemberWhoIsNotAnAdminCannotRenameTheRoom() = sceneCase {
        val bob = newcomer(me.invite(room, maxUses = 1, ttl = 1.hours))

        assertFailsWith<ClientError.NotAllowed> { bob.setRoomName(room, "Mine") }
    }

    @Test
    @Covers("leave")
    fun leavingARoomRemovesItFromTheModel() = contract {
        signUp()
        val kept = roomNamed("Keep")
        val left = roomNamed("Leave")

        leave(left)

        val model = awaitModel(SLOW) { m -> m.rooms.none { it.id == left } && m.cards[left] == null && m.media.items[left] == null }
        assertEquals(listOf(kept), model.rooms.map { it.id })
        assertNull(model.cards[left])
        assertNull(model.media.items[left])
    }

    @Test
    @Covers("leave")
    fun leavingAnUnknownRoomIsNotFound() = contract {
        signUp()

        assertFailsWith<ClientError.NotFound> { leave(RoomId(Random(7).nextBytes(32).toByteString())) }
    }

    @Test
    @Covers("invite", "revokeInvite", "previewInvite")
    fun anInviteShowsInTheRoomAndARevokedOneStaysListedAsRevokedUntilItExpires() = contract {
        signUp()
        val room = roomNamed("Home")

        val link = invite(room, maxUses = 3, ttl = 1.hours)

        val made = awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.invites.size == 1 }.rooms.single().invites.single()
        assertEquals(3, made.maxUses)
        assertEquals(0, made.uses)
        assertFalse(made.revoked)
        assertEquals("Home", previewInvite(link).roomName.value)

        revokeInvite(room, made.seq)

        val after = awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.invites.singleOrNull()?.revoked == true }
        assertEquals(made.seq, after.rooms.single { it.id == room }.invites.single().seq)
    }

    @Test
    @Covers("invite")
    fun anInviteWithoutUsesOrLifetimeIsRejected() = contract {
        signUp()
        val room = roomNamed("Home")

        assertFailsWith<ClientError.Failed> { invite(room, maxUses = 0, ttl = 1.hours) }
        assertFailsWith<ClientError.Failed> { invite(room, maxUses = 1, ttl = Duration.ZERO) }

        assertTrue(model.value.rooms.single { it.id == room }.invites.isEmpty())
    }

    @Test
    @Covers("revokeInvite")
    fun revokingAnInviteThatDoesNotExistIsRejected() = contract {
        signUp()
        val room = roomNamed("Home")

        assertFailsWith<ClientError.Failed> { revokeInvite(room, InviteSeq(99)) }
    }

    @Test
    @Covers("previewInvite")
    fun aLinkThatIsNotAnInviteIsAnInvalidCode() = contract {
        assertFailsWith<ClientError.InvalidCode> { unwrapped { previewInvite("not a link") } }
    }

    @Test
    @Covers("join", "previewInvite")
    fun joiningByALinkShowsTheRoomWithTheJoinerAsAMember() = sceneCase {
        val link = me.invite(room, maxUses = 1, ttl = 1.hours)
        val name = me.model.value.rooms.single { it.id == room }.name.value
        val bob = fresh()
        bob.signUp("Bob")

        assertEquals(name, bob.previewInvite(link).roomName.value)
        assertEquals(JoinResult.Joined(room), bob.join(link))
        timePasses(KEYS_ARRIVE)

        val joined = bob.awaitModel(SLOW) { m -> m.rooms.any { it.id == room && !it.joining } }.rooms.single { it.id == room }
        assertEquals(name, joined.name.value)
        assertTrue(joined.members.size >= 2)
    }

    @Test
    @Covers("join")
    fun joiningARoomTheUserIsAlreadyInKeepsOneRoom() = sceneCase {
        val bob = newcomer(me.invite(room, maxUses = 2, ttl = 1.hours))

        assertEquals(JoinResult.Joined(room), bob.join(me.invite(room, maxUses = 1, ttl = 1.hours)))

        assertEquals(1, bob.model.value.rooms.count { it.id == room })
    }

    @Test
    @Covers("join")
    fun aLinkThatIsNotAnInviteCannotBeJoined() = contract {
        signUp()

        assertFailsWith<ClientError.InvalidCode> { join("not a link") }

        assertTrue(model.value.rooms.isEmpty())
    }

    @Test
    @Covers("join", "revokeInvite")
    fun aRevokedInviteCannotBeJoined() = sceneCase {
        assumeTrue(world.agentsShareAServer)
        val before = me.model.value.rooms.single { it.id == room }.invites.size
        val link = me.invite(room, maxUses = 1, ttl = 1.hours)
        val seq = me.awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.invites.size > before }.rooms.single { it.id == room }.invites.last().seq
        me.revokeInvite(room, seq)
        val bob = fresh()
        bob.signUp("Bob")

        assertFailsWith<ClientError.NotFound> { bob.join(link) }

        assertTrue(bob.model.value.rooms.isEmpty())
    }

    @Test
    @Covers("cancelJoin")
    fun cancellingAJoinThatWasNeverAskedChangesNothing() = sceneCase {
        val link = me.invite(room, maxUses = 1, ttl = 1.hours)
        val bob = fresh()
        bob.signUp("Bob")

        bob.cancelJoin(link)

        assertTrue(bob.model.value.rooms.isEmpty())
    }

    @Test
    @Covers("kick")
    fun aKickedMemberLeavesTheMembers() = sceneCase {
        me.kick(room, friend)

        val view = me.awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.members.none { it.account == friend } }.rooms.single { it.id == room }
        assertTrue(view.members.none { it.account == friend })
    }

    @Test
    @Covers("setAdmin")
    fun anAdminMakesAMemberAnAdminAndTakesItBack() = sceneCase {
        me.setAdmin(room, friend, admin = true)
        me.awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.members.single { it.account == friend }.admin }

        me.setAdmin(room, friend, admin = false)
        me.awaitModel(SLOW) { m -> !m.rooms.single { it.id == room }.members.single { it.account == friend }.admin }
    }

    @Test
    @Covers("kick")
    fun anAdminCannotKickThemselves() = sceneCase {
        val mine = checkNotNull(me.model.value.me).account

        assertFailsWith<ClientError.Failed> { me.kick(room, mine) }

        assertTrue(me.model.value.rooms.single { it.id == room }.members.any { it.account == mine })
    }

    @Test
    @Covers("dismissRemoval", "kick")
    fun aDismissedRemovalIsNoLongerShownToTheKickedPerson() = sceneCase {
        assumeTrue(world.agentsShareAServer)
        val name = me.model.value.rooms.single { it.id == room }.name
        val bob = newcomer(me.invite(room, maxUses = 1, ttl = 1.hours))
        val account = checkNotNull(bob.model.value.me).account
        me.awaitModel(SLOW) { m -> m.rooms.single { it.id == room }.members.any { it.account == account } }
        me.kick(room, account)
        bob.awaitModel(SLOW) { it.removedFrom == mapOf(room to name) }

        bob.dismissRemoval(room)

        bob.awaitModel(SLOW) { it.removedFrom.isEmpty() }
    }

    @Test
    @Covers("dismissRemoval")
    fun dismissingARemovalThatIsNotThereChangesNothing() = sceneCase {
        val rooms = me.model.value.rooms.map { it.id }

        me.dismissRemoval(room)

        assertTrue(me.model.value.removedFrom.isEmpty())
        assertEquals(rooms, me.model.value.rooms.map { it.id })
    }

    @Test
    @Covers("dismissRefusal")
    fun dismissingARefusalOfARoomThatWasNotRefusedChangesNothing() = sceneCase {
        val rooms = me.model.value.rooms

        me.dismissRefusal(room)

        assertEquals(rooms.map { it.id to it.refusalSeen }, me.model.value.rooms.map { it.id to it.refusalSeen })
    }
}

abstract class StickerBoardContract : ContractBase() {
    private fun Agent.stackOf(room: RoomId, owner: AccountId): StickerStack = model.value.stickerStacks(room)[owner] ?: StickerStack()

    private fun StickerStack.ids() = (shown + waiting).map { it.sticker.id }

    @Test
    @Covers("stick")
    fun aStickerStuckOnAFriendComesBackStampedAndShowsOnTheirStack() = sceneCase {
        val stuck = me.stick(room, friend, note("hello"))

        assertEquals(STICKER_ID_BYTES, stuck.id.size)
        assertNotNull(stuck.made_at)
        me.awaitModel(SLOW) { stuck.id in it.stickerStacks(room)[friend]?.ids().orEmpty() }
    }

    @Test
    @Covers("stick")
    fun aStickerCannotBeStuckOnYourself() = sceneCase {
        val mine = checkNotNull(me.model.value.me).account

        assertFailsWith<ClientError.NotAllowed> { me.stick(room, mine, note()) }
    }

    @Test
    @Covers("stick")
    fun aStickerCannotBeStuckOnSomeoneWhoIsNotInTheRoom() = sceneCase {
        val stranger = AccountId(Random(11).nextBytes(32).toByteString())

        assertFailsWith<ClientError.NotAllowed> { me.stick(room, stranger, note()) }
    }

    @Test
    @Covers("stick")
    fun aStickerIntoARoomTheUserIsNotInNamesTheMissingRoom() = sceneCase {
        val elsewhere = RoomId(Random(12).nextBytes(32).toByteString())

        val refusal = assertFailsWith<ClientError.NotFound> { me.stick(elsewhere, friend, note()) }

        assertEquals(REASON_ROOM_NOT_FOUND, refusal.reason)
    }

    @Test
    @Covers("tear")
    fun tearingYourOwnStickerOffAFriendRemovesIt() = sceneCase {
        val stuck = me.stick(room, friend, note("hello"))
        me.awaitModel(SLOW) { stuck.id in it.stickerStacks(room)[friend]?.ids().orEmpty() }

        me.tear(room, friend, StickerId(stuck.id))

        me.awaitModel(SLOW) { stuck.id !in it.stickerStacks(room)[friend]?.ids().orEmpty() }
    }

    @Test
    @Covers("tear")
    fun tearingAStickerThatIsNotThereIsNotFound() = sceneCase {
        assertFailsWith<ClientError.NotFound> { me.tear(room, friend, StickerId(Random(5).nextBytes(STICKER_ID_BYTES).toByteString())) }
    }

    @Test
    @Covers("peel")
    fun peelingAStickerOffYourselfHidesIt() = sceneCase {
        val (stuckRoom, id) = friendSticksOnMe()
        val mine = checkNotNull(me.model.value.me).account

        me.peel(stuckRoom, id)

        me.awaitModel(SLOW) { m -> m.stickerStacks(stuckRoom)[mine]?.ids().orEmpty().none { it == id.bytes } }
    }

    @Test
    @Covers("askExchange")
    fun anExchangeCannotBeAskedOfYourself() = sceneCase {
        val mine = checkNotNull(me.model.value.me).account

        assertFailsWith<ClientError.NotAllowed> { me.askExchange(room, mine, note("show me"), LocalFile("/tmp/ask.jpg")) }
    }

    @Test
    @Covers("exchangeInFront")
    fun aPlainStickerShownInFrontStays() = sceneCase {
        val (stuckRoom, id) = friendSticksOnMe()
        val mine = checkNotNull(me.model.value.me).account

        me.exchangeInFront(stuckRoom, mine, id, viewfinder = true)

        assertTrue(id.bytes in me.stackOf(stuckRoom, mine).ids())
    }

    @Test
    @Covers("answerExchange")
    fun aPlainStickerTakesNoPhotoForAnAnswer() = sceneCase {
        val (stuckRoom, id) = friendSticksOnMe()
        val mine = checkNotNull(me.model.value.me).account

        assertFailsWith<ClientError.NotFound> { me.answerExchange(stuckRoom, mine, id, LocalFile("/tmp/answer.jpg")) }
    }

    @Test
    @Covers("peel")
    fun peelingAStickerThatIsNotOnYouIsNotFound() = sceneCase {
        assertFailsWith<ClientError.NotFound> { me.peel(room, StickerId(Random(6).nextBytes(STICKER_ID_BYTES).toByteString())) }
    }
}
