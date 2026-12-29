package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.ScreenBackdrop
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.capturedWithoutStrip
import app.fresence.card.media.unfold.CARD_MEDIA_AHEAD
import app.fresence.card.media.unfold.CARD_MEDIA_BACK
import app.fresence.card.media.unfold.CARD_MEDIA_PHOTO
import app.fresence.card.media.unfold.cardMediaThumbTag
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.postId
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.ClipDecoder
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaPosting
import app.fresence.model.MediaRef
import app.fresence.model.ResolvedElement
import app.fresence.model.StickerId
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostAct
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostState
import app.fresence.ui.media.VIEWER_ROOMS
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.firstHomeModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.layoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.media_deleted_photo
import app.fresence.ui.resources.roompage_failed_other
import app.fresence.ui.resources.settings_failed_deleted
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.CARD_ROW_TAG
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.ui.rooms.FRESH_THUMB_TAG
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.OwnCard
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.SampleCards
import app.fresence.ui.rooms.SamplesRoom
import app.fresence.ui.rooms.cupCard
import app.fresence.ui.rooms.rememberSampleTouch
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.blinkProblem
import app.fresence.uikit.captureToImage
import app.fresence.uikit.captureWindowLayers
import app.fresence.uikit.now
import app.fresence.uikit.popProblem
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import app.fresence.uikit.resources.Res as KitRes

@OptIn(ExperimentalTestApi::class)
class ViewerEntryParityTest : MainClockTest() {
    private val roots = inUiModules("src/commonMain/kotlin/app/fresence")

    private class Entry(val file: String, val call: String)

    private fun String.balancedFrom(start: Int, open: Int): String {
        var depth = 0
        var end = open
        do {
            when (this[end]) {
                '(' -> depth++
                ')' -> depth--
            }
            end++
        } while (depth > 0)
        return substring(start, end)
    }

