package app.fresence.ui.rooms

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.ClipDecoder
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.toInstant
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MEDIA_WATCH_NOT_OPENED
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.app.showsDescription
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.SeenMedia
import app.fresence.uikit.FRAME_STATE
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.MotionLog
import app.fresence.uikit.StatePart
import fresence.content.v1.Layout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val agent = SampleAgent(DemoClock())

private fun clipTarget(): MediaTarget {
    val cards = agent.model.value.cards
    val (room, byAccount) = cards.entries.first { (room, byAccount) ->
        room != Sample.friends && byAccount.values.any { card -> card.elements.values.any { it.keys.any { id -> id.value.startsWith("clip:") } } }
    }
    val (account, card) = byAccount.entries.first { (_, card) -> card.elements.values.any { it.keys.any { id -> id.value.startsWith("clip:") } } }
    val id = card.elements.values.flatMap { it.keys }.first { it.value.startsWith("clip:") }
    return MediaTarget(room, account, MediaId(id.value.substringAfter(':').decodeHex()))
}

@OptIn(ExperimentalTestApi::class)
class WatchedMediaTest : MainClockTest() {
    private val clock = DemoClock()

    private fun runBare(size: Size? = null, block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock(size) { block() }

    private fun TestScope.home() = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

    private fun TestScope.appState() = AppState(agent, "0.30.1", backgroundScope) {}.also { runCurrent() }

    @Test
    fun aWidgetTapShowsTheRoomOfTheClipOpensItAndTheTapIsConsumed() = runTestOnMain {
        val target = clipTarget()
        val app = appState()
        val rooms = home()
        assertEquals(Sample.friends, rooms.ui.current)

        app.watch(target)
        rooms.watch(app.watching!!) { app.watched() }
        runCurrent()

        assertEquals(target.room, rooms.ui.current)
        val reveal = assertNotNull(rooms.reveal)
        assertEquals(target.room, reveal.room)
        assertEquals(target.owner, reveal.account)
        assertEquals(target.media.bytes.hex(), reveal.post)
        assertEquals(target, app.watching)

        rooms.revealed(reveal)

        assertNull(rooms.reveal)
        assertNull(app.watching)
    }

    @Test
    fun aClipThatNeverArrivesIsGivenUpOnAndTheTapIsConsumed() = runTestOnMain {
        val app = appState()
        val rooms = home()
        val gone = MediaTarget(RoomId("nobody".encodeToByteString()), AccountId("nobody".encodeToByteString()), MediaId("nothing".encodeToByteString()))

        var miss: WatchMiss? = null

        app.watch(gone)
        rooms.watch(gone) {
            miss = it
            app.watched()
        }
        runCurrent()
        assertEquals(gone, app.watching)

        advanceTimeBy(11.seconds)
        runCurrent()

        assertNull(rooms.reveal)
        assertNull(app.watching)
        assertEquals(WatchMiss.NOT_IN_MODEL, miss)
    }

    @Test
    fun aNewerTapReplacesTheOneStillRevealing() = runTestOnMain {
        val target = clipTarget()
        val rooms = home()
        var first = 0
        var second = 0

        rooms.watch(target) { first++ }
        runCurrent()
        val before = assertNotNull(rooms.reveal)
        rooms.watch(target) { second++ }
        runCurrent()
        rooms.revealed(before)
        assertEquals(0, second)
        rooms.revealed(assertNotNull(rooms.reveal))

        assertEquals(0, first)
        assertEquals(1, second)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theShellTakesAWidgetTapToTheHomeAndConsumesIt() = runBare {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val app = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(app, BarePlatform(), actions, computer = false) }
        waitForIdle()

        app.watch(clipTarget())

        waitUntil(timeoutMillis = 20_000) { app.watching == null }
    }

    @Test
    fun aLateJoinedRoomDoesNotOpenUnderTheViewer() = runBare {
        val (older, _) = mayasPhotos()
        val shell = showShell(RecordingSeen(setOf(older)))
        shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))
        mainClock.advanceTimeUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) && shell.app.watching == null }
        val shown = shell.platform.room

        shell.app.awaitedJoin.hold(sampleModel(clock.now()).rooms.first { it.id != Sample.friends }.id)
        waitForIdle()

        assertEquals(shown, shell.platform.room)
    }

    @Test
    fun aWidgetTapNamingTheOlderOfTwoPostsOpensThatPostNotTheOneTheTileWouldOpen() = runBare {
        val (older, newer) = mayasPhotos()
        val seen = RecordingSeen(setOf(older))
        val shell = showShell(seen)

        shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))

        waitUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) }
        assertEquals(listOf(older), seen.opened)
        waitUntil(timeoutMillis = 20_000) { shell.app.watching == null }
        assertTrue(newer !in seen.opened)
    }

    @Test
    fun aWidgetTapOnTheSamePostTwiceOpensTheViewerTwice() = runBare {
        val (older, _) = mayasPhotos()
        val seen = RecordingSeen(setOf(older))
        val shell = showShell(seen)
        val target = MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex()))

        shell.app.watch(target)
        waitUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) }
        waitUntil(timeoutMillis = 20_000) { shell.app.watching == null }
        shell.back.back()
        waitUntil(timeoutMillis = 20_000) { !showsDescription(CLOSE) }

        shell.app.watch(target)
        waitUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) }
        assertEquals(listOf(older, older), seen.opened)
    }

    @Test
    fun aWidgetTapOnOwnPostFindsItsCardEvenWhenTheNamedRoomHoldsNoCardOfMine() = runTestOnMain {
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val me = checkNotNull(model.me).account
        val (room, mine) = model.cards.entries.first { (_, byAccount) ->
            byAccount[me]?.elements?.values.orEmpty().any { it.keys.any { id -> id.value.startsWith("photo:") } }
        }
        val post = mine.getValue(me).elements.values.flatMap { it.keys }.first { it.value.startsWith("photo:") }.value.substringAfter(':')
        val elsewhere = model.rooms.map { it.id }.first { it != room }
        val without = model.copy(cards = model.cards + (elsewhere to (model.cards[elsewhere].orEmpty() - me)))
        val rooms = closing(RoomsState(SampleAgent(clock, without), clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

        rooms.watch(MediaTarget(elsewhere, me, MediaId(post.decodeHex()))) {}
        runCurrent()

        assertEquals(elsewhere, rooms.ui.current)
        assertNotNull(rooms.reveal)
    }

    @Test
    fun aWidgetTapOnATilePostWhoseFileIsNotOnThePhoneYetOpensTheViewerOnceTheFileArrives() = runBare {
        val (older, _) = mayasPhotos()
        val arrived = CompletableDeferred<Unit>()
        val seen = RecordingSeen(setOf(older))
        val shell = showShell(seen, agentOf(sampleModel(clock.now())) { arrived.await() })

        shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertFalse(showsDescription(CLOSE))
        arrived.complete(Unit)

        waitUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) }
        assertEquals(listOf(older), seen.opened)
    }

    @Test
    fun aNotificationTapOnAPostTheOwnersCardHasNoTileForOpensTheViewerOnceItsFileArrivesAndIsConsumedOnce() = runBare {
        val (older, _) = mayasPhotos()
        val arrived = CompletableDeferred<Unit>()
        val seen = RecordingSeen()
        val shell = showShell(seen, agentOf(tilelessMaya()) { arrived.await() })

        shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertFalse(showsViewer())
        arrived.complete(Unit)

        waitUntil(timeoutMillis = 20_000) { showsViewer() }
        assertNull(shell.app.watching)
        assertEquals(listOf(older), seen.opened)

        shell.back.back()
        waitUntil(timeoutMillis = 20_000) { !showsViewer() }
        assertNull(shell.app.watching)
        assertEquals(listOf(older), seen.opened)
    }

    @Test
    fun aNotificationTapOnAPostOfACardScrolledBelowTheScreenOpensTheViewerFromInsideTheScreen() = runBare(Size(360f, 400f)) {
        val (older, _) = mayasPhotos()
        val window = Rect(0f, 0f, 360f, 400f)
        val drawn = mutableListOf<Rect>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) drawn += samples.drawn.take(samples.size).filterNotNull()
        }
        try {
            val shell = showShell(RecordingSeen(), agentOf(tilelessMaya()) {})
            shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))
            waitUntil(timeoutMillis = 20_000) { showsViewer() }
            mainClock.advanceTimeBy(3_000)
            shell.back.back()
            waitUntil(timeoutMillis = 20_000) { !showsViewer() }
            mainClock.advanceTimeBy(3_000)
        } finally {
            FrameMarks.motionLog = null
        }
        assertTrue(drawn.size > 5, "the flight was not drawn: ${drawn.size} frames")
        val outside = drawn.filter { !window.contains(it.center) }
        assertEquals(emptyList(), outside, "the media was drawn with its centre outside the screen $window, so it came from or went below the screen edge")
    }

    @Test
    fun aPostOpenedFromOutsideStartsAtTheVisiblePartOfItsCardOrAtTheMiddleOfTheListWhenNoneIsVisible() {
        val list = Rect(0f, 100f, 400f, 900f)
        assertEquals(Offset(200f, 850f), tilelessOrigin(Rect(0f, 800f, 400f, 1200f), list))
        assertEquals(Offset(200f, 500f), tilelessOrigin(Rect(0f, 1000f, 400f, 1200f), list))
        assertEquals(Offset(200f, 500f), tilelessOrigin(Rect(0f, -400f, 400f, -100f), list))
        assertEquals(Offset(200f, 300f), tilelessOrigin(Rect(0f, 200f, 400f, 400f), list))
        assertEquals(Offset(200f, 300f), tilelessOrigin(Rect(0f, 200f, 400f, 400f), Rect.Zero))
    }

    @Test
    fun aDismissDragClosesTheViewerOfAPostTheOwnersCardHasNoTileFor() = runBare {
        val (older, _) = mayasPhotos()
        val shell = showShell(RecordingSeen(), agentOf(tilelessMaya()) {})
        shell.app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))
        waitUntil(timeoutMillis = 20_000) { showsViewer() }
        mainClock.advanceTimeBy(3_000)

        onRoot().performTouchInput { swipe(Offset(width * 0.5f, height * 0.3f), Offset(width * 0.5f, height * 0.8f), durationMillis = 200) }
        waitUntil(timeoutMillis = 20_000) { !showsViewer() }
    }

    @Test
    fun aNotificationTapOnAPostTheOwnersCardHasNoTileForAndWhoseFileIsGoneEndsWithOneWarnAndNoViewer() = runBare {
        val (older, _) = mayasPhotos()
        val platform = LoggingPlatform()
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val gone = tilelessMaya().let { it.copy(media = it.media.copy(unavailable = setOf(MediaId(older.decodeHex())))) }
        val app = AppState(agentOf(gone) { awaitCancellation() }, "0.30.1", actions) {}
        setContent { TestShell(app, platform, actions, computer = false, clock = clock) }
        waitForIdle()

        app.watch(MediaTarget(Sample.friends, Sample.maya, MediaId(older.decodeHex())))

        waitUntil(timeoutMillis = 20_000) { app.watching == null }
        assertFalse(showsViewer())
        assertEquals(listOf(MEDIA_WATCH_NOT_OPENED to listOf<Pair<String, Any?>>("reason" to "unavailable")), platform.warnings)
        assertEquals(emptyList(), platform.errors)
    }

    @Test
    fun aClipThatFailsToPlayInTheViewerReachesThePlatformWarnLog() = runBare {
        val platform = LoggingPlatform()
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val app = AppState(SampleAgent(clock, sampleModel(clock.now())), "0.30.1", actions) {}
        setContent {
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia remember { CardAmbient(BrokenDecoder) }) {
                TestShell(app, platform, actions, computer = false, clock = clock)
            }
        }
        waitForIdle()

        app.watch(clipTarget())

        waitUntil(timeoutMillis = 20_000) { platform.warnings.any { it.first == "ui_clip_playback_failed" } }
        assertEquals(emptyList(), platform.errors)
    }

    @Test
    fun aTapOnAPhotoTileOpensTheViewerOnTheOldestPostNotSeenYet() = runBare {
        val (older, _) = mayasPhotos()
        val seen = RecordingSeen()

        tapMayasPhotoTile(seen)

        assertEquals(listOf(older), seen.opened)
    }

    @Test
    fun aTapOnAPhotoTileOpensTheNextPostOnceTheOlderOneIsSeen() = runBare {
        val (older, newer) = mayasPhotos()
        val seen = RecordingSeen(setOf(older))

        tapMayasPhotoTile(seen)

        assertEquals(listOf(newer), seen.opened)
    }

    private fun ComposeUiTest.tapMayasPhotoTile(seen: SeenMedia) {
        showShell(seen)
        onNodeWithText(MAYA).performClick()
        waitUntil(timeoutMillis = 20_000) { showsDescription(PHOTO) }
        onAllNodesWithContentDescription(PHOTO).onFirst().performClick()
        waitUntil(timeoutMillis = 20_000) { showsDescription(CLOSE) }
    }

    @Test
    fun systemBackLeavesSettingsAndTheRoomPageForTheHome() = runBare {
        val shell = showShell(RecordingSeen())

        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        assertFalse(showsHome())
        shell.back.back()
        waitForIdle()
        assertTrue(showsHome())

        onNodeWithTag("room_title").performClick()
        waitForIdle()
        onNodeWithText("Members").performClick()
        waitForIdle()
        assertFalse(showsHome())
        shell.back.back()
        waitForIdle()
        assertTrue(showsHome())
    }

    private fun ComposeUiTest.showsViewer() =
        onAllNodes(SemanticsMatcher("viewer stage") { it.config.getOrNull(SemanticsActions.OnClick)?.label == PLAY }).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.showsHome() = onAllNodesWithTag("room_title").fetchSemanticsNodes().isNotEmpty()

    private class Shown(val app: AppState, val back: TestBack, val platform: SeenPlatform)

    private fun ComposeUiTest.showShell(seen: SeenMedia, agent: Agent = SampleAgent(clock, sampleModel(clock.now()))): Shown {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val app = AppState(agent, "0.30.1", actions) {}
        val back = TestBack()
        val platform = SeenPlatform(seen)
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            TestShell(app, platform, actions, computer = false, clock = clock)
        }
        waitForIdle()
        return Shown(app, back, platform)
    }

    private fun mayasPhotos(): List<String> = sampleModel(clock.now()).cards.getValue(Sample.friends).getValue(Sample.maya).elements.values
        .flatMap { it.values }
        .filter { it.photo != null }
        .sortedBy { it.photo?.posted_at?.toInstant() }
        .map { it.id.substringAfter(':') }

    private fun tilelessMaya(): AppModel {
        val model = sampleModel(clock.now())
        val friends = model.cards.getValue(Sample.friends)
        val maya = friends.getValue(Sample.maya)
        return model.copy(cards = model.cards + (Sample.friends to friends + (Sample.maya to maya.copy(card = maya.card.copy(layout = Layout())))))
    }

    private fun agentOf(model: AppModel, beforeFiles: suspend () -> Unit): Agent {
        val base = SampleAgent(clock, model)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return object : Agent by base {
            override fun mediaOnScreen(ids: Set<MediaId>) {
                scope.launch {
                    beforeFiles()
                    base.mediaOnScreen(ids)
                }
            }
        }
    }

    private object BrokenDecoder : ClipDecoder {
        override fun firstFrame(file: String): ImageBitmap? = null

        override suspend fun play(
            file: String,
            sound: Boolean,
            limit: Duration?,
            pausedAt: StateFlow<Duration?>,
            show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
        ) = throw IllegalStateException("broken")
    }

    private class SeenPlatform(override val seenMedia: SeenMedia) : BarePlatform() {
        var room: String? = null

        override fun markFrameState(key: String, value: String?) {
            if (key == FRAME_STATE) room = value?.split(';')?.firstOrNull { it.startsWith("${StatePart.ROOM}=") }?.substringAfter('=')
        }
    }

    private class LoggingPlatform : BarePlatform() {
        val errors = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()

        val warnings = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()

        override fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            errors += event to fields.toList()
        }

        override fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            warnings += event to fields.toList()
        }
    }

    private class RecordingSeen(seen: Set<String> = emptySet()) : SeenMedia {
        private val state = MutableStateFlow(seen.associateWith { Instant.DISTANT_FUTURE })
        override val expiries: StateFlow<Map<String, Instant>> = state
        val opened = mutableListOf<String>()

        override suspend fun update(transform: (Map<String, Instant>) -> Map<String, Instant>) {
            opened += transform(emptyMap()).keys
            state.update(transform)
        }
    }

    private companion object {
        const val CLOSE = "Close"
        const val PLAY = "Play"
        const val PHOTO = "Photo"
        const val MAYA = "Maya"
    }
}

private fun String.encodeToByteString() = okio.ByteString.of(*encodeToByteArray())
