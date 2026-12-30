package app.fresence.widget

import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.RoomName
import app.fresence.model.SessionState
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.room.TroubleGrace
import fresence.content.v1.Avatar
import fresence.content.v1.Clip
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.media.v1.Kind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun AppModel.friends(at: Instant = now) = widgetRooms(at).first { it.id == Cast.friends }

private fun WidgetRoom.member(account: AccountId) = members.first { it.account == account }

private fun MediaId.sampleHash() = bytes.substring(0, 5)

private fun AppModel.withMayaThumbhashes(): AppModel {
    val elements = media.items.getValue(Cast.friends).filter { it.owner == Cast.maya }.associate { item ->
        val id = item.ref.id
        val element = if (item.ref.kind == Kind.KIND_CLIP) {
            Element(id = id.key(), clip = Clip(media_id = id.bytes, thumbhash = id.sampleHash()))
        } else {
            Element(id = id.key(), photo = Photo(media_id = id.bytes, thumbhash = id.sampleHash()))
        }
        ElementId(id.key()) to element
    }
    val members = cards.getValue(Cast.friends)
    val maya = members.getValue(Cast.maya).copy(elements = mapOf(Cast.mayaPhone to elements))
    return copy(cards = cards + (Cast.friends to members + (Cast.maya to maya)))
}

class WidgetModelTest {
    @Test
    fun everyShotAndClipCarriesTheThumbhashOfItsOwnElement() {
        val hashed = model.withMayaThumbhashes()

        val carried = hashed.photoView(Cast.friends.key(), now).orEmpty().filter { it.owner.account == Cast.maya }.associate { media ->
            media.item.ref.id to media.thumbhash
        }
        assertEquals(3, carried.size)
        assertEquals(carried.keys.associateWith { it.sampleHash() }, carried)
        val post = assertNotNull(hashed.friends().member(Cast.maya).post)
        assertEquals(post.item.ref.id.sampleHash(), post.thumbhash)
    }

    @Test
    fun membersCarryTheCheckedAvatarFromTheirRoomFeed() {
        val bytes = (
            "UklGRogAAABXRUJQVlA4IHwAAAAwBQCdASogACAALk02m02iJCQkBABMS2AFiPrRovyj8jOFZMIQb7uQK5ORyjVh9WN2gAD+" +
                "/pBYejhV0QeFPSv/zh7Sj27L0+jwRJjtqb8c7BogMAl5Bcoap84rCWmPbCnQ9kskEtJ8WP+9wnpARuh5wIP4HANggBrqAAAA"
            ).decodeBase64()!!
        val entry = FeedEntry(
            author = Cast.theo,
            slot = Cast.theo.bytes.substring(0, 16),
            seq = 1,
            firstSeq = 1,
            receivedAt = now,
            firstReceivedAt = now,
            content = Content(avatar = Avatar(image = bytes)),
            pending = false,
        )
        val withAvatar = model.copy(feed = model.feed + (Cast.friends to listOf(entry)))
        val room = withAvatar.friends()
        assertEquals(bytes, assertNotNull(room.member(Cast.theo).avatar).bytes)
        assertNull(room.member(Cast.maya).avatar)
    }

    @Test
    fun aRoomListsMeFirstThenOnlineThenHiddenAndLeavesGoneMembersOut() {
        val room = model.friends()

        assertTrue(room.members.first().isMe)
        assertTrue(room.members.none { it.account == Cast.mira })
        val groups = room.others.map { it.presence }
        assertTrue(groups.indexOfFirst { it is WidgetPresence.Hidden } > groups.indexOfLast { it == WidgetPresence.Online })
    }

    @Test
    fun aFriendInIncognitoIsNotCountedOnline() {
        val room = model.friends()

        assertTrue(room.members.any { it.presence is WidgetPresence.Hidden })
        assertEquals(room.members.count { it.presence == WidgetPresence.Online }, room.onlineCount)
    }

    @Test
    fun aFreshGameShowsOnAnOnlineMember() {
        val theo = model.friends().member(Cast.theo)

        assertEquals(WidgetPresence.Online, theo.presence)
        assertEquals(WidgetActivity.Playing("Bottlefield 6"), theo.activity)
        assertEquals(now - 67.minutes, theo.gameStart)
        assertEquals(67.minutes, heroElapsed(theo, now))
        assertIs<HeroBackdrop.Art>(heroBackdrop(theo, now))
    }

    @Test
    fun aGameWhoseElementIsStaleIsNotShown() {
        val theo = model.friends(now + 10.minutes).member(Cast.theo)

        assertEquals(WidgetActivity.None, theo.activity)
        assertNull(theo.art)
        assertNull(heroBackdrop(theo, now + 10.minutes))
    }