    private fun calls(): List<Entry> = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }.flatMap { file ->
        val text = file.readText()
        Regex("""(?<!fun )(?<!import app\.fresence\.ui\.card\.)\brememberMediaViewing\(""").findAll(text).map { match ->
            val call = text.balancedFrom(match.range.first, match.range.last)
            val seriesName = call.substringAfter("(").substringBefore(',').trim()
            val declaration = Regex("""val ${Regex.escape(seriesName)} = TileSeries\(""").find(text)
            val series = declaration?.let { text.balancedFrom(it.range.first, it.range.last) }.orEmpty()
            Entry(file.name, call + series)
        }.toList()
    }

    private val actions =
        mapOf("series dots" to "TileSeries(", "share" to "onShare =", "owner header" to "owner =", "own post actions" to "ownActions =")

    /** Entries that deliberately lack an action, with the reason; an entry not listed has all of them. */
    private val lacking = mapOf<String, Pair<Set<String>, String>>()

    @Test
    fun theTilelessViewerFliesBackToItsCardOnCloseInsteadOfDepartingDownward() {
        val tileless = calls().filter { it.file == "TilelessViewer.kt" }
        assertEquals(1, tileless.size, "the pill and watch intent share the card-centre entry")
        val departing = tileless.filter { "departsOnClose" in it.call }.map { it.call }
        assertEquals(emptyList<String>(), departing, "departsOnClose dismisses at once and slides the media down, it does not fly back to where it grew from")
    }

    @Test
    fun everyEntryIntoTheMediaViewerHasTheSeriesDotsOfItsTwinsOrListsWhyNot() {
        val entries = calls()
        assertEquals(
            listOf("PostLayer.kt", "TilelessViewer.kt"),
            entries.map { it.file }.sorted(),
            "a new entry into rememberMediaViewing: a tile opens it through TileSeries and the card grid, the others through this call; list the entry and what it lacks",
        )
        val gaps = entries.flatMap { entry ->
            val allowed = lacking[entry.file]?.first.orEmpty()
            actions.filter { (name, marker) -> marker !in entry.call && name !in allowed }.keys.map { "${entry.file} lacks $it" }
        }
        assertEquals(emptyList<String>(), gaps, "an entry into the media viewer lacks an action its twins have")
        lacking.forEach { (file, why) ->
            val entry = entries.first { it.file == file }
            val present = why.first.filter { actions.getValue(it) in entry.call }
            assertEquals(emptyList<String>(), present, "$file now has $present: drop it from the list of deliberate gaps (${why.second})")
        }
    }

    @Test
    fun theDemoRoomHasNoUiPathOfItsOwnBesideItsAgent() {
        val importers = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .filter { "import app.fresence.demo." in it.readText() }
            .map { it.name }.sorted()
        assertEquals(
            emptyList<String>(),
            importers,
            "the demo room is the regular Shell over SampleAgent; a ui file that reads the demo module branches the room for the demo, list it with its reason",
        )
    }

    @Test
    fun aPostOpenedFromItsListRowShowsItsPhotoAndItsOwnerLikeATileOnItsOwnCardDoes() = openPostFromItsListRow(fetchedBefore = true)

    @Test
    fun aPostWhosePhotoArrivesAfterTheViewerOpenedShowsIt() = openPostFromItsListRow(fetchedBefore = false)

    @Test
    fun thePostButtonStaysUnderAnOpenViewerInsteadOfHiding() = openPostFromItsListRow(fetchedBefore = true) {
        onNodeWithContentDescription(FAB_LABEL).assertExists()
    }

    private fun openPostFromItsListRow(fetchedBefore: Boolean, opened: ComposeUiTest.() -> Unit = {}) = runEagerOnMainClock {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val everyone = checkNotNull(roomUi(agent.model.value, Sample.friends, clock.now()))
        val room = everyone.copy(cards = everyone.cards.filter { it is PersonUi && it.me })
        val own = room.cards.single() as PersonUi
        val confined = Dispatchers.Default.limitedParallelism(1)
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + confined))
        val posts = agent.model.value.media.items.values.flatten().map { it.ref.id }
        if (fetchedBefore) {
            runBlocking(confined) { files.show("card", posts.toSet()) }
            waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { posts.all { files.file(it.bytes.hex()) != null } }
        }
        lateinit var post: PostState
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides rememberRunner(scope), LocalMinute provides rememberMinute(now)) {
                    MediaScreenLayout(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                        Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                            RoomCards(room, onUpdate = {}, onLeave = {}, media = files)
                            PostLayer(post, outbox, null, BarePlatform(), desktop = false, owner = own)
                        }
                    }
                }
            }
        }
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SETTLE_MS)
        runOnIdle { post.view(post.ui.posts.first().media) }
        mainClock.advanceTimeBy(SETTLE_MS)
        if (!fetchedBefore) {
            val viewed = post.ui.posts.first().media.bytes.hex()
            waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { post.files.file(viewed) != null }
            mainClock.advanceTimeBy(SETTLE_MS)
        }

        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
        onNodeWithTag(POST_RING_NAME, useUnmergedTree = true).assertContentDescriptionEquals(own.card.name.value)
        val pixels = onRoot().captureToImage().toPixelMap()
        val around = -CENTRE_PX until CENTRE_PX
        val centre = around.flatMap { y -> around.map { x -> pixels[pixels.width / 2 + x, pixels.height / 2 + y] } }.toSet()
        assertTrue(centre.size > PLAIN_COLORS, "the viewer opened from the strip draws no photo at its centre: ${centre.size} colors")
        opened()
    }

    private class Walk(val states: List<String>, val flights: List<Int>)

    @Test
    fun aTallClipInThePillViewerDrawsNoSquareUnderIt() {
        val tall = ImageBitmap(TALL_CLIP.width, TALL_CLIP.height).apply {
            Canvas(this).drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.Magenta })
        }
        ownPill(posts = 1, kind = Kind.KIND_CLIP, decoder = FakeClipDecoder(still = { tall })) { _, _ ->
            waitUntil(timeoutMillis = DECODE_WAIT_MS) {
                mainClock.advanceTimeByFrame()
                drawnBounds(Color.Magenta) != null
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            val media = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(media.roundToIntRect(), drawnBounds(Color.Magenta), "the clip's picture leaves its media box")
            assertEquals(TALL_CLIP.width.toFloat() / TALL_CLIP.height, media.width / media.height, 0.01f)
        }
    }

    private fun Color.isShaded(from: Color): Boolean =
        isUnder(ScreenBackdrop, from, deepest = 0.4f) || isUnder(MediaDim.copy(alpha = 1f), from, deepest = MediaDim.alpha + 0.01f)

    private fun Color.isUnder(shade: Color, from: Color, deepest: Float): Boolean {
        val alpha = (from.red - red) / (from.red - shade.red)
        val shaded = shade.copy(alpha = alpha.coerceIn(0f, 1f)).compositeOver(from)
        val off = maxOf(abs(red - shaded.red), abs(green - shaded.green), abs(blue - shaded.blue))
        return alpha < deepest && off < 0.02f
    }

    private fun ComposeUiTest.drawnBounds(colour: Color): IntRect? {
        val pixels = capturedWithoutStrip()
        val xs = (0 until pixels.width).filter { x -> (0 until pixels.height).any { pixels[x, it].isShaded(colour) } }
        val ys = (0 until pixels.height).filter { y -> (0 until pixels.width).any { pixels[it, y].isShaded(colour) } }
        return if (xs.isEmpty()) null else IntRect(xs.first(), ys.first(), xs.last() + 1, ys.last() + 1)
    }

    @Test
    fun deletingTheOnlyPostOfThePillClosesTheViewerAndTakesThePillAway() = ownPill(posts = 1) { agent, post ->
        deleteShown(post())
        assertEquals(0, agent.ownPosts().size)
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun deletingThePostThePillOpenedKeepsTheViewerOnTheOthers() {
        for ((layout, viewer) in listOf(LayoutClass.PHONE to VIEWER_CLOSE, LayoutClass.DESKTOP to CARD_MEDIA_PHOTO)) {
            ownPill(posts = 3, layout = layout) { agent, post ->
                deleteShown(post())
                assertEquals(2, agent.ownPosts().size)
                onAllNodesWithTag(viewer, useUnmergedTree = true).assertCountEquals(1)
                deleteShown(post())
                deleteShown(post())
                assertEquals(0, agent.ownPosts().size)
                onAllNodesWithTag(viewer, useUnmergedTree = true).assertCountEquals(0)
            }
        }
    }

    @Test
    fun deletingTheLastPostOfThePillClosesTheViewerFirstWhileATileHoldsAnother() =
        ownPill(posts = 2, layout = LayoutClass.DESKTOP, ownCard = { withAPostInATile() }) { agent, post ->
            onNodeWithContentDescription("Delete photo").performClick()
            mainClock.advanceTimeByFrame()
            assertEquals(2, agent.ownPosts().size, "the post left before the viewer closed")
            assertTrue(post().ui.deleteAfterViewer != null, "the delete does not wait for the viewer")
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(1, agent.ownPosts().size)
            onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
        }

    @Test
    fun deletingAPagedToPostOfThePillKeepsTheViewerOnTheOthers() = ownPill(posts = 3) { agent, post ->
        onRoot().performTouchInput { swipeRight() }
        mainClock.advanceTimeBy(SETTLE_MS)
        deleteShown(post())
        assertEquals(2, agent.ownPosts().size)
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun aPillOpenedInItsCardPagesThroughEveryPostInAScrollingThumbnailRow() = ownPill(posts = 8, layout = LayoutClass.DESKTOP) { agent, _ ->
        val oldestFirst = agent.ownPostsByAge()
        oldestFirst.forEach { onNodeWithTag(cardMediaThumbTag(it.bytes.hex()), useUnmergedTree = true).assertExists() }
        onAllNodesWithTag(CARD_MEDIA_AHEAD, useUnmergedTree = true).assertCountEquals(0)
        repeat(2) {
            onNodeWithTag(CARD_MEDIA_BACK, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        onAllNodesWithTag(CARD_MEDIA_AHEAD, useUnmergedTree = true).assertCountEquals(1)
        onNodeWithTag(cardMediaThumbTag(oldestFirst.first().bytes.hex()), useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithTag(cardMediaThumbTag(oldestFirst.first().bytes.hex()), useUnmergedTree = true).assertIsSelected()
    }

    @Test
    fun theViewerOfAPillOnAPhoneStillPagesOnlyThroughTheThreePostsItShows() = ownPill(posts = 5) { agent, post ->
        val oldestFirst = agent.ownPostsByAge()
        repeat(oldestFirst.size) {
            onRoot().performTouchInput { swipeRight() }
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        deleteShown(post())
        assertEquals(oldestFirst - oldestFirst[2], agent.ownPostsByAge())
    }

    @Test
    fun thePostThatOpenedTheCardViewerExpiringUnderAnotherKeepsTheThumbnailRow() = ownPill(posts = 4, layout = LayoutClass.DESKTOP) { agent, _ ->
        val oldestFirst = agent.ownPostsByAge()
        onNodeWithTag(thumbOf(oldestFirst[1]), useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        goneFromTheRoom(agent, oldestFirst[3])
        assertThumbnails(oldestFirst.take(3), current = oldestFirst[1])
    }

    @Test
    fun theShownPostExpiringMovesTheCardViewerToItsNeighbourAndTheLastOneClosesIt() = ownPill(posts = 4, layout = LayoutClass.DESKTOP) { agent, _ ->
        val oldestFirst = agent.ownPostsByAge()
        goneFromTheRoom(agent, oldestFirst[3])
        assertThumbnails(oldestFirst.take(3), current = oldestFirst[2])
        onNodeWithTag(thumbOf(oldestFirst[0]), useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        goneFromTheRoom(agent, oldestFirst[0])
        assertThumbnails(oldestFirst.subList(1, 3), current = oldestFirst[1])
        goneFromTheRoom(agent, oldestFirst[1])
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(1)
        goneFromTheRoom(agent, oldestFirst[2])
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun thePostThatOpenedTheFullScreenViewerExpiringUnderAnotherKeepsTheOthers() = ownPill(posts = 3) { agent, post ->
        val oldestFirst = agent.ownPostsByAge()
        onRoot().performTouchInput { swipeRight() }
        mainClock.advanceTimeBy(SETTLE_MS)
        goneFromTheRoom(agent, oldestFirst[2])
        deleteShown(post())
        assertEquals(oldestFirst.take(1), agent.ownPostsByAge())
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun newPostsPushingTheOpenedOneOffThePillDoNotMoveTheFullScreenViewer() = ownPill(posts = 3) { agent, post ->
        val opened = agent.ownPostsByAge()
        runBlocking { repeat(3) { agent.post(LocalFile("late-$it"), Kind.KIND_PHOTO, setOf(Sample.weekend), 2.hours, notify = false) } }
        mainClock.advanceTimeBy(SETTLE_MS)
        onRoot().performTouchInput { swipeRight() }
        mainClock.advanceTimeBy(SETTLE_MS)
        deleteShown(post())
        assertEquals(listOf(opened[0], opened[2]), agent.ownPostsByAge().take(2))
    }

    @Test
    fun aPostGoneBetweenThePillClickAndTheFirstFrameLeavesNoViewerOnNothing() = ownPill(posts = 4) { agent, _ ->
        closeFullScreen()
        for (frames in 1..3) {
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            repeat(frames) { mainClock.advanceTimeByFrame() }
            goneFromTheRoom(agent, agent.ownPostsByAge().last())
            val viewers = onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).fetchSemanticsNodes().size
            assertEquals(1, viewers, "viewers with the post gone $frames frames after the click")
            closeFullScreen()
        }
    }

    @Test
    fun theOnlyPostGoneAtAnyFrameAfterThePillClickLeavesNoViewer() = ownPill(posts = 1) { agent, _ ->
        closeFullScreen()
        repeat(4) { frames ->
            if (frames > 0) runBlocking { agent.post(LocalFile("again-$frames"), Kind.KIND_PHOTO, setOf(Sample.weekend), 2.hours, notify = false) }
            mainClock.advanceTimeBy(SETTLE_MS)
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            repeat(frames) { mainClock.advanceTimeByFrame() }
            goneFromTheRoom(agent, agent.ownPostsByAge().single())
            onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    private fun ComposeUiTest.closeFullScreen() {
        onNodeWithTag(VIEWER_CLOSE, useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun thumbOf(post: MediaId) = cardMediaThumbTag(post.bytes.hex())

    private fun ComposeUiTest.goneFromTheRoom(agent: SampleAgent, post: MediaId) {
        runBlocking { agent.deleteMedia(post) }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.assertThumbnails(posts: List<MediaId>, current: MediaId) {
        posts.forEach { onNodeWithTag(thumbOf(it), useUnmergedTree = true).assertExists() }
        onNodeWithTag(thumbOf(current), useUnmergedTree = true).assertIsSelected()
    }

    @Test
    fun aDeleteThatFailsKeepsThePostInThePill() = ownPill(posts = 1, deleteFails = { true }, addButton = true) { agent, post ->
        deleteShown(post())
        assertEquals(1, agent.ownPosts().size)
        assertEquals(listOf(PostAct.DELETE), post().ui.failures.values.map { it.act })
        onNodeWithText("Not deleted, something went wrong").assertExists()
        onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun aDeleteThatFailsInAViewerSaysSoOverItAndRetryDeletesThePost() = listOf(LayoutClass.PHONE, LayoutClass.DESKTOP).forEach { layout ->
        var fails = true
        ownPill(posts = 3, deleteFails = { fails }, layout = layout, addButton = true) { agent, post ->
            val opened = agent.ownPostsByAge().last()
            deleteShown(post())
            onNodeWithText("Not deleted, something went wrong").assertExists("$layout: the failed delete is silent")
            onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(1)

            fails = false
            onNodeWithText("Retry").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(false, opened in agent.ownPosts(), "$layout: Retry did not delete the post")
            assertEquals(2, agent.ownPosts().size)
        }
    }

    @Test
    fun theMediaOfAnOpenCardStandsUnderItsFirstTileRowAndCoversTheDetail() =
        ownPill(posts = 3, layout = LayoutClass.DESKTOP, ownCard = { withDetailUnderTheRow() }) { _, _ ->
            fun boundsOf(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            fun ownRow() = onAllNodesWithTag(CARD_ROW_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.minBy { it.top }
            fun rowBottom() = ownRow().bottom
            val overClosedCard = boundsOf(CARD_MEDIA_PHOTO).top - rowBottom()
            onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            ownRow().let { row -> onRoot().performTouchInput { click(row.topCenter - Offset(0f, row.height / 4)) } }
            mainClock.advanceTimeBy(SETTLE_MS)
            val pill = boundsOf(FRESH_PILL_TAG)
            assertTrue(pill.top - rowBottom() > pill.height * 2, "the detail did not open: $pill")

            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            val overOpenCard = boundsOf(CARD_MEDIA_PHOTO)
            assertEquals(overClosedCard, overOpenCard.top - rowBottom(), 1f)
            assertTrue(overOpenCard.bottom >= pill.top, "the detail is seen under the photo: $overOpenCard")
        }

    @Test
    fun anOpenCardLeavesNoEmptyRoomUnderThePostItShows() =
        ownPill(posts = 3, layout = LayoutClass.DESKTOP, ownCard = { withADetailTallerThanThePhoto() }) { _, _ ->
            fun underThePhoto(): Float {
                val photo = photoBounds()
                val card = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
                    .fetchSemanticsNodes().map { it.boundsInRoot }
                    .filter { it.contains(photo.center) && it.width > photo.width }
                return card.maxOf { it.bottom } - photo.bottom
            }
            val overFoldedCard = underThePhoto()
            onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            val row = onAllNodesWithTag(CARD_ROW_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.minBy { it.top }
            onRoot().performTouchInput { click(row.topCenter - Offset(0f, row.height / 4)) }
            mainClock.advanceTimeBy(SETTLE_MS)

            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(overFoldedCard, underThePhoto(), 1f)
        }

    @Test
    fun theUndoInTheCardIsCentredInItsRowClearOfThePhoto() = ownPill(posts = 3, layout = LayoutClass.DESKTOP, addButton = true) { _, _ ->
        runBlocking { listOf(Res.string.action_undo, Res.string.media_deleted_photo).forEach { loadString(it) } }
        onNodeWithContentDescription("Delete photo").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        val row = onNodeWithTag(VIEWER_ROOMS, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val notice = onNodeWithTag(NOTICE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val gap = notice.top - photoBounds().bottom
        assertEquals(row.center.y, notice.center.y, 1f, "the notice $notice is off the centre of its row $row")
        assertTrue(gap >= with(density) { 8.dp.toPx() } - 1f, "the notice $notice stands $gap px under the photo")
    }

    @Test
    fun aClickOnTheOwnOpenedPhotoClosesItWhereItLiesOverTheNextCard() = ownPill(posts = 3, layout = LayoutClass.DESKTOP) { _, _ ->
        onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun aTapOnTheCardAroundTheOpenedPostClosesIt() = ownPill(posts = 3, layout = LayoutClass.DESKTOP, ownCard = { withDetailUnderTheRow() }) { _, _ ->
        val row = onAllNodesWithTag(CARD_ROW_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.minBy { it.top }
        onRoot().performTouchInput { click(row.topCenter - Offset(0f, row.height / 4)) }
        mainClock.advanceTimeBy(SETTLE_MS)
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theAgeAndTheRoomsLineDoNotBlinkBetweenPostsThatSayTheSame() {
        val same = solidPictures(3).last()
        ownPill(posts = 3, layout = LayoutClass.DESKTOP, pictures = List(3) { same }) { agent, _ ->
            val oldest = cardMediaThumbTag(agent.ownPostsByAge().first().bytes.hex())
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            val corner = with(density) { RoundedTileRadius.toPx() }
            val photo = photoBounds().let { it.copy(left = it.left + corner, right = it.right - corner) }
            val still = listOf(photo, onNodeWithTag(VIEWER_ROOMS, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot)
            val trace = fadeOf { if (it == 0) onNodeWithTag(oldest, useUnmergedTree = true).performClick() }
            trace.images.forEachIndexed { frame, image ->
                for (area in still) {
                    val changed = (area.left.toInt() until area.right.toInt()).flatMap { x ->
                        (area.top.toInt() until area.bottom.toInt()).filter { y -> channelGap(image[x, y], trace.images.first()[x, y]) > SAME_CHANNEL }
                            .map { x to it }
                    }
                    assertEquals(emptyList(), changed, "frame $frame of $area")
                }
            }
        }
    }

    @Test
    fun theAddButtonHidesWhileAViewerIsOpenInACardAndComesBackAfterClose() = ownPill(posts = 1, layout = LayoutClass.DESKTOP, addButton = true) { _, _ ->
        onAllNodesWithContentDescription(FAB_LABEL).assertCountEquals(0)
        onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onAllNodesWithContentDescription(FAB_LABEL).assertCountEquals(1)
    }

    @Test
    fun aThumbnailMovingUnderAStillMouseFlipsNothing() = ownPill(posts = 8, layout = LayoutClass.DESKTOP) { agent, _ ->
        val oldestFirst = agent.ownPostsByAge()
        fun thumb(post: Int) = onNodeWithTag(thumbOf(oldestFirst[post]), useUnmergedTree = true)
        fun place() = thumb(HOVERED).fetchSemanticsNode().positionInRoot
        val rest = thumb(HOVERED).fetchSemanticsNode().boundsInRoot.center
        onRoot().performMouseInput {
            moveTo(rest - Offset(HOVER_TRAVEL, 0f))
            moveTo(rest)
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        thumb(HOVERED).assertIsSelected()
        val stood = place()

        repeat(HOVERED) {
            onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        assertTrue(place() != stood, "the arrow keys did not scroll the row under the mouse")
        thumb(0).assertIsSelected()

        val scrolled = place()
        repeat(oldestFirst.lastIndex) {
            onRoot().performMouseInput { scroll(WHEEL_NOTCHES, ScrollWheel.Vertical) }
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        assertTrue(place() != scrolled, "the wheel did not scroll the row under the mouse")
        thumb(oldestFirst.lastIndex).assertIsSelected()
    }

    @Test
    fun aClipEndingDuringAFlipInACardLeavesTheViewerOnThePickedPost() {
        val ends = Channel<Unit>(Channel.UNLIMITED)
        val decoder = FakeClipDecoder(mutedShows = true, playing = { _, _, _ -> ends.receive() })
        ownPill(posts = 3, kind = Kind.KIND_CLIP, decoder = decoder, layout = LayoutClass.DESKTOP) { agent, _ ->
            val oldestFirst = agent.ownPostsByAge()
            fun thumb(post: Int) = onNodeWithTag(thumbOf(oldestFirst[post]), useUnmergedTree = true)
            thumb(0).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            ends.trySend(Unit)
            mainClock.advanceTimeBy(SETTLE_MS)
            thumb(1).assertIsSelected()

            thumb(0).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            thumb(2).performClick()
            mainClock.advanceTimeBy(MID_FLIP_MS)
            ends.trySend(Unit)
            mainClock.advanceTimeBy(SETTLE_MS)
            thumb(2).assertIsSelected()
        }
    }

    @Test
    fun aTileOpensItsViewerInItsOwnCardAndTheNextCardTakesItOver() = twoCards(
        lanes = 2,
        sharedIds = false,
        firstAccount = Sample.maya,
        secondAccount = Sample.nora,
        wholeCast = true,
    ) { maya, nora, _ ->
        listOf(maya, nora).forEach {
            onNodeWithText(it.card.name.value).performClick()
            waitForIdle()
        }
        tileOf(maya).performClick()
        waitForIdle()
        assertPhotoInCardOf(maya, "opened from the first tile")
        tileOf(nora).performClick()
        waitForIdle()
        assertPhotoInCardOf(nora, "opened from the second tile")
    }

    private fun ComposeUiTest.tileOf(person: PersonUi): SemanticsNodeInteraction {
        val name = nameOf(person)
        val tiles = onAllNodesWithContentDescription("Photo", useUnmergedTree = true)
        val below = tiles.fetchSemanticsNodes().map { it.boundsInRoot }.withIndex()
            .filter { (_, at) -> at.top > name.top && (at.center.x < WIDE_WINDOW / 2) == (name.left < WIDE_WINDOW / 2) }
        assertTrue(below.isNotEmpty(), "no photo tile under $name among ${tiles.fetchSemanticsNodes().map { it.boundsInRoot }}")
        return tiles[below.maxBy { it.value.top }.index]
    }

    private fun SampleAgent.ownPosts() = model.value.media.items.values.flatten().filter { it.owner == Sample.me }.map { it.ref.id }.toSet()

    private fun SampleAgent.ownPostsByAge() =
        model.value.media.items.values.flatten().filter { it.owner == Sample.me }.sortedBy { it.expiresAt }.map { it.ref.id }.distinct()

    private fun ComposeUiTest.deleteShown(post: PostState) {
        runBlocking { FailedDeleteStrings.forEach { loadString(it) } }
        onNodeWithContentDescription("Delete photo").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        runOnIdle { post.removals.finish() }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun backRightAfterADeleteInThePillViewerDoesNotLeaveTheApp() = backWhileClosing {
        onNodeWithContentDescription("Delete photo").performClick()
    }

    @Test
    fun backRightAfterTheCrossOfThePillViewerDoesNotLeaveTheApp() = backWhileClosing {
        onNodeWithTag(VIEWER_CLOSE, useUnmergedTree = true).performClick()
    }

    private fun backWhileClosing(close: ComposeUiTest.() -> Unit) {
        val back = TestBack()
        ownPill(posts = 3, back = back) { _, _ ->
            close()
            mainClock.advanceTimeBy(BACK_AFTER_MS)
            assertTrue(back.taken, "Back leaves the app while the viewer is still on the screen")
            back.back()
            mainClock.advanceTimeBy(SETTLE_MS)
            onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).assertCountEquals(0)
            assertTrue(!back.taken, "the closed viewer still takes Back")
        }
    }

    private fun ownPill(
        posts: Int,
        deleteFails: () -> Boolean = { false },
        back: TestBack = TestBack(),
        kind: Kind = Kind.KIND_PHOTO,
        decoder: ClipDecoder? = null,
        layout: LayoutClass = LayoutClass.PHONE,
        pictures: List<File>? = null,
        addButton: Boolean = false,
        ownCard: PersonUi.() -> PersonUi = { this },
        check: ComposeUiTest.(SampleAgent, () -> PostState) -> Unit,
    ) = onClockFor(pictures) {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        runBlocking {
            agent.deleteOwnPosts()
            repeat(posts) {
                agent.post(LocalFile(pictures?.get(it)?.path ?: "shot-$it"), kind, setOf(Sample.weekend), 1.hours, notify = false)
                clock.advance(1.seconds)
            }
        }
        val posting = object : MediaPosting by agent {
            override suspend fun deleteMedia(media: MediaId) {
                if (deleteFails()) throw ClientError.Failed("offline")
                agent.deleteMedia(media)
            }
        }
        val ids = agent.ownPosts()
        agent.mediaOnScreen(ids)
        runBlocking { agent.model.first { model -> model.media.files.keys.containsAll(ids) } }
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        files.show("card", ids)
        lateinit var post: PostState
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            MaterialTheme {
                val scope = rememberCoroutineScope()
                post = remember { closing(PostState(posting, Sample.weekend, clock, null)) }
                val model by agent.model.collectAsState()
                val room = checkNotNull(roomUi(model, Sample.weekend, clock.now()))
                val cards = room.cards.mapNotNull { if (it is PersonUi && !it.me) it.takeIf { pictures == null }?.withoutPosts() else it }
                    .map { if (it is PersonUi && it.me) it.ownCard() else it }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides rememberRunner(scope), LocalMinute provides rememberMinute(now)) {
                    CompositionLocalProvider(*LocalCardAmbient providesWithMedia remember { CardAmbient(decoder, ClipStills()) }) {
                        MediaScreenLayout(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                            Box(Modifier.fillMaxSize()) {
                                RoomCards(
                                    room.copy(cards = cards),
                                    onUpdate = {},
                                    onLeave = {},
                                    Modifier.fillMaxSize(),
                                    media = files,
                                    own = remember { OwnCard(null, null, null, post) },
                                    layout = layout,
                                )
                                if (addButton) PostLayer(post, remember { closing(OutboxState(agent)) }, null, BarePlatform(), desktop = true)
                            }
                        }
                        if (addButton) NoticeHost(LocalRunner.current.notices)
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        if (pictures == null) {
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            val opened = if (layout == LayoutClass.DESKTOP) CARD_MEDIA_PHOTO else VIEWER_CLOSE
            onAllNodesWithTag(opened, useUnmergedTree = true).assertCountEquals(1)
        } else {
            mainClock.advanceTimeBy(SETTLE_MS)
            assertTrue(captureWindowLayers().shareOf(pictureColor(posts - 1)) > 0f, "the newest picture is not drawn")
        }
        check(agent) { post }
    }

    private fun PersonUi.withoutPosts() = copy(card = card.copy(posts = emptyList()))

    private fun PersonUi.withDetailUnderTheRow(): PersonUi = cupCard(me, back = null).card.let { copy(card = card.copy(row = it.row, detail = it.detail)) }

    private fun PersonUi.withADetailTallerThanThePhoto(): PersonUi = withDetailUnderTheRow().let { person ->
        val more = person.card.detail.single()
        val stacked = List(TALL_DETAIL_ROWS) { more.copy(widget = more.widget.copy(place = more.widget.place?.copy(row = it))) }
        person.copy(card = person.card.copy(detail = stacked))
    }

    private fun PersonUi.withAPostInATile(): PersonUi {
        val held = card.posts.first().element
        val photos = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 4, rows = 2))
        return copy(card = card.copy(row = listOf(shown(photos, mapOf(held.id to held)))))
    }

    private fun onClockFor(pictures: List<File>?, block: suspend ComposeUiTest.() -> Unit) = if (pictures == null) {
        runEagerOnMainClock(block = block)
    } else {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
        try {
            runSkikoOnMainClock(Size(WINDOW_WIDTH.toFloat(), WINDOW_HEIGHT.toFloat()), block = block)
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun solidPictures(count: Int): List<File> {
        val folder = Files.createTempDirectory("card-viewer").toFile().apply { deleteOnExit() }
        return List(count) { index ->
            val image = BufferedImage(PICTURE_SIDE, PICTURE_SIDE, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                color = java.awt.Color(PICTURE_COLORS[index])
                fillRect(0, 0, PICTURE_SIDE, PICTURE_SIDE)
                dispose()
            }
            File(folder, "$index.png").also { ImageIO.write(image, "png", it) }.apply { deleteOnExit() }
        }
    }

    private fun pictureColor(post: Int) = Color(0xFF000000.toInt() or PICTURE_COLORS[post])

    private fun PixelMap.isColor(x: Int, y: Int, color: Color) = this[x, y].let {
        abs(it.red - color.red) < SAME_CHANNEL && abs(it.green - color.green) < SAME_CHANNEL && abs(it.blue - color.blue) < SAME_CHANNEL
    }

    private fun PixelMap.shareOf(color: Color): Float {
        var hits = 0
        for (x in 0 until width step 2) for (y in 0 until height step 2) if (isColor(x, y, color)) hits++
        return hits * 4f / (width * height)
    }

    private fun ComposeUiTest.photoBounds() = onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.shownPost(posts: Int): Int {
        val centre = photoBounds().center
        val pixels = captureWindowLayers()
        return (0 until posts).single { pixels.isColor(centre.x.toInt(), centre.y.toInt(), pictureColor(it)) }
    }

    private fun ComposeUiTest.flightOf(post: Int, tags: List<String> = emptyList(), act: () -> Unit): FrameTrace {
        val trace = traceFrames(FLIGHT_FRAMES, tags = tags, pixels = true, drive = { if (it == 0) act() })
        val seen = trace.images.map { it.shareOf(pictureColor(post)) }
        blinkProblem("picture $post", seen, tolerance = 0f, mustStayVisible = true)?.let { fail(it) }
        popProblem("picture $post", seen)?.let { fail(it) }
        return trace
    }

    @Test
    fun theCardViewerOpensAndClosesWithoutABlankFrameOrAPop() {
        ownPill(posts = 3, layout = LayoutClass.DESKTOP, pictures = solidPictures(3)) { agent, _ ->
            val thumbs = agent.ownPostsByAge().map { cardMediaThumbTag(it.bytes.hex()) }
            fun pill() = onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            pill()
            mainClock.advanceTimeBy(SETTLE_MS)
            val post = shownPost(3)
            onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)

            val opening = flightOf(post, thumbs + CARD_MEDIA_PHOTO) { pill() }
            val firstPanelFrame = opening.bounds.getValue(CARD_MEDIA_PHOTO).indexOfFirst { it != null }
            thumbs.forEach { tag ->
                val path = opening.bounds.getValue(tag)
                assertTrue(path.drop(firstPanelFrame).all { it != null && it.width > 0f }, "$tag is missing after the first panel frame: $path")
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            flightOf(post) { onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick() }
        }
    }

    private fun PixelMap.partOf(x: Int, y: Int, from: Color, to: Color): Float? {
        val pixel = this[x, y]
        val way = listOf(to.red - from.red, to.green - from.green, to.blue - from.blue)
        val gone = listOf(pixel.red - from.red, pixel.green - from.green, pixel.blue - from.blue)
        val part = way.zip(gone).sumOf { (a, b) -> (a * b).toDouble() }.toFloat() / way.sumOf { (it * it).toDouble() }.toFloat()
        val off = way.zip(gone).maxOf { (a, b) -> abs(b - a * part) }
        return part.takeIf { off < SAME_CHANNEL && it in -SAME_CHANNEL..1f + SAME_CHANNEL }
    }

    private fun assertFadesInPlace(trace: FrameTrace, from: Int, to: Int) {
        val chrome = CHROME_REACH * trace.density
        val parts = trace.images.zip(trace.bounds.getValue(CARD_MEDIA_PHOTO)).mapIndexed { frame, (image, bounds) ->
            val photo = checkNotNull(bounds) { "no photo on frame $frame" }
            val corner = RoundedTileRadius.value * trace.density
            val rows = listOf(photo.top + chrome, photo.center.y, photo.bottom - chrome).map { it.toInt() }
            val drawn = rows.flatMap { y ->
                ((photo.left + corner).toInt() until (photo.right - corner).toInt()).map { x ->
                    checkNotNull(image.partOf(x, y, pictureColor(from), pictureColor(to))) {
                        "frame $frame draws ${image[x, y]} at ($x, $y), neither picture $from nor $to nor a blend of them"
                    }
                }
            }
            assertTrue(drawn.max() - drawn.min() < SAME_CHANNEL, "frame $frame draws $from and $to side by side")
            drawn.average().toFloat()
        }
        assertTrue(parts.any { it in 0.2f..0.8f }, "$to replaced $from without fading: $parts")
        assertTrue(parts.zipWithNext().all { (was, now) -> now >= was - FADE_BACK_NOISE }, "$from came back: $parts")
    }

    private fun channelGap(one: Color, other: Color) = maxOf(abs(one.red - other.red), abs(one.green - other.green), abs(one.blue - other.blue))

    private fun FrameTrace.largestStep(at: Offset) = images.map { it[at.x.toInt(), at.y.toInt()] }.zipWithNext(::channelGap).max()

    private fun cardViewer(check: ComposeUiTest.(thumb: (post: Int) -> SemanticsNodeInteraction) -> Unit) =
        ownPill(posts = 8, layout = LayoutClass.DESKTOP, pictures = solidPictures(8)) { agent, _ ->
            val oldestFirst = agent.ownPostsByAge().map { cardMediaThumbTag(it.bytes.hex()) }
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(7, shownPost(8))
            check { onNodeWithTag(oldestFirst[it], useUnmergedTree = true) }
        }

    private fun ComposeUiTest.fadeOf(drive: (frame: Int) -> Unit) = traceFrames(FLIGHT_FRAMES, tags = listOf(CARD_MEDIA_PHOTO), pixels = true, drive = drive)

    @Test
    fun aFlipInTheCardViewerFadesOnePictureIntoAnotherInPlaceWithoutTheOnesBetween() = cardViewer { thumb ->
        fun flip(from: Int, to: Int) {
            assertFadesInPlace(fadeOf { if (it == 0) thumb(to).performClick() }, from, to)
            assertEquals(to, shownPost(8))
        }
        flip(7, 6)
        repeat(2) {
            onNodeWithTag(CARD_MEDIA_BACK, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        flip(6, 0)
    }

    @Test
    fun aSecondThumbnailClickedMidFadeNeverSwapsThePictureInOneFrame() = cardViewer { thumb ->
        val centre = photoBounds().center
        val whole = fadeOf { if (it == 0) thumb(6).performClick() }.largestStep(centre)
        fun retarget(first: Int, second: Int, after: Int) {
            val trace = fadeOf {
                if (it == 0) thumb(first).performSemanticsAction(SemanticsActions.OnClick)
                if (it == after) thumb(second).performSemanticsAction(SemanticsActions.OnClick)
            }
            val step = trace.largestStep(centre)
            assertTrue(step < whole * RETARGET_STEPS, "$first then $second after $after frames jumps by $step, a whole flip steps by $whole")
            assertEquals(second, shownPost(8))
        }
        retarget(5, 4, after = 4)
        retarget(5, 6, after = 4)
        retarget(5, 4, after = 9)
        retarget(5, 4, after = 2)
    }

    @Test
    fun closingTheCardViewerMidFadeNeverDrawsTheTwoPicturesSideBySide() {
        val back = TestBack()
        ownPill(posts = 3, back = back, layout = LayoutClass.DESKTOP, pictures = solidPictures(3)) { agent, _ ->
            val oldestFirst = agent.ownPostsByAge().map { cardMediaThumbTag(it.bytes.hex()) }
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            val photo = photoBounds()
            val left = Offset(photo.left + photo.width / 4, photo.center.y)
            val right = Offset(photo.right - photo.width / 4, photo.center.y)
            val whole = fadeOf { if (it == 0) onNodeWithTag(oldestFirst[1], useUnmergedTree = true).performClick() }.largestStep(photo.center)
            for (after in listOf(4, 9)) {
                val trace = fadeOf {
                    if (it == 0) onNodeWithTag(oldestFirst[if (after == 4) 2 else 1], useUnmergedTree = true).performClick()
                    if (it == after) back.back()
                }
                val closing = trace.images.subList(after, after + CLOSING_FRAMES_IN_PLACE)
                closing.forEachIndexed { frame, image ->
                    val gap = channelGap(image[left.x.toInt(), left.y.toInt()], image[right.x.toInt(), right.y.toInt()])
                    assertTrue(gap < SAME_CHANNEL, "closing after $after frames, frame $frame draws two pictures side by side")
                }
                val step = closing.map { it[photo.center.x.toInt(), photo.center.y.toInt()] }.zipWithNext(::channelGap).max()
                assertTrue(step < whole * RETARGET_STEPS, "closing after $after frames jumps by $step, a whole flip steps by $whole")
                onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
                onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
                mainClock.advanceTimeBy(SETTLE_MS)
            }
        }
    }

    @Test
    fun aWheelNotchMidFadeNeverSwapsThePictureInOneFrame() = cardViewer { thumb ->
        val centre = photoBounds().center
        val whole = fadeOf { if (it == 0) thumb(6).performClick() }.largestStep(centre)
        val trace = fadeOf {
            if (it == 0) thumb(4).performSemanticsAction(SemanticsActions.OnClick)
            if (it == 4) onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performMouseInput { scroll(WHEEL_NOTCHES, ScrollWheel.Vertical) }
        }
        val step = trace.largestStep(centre)
        assertTrue(step < whole * RETARGET_STEPS, "the notch jumps by $step, a whole flip steps by $whole")
        assertEquals(5, shownPost(8))
    }

    @Test
    fun aDragOverTheCardViewerFadesWithTheHandWithoutAStep() = cardViewer { _ ->
        assertTrue(dragBack().max() < DRAG_STEP, "the drag jumps")
        assertEquals(6, shownPost(8))
    }

    @Test
    fun aDragMidFadeTakesOverWithoutAStep() = cardViewer { thumb ->
        val whole = fadeOf { if (it == 0) thumb(6).performClick() }.largestStep(photoBounds().center)
        thumb(4).performSemanticsAction(SemanticsActions.OnClick)
        repeat(4) { mainClock.advanceTimeByFrame() }
        val steps = dragBack()
        assertTrue(steps.max() < whole + DRAG_STEP, "the drag jumps: $steps, a whole flip steps by $whole")
        assertEquals(3, shownPost(8))
    }

    private fun ComposeUiTest.dragBack(): List<Float> {
        val centre = photoBounds().center
        val stride = photoBounds().width / DRAG_MOVES
        fun drawn() = captureWindowLayers()[centre.x.toInt(), centre.y.toInt()]
        fun move(event: TouchInjectionScope.() -> Unit) {
            onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performTouchInput(event)
            mainClock.advanceTimeByFrame()
        }
        val seen = mutableListOf(drawn())
        move { down(centerLeft + Offset(1f, 0f)) }
        seen += drawn()
        repeat(DRAG_MOVES - 1) {
            move { moveBy(Offset(stride, 0f)) }
            seen += drawn()
        }
        move { up() }
        repeat(FLIGHT_FRAMES) {
            seen += drawn()
            mainClock.advanceTimeByFrame()
        }
        return seen.zipWithNext(::channelGap)
    }

    @Test
    fun aPostPastThePillFacesDrawsItsOwnPictureAndClosesWithItsFlightIntoTheLastFace() {
        ownPill(posts = 8, layout = LayoutClass.DESKTOP, pictures = solidPictures(8)) { agent, _ ->
            val oldest = cardMediaThumbTag(agent.ownPostsByAge().first().bytes.hex())
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            repeat(2) {
                onNodeWithTag(CARD_MEDIA_BACK, useUnmergedTree = true).performClick()
                mainClock.advanceTimeBy(SETTLE_MS)
            }
            onNodeWithTag(oldest, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(0, shownPost(8))

            fun lastFace() = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.boundsInRoot }.maxByOrNull { it.left } ?: Rect.Zero
            val closing = traceFrames(
                FLIGHT_FRAMES,
                pixels = true,
                probes = mapOf("x" to { lastFace().center.x }, "y" to { lastFace().center.y }),
                drive = { if (it == 0) onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick() },
            )
            val frames = closing.images.map { it.redTint() }
            val ink = frames.map { it.amount }
            popProblem("the red post", ink)?.let { fail(it) }
            val sinceShadeLeaves = ink.drop(1)
            assertTrue(sinceShadeLeaves.zipWithNext().all { (from, to) -> to <= from + FADE_NOISE }, "the closing post came back: $ink")
            assertTrue(ink.last() < FADE_NOISE, "the post past the faces stayed on screen: $ink")
            val gone = frames.indexOfLast { it.amount >= FADE_NOISE }
            val face = Offset(closing.series.getValue("x")[gone], closing.series.getValue("y")[gone])
            val off = frames[gone].centre - face
            val reach = lastFace().width
            assertTrue(abs(off.x) <= reach && abs(off.y) <= reach, "the post faded at ${frames[gone].centre}, not into the face at $face")
        }
    }

    private class Tint(val amount: Float, val centre: Offset)

    private fun PixelMap.redTint(): Tint {
        var sum = 0f
        var weighted = Offset.Zero
        for (x in 0 until width) {
            for (y in 0 until height) {
                val pixel = this[x, y]
                val red = pixel.red - maxOf(pixel.green, pixel.blue)
                if (abs(pixel.green - pixel.blue) >= SAME_CHANNEL || red <= FAINTEST_TINT) continue
                sum += red
                weighted += Offset(x * red, y * red)
            }
        }
        return Tint(sum / (width * height), weighted / sum)
    }

    @Test
    fun aSampleFriendOpensAndClosesTheViewerLikeARealMember() {
        val real = walkFromPillAndTile(sample = false)
        val sample = walkFromPillAndTile(sample = true)
        assertEquals(real.states, sample.states, "the sample friend's cards and viewer end in other states than a real member's")
        for (walk in listOf(real, sample)) {
            val opened = "open from the pill viewer=true tile=false" in walk.states && "swiped viewer=true tile=false" in walk.states
            assertTrue(opened, "the walk never opened the viewer: ${walk.states}")
            assertTrue(walk.flights.all { it in 1 until FLIGHT_FRAMES }, "a viewer flight did not start or never ended: ${walk.flights}")
        }
        assertEquals(real.flights.size, sample.flights.size)
        real.flights.zip(sample.flights).forEachIndexed { step, (a, b) ->
            assertTrue(kotlin.math.abs(a - b) <= FLIGHT_SLACK_FRAMES, "step $step: the viewer took $a frames for a real member and $b for a sample friend")
        }
    }

    @Test
    fun aStickerTornFromASampleFriendLeavesItsStackAsItDoesOnARealMember() = runTestOnMain {
        suspend fun round(sample: Boolean): List<Int> {
            val clock = DemoClock()
            val model = if (sample) {
                sampleModel(clock.now(), sampleConfig().copy(samples_gone = false)).copy(rooms = emptyList(), cards = emptyMap(), people = emptyMap())
            } else {
                sampleModel(clock.now())
            }
            val state = closing(RoomsState(SampleAgent(clock, model), clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
            val room = if (sample) SamplesRoom else Sample.friends
            fun theo() = checkNotNull(state.personCard(room, Sample.theo))
            val before = theo()
            val sticker = before.stickers.first().sticker
            assertTrue(state.stick(room, Sample.theo, sticker))
            runCurrent()
            val stuck = theo()
            val torn = state.tear(room, stuck, StickerId(stuck.stickers.last().sticker.id))
            runCurrent()
            assertTrue(torn, "the sticker put on Theo could not be torn")
            return listOf(stuck.stickers.size - before.stickers.size, theo().stickers.size - before.stickers.size, if (stuck.canTear) 1 else 0)
        }
        assertEquals(round(sample = false), round(sample = true))
    }

    private fun postsOf(person: PersonUi, clock: DemoClock) = person.card.posts.mapNotNull { post ->
        val photo = post.element.photo
        val clip = post.element.clip
        val ref = when {
            photo != null -> MediaRef(MediaId(photo.media_id), Kind.KIND_PHOTO, photo.key)
            clip != null -> MediaRef(MediaId(clip.media_id), Kind.KIND_CLIP, clip.key)
            else -> null
        }
        ref?.let { MediaItem(it, person.account, null, clock.now() + 1.days, null) }
    }

    @Test
    fun aPillOnAWideWindowOpensInItsCardOverTheNeighbourAndMovesNothing() = wideCardWithAPill { neighbourTop, ilyaTop ->
        val stood = ilyaTop() to neighbourTop()

        onNodeWithText("New photo").performClick()
        waitForIdle()
        val photo = onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onAllNodesWithTag(POST_RING_NAME, useUnmergedTree = true).assertCountEquals(0)
        assertTrue(photo.top > stood.first && photo.top < stood.second, "the photo starts at ${photo.top}, outside the card between $stood")
        assertTrue(photo.center.y > stood.second, "the photo at $photo does not reach over the neighbour at ${stood.second}")
        assertEquals(stood, ilyaTop() to neighbourTop())

        onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
        waitForIdle()
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
        assertEquals(stood, ilyaTop() to neighbourTop())
    }

    @Test
    fun aClickOnThePhotoRightAfterEscReopensItInsteadOfExpandingTheCard() = clickRightAfterEsc(CARD_MEDIA_PHOTO)

    @Test
    fun aClickOnThePillRightAfterEscReopensItInsteadOfExpandingTheCard() = clickRightAfterEsc(FRESH_PILL_TAG)

    private fun clickRightAfterEsc(tag: String) = wideCardWithAPill { neighbourTop, _ ->
        val stood = neighbourTop()
        onNodeWithText("New photo").performClick()
        waitForIdle()

        mainClock.autoAdvance = false
        onRoot().performKeyInput { pressKey(Key.Escape) }
        mainClock.advanceTimeBy(CLICK_AFTER_ESC_MS)
        val at = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performMouseInput { click(at) }
        mainClock.autoAdvance = true
        waitForIdle()

        assertEquals(stood, neighbourTop(), "the click expanded the card")
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun aPhotoOpenedInACardLowInTheListIsWhollyInTheWindow() = lowCard { ilya, window ->
        fun nameTop() = onNodeWithText(ilya.card.name.value).fetchSemanticsNode().positionInRoot.y
        fun assertPhotoInWindow() {
            assertPhotoWithin(window.value)
            val photo = photoBounds()
            val posted = checkNotNull(ilya.card.posts.single().element.photo)
            assertEquals(photo.width * posted.height / posted.width, photo.height, 1f, "the photo is cut at $photo")
        }
        val stood = nameTop()

        onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        assertPhotoInWindow()
        val lifted = nameTop()
        assertTrue(lifted < stood, "the list did not move up from $stood")

        window.value += RESIZED_BY
        waitForIdle()
        assertPhotoInWindow()
        assertEquals(lifted + RESIZED_BY, nameTop())

        onRoot().performMouseInput {
            moveTo(Offset(LANE_WINDOW / 2f, ABOVE_THE_CARD))
            scroll(WHEEL_NOTCHES)
        }
        waitForIdle()
        assertTrue(nameTop() < lifted + RESIZED_BY, "the wheel outside the card did not scroll the list")

        val scrolled = nameTop() - (lifted + RESIZED_BY)
        onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
        waitForIdle()
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
        assertEquals(stood + scrolled, nameTop())
    }

    @Test
    fun theLiftedListStaysAndTheCardFollowsItsPostWhileFlippingBetweenASquareAndAWidePost() = lowCard(::withAWideSecondPost) { ilya, window ->
        fun nameTop() = onNodeWithText(ilya.card.name.value).fetchSemanticsNode().positionInRoot.y
        val stood = nameTop()
        onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        val lifted = nameTop()
        assertTrue(lifted < stood, "the list did not move up from $stood")

        val (square, wide) = ilya.card.posts.map { cardMediaThumbTag(it.postId) }
        val bottoms = listOf(wide, square, wide).map { thumb ->
            mainClock.autoAdvance = false
            val trace = traceFrames(FLIGHT_FRAMES, probes = mapOf("name" to ::nameTop), drive = {
                if (it == 0) onNodeWithTag(thumb, useUnmergedTree = true).performClick()
            })
            mainClock.autoAdvance = true
            waitForIdle()
            val tops = trace.series.getValue("name")
            assertTrue(tops.all { it == lifted }, "the list moved from $lifted during a flip: $tops")
            assertPhotoWithin(window.value)
            photoBounds().bottom
        }
        assertTrue(bottoms[0] == bottoms[2] && bottoms[1] > bottoms[0], "the card did not follow its post between wide, square and wide: $bottoms")
    }

    private fun withAWideSecondPost(person: PersonUi): PersonUi {
        val square = person.card.posts.single()
        val again = square.reposted()
        val wide = again.copy(element = again.element.copy(photo = again.element.photo?.let { it.copy(height = it.width * 9 / 16) }))
        return person.copy(card = person.card.copy(posts = listOf(square, wide)))
    }

    private fun ResolvedElement.reposted(): ResolvedElement {
        val photo = element.photo?.let { it.copy(media_id = it.media_id.sha256()) }
        val clip = element.clip?.let { it.copy(media_id = it.media_id.sha256()) }
        val media = checkNotNull(photo?.media_id ?: clip?.media_id)
        return copy(element = element.copy(id = "${element.id.substringBefore(':')}:${media.hex()}", photo = photo, clip = clip))
    }

    private fun ComposeUiTest.assertPhotoWithin(windowHeight: Float) {
        val photo = photoBounds()
        assertTrue(photo.top >= 0f && photo.bottom <= windowHeight, "the photo spans $photo in a window $windowHeight tall")
    }

    private fun lowCard(posted: (PersonUi) -> PersonUi = { it }, check: ComposeUiTest.(ilya: PersonUi, window: MutableState<Float>) -> Unit) =
        runSkikoOnMainClock(size = Size(WIDE_WINDOW, TALL_WINDOW_HEIGHT)) {
            val clock = DemoClock()
            val first = firstHomeModel(clock.now(), SampleTimeline(Duration.ZERO))
            val room = checkNotNull(roomUi(first, Sample.friends, clock.now()))
            val people = room.cards.filterIsInstance<PersonUi>()
            val ilya = posted(people.single { it.account == Sample.ilya })
            val above = people.filter { !it.me && it.account != Sample.ilya }.map { it.copy(card = it.card.copy(posts = emptyList())) }
            val agent = SampleAgent(clock, first.copy(media = first.media.copy(items = mapOf(Sample.friends to postsOf(ilya, clock)))))
            val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            val window = mutableStateOf(TALL_WINDOW_HEIGHT)
            setContent {
                MaterialTheme {
                    val now = remember { mutableStateOf(clock.now()) }
                    val runner = LocalRunner provides rememberRunner(rememberCoroutineScope())
                    TileTime(now, runner, LocalMinute provides rememberMinute(now), LocalSeenMedia provides MemorySeenMedia()) {
                        MediaScreenLayout {
                            RoomCards(
                                room.copy(cards = above + ilya),
                                onUpdate = {},
                                onLeave = {},
                                Modifier.size(LANE_WINDOW.dp, window.value.dp),
                                contentPadding = PaddingValues(bottom = LANE_WINDOW.dp),
                                media = files,
                                layout = LayoutClass.DESKTOP,
                                maxLanes = 1,
                            )
                        }
                    }
                }
            }
            waitForIdle()
            awaitFetched(files, ilya)
            window.value = onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom + BELOW_THE_PILL
            waitForIdle()
            check(ilya, window)
        }

    private fun ComposeUiTest.awaitFetched(files: MediaFiles, person: PersonUi) =
        waitUntil(timeoutMillis = FETCH_TIMEOUT_MS) { person.card.posts.all { files.file(it.postId) != null } }

    private fun wideCardWithAPill(check: ComposeUiTest.(neighbourTop: () -> Float, ilyaTop: () -> Float) -> Unit) =
        runSkikoOnMainClock(size = Size(WIDE_WINDOW, TALL_WINDOW_HEIGHT)) {
            val clock = DemoClock()
            val first = firstHomeModel(clock.now(), SampleTimeline(Duration.ZERO))
            val room = checkNotNull(roomUi(first, Sample.friends, clock.now()))
            val people = room.cards.filterIsInstance<PersonUi>()
            val ilya = people.single { it.account == Sample.ilya }
            val neighbour = people.first { !it.me && it.account != Sample.ilya }.let { it.copy(card = it.card.copy(posts = emptyList())) }
            val agent = SampleAgent(clock, first.copy(media = first.media.copy(items = mapOf(Sample.friends to postsOf(ilya, clock)))))
            val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            setContent {
                MaterialTheme {
                    val now = remember { mutableStateOf(clock.now()) }
                    val runner = LocalRunner provides rememberRunner(rememberCoroutineScope())
                    TileTime(now, runner, LocalMinute provides rememberMinute(now), LocalSeenMedia provides MemorySeenMedia()) {
                        MediaScreenLayout {
                            RoomCards(
                                room.copy(cards = listOf(ilya, neighbour)),
                                onUpdate = {},
                                onLeave = {},
                                Modifier.fillMaxSize(),
                                media = files,
                                layout = LayoutClass.DESKTOP,
                                maxLanes = 1,
                            )
                        }
                    }
                }
            }
            waitForIdle()
            awaitFetched(files, ilya)
            fun topOf(person: PersonUi) = onNodeWithText(person.card.name.value).fetchSemanticsNode().boundsInRoot.top
            check({ topOf(neighbour) }, { topOf(ilya) })
        }

    private fun walkFromPillAndTile(sample: Boolean): Walk {
        val states = mutableListOf<String>()
        val flights = mutableListOf<Int>()
        runSkikoOnMainClock(size = Size(WINDOW_WIDTH.toFloat(), TALL_WINDOW_HEIGHT)) {
            val clock = DemoClock()
            val first = firstHomeModel(clock.now(), SampleTimeline(Duration.ZERO))
            val room = checkNotNull(roomUi(first, Sample.friends, clock.now()))
            val posted = postsOf(room.cards.filterIsInstance<PersonUi>().single { it.account == Sample.ilya }, clock)
            val model = if (sample) {
                first.copy(rooms = emptyList(), cards = emptyMap(), people = emptyMap(), config = first.config.copy(samples_gone = false, launch_shown = true))
            } else {
                first.copy(media = first.media.copy(items = mapOf(Sample.friends to posted)))
            }
            val agent = SampleAgent(clock, model)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
            val ilya = if (sample) {
                checkNotNull(state.sampleHome.card(Sample.ilya))
            } else {
                room.cards.filterIsInstance<PersonUi>().single { it.account == Sample.ilya }
            }
            val files = if (sample) state.media else MediaFiles(agent, scope)
            setContent {
                MaterialTheme {
                    val now = remember { mutableStateOf(clock.now()) }
                    val runner = LocalRunner provides rememberRunner(rememberCoroutineScope())
                    TileTime(now, runner, LocalMinute provides rememberMinute(now), LocalSeenMedia provides MemorySeenMedia()) {
                        MediaScreenLayout {
                            if (sample) {
                                SampleCards(listOf(ilya), touch = rememberSampleTouch(state))
                            } else {
                                RoomCards(room.copy(cards = listOf(ilya)), onUpdate = {}, onLeave = {}, media = files)
                            }
                        }
                    }
                }
            }
            waitForIdle()
            awaitFetched(files, ilya)
            val up = { onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty() }
            fun log(step: String) {
                states += "$step viewer=${up()} tile=${onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().isNotEmpty()}"
            }

            fun flight(step: String, act: () -> Unit) {
                mainClock.autoAdvance = false
                val before = up()
                val trace = traceFrames(
                    FLIGHT_FRAMES,
                    tags = listOf(VIEWER_CLOSE),
                    probes = mapOf("up" to { if (up()) 1f else 0f }),
                    drive = { if (it == 0) act() },
                )
                trace.assertContinuous(VIEWER_CLOSE)
                val seen = trace.series.getValue("up")
                flights += seen.indexOfFirst { (it > 0f) != before }.let { if (it < 0) FLIGHT_FRAMES else it }
                mainClock.autoAdvance = true
                waitForIdle()
                log(step)
            }

            log("start")
            flight("open from the pill") { onNodeWithText("New photo").performClick() }
            flight("close to the pill") { onAllNodesWithContentDescription("Close").onFirst().performClick() }
            onNodeWithText(ilya.card.name.value).performClick()
            waitForIdle()
            log("card opened")
            flight("open from the tile") { onAllNodesWithContentDescription("Photo").onFirst().performClick() }
            onRoot().performTouchInput { swipeLeft() }
            waitForIdle()
            log("swiped")
            flight("close to the tile") { onAllNodesWithContentDescription("Close").onFirst().performClick() }
        }
        return Walk(states, flights)
    }

    @Test
    fun aPillClickedInASecondCardMovesTheViewerThereInsteadOfClosingBoth() {
        for (lanes in listOf(2, 1)) {
            for (shared in listOf(false, true)) {
                twoCards(lanes, shared) { ilya, friend, _ ->
                    val clicks = if (lanes == 1) listOf(friend, ilya) else listOf(ilya, friend, ilya)
                    clicks.forEachIndexed { step, person ->
                        pillOf(person).performClick()
                        waitForIdle()
                        assertPhotoInCardOf(person, "lanes=$lanes shared=$shared, click $step", friend.takeIf { lanes == 1 && person == ilya })
                    }
                }
            }
        }
    }

    @Test
    fun aCardViewerDoesNotStayHalfOpenWhenTheWindowShrinksToThePhoneWidth() {
        val width = mutableStateOf(WIDE_WINDOW)
        twoCards(lanes = 1, sharedIds = false, resized = width) { ilya, _, _ ->
            fun nameTop() = onNodeWithText(ilya.card.name.value).fetchSemanticsNode().positionInRoot.y
            val stood = nameTop()
            pillOf(ilya).performClick()
            waitForIdle()
            assertPhotoInCardOf(ilya, "opened wide")
            width.value = LANE_WINDOW
            waitForIdle()
            onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
            width.value = WIDE_WINDOW
            waitForIdle()
            onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
            assertEquals(stood, nameTop())
            pillOf(ilya).performClick()
            waitForIdle()
            assertPhotoInCardOf(ilya, "opened again")
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(0)
            assertEquals(stood, nameTop())
        }
    }

    @Test
    fun theListDoesNotJumpWhenTheViewerMovesFromALowCardToTheOneAbove() = twoCards(
        lanes = 1,
        sharedIds = false,
        width = LANE_WINDOW,
        above = LANE_WINDOW,
    ) { ilya, friend, window ->
        window.value = pillOf(friend).fetchSemanticsNode().boundsInRoot.bottom + BELOW_THE_PILL
        waitForIdle()
        fun nameTop() = onNodeWithText(ilya.card.name.value).fetchSemanticsNode().positionInRoot.y
        fun travel(step: String, act: () -> Unit) {
            mainClock.autoAdvance = false
            val trace = traceFrames(FLIGHT_FRAMES, probes = mapOf("name" to ::nameTop), drive = { if (it == 0) act() })
            mainClock.autoAdvance = true
            waitForIdle()
            val tops = trace.series.getValue("name")
            val whole = tops.last() - tops.first()
            val steady = tops.zipWithNext { from, to -> to - from }.all { it * sign(whole) >= -1f && abs(it) <= abs(whole) * LARGEST_STEP }
            assertTrue(abs(whole) > 1f && steady, "$step: the list did not move in one even shift: $tops")
        }
        travel("open") { pillOf(friend).performClick() }
        travel("move") { pillOf(ilya).performClick() }
        assertPhotoInCardOf(ilya, "moved", above = friend)
        travel("close") { onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick() }
    }

    @Test
    fun aSecondPillClickedMidFlightMovesTheListOnFromWhereItIs() = twoCards(
        lanes = 1,
        sharedIds = false,
        width = LANE_WINDOW,
        above = LANE_WINDOW,
    ) { ilya, friend, window ->
        window.value = pillOf(friend).fetchSemanticsNode().boundsInRoot.bottom + BELOW_THE_PILL
        waitForIdle()
        fun nameTop() = onNodeWithText(ilya.card.name.value).fetchSemanticsNode().positionInRoot.y
        val stood = nameTop()
        mainClock.autoAdvance = false
        val trace = traceFrames(FLIGHT_FRAMES, probes = mapOf("name" to ::nameTop), drive = {
            if (it == 0) pillOf(friend).performClick()
            if (it == MID_FLIGHT_FRAME) {
                pillOf(ilya).performMouseInput {
                    moveTo(center, delayMillis = 0)
                    press()
                    release()
                }
            }
        })
        mainClock.autoAdvance = true
        waitForIdle()
        assertPhotoInCardOf(ilya, "moved mid-flight", above = friend)

        val tops = trace.series.getValue("name")
        val farthest = tops.minOf { it }
        val atSecondClick = tops[MID_FLIGHT_FRAME]
        assertTrue(atSecondClick < stood && tops.last() != atSecondClick, "the second click did not land on a moving list: $tops")
        val largest = tops.zipWithNext { from, to -> abs(to - from) }.max()
        assertTrue(largest <= (stood - farthest) * LARGEST_STEP, "the list jumped by $largest: $tops")
        val turn = tops.indexOf(farthest)
        val down = tops.take(turn + 1).zipWithNext().all { (from, to) -> to <= from + 1f }
        val back = tops.drop(turn).zipWithNext().all { (from, to) -> to >= from - 1f }
        assertTrue(down && back, "the list turned more than once on the way: $tops")
        onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(stood, nameTop())
    }

    @Test
    fun theCardViewerStaysOpenWhenTheRoomUnderTheListChanges() {
        val below = mutableFloatStateOf(8f)
        twoCards(lanes = 1, sharedIds = false, width = LANE_WINDOW, below = below) { ilya, friend, _ ->
            pillOf(ilya).performClick()
            waitForIdle()
            below.floatValue += RESIZED_BY
            waitForIdle()
            assertPhotoInCardOf(ilya, "after the bottom padding grew", above = friend)
        }
    }

    @Test
    fun theUpperCardStaysOverTheLowerOneWhileTheViewerMovesUp() = moveBetweenOverlappingCards(upwards = true)

    @Test
    fun theUpperCardStaysOverTheLowerOneWhileTheViewerMovesDown() = moveBetweenOverlappingCards(upwards = false)

    private fun moveBetweenOverlappingCards(upwards: Boolean) =
        twoCards(lanes = 1, sharedIds = false, width = LANE_WINDOW, posted = ::withAFlatPost) { ilya, friend, _ ->
            val (from, to) = if (upwards) friend to ilya else ilya to friend
            val surface = nameTextOf(ilya).let { captureWindowLayers()[it.left.toInt() - BESIDE_THE_NAME, it.center.y.toInt()] }
            pillOf(from).performClick()
            waitForIdle()
            val name = nameTextOf(friend)
            fun nameCovered() = onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
                .any { it.top < name.top && it.bottom > name.bottom && it.left < name.left && it.right > name.right }
            mainClock.autoAdvance = false
            val trace = traceFrames(
                TAKEOVER_FRAMES,
                pixels = true,
                probes = mapOf("covered" to { if (nameCovered()) 1f else 0f }),
                drive = { if (it == 0) pillOf(to).performClick() },
            )
            mainClock.autoAdvance = true
            waitForIdle()
            val covered = trace.series.getValue("covered").withIndex().filter { it.value == 1f }.map { it.index }
            assertTrue(covered.size > 1, "the upper photo never lay over the name of the lower card")
            val shown = covered.associateWith { trace.images[it].shareOf(surface, name) }.filterValues { it > COVERED_SHARE }
            assertTrue(shown.isEmpty(), "the lower card stands over the upper photo, share of its surface by frame: $shown")
        }

    private fun withAFlatPost(person: PersonUi): PersonUi {
        val post = person.card.posts.single()
        val flat = post.copy(element = post.element.copy(photo = post.element.photo?.let { it.copy(height = it.width / 3) }))
        return person.copy(card = person.card.copy(posts = listOf(flat)))
    }

    private fun PixelMap.shareOf(color: Color, area: Rect): Float {
        val columns = area.left.toInt() until area.right.toInt()
        val rows = area.top.toInt() until area.bottom.toInt()
        return rows.sumOf { y -> columns.count { x -> isColor(x, y, color) } }.toFloat() / (rows.count() * columns.count())
    }

    private fun ComposeUiTest.nameOf(person: PersonUi) = onNodeWithText(person.card.name.value).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.nameTextOf(person: PersonUi) = onNodeWithText(person.card.name.value, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.assertPhotoInCardOf(person: PersonUi, step: String, above: PersonUi? = null) {
        onAllNodesWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).assertCountEquals(1)
        val photo = onNodeWithTag(CARD_MEDIA_PHOTO, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val name = nameOf(person)
        val end = above?.let { nameOf(it).top } ?: Float.POSITIVE_INFINITY
        val own = photo.top > name.top && photo.top < end && name.center.x > photo.left && name.center.x < photo.right
        assertTrue(own, "$step: the photo at $photo is not in the card named at $name")
    }

    private fun ComposeUiTest.pillOf(person: PersonUi): SemanticsNodeInteraction {
        val name = nameOf(person)
        val pills = onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true)
        val below = pills.fetchSemanticsNodes().map { it.boundsInRoot }.withIndex()
            .filter { (_, at) -> at.top > name.top && at.left >= name.left && at.left < name.right }
        return pills[below.minBy { it.value.top }.index]
    }

    private fun twoCards(
        lanes: Int,
        sharedIds: Boolean,
        width: Float = WIDE_WINDOW,
        above: Float = 8f,
        resized: MutableState<Float>? = null,
        firstAccount: AccountId = Sample.ilya,
        secondAccount: AccountId? = null,
        wholeCast: Boolean = false,
        below: State<Float> = mutableFloatStateOf(8f),
        posted: (PersonUi) -> PersonUi = { it },
        check: ComposeUiTest.(ilya: PersonUi, friend: PersonUi, window: MutableState<Float>) -> Unit,
    ) = runSkikoOnMainClock(size = Size(WIDE_WINDOW, TALL_WINDOW_HEIGHT)) {
        val clock = DemoClock()
        val first = if (wholeCast) sampleModel(clock.now()) else firstHomeModel(clock.now(), SampleTimeline(Duration.ZERO))
        val room = checkNotNull(roomUi(first, Sample.friends, clock.now()))
        val people = room.cards.filterIsInstance<PersonUi>()
        val ilya = posted(people.single { it.account == firstAccount })
        val other = people.first { if (secondAccount == null) !it.me && it.account != Sample.ilya else it.account == secondAccount }
        val posts = if (sharedIds) {
            ilya.card.posts
        } else {
            ilya.card.posts.map { it.reposted() }
        }
        val friend = if (wholeCast) other else other.copy(card = other.card.copy(posts = posts))
        val items = if (wholeCast) first.media.items.getValue(Sample.friends) else postsOf(ilya, clock) + postsOf(friend, clock)
        val agent = SampleAgent(clock, first.copy(media = first.media.copy(items = mapOf(Sample.friends to items))))
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val window = mutableStateOf(TALL_WINDOW_HEIGHT)
        setContent {
            MaterialTheme {
                val now = remember { mutableStateOf(clock.now()) }
                val runner = LocalRunner provides rememberRunner(rememberCoroutineScope())
                TileTime(now, runner, LocalMinute provides rememberMinute(now), LocalSeenMedia provides MemorySeenMedia()) {
                    MediaScreenLayout {
                        RoomCards(
                            room.copy(cards = listOf(ilya, friend)),
                            onUpdate = {},
                            onLeave = {},
                            Modifier.size((resized?.value ?: width).dp, window.value.dp),
                            contentPadding = PaddingValues(start = 16.dp, top = above.dp, end = 16.dp, bottom = below.value.dp),
                            media = files,
                            layout = resized?.let { layoutClass(computer = true, it.value.dp) } ?: LayoutClass.DESKTOP,
                            maxLanes = lanes,
                        )
                    }
                }
            }
        }
        waitForIdle()
        awaitFetched(files, ilya)
        awaitFetched(files, friend)
        check(ilya, friend, window)
    }

    private companion object {
        const val TALL_WINDOW_HEIGHT = 1800f
        const val WIDE_WINDOW = 900f
        const val LANE_WINDOW = 420f
        const val BELOW_THE_PILL = 40f
        const val BESIDE_THE_NAME = 3
        const val COVERED_SHARE = 0.5f
        const val CLICK_AFTER_ESC_MS = 100L
        const val RESIZED_BY = 60f
        const val ABOVE_THE_CARD = 20f
        const val WHEEL_NOTCHES = 1f
        const val FLIGHT_FRAMES = 60
        const val TAKEOVER_FRAMES = 26
        const val LARGEST_STEP = 0.25f
        const val MID_FLIGHT_FRAME = 8
        const val FLIGHT_SLACK_FRAMES = 3
        const val WINDOW_WIDTH = 400
        const val WINDOW_HEIGHT = 800
        const val TALL_DETAIL_ROWS = 7
        const val FETCH_TIMEOUT_MS = 20_000L
        const val SETTLE_MS = 1_500L
        const val DECODE_WAIT_MS = 10_000L
        val TALL_CLIP = IntSize(90, 160)
        val FailedDeleteStrings = listOf(Res.string.settings_failed_deleted, Res.string.roompage_failed_other, KitRes.string.action_retry)
        const val BACK_AFTER_MS = 100L
        const val CENTRE_PX = 20
        const val PLAIN_COLORS = 8
        const val PICTURE_SIDE = 400
        const val SAME_CHANNEL = 0.1f
        val PICTURE_COLORS = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0xFF8000, 0x008000)
        const val CHROME_REACH = 72
        const val FAINTEST_TINT = 0.08f
        const val FADE_NOISE = 0.00005f
        const val FAB_LABEL = "Photos and clips"
        const val HOVERED = 5
        const val HOVER_TRAVEL = 12f
        const val MID_FLIP_MS = 48L
        const val FADE_BACK_NOISE = 0.02f
        const val RETARGET_STEPS = 1.6f
        const val CLOSING_FRAMES_IN_PLACE = 4
        const val DRAG_MOVES = 20
        const val DRAG_STEP = 0.15f
    }
}
