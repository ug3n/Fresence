package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.swipe
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_HEADER
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.client.RecordingLog
import app.fresence.client.memoryDir
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.awaitClient
import app.fresence.desktop.testDesktopCore
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Duration.Companion.days

private val Header = hasTestTag(VIEWER_HEADER)
private val Close = hasContentDescription("Close")
private val Pill = SemanticsMatcher("fresh pill") {
    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show" && SemanticsProperties.Text in it.config
}

class NextFriendJourneyTest {
    @Test
    fun theNewPhotosOfTwoFriendsAreSeenInOneGo() =
        journey("going from the photo of one friend to the next", phone("ann"), computer("bob"), computer("cid")) { (ann, bob, cid) ->
            listOf(ann, bob, cid).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            cid.isCalled("Cid")
            ann.hasFriend(bob)
            ann.hasFriend(cid)
            listOf(bob, cid).forEach { friend ->
                friend.sendsAPhoto()
                ann.hasPhotosOf(friend, 1)
            }
            ann.opensTheTopNewPhoto()
            ann.seesThePicture()
            ann.swipesToTheNextFriend("Cid")
            ann.swipesBackToTheFriendBefore("Bob")
            ann.goesToTheNextFriendByAScreenReader("Cid")
            ann.swipesToTheNextFriend("Bob")
            ann.seesThePicture()
            ann.closesThePicture()
            ann.hasNoNewPhotos()
        }

    @Test
    fun ownPhotosGoOnToTheNewOnesOfAFriend() = journey("going from the own photo to a friend's", phone("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.sendsAPhoto()
        bob.sendsAPhoto()
        ann.hasPhotosOf(bob, 1)
        ann.opensItsPhotoOnTheCard()
        ann.seesThePicture()
        ann.swipesToTheNextFriend("Bob")
        ann.swipesBackToTheFriendBefore("Ann")
        ann.goesToTheNextFriendByAScreenReader("Bob")
        ann.closesThePicture()
        ann.hasNoNewPhotos()
    }

    @Test
    fun thePhotosOfARoomOfTenFriendsAreWalkedToTheLastOneAndBack() = journey("walking the photos of ten friends", phone("ann"), ownNetworks = true) { (ann) ->
        ann.opensTheApp()
        ann.isCalled("Ann")
        val posts = listOf(1, 1, 4, 0, 1, 1, 0, 1, 1, 1)
        ann.withFriendsWhoPosted(posts) {
            val stops = posts.flatMapIndexed { friend, count -> (1..count).map { Viewed("Friend ${friend + 1}", it, count) } }
            val pills = ann.pillTops(posts.count { it > 0 })

            ann.opensTheTopPill(stops.first())
            stops.drop(1).forEach(ann::swipesOnTo)
            ann.seesThePicture()
            ann.swipesOnTo(stops.first())
            ann.swipesBackTo(stops.last())
            ann.hasTheListWhereItWas(pills)
            stops.asReversed().drop(1).forEach(ann::swipesBackTo)
            ann.hasTheListWhereItWas(pills)

            stops.drop(1).forEach(ann::swipesOnTo)
            ann.closesTheViewerCleanly()
            ann.hasTheListWhereItWas(pills)

            ann.opensTheTopPill(stops.first())
            stops.drop(1).dropLast(1).forEach(ann::swipesOnTo)
            ann.goesBackInTheMiddleOfASwipe()
            ann.hasTheListWhereItWas(pills)
            ann.opensTheTopPill(stops.first())
            ann.closesTheViewerCleanly()
        }
    }
}

private data class Viewed(val friend: String, val post: Int, val of: Int)

// Friends without a window: ten more screens would nest ten Compose tests, and only what arrives on the phone is walked.
private fun Device.withFriendsWhoPosted(posts: List<Int>, scenario: () -> Unit) {
    val scope = CheckedScope()
    val names = posts.indices.map { "Friend ${it + 1}" }
    val cores = names.map { testDesktopCore(memoryDir("fresence-friend").toPath(), scope, RecordingLog(it), origin = origin) }
    try {
        step("has ${posts.size} friends with their photos in its room") {
            cores.forEach(DesktopCore::start)
            val friends = runBlocking { cores.map { it.awaitClient().core } }
            runBlocking(Dispatchers.Default) { friends.zip(names) { friend, name -> launch { friend.createAccount(name) } } }
            await("accounts") { friends.all { it.model.value.me?.content?.main_card != null } }
            val room = model.rooms.first().id
            val link = engine { invite(room, maxUses = posts.size, ttl = 1.days) }
            // One join at a time: the cards of the room stand in the order of joining.
            runBlocking { friends.forEach { it.join(link) } }
            val accounts = friends.map { checkNotNull(it.model.value.me).account }
            await("everybody in the room") {
                friends.all { friend -> friend.model.value.rooms.any { it.id == room && !it.joining } } &&
                    model.rooms.first().members.map { it.account }.containsAll(accounts)
            }
            runBlocking(Dispatchers.Default) {
                friends.zip(posts) { friend, count ->
                    launch { repeat(count) { friend.post(LocalFile(somePhoto()), MediaKind.KIND_PHOTO, setOf(room), 1.days, false) } }
                }
            }
            await("their photos") {
                val arrived = model.media.items.values.flatten().distinctBy { it.ref.id }
                accounts.indices.all { friend -> arrived.count { it.owner == accounts[friend] } == posts[friend] }
            }
        }
        scenario()
    } finally {
        cores.forEach(DesktopCore::close)
        scope.finish()
    }
}

private fun Device.pillTops(count: Int): List<Float> {
    var tops = emptyList<Float>()
    step("shows the pills of $count friends") {
        await("$count pills") { count(Pill) == count }
        tops = tops(Pill)
    }
    return tops
}

private fun Device.hasTheListWhereItWas(before: List<Float>) = step("has the list where it was") {
    await("the same pills") { count(Pill) == before.size }
    check(tops(Pill) == before) { "the pills moved from $before to ${tops(Pill)}" }
}

private fun Device.shows(stop: Viewed) {
    await("photo ${stop.post} of ${stop.of} of ${stop.friend}") {
        shows(hasTestTag(POST_RING_NAME) and hasContentDescription(stop.friend) and hasAnyAncestor(Header)) &&
            (stop.of == 1 || shows(hasTestTag(VIEWER_DOTS) and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "${stop.post} / ${stop.of}")))
    }
}

