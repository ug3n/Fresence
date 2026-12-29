package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.CountingResources
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.ReadLog
import app.fresence.ui.room.coldResources
import app.fresence.ui.room.holdMenu
import app.fresence.ui.room.shakesWhenFull
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.ui.warmStrings
import app.fresence.uikit.Haptics
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
class StickerPhoneEditorTest {
    private var draft by mutableStateOf<StickerDraft?>(null)
    private val input = TestBack()
    private var refusals = 0
    private val menu = HoldMenu()
    private var season by mutableStateOf<Season?>(null)

    private fun ComposeUiTest.card(stickers: Int) {
        val friend = HoldTarget.Friend(Sample.theo, "Theo", stickers)
        menu.stickerEntry(onFull = { refusals++ }) { draft = StickerDraft(Sample.friends, it.account, it.name, tool = StickerTool.TEXT) }
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(input)
                    onDispose { dispatcher.removeInput(input) }
                }
                WithRunner {
                    Box(Modifier.size(360.dp, 760.dp)) {
                        val held = Modifier.holdMenu(menu, Haptics(null, LocalHapticFeedback.current), friend)
                        Box(Modifier.offset(20.dp, 40.dp).shakesWhenFull(menu, friend).testTag("card").size(320.dp, 200.dp).then(held))
                        draft?.let { open ->
                            CompositionLocalProvider(LocalSeason provides season) {
                                StickerDraftLayers(open, onStick = { _, _ -> true }, onClose = { draft = null })
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.hold() {
        mainClock.autoAdvance = false
        onNodeWithTag("card").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
    }

    @Test
    fun aHoldOnAFriendsCardOpensTheEditorReadyToType() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        assertEquals(false, menu.open)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
        onNodeWithTag(PHONE_FIELD_TAG).performTextInput("hi")
        assertEquals("hi", draft?.words?.typed)
    }

    @Test
    fun doneOnTheKeyboardLeavesTheTextAndATapOnThePaperTypesAgain() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        onNodeWithTag(PHONE_FIELD_TAG).performTextInput("hi")
        onAllNodesWithTag(CARET_TAG).assertCountEquals(1)
        onNodeWithTag(PHONE_FIELD_TAG).performImeAction()
        mainClock.advanceTimeBy(500)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsNotFocused()
        onAllNodesWithTag(CARET_TAG).assertCountEquals(0)
        assertEquals("hi", draft?.words?.typed)
        onNodeWithTag("sticker-canvas").performTouchInput { click(Offset(center.x, height * 0.85f)) }
        mainClock.advanceTimeBy(500)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
        onAllNodesWithTag(CARET_TAG).assertCountEquals(1)
    }

    @Test
    fun aSwatchColoursThePaperAndTheSeasonAddsItsShapes() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        onAllNodesWithContentDescription("Star shape").assertCountEquals(0)
        onNodeWithContentDescription("Green paper").performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithContentDescription("Green paper").assertIsSelected()
        assertEquals(Paper.PAPER_GREEN, draft?.paper)
        season = Season.NEW_YEAR
        mainClock.advanceTimeBy(100)
        onNodeWithContentDescription("Star shape").performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithContentDescription("Star shape").assertIsSelected()
        assertEquals(StickerShape.STICKER_SHAPE_STAR, draft?.shape)
    }

    @Test
    fun aHoldOnAFullCardShakesItAndOpensNothing() = runComposeUiTest {
        card(stickers = STICKERS_PER_ROOM)
        val rest = onNodeWithTag("card").fetchSemanticsNode().positionInRoot.x
        mainClock.autoAdvance = false
        onNodeWithTag("card").performTouchInput { down(center) }
        val seen = List(70) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
            onNodeWithTag("card").fetchSemanticsNode().positionInRoot.x
        }
        assertEquals(1, refusals)
        assertNull(draft)
        onAllNodesWithTag(PHONE_FIELD_TAG).assertCountEquals(0)
        assertNotEquals(rest, seen.minBy { it })
        assertEquals(rest, seen.last())
    }

    @Test
    fun backWhileAFingerCarriesTheTextPutsItBackAndKeepsTheDraft() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        val open = assertNotNull(draft)
        open.write("coffee")
        mainClock.advanceTimeBy(100)
        onNodeWithTag("sticker-canvas").performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(12f, 12f)) }
        }
        mainClock.advanceTimeByFrame()
        assertNotNull(open.words.place)
        runOnUiThread { input.back() }
        mainClock.advanceTimeBy(2000)
        waitForIdle()
        assertNull(draft)
        val kept = assertNotNull(open.kept)
        assertEquals("coffee", kept.typed)
        assertNull(kept.place)
    }

    private fun ComposeUiTest.readsOfTheMount(warm: Boolean): List<String> {
        coldResources()
        if (warm) runBlocking { warmStrings() }
        val reads = ReadLog()
        mainClock.autoAdvance = false
        setContent {
            CountingResources(reads) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    WithRunner {
                        Box(Modifier.size(360.dp, 760.dp)) {
                            StickerDraftLayers(StickerDraft(Sample.friends, Sample.theo, "Theo"), onStick = { _, _ -> true }, onClose = {})
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(200)
        waitForIdle()
        onNodeWithText("Stick").assertExists()
        return reads.toList()
    }

    @Test
    fun aColdEditorReadsItsStringsWhileItMounts() = runComposeUiTest { assertTrue(readsOfTheMount(warm = false).isNotEmpty()) }

    @Test
    fun onceWarmedTheEditorReadsNoStringWhileItMounts() = runComposeUiTest { assertEquals(emptyList(), readsOfTheMount(warm = true)) }
}
