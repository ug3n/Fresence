package app.fresence.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WidgetPreviewModelTest {
    private val preview = previewModel(now)

    @Test
    fun theFriendsWidgetShowsARoomWithFriends() {
        val room = assertNotNull(preview.friendsView(null, now).room)
        assertTrue(room.others.size >= 2)
        assertTrue(room.others.all { it.presence == WidgetPresence.Online })
    }

    @Test
    fun theFriendWidgetShowsAMemberNotAHint() {
        val account = preview.widgetRooms(now).first().others.first().account.key()
        assertIs<FriendView.Shown>(preview.friendView(account, now))
    }

    @Test
    fun theMeWidgetShowsMyCardAndWhoIsAround() {
        val view = assertNotNull(preview.meView(now))
        assertEquals(2, view.seeing)
    }

    @Test
    fun thePhotoWidgetIsNotTheJoinHint() {
        assertEquals(emptyList(), preview.photoView(null, now))
    }
}