private fun Device.opensTheTopPill(first: Viewed) = step("opens the pill of the top card") {
    pressTheFirstOf(Pill)
    shows(first)
}

// A tooltip is a root of its own, so the screen is the root that holds the list.
private val Screen = isRoot() and hasAnyDescendant(Pill)

private fun Device.swipesBy(share: Float) = touches(Screen) {
    val middle = Offset(width / 2f, height / 2f)
    swipe(middle, middle + Offset(width * share, 0f), durationMillis = 120)
}

private fun Device.swipesOnTo(stop: Viewed) = step("swipes on to ${stop.friend} ${stop.post}") {
    swipesBy(-0.4f)
    shows(stop)
}

private fun Device.swipesBackTo(stop: Viewed) = step("swipes back to ${stop.friend} ${stop.post}") {
    swipesBy(0.4f)
    shows(stop)
}

private fun Device.hasNoViewer() {
    await("no viewer") { !shows(Close) && !shows(Header) }
}

private fun Device.closesTheViewerCleanly() = step("closes the viewer") {
    closesThePicture()
    hasNoViewer()
}

private fun Device.goesBackInTheMiddleOfASwipe() = step("goes back in the middle of a swipe") {
    touches(Screen) {
        down(Offset(width * 0.8f, height / 2f))
        moveBy(Offset(-width * 0.25f, 0f), delayMillis = 100)
        moveBy(Offset(-width * 0.25f, 0f), delayMillis = 100)
    }
    goesBack()
    touches(Screen) { up() }
    hasNoViewer()
}
