package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.clip.CLIP_TRIM_PANEL_TAG
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.ClipStartDelay
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val FRAME_MS = 16L
private const val SETTLE_MS = 1000L
private const val STOP = "Stop"
private const val SEND = "Send"
private const val RECORD_MORE = "Record more"
private const val EDIT = "Edit"
private const val PHONE_FAB_PAD = 50
private val LandscapePhone = DpSize(914.dp, 411.dp)
private val PortraitPhone = DpSize(411.dp, 760.dp)
private val RoomNames = listOf("Friends", "Work colleagues", "Family", "Climbing club", "Neighbours")
private val LongRoomNames = listOf("Friends", "Saturday football and beers", "Office", "Book club", "Old crew")

@OptIn(ExperimentalTestApi::class)
class ClipTrimLayoutTest : MainClockTest() {
    private val back = TestBack()
    private val control = ClipControl()
    private val clock = DemoClock()
    private var preview: Rect? = null
    private var window by mutableStateOf(PortraitPhone)

    private val session = FakeClipSession { control.now }.apply {
        takeLength = Duration.ZERO
        sentFile = { "clip.mp4" }
        viewfinder = { Box(it.onGloballyPositioned { placed -> preview = placed.boundsInRoot() }) }
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = session
    }

    private fun postWithRooms(names: List<String>): PostState {
        val base = sampleModel(clock.now())
        val first = base.rooms.first()
        val rooms = names.mapIndexed { i, name ->
            if (i == 0) first.copy(name = RoomName(name)) else first.copy(id = RoomId("room-$i".encodeUtf8()), name = RoomName(name))
        }
        return testPost(SampleAgent(clock, base.copy(rooms = rooms)))
    }

