package app.fresence.ui.app

import app.fresence.model.AppModel
import app.fresence.model.MemberView
import app.fresence.ui.onboarding.sample.sampleModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class NotificationAskTest {
    private val sample = sampleModel(Instant.parse("2026-01-01T12:00:00Z"))
    private val mine = checkNotNull(sample.me).account
    private val room = sample.rooms.first()
    private val friend = sample.rooms.flatMap { it.members }.first { it.account != mine }
    private val home = HomeStill(bare = true, moving = false, covered = false, focused = true, requested = false)

    private fun modelWith(vararg members: MemberView, joining: Boolean = false, refused: Boolean = false): AppModel =
        sample.copy(rooms = listOf(room.copy(members = members.toList(), joining = joining, refused = refused)))

    @Test
    fun noFriendInAnyRoom() {
        assertFalse(friendIsThere(sample.copy(rooms = emptyList())))
        assertFalse(friendIsThere(modelWith()))
        assertFalse(friendIsThere(sample.copy(me = null)))
    }

    @Test
    fun anOwnSecondDeviceIsNoFriend() {
        assertFalse(friendIsThere(modelWith(MemberView(mine, gone = false), MemberView(mine, gone = false))))
    }

    @Test
    fun aFriendArrives() {
        val alone = MemberView(mine, gone = false)
        assertFalse(friendIsThere(modelWith(alone)))
        assertTrue(friendIsThere(modelWith(alone, friend.copy(gone = false))))
    }

    @Test
    fun aGoneFriendAndARoomNotEnteredDoNotCount() {
        assertFalse(friendIsThere(modelWith(friend.copy(gone = true))))
        assertFalse(friendIsThere(modelWith(friend.copy(gone = false), joining = true)))
        assertFalse(friendIsThere(modelWith(friend.copy(gone = false), refused = true)))
    }

    @Test
    fun anOverlayHoldsTheQuestionUntilItCloses() {
        assertFalse(asksNotifications(true, home.copy(covered = true)))
        assertTrue(asksNotifications(true, home))
    }

    @Test
    fun theQuestionWaitsForAHomeAtRest() {
        assertFalse(asksNotifications(true, home.copy(bare = false)))
        assertFalse(asksNotifications(true, home.copy(moving = true)))
        assertFalse(asksNotifications(true, home.copy(focused = false)))
        assertFalse(asksNotifications(true, home.copy(requested = true)))
        assertFalse(asksNotifications(false, home))
    }
}
