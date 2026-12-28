package app.fresence.desktop.flyout

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.withFriendAvatar
import app.fresence.model.SessionState
import app.fresence.model.avatarIn
import app.fresence.ui.model.Presence
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.sampleModel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlyoutViewTest {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    @Test
    fun nameComesFromTheCardAndAvatarFromTheRoomFeed() {
        val model = sampleModel(clock.now()).withFriendAvatar(Sample.friends, Sample.theo, SampleAvatar, clock.now())
        val card = model.cards.values.firstNotNullOf { it[Sample.theo] }.card
        val friend = flyoutView(model, clock.now()).people.first { it.account == Sample.theo }
        assertEquals(card.name, friend.name)
        assertEquals(model.avatarIn(Sample.friends, Sample.theo), assertNotNull(friend.avatar))
        assertNull(flyoutView(model, clock.now()).people.first { it.account == Sample.maya }.avatar)
    }

    @Test
    fun friendsAreListedOnceAcrossRoomsAndCountedWithYou() {
        val model = agent.model.value
        val view = flyoutView(model, clock.now())
        assertEquals(FlyoutMode.Ready, view.mode)
        val expected = model.rooms.flatMap { room -> room.members.filter { !it.gone && it.account != model.me?.account } }.map { it.account }.toSet()
        assertEquals(expected, view.people.map { it.account }.toSet())
        assertEquals(view.people.size, view.people.map { it.account }.toSet().size)
        assertEquals(view.people.count { it.presence == Presence.Online } + 1, view.online)
    }

    @Test
    fun aFriendInIncognitoIsNotCountedOnline() {
        val model = agent.model.value
        val view = flyoutView(model, clock.now())
        val hidden = view.people.filter { it.presence is Presence.Incognito }.map { it.account }.toSet()
        assertTrue(hidden.isNotEmpty())
        val without = model.copy(rooms = model.rooms.map { room -> room.copy(members = room.members.filterNot { it.account in hidden }) })
        assertEquals(flyoutView(without, clock.now()).online, view.online)
    }

    @Test
    fun onlineFriendsComeBeforeOfflineOnes() {
        val presences = flyoutView(agent.model.value, clock.now()).people.map { it.presence == Presence.Online || it.presence is Presence.Incognito }
        assertEquals(presences.sortedByDescending { it }, presences)
    }

    @Test
    fun withoutAnAccountTheFlyoutHasNoActions() {
        val model = sampleModel(clock.now()).copy(me = null, session = SessionState.NoAccount)
        assertEquals(FlyoutMode.SignedOut, flyoutView(model, clock.now()).mode)
        assertEquals(FlyoutMode.Connecting, flyoutView(model.copy(session = SessionState.Starting), clock.now()).mode)
    }

    @Test
    fun aPhotoGoesToEveryReadyRoom() = runBlocking {
        val flyout = FlyoutState(agent, clock, TimeZone.UTC)
        assertTrue(flyout.view(clock.now()).canPost)
        val before = agent.model.value
        val me = before.me!!
        val rooms = before.rooms.filter { !it.joining && !it.updateNeeded }.map { it.id }
        fun count(model: app.fresence.model.AppModel, room: app.fresence.model.RoomId) =
            model.cards.getValue(room).getValue(me.account).elements[me.device].orEmpty().size
        flyout.postPhoto("photo.jpg")
        rooms.forEach { room -> assertEquals(count(before, room) + 1, count(agent.model.value, room), "room $room") }
        val known = before.media.items.values.flatten().map { it.ref.id }.toSet()
        val added = agent.model.value.media.items.values.flatten().filter { it.ref.id !in known }
        assertTrue(added.isNotEmpty() && added.all { it.notifyAt != null }, "the flyout photo went out quietly")
        assertFalse(Sample.friends !in rooms)
    }
}