    private fun ComposeUiTest.overlay(rooms: Int, width: Int, height: Int, fontScale: Float, fabPad: Int = 120, names: List<String> = RoomNames) {
        window = DpSize(width.dp, height.dp)
        mainClock.autoAdvance = false
        val post = postWithRooms(names.take(rooms))
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    WithRunner {
                        // The activity is recreated on a turn and the control outlives it.
                        key(window) {
                            Box(Modifier.size(window)) {
                                val fab = Modifier.align(Alignment.BottomCenter).padding(bottom = fabPad.dp).size(ClipFabSize)
                                Box(fab.onGloballyPositioned { control.fab = it })
                                ClipOverlay(recorder, control, post)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt() + 1) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.openSendStep() {
        control.press()
        frames(ClipStartDelay.inWholeMilliseconds + 2.seconds.inWholeMilliseconds - SETTLE_MS)
        control.release()
        frames(SETTLE_MS)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1500)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    private fun ComposeUiTest.openEditor() {
        openSendStep()
        onNodeWithText(EDIT).performClick()
        frames(1000)
    }

    private fun ComposeUiTest.bounds(text: String) = onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.assertTheTrimPanelCoversNothing(rooms: Int, width: Int, height: Int, fontScale: Float = 1f) {
        overlay(rooms, width, height, fontScale)
        openEditor()
        val panel = onNodeWithTag(CLIP_TRIM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        val others = buildMap {
            put("preview", preview ?: fail("no preview"))
            put(RECORD_MORE, bounds(RECORD_MORE))
            put("Done", bounds("Done"))
            put(SEND, bounds(SEND))
        }
        val clashes = others.filter { (_, rect) -> panel.overlaps(rect) }
        if (clashes.isNotEmpty()) {
            val with = clashes.entries.joinToString { "${it.key} ${it.value}" }
            fail("${width}x$height, $rooms rooms, x$fontScale: the trim panel $panel overlaps $with")
        }
    }

    private fun ComposeUiTest.assertTheRoomTogglesClearThePreviewAndActions(
        rooms: Int,
        width: Int,
        height: Int,
        fontScale: Float,
        names: List<String> = RoomNames,
    ) {
        overlay(rooms, width, height, fontScale, names = names)
        openSendStep()
        val others = mapOf("preview" to (preview ?: fail("no preview")), RECORD_MORE to bounds(RECORD_MORE), EDIT to bounds(EDIT))
        val clashes = names.take(rooms).flatMap { room ->
            val toggle = bounds(room)
            others.filter { (_, rect) -> toggle.overlaps(rect) }.map { "$room $toggle over ${it.key} ${it.value}" }
        }
        if (clashes.isNotEmpty()) fail("${width}x$height, $rooms rooms, x$fontScale: ${clashes.joinToString()}")
    }

    private fun ComposeUiTest.described(label: String) = onNode(hasContentDescription(label)).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.assertThePreviewCoversNone(controls: Map<String, Rect>) {
        val square = preview ?: fail("no preview")
        val clashes = controls.filter { (_, rect) -> square.overlaps(rect) || rect.top < 0f || rect.bottom > window.height.value }
        if (clashes.isNotEmpty()) fail("the preview $square covers or the window cuts ${clashes.entries.joinToString { "${it.key} ${it.value}" }}")
        if (square.top < 0f || square.width != square.height) fail("the preview $square does not fit the window")
    }

    @Test
    fun theSquarePreviewNeverCoversTheReviewControlsOnALandscapePhone() = runOnMainClock {
        overlay(1, 914, 411, 1f, PHONE_FAB_PAD)
        openSendStep()
        assertThePreviewCoversNone(
            mapOf("Delete" to described("Delete"), RECORD_MORE to bounds(RECORD_MORE), EDIT to bounds(EDIT), SEND to bounds(SEND)),
        )
        onNodeWithText(EDIT).performClick()
        frames(1000)
        val panel = onNodeWithTag(CLIP_TRIM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        assertThePreviewCoversNone(mapOf("the trim panel" to panel, "Done" to bounds("Done"), SEND to bounds(SEND)))
        if (panel.overlaps(bounds(SEND))) fail("the trim panel $panel covers Send ${bounds(SEND)}")
    }

    @Test
    fun theTrimPanelNeverStaysOverSendAfterTheWindowTurnsAndTurnsBack() = runOnMainClock {
        overlay(1, 411, 760, 1f, PHONE_FAB_PAD)
        openEditor()
        val before = onNodeWithTag(CLIP_TRIM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        window = LandscapePhone
        frames(SETTLE_MS)
        window = PortraitPhone
        frames(SETTLE_MS)
        val panel = onNodeWithTag(CLIP_TRIM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(before, panel, "the trim panel after turning back, Send ${bounds(SEND)}, Done ${bounds("Done")}")
    }

    @Test
    fun theRoomTogglesNeverReachThePreviewOrRecordMoreOnASmallWindowWithBigText() = runOnMainClock {
        assertTheRoomTogglesClearThePreviewAndActions(rooms = 5, width = 360, height = 760, fontScale = 1.3f)
    }

    @Test
    fun longRoomNamesWithBigTextNeverPushTheTogglesOverRecordMore() = runOnMainClock {
        assertTheRoomTogglesClearThePreviewAndActions(rooms = 5, width = 360, height = 760, fontScale = 1.3f, names = LongRoomNames)
    }

    @Test
    fun theTrimPanelNeverCoversRecordMoreAndEditOnASmallWindow() = runOnMainClock {
        assertTheTrimPanelCoversNothing(rooms = 5, width = 360, height = 760)
    }

    @Test
    fun theRoomTogglesStepAsideAndStopTakingTapsWhileTheTrimPanelIsOpenAndComeBackOnDone() = runOnMainClock {
        overlay(5, 360, 760, 1f)
        openEditor()
        RoomNames.forEach { onNodeWithText(it).assertIsNotEnabled() }
        onNodeWithText("Done").performClick()
        frames(1000)
        RoomNames.forEach { onNodeWithText(it).assertIsEnabled() }
    }

    @Test
    fun theTrimPanelCoversNothingWithOneRoomOnASmallWindow() = runOnMainClock {
        assertTheTrimPanelCoversNothing(rooms = 1, width = 360, height = 760)
    }

    @Test
    fun theTrimPanelCoversNothingWithFiveRoomsOnATallWindow() = runOnMainClock {
        assertTheTrimPanelCoversNothing(rooms = 5, width = 411, height = 900)
    }
}
