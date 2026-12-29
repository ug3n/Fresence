package app.fresence.ui.room.sticker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.model.StickerId
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.platform.StillShot
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.FresenceTheme
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okio.ByteString
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PAGE = "page"
private const val TOP = "pile-top"
private const val SHUTTER = "Take the photo"
private const val HINT = "Your photo opens both"
private const val NEAR = 0.05f
private const val PAPER_EDGE = 0.2f
private val Shot = Color.Green
private val Theirs = Color.Blue
private val ASKED = sampleStickerId(400)
private val OTHER = sampleStickerId(401)
private val MadeAt = Instant.fromEpochSeconds(1_800_000_000)

private fun picture(tint: Color) = ImageBitmap(40, 40).also { Canvas(it).drawRect(0f, 0f, 40f, 40f, Paint().apply { color = tint }) }

private fun note(id: ByteString, text: String, face: ExchangeFace? = null) = StickerUi(
    Sticker(
        id = id,
        made_at = MadeAt.toWire(),
        paper = Paper.PAPER_PINK,
        items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 300, 150, 0))),
    ),
    by = "Nika",
    at = MadeAt,
    exchange = face,
)

private object Camera : StillCamera, StillSession {
    override val permitted = true
    override var camera = ClipCamera.BACK
    override val ready = true

    override suspend fun requestPermission() = true

    @Composable
    override fun rememberSession(): StillSession = this

    @Composable
    override fun Viewfinder(modifier: Modifier) = Box(modifier.background(Color.Red))

    override suspend fun use(camera: ClipCamera) = true

    override suspend fun shoot() = StillShot("shot")
}

private object Shots : ShotFiles {
    override suspend fun picture(file: String) = picture(Shot)

    override suspend fun delete(file: String) = Unit
}

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ExchangeAnswerFlowTest {
    private val closed = note(ASKED, "what is out the window?", ExchangeFace(asked = true))
    private var pile by mutableStateOf(listOf(note(OTHER, "hello"), closed))
    private val sent = mutableListOf<Pair<StickerId, String>>()

    private val answer = PhotoAnswer(Camera, Shots) { id, file ->
        sent += id to file
        true
    }

    @BeforeTest
    fun main() = Dispatchers.setMain(Dispatchers.Unconfined)

    @AfterTest
    fun noMain() = Dispatchers.resetMain()

    private fun answering(check: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient()) {
                CompositionLocalProvider(LocalSeenMedia provides MemorySeenMedia()) {
                    FresenceTheme(null) {
                        Box(Modifier.size(393.dp, 760.dp).background(Color.Black).testTag(PAGE)) {
                            StickerViewer(
                                pile,
                                start = pile.lastIndex,
                                rowBounds = Rect(262f, 366f, 328f, 410f),
                                canTear = { true },
                                onTear = { true },
                                onClose = {},
                                actions = FrontActions(answer = answer),
                            )
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2000)
        check()
    }

    private fun ComposeUiTest.tapTheNote() {
        onNodeWithTag(TOP).performTouchInput { click(center) }
        mainClock.advanceTimeBy(1500)
    }

    private fun ComposeUiTest.shootAndLetItGo() {
        onNodeWithContentDescription(SHUTTER).performClick()
        repeat(300) { if (sent.isEmpty()) mainClock.advanceTimeByFrame() }
        assertEquals(listOf(StickerId(ASKED) to "shot"), sent)
    }

    private fun ComposeUiTest.pane(onNote: Offset, of: String = TOP): Offset {
        val at = onNodeWithTag(of).fetchSemanticsNode().boundsInRoot
        return at.topLeft + Offset(onNote.x * at.width, onNote.y * at.height)
    }

    private fun ComposeUiTest.pixel(at: Offset): Color = onNodeWithTag(PAGE).captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]

    private fun Color.near(other: Color) = abs(red - other.red) < NEAR && abs(green - other.green) < NEAR && abs(blue - other.blue) < NEAR

    private fun bothPhotos() {
        pile = pile.map { if (it.sticker.id == ASKED) it.copy(exchange = ExchangeFace(picture(Theirs), picture(Shot), asked = true, answered = true)) else it }
    }

    @Test
    fun aTapOnTheAskedNoteTakesTheShotSendsItAndOpensBothPhotosWithoutAFlash() = answering {
        onNodeWithText(HINT).assertExists()
        tapTheNote()
        shootAndLetItGo()
        mainClock.advanceTimeBy(1500)
        assertEquals(Shot, pixel(pane(FriendCentre)), "the shot did not land in its pane")
        assertFalse(pixel(pane(SenderCentre)).near(Theirs))

        bothPhotos()
        var opened = false
        repeat(90) { frame ->
            mainClock.advanceTimeByFrame()
            assertEquals(Shot, pixel(pane(FriendCentre)), "frame $frame: the friend's pane lost its photo")
            val theirs = pixel(pane(SenderCentre)).near(Theirs)
            if (frame < 3) assertFalse(theirs, "frame $frame: the sender's photo flashed before its cover opened")
            if (opened) assertTrue(theirs, "frame $frame: the sender's photo was covered again")
            opened = opened || theirs
        }
        assertTrue(opened, "the covers did not open")
        onNodeWithText(HINT).assertDoesNotExist()
        assertEquals(1, sent.size)
    }

    @Test
    fun aStickerBroughtToFrontWhileTheShotFliesIsNotDrawnOver() = answering {
        tapTheNote()
        shootAndLetItGo()
        repeat(6) { mainClock.advanceTimeByFrame() }
        onNodeWithTag("pile-note-0").performClick()
        var covered = 0
        repeat(60) { frame ->
            mainClock.advanceTimeByFrame()
            val front = onNodeWithTag(TOP).fetchSemanticsNode().boundsInRoot
            val shot = pane(FriendCentre, of = "pile-note-1")
            if (!front.deflate(front.width * PAPER_EDGE).contains(shot)) return@repeat
            covered++
            assertNotEquals(Shot, pixel(shot), "frame $frame: the shot covers the sticker in front")
        }
        assertTrue(covered > 0, "the two stickers never overlapped")
    }

    @Test
    fun notNowGivesTheClosedStickerBackAndItCanBeAskedAgain() = answering {
        tapTheNote()
        onNodeWithContentDescription("Not now").performClick()
        mainClock.advanceTimeBy(1500)
        assertEquals(0, onAllNodesWithContentDescription(SHUTTER).fetchSemanticsNodes().size)
        assertEquals(emptyList(), sent)
        onNodeWithText(HINT).assertExists()
        tapTheNote()
        onNodeWithContentDescription(SHUTTER).assertExists()
    }

    private companion object {
        val FriendCentre = Offset(0.7f, 0.7f)
        val SenderCentre = Offset(0.3f, 0.2f)
    }
}