    @Test
    fun anIncognitoMemberIsHiddenWithItsNoteAndNoBackdrop() {
        val jonas = model.friends().member(Cast.jonas)

        val hidden = assertIs<WidgetPresence.Hidden>(jonas.presence)
        assertEquals("In class", hidden.note)
        assertNull(heroBackdrop(jonas, now))
    }

    @Test
    fun aFriendNoStreamHasSpokenOfReadsUnknownAndKeepsItsPost() {
        val cold = model.copy(people = model.people.mapValues { (_, p) -> p.copy(online = null, lastSeen = null) })
        val maya = cold.friends().member(Cast.maya)

        assertEquals(WidgetPresence.Unknown, maya.presence)
        assertNotNull(maya.post)
        assertEquals(model.friends().member(Cast.maya).post, maya.post)
    }

    @Test
    fun anOfflineMemberKeepsItsPostButLosesTheArt() {
        val offline = model.copy(people = model.people.mapValues { (_, p) -> p.copy(online = false, lastSeen = now - 2.hours) })
        val maya = offline.friends().member(Cast.maya)
        val theo = offline.friends().member(Cast.theo)

        assertEquals(WidgetPresence.Offline(now - 2.hours), maya.presence)
        assertIs<HeroBackdrop.Still>(heroBackdrop(maya, now))
        assertNull(heroBackdrop(theo, now))
        assertNull(heroElapsed(theo, now))
    }

    @Test
    fun theNewestPhotoIsThePost() {
        val maya = model.friends().member(Cast.maya)

        assertEquals(Kind.KIND_PHOTO, maya.post?.item?.ref?.kind)
    }

    @Test
    fun anExpiredPostIsNotABackdrop() {
        val later = now + 3.days
        val maya = model.friends(later).member(Cast.maya)

        assertNull(heroBackdrop(maya, later))
    }

    @Test
    fun aMissingFriendIsGoneAndNoAccountIsJoining() {
        val stranger = AccountId(ByteArray(32) { 9 }.toByteString())

        assertEquals(FriendView.Gone, model.friendView(stranger.key(), now))
        assertEquals(FriendView.Joining, AppModel.initial(model.config).friendView(Cast.theo.key(), now))
        assertEquals(FriendView.Shown(model.friends().member(Cast.theo)), model.friendView(Cast.theo.key(), now))
    }

    @Test
    fun anUnsetRoomFallsBackToTheFirstAnUnknownOneShowsNothingAndNoRoomsShowNothing() {
        assertEquals(model.widgetRooms(now).first().id, model.friendsView(null, now).room?.id)
        assertNull(model.friendsView("missing", now).room)
        assertEquals(Cast.weekend, model.friendsView(Cast.weekend.key(), now).room?.id)
        assertNull(AppModel.initial(model.config).friendsView(null, now).room)
    }

    @Test
    fun anOfflineSessionMarksTheFriendsView() {
        assertFalse(model.friendsView(null, now).offline)
        assertTrue(model.copy(session = SessionState.Offline(now)).friendsView(null, now).offline)
    }

    @Test
    fun theMeViewCountsWhoIsSeeingAndFollowsOwnIncognito() {
        val view = model.meView(now)!!

        assertTrue(view.me.isMe)
        assertTrue(view.others > 0)
        assertTrue(view.seeing in 1..view.others)
        assertNull(view.incognito)
        assertNull(AppModel.initial(model.config).meView(now))
    }

    @Test
    fun roomMediaSkipsMyPostsHiddenOwnersAndExpiredItems() {
        val media = model.photoView(Cast.friends.key(), now).orEmpty()

        assertTrue(media.isNotEmpty())
        assertTrue(media.none { it.owner.isMe || it.owner.presence is WidgetPresence.Hidden })
        assertTrue(media.all { it.expiresAt > now })
        assertEquals(emptyList(), model.photoView(Cast.friends.key(), now + 3.days))
        assertNull(AppModel.initial(model.config).photoView(null, now))
    }

    @Test
    fun roomMediaKeepsEachOwnersSeriesTogetherOldestFirst() {
        val media = model.photoView(Cast.friends.key(), now).orEmpty()

        val owners = media.map { it.owner.account }
        assertEquals(owners.distinct(), owners.fold(emptyList<AccountId>()) { acc, o -> if (acc.lastOrNull() == o) acc else acc + o })
        val maya = media.filter { it.owner.account == Cast.maya }
        assertEquals(maya.sortedBy { it.item.freshness() }, maya)
    }

    @Test
    fun onlyTheLastSeenChangingIsNotAWidgetChange() {
        val later = model.copy(people = model.people.mapValues { (_, p) -> p.copy(lastSeen = now + 1.hours) })

        assertEquals(model.widgetContent(), later.widgetContent())
        assertNotEquals(model.widgetContent(), model.copy(rooms = model.rooms.map { it.copy(name = RoomName("Other")) }).widgetContent())
    }

    @Test
    fun theMinuteTickWaitsForTheNextMinuteBoundary() {
        assertEquals(45.seconds, untilNextMinute(Instant.parse("2026-09-28T12:00:15Z")))
        assertEquals(60.seconds, untilNextMinute(Instant.parse("2026-09-28T12:01:00Z")))
    }

    @Test
    fun aFriendsWidgetRedrawsOnlyForTheFriendThatChanged() {
        val renamed = model.copy(
            cards = model.cards.mapValues { (_, members) ->
                members.mapValues { (account, entry) -> if (account == Cast.theo) entry.copy(card = entry.card.copy(name = "Theodor")) else entry }
            },
        )

        val before = model.friendsTime(null, now)
        assertEquals(before, renamed.friendsTime(null, now))
        assertNotEquals(model.friendsView(null, now), renamed.friendsView(null, now))
    }

    @Test
    fun aDownloadedPostRedrawsTheWidgetsThatShowIt() {
        val waiting = model.copy(media = model.media.copy(files = emptyMap()))
        val post = assertNotNull(waiting.friends().member(Cast.maya).post).item.ref.id
        val arrived = waiting.copy(media = waiting.media.copy(files = mapOf(post to "/cache/post.jpg")))

        fun AppModel.shows(home: HomeWidget, choice: String) = home.spec.signature(this, choice, now)
        for ((home, choice) in listOf(
            HomeWidget.PHOTOS to Cast.friends.key(),
            HomeWidget.FRIENDS to Cast.friends.key(),
            HomeWidget.FRIEND to Cast.maya.key(),
        )) {
            assertNotEquals(waiting.shows(home, choice), arrived.shows(home, choice), home.name)
        }
    }

    @Test
    fun aStatusThatExpiresChangesTheMinuteSignature() {
        val before = model.friendTime(Cast.theo.key(), now)
        val after = model.friendTime(Cast.theo.key(), now + 61.minutes)

        assertNotEquals(before, after)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetThrottleTest {
    private fun renamed(name: String) = model.copy(rooms = model.rooms.map { it.copy(name = RoomName(name)) })

    private fun lost() = model.copy(session = SessionState.Offline(now))

    @Test
    fun aRenderedChangeWaitsOutTheThrottleInterval() = runTest {
        val a = renamed("A")
        val b = renamed("B")
        val source = MutableStateFlow(a)
        val output = MutableStateFlow(model)
        val job = launch { throttleWidgetContent(source, output, 5.seconds, testScheduler.timeSource) { true } }
        runCurrent()
        assertEquals(a, output.value)
        source.value = b
        runCurrent()
        assertEquals(a, output.value)
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(b, output.value)
        job.cancel()
    }

    @Test
    fun aBriefConnectionLossNeverMarksTheWidget() = runTest {
        val source = MutableStateFlow(model)
        val output = MutableStateFlow(model)
        val job = launch { throttleWidgetContent(source, output, 5.seconds, testScheduler.timeSource) { true } }
        runCurrent()
        source.value = lost()
        runCurrent()
        assertFalse(output.value.isOffline())
        advanceTimeBy(TroubleGrace - 1.seconds)
        source.value = model
        runCurrent()
        advanceTimeBy(10.seconds)
        runCurrent()
        assertFalse(output.value.isOffline())
        job.cancel()
    }

    @Test
    fun aLossLastingPastTheGraceMarksTheWidget() = runTest {
        val source = MutableStateFlow(model)
        val output = MutableStateFlow(model)
        val job = launch { throttleWidgetContent(source, output, 5.seconds, testScheduler.timeSource) { true } }
        runCurrent()
        source.value = lost()
        runCurrent()
        advanceTimeBy(TroubleGrace - 1.milliseconds)
        runCurrent()
        assertFalse(output.value.isOffline())
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertTrue(output.value.isOffline())
        job.cancel()
    }

    @Test
    fun nothingIsPushedWhileTheScreenIsOff() = runTest {
        val source = MutableStateFlow(model)
        val output = MutableStateFlow(model)
        val job = launch { throttleWidgetContent(source, output, 5.seconds, testScheduler.timeSource) { false } }
        runCurrent()
        source.value = renamed("B")
        runCurrent()
        advanceTimeBy(10.seconds)
        assertEquals(model, output.value)
        job.cancel()
    }
}
