package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.StickerView
import app.fresence.card.sticker.paperShadow
import app.fresence.card.sticker.restingPaperShadow
import app.fresence.card.sticker.stickerShape
import app.fresence.card.sticker.tonedPaper
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.model.ClientError
import app.fresence.model.GridPoint
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.STICKER_BLEED
import app.fresence.model.STICKER_GRID
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.StickerId
import app.fresence.model.packStrokes
import app.fresence.model.stickerSize
import app.fresence.model.toWire
import app.fresence.model.unpackStrokes
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.unthrottledClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.room.clip.after
import app.fresence.ui.room.clip.fill
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.clip.slot
import app.fresence.ui.room.sticker.BigNote
import app.fresence.ui.room.sticker.FrontActions
import app.fresence.ui.room.sticker.LAND_LIFT
import app.fresence.ui.room.sticker.MarkerWidths
import app.fresence.ui.room.sticker.NoteOverhang
import app.fresence.ui.room.sticker.NoteSize
import app.fresence.ui.room.sticker.PileGrid
import app.fresence.ui.room.sticker.PileNote
import app.fresence.ui.room.sticker.RefusedActions
import app.fresence.ui.room.sticker.RowEnd
import app.fresence.ui.room.sticker.SavedOrder
import app.fresence.ui.room.sticker.StickBack
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerEdges
import app.fresence.ui.room.sticker.StickerNote
import app.fresence.ui.room.sticker.StickerPile
import app.fresence.ui.room.sticker.StickerRow
import app.fresence.ui.room.sticker.StickerTool
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.ui.room.sticker.WIDTH_TAG
import app.fresence.ui.room.sticker.draw
import app.fresence.ui.room.sticker.reconcileOrder
import app.fresence.ui.room.sticker.stickerEdge
import app.fresence.ui.room.sticker.stickerTilt
import app.fresence.ui.room.sticker.toGrid
import app.fresence.ui.room.sticker.turned
import app.fresence.ui.room.sticker.widthAt
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.MotionLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PILE_FRAMES = 90
private const val PILE_REST_SPREAD = 3
private const val MAX_REST_STEP = 4f
private const val FRONT_TILT_SHARE = 0.25f

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class StickerTest {
    private fun runBare(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private fun onMain(block: ComposeUiTest.() -> Unit) {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            runBare(block)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private val menu = HoldMenu()
    private val theo = HoldTarget.Friend(Sample.theo, "Theo")
    private val felt = mutableListOf<Haptic>()
    private val engine = object : HapticEngine {
        override val deviceClass = HapticClass.RICH

        override fun play(haptic: Haptic): Boolean {
            felt += haptic
            return true
        }

        override fun stop() = Unit
    }

    private fun note(seed: Int, text: String = "hi") = Sticker(
        id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(),
        made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
        paper = Paper.PAPER_YELLOW,
        items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 300, 150, 0))),
    )

    private val stickers = listOf(StickerUi(note(1, "first"), "Maya"), StickerUi(note(2, "top"), "Jonas"))

    @Composable
    private fun Scene(content: @Composable () -> Unit) = TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient()) {
        MaterialTheme(motionScheme = MotionScheme.expressive()) {
            val haptics = Haptics(engine, LocalHapticFeedback.current, unthrottledClock())
            CompositionLocalProvider(LocalHaptics provides haptics, content = content)
        }
    }

    private fun felt(haptic: Haptic) = felt.count { it == haptic }

    private fun ComposeUiTest.card(target: HoldTarget = theo, scroll: ScrollState? = null, onOpen: (Int) -> Unit = {}) {
        setContent {
            Scene {
                WithRunner {
                    val haptics = Haptics(null, LocalHapticFeedback.current)
                    Column(Modifier.size(320.dp, 400.dp).then(if (scroll != null) Modifier.verticalScroll(scroll) else Modifier)) {
                        Box(Modifier.size(320.dp, 228.dp)) {
                            Box(Modifier.padding(bottom = NoteOverhang).size(320.dp, 200.dp).testTag("card").holdMenu(menu, haptics, target))
                            StickerRow(stickers, Modifier.align(Alignment.BottomEnd).padding(end = RowEnd), onOpen)
                        }
                        Box(Modifier.size(320.dp, 600.dp))
                    }
                }
            }
        }
    }

    @Test
    fun anInvalidStickerDrawsNothing() = runComposeUiTest {
        val broken = note(3).copy(paper = Paper.PAPER_UNSPECIFIED)
        setContent {
            Box(Modifier.size(100.dp).background(Color.White).testTag("invalid")) { StickerView(broken, Modifier.fillMaxSize()) }
        }
        val pixels = onNodeWithTag("invalid").captureToImage().toPixelMap()
        val drawn = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }.filter { it != Color.White }
        assertEquals(emptyList(), drawn)
    }

    @Test
    fun aValidStickerDrawsItsPaper() = runComposeUiTest {
        setContent {
            Box(Modifier.size(100.dp).background(Color.White).testTag("valid")) { StickerView(note(4), Modifier.fillMaxSize()) }
        }
        val pixels = onNodeWithTag("valid").captureToImage().toPixelMap()
        assertNotEquals(Color.White, pixels[pixels.width / 2, pixels.height / 2])
    }

    @Test
    fun aRestingNoteCastsTheShadowOfAMovingOneUncut() = runComposeUiTest {
        val shape = stickerShape()
        setContent {
            Row {
                Box(Modifier.testTag("moving").background(Color.White).padding(8.dp).size(44.dp).paperShadow(shape) { 1f })
                Box(Modifier.testTag("resting").background(Color.White).padding(8.dp).size(44.dp).restingPaperShadow(shape, 1f))
            }
        }
        val moving = onNodeWithTag("moving").captureToImage().toPixelMap()
        val resting = onNodeWithTag("resting").captureToImage().toPixelMap()
        val pixels = (0 until moving.width).flatMap { x -> (0 until moving.height).map { y -> moving[x, y].red to resting[x, y].red } }
        assertTrue(pixels.any { it.first < 0.5f })
        val off = pixels.maxOf { abs(it.first - it.second) }
        assertTrue(off <= 0.02f, "the shadows differ by $off")
    }

    private fun ComposeUiTest.frontInk(): Int {
        val pixels = onNodeWithTag("pile-top").captureToImage().toPixelMap()
        val across = (pixels.width / 5..pixels.width * 4 / 5)
        return across.sumOf { x -> (pixels.height / 4..pixels.height * 3 / 4).count { y -> pixels[x, y].luminance() < 0.3f } }
    }

    @Test
    fun aFriendsStickerIsWrittenOnTheFirstOpeningOnlyAndATapFinishesIt() = runComposeUiTest {
        mainClock.autoAdvance = false
        val at = Instant.fromEpochSeconds(1_800_000_000)
        val fresh = listOf(StickerUi(note(1, "first"), "Maya", at = at), StickerUi(note(2, "good luck"), "Jonas", at = at))
        val seen = MemorySeenMedia()
        var opening by mutableIntStateOf(0)
        var closed = 0
        setContent {
            Scene {
                CompositionLocalProvider(LocalSeenMedia provides seen) {
                    key(opening) {
                        Box(Modifier.size(360.dp, 700.dp)) {
                            StickerViewer(fresh, 1, Rect(200f, 600f, 300f, 644f), { true }, { true }, onClose = { closed++ })
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(350)
        val begun = frontInk()
        onNodeWithTag("pile-top").performTouchInput { click() }
        mainClock.advanceTimeBy(300)
        val whole = frontInk()
        assertTrue(begun < whole / 2, "$begun of $whole was there at once")
        assertEquals(setOf(fresh.last().sticker.id.hex()), seen.expiries.value.keys)

        opening++
        mainClock.advanceTimeBy(350)
        val again = frontInk()
        assertTrue(again > whole * 0.9f, "$again of $whole on the second opening")
        assertEquals(0, closed)
    }

    private fun ComposeUiTest.photoOnTop(): Int {
        val pixels = onNodeWithTag("pile-top").captureToImage().toPixelMap()
        return (0 until pixels.width step 3).sumOf { x -> (0 until pixels.height step 3).count { y -> pixels[x, y] == Color.Green } }
    }

    @Test
    fun myAnswerLiesOpenAtOnceAndTheRevealWaitsForTheFriendsPhoto() = onMain {
        mainClock.autoAdvance = false
        val photo = ImageBitmap(8, 8).also { Canvas(it).drawRect(Rect(0f, 0f, 8f, 8f), Paint().apply { color = Color.Green }) }
        val asked = StickerUi(note(1), "Maya", at = Instant.fromEpochSeconds(1_800_000_000), exchange = ExchangeFace(asked = true))
        val seen = MemorySeenMedia()
        var shown by mutableStateOf(asked)
        setContent {
            Scene {
                CompositionLocalProvider(LocalSeenMedia provides seen) {
                    Box(Modifier.size(360.dp, 700.dp)) {
                        StickerViewer(listOf(shown), 0, Rect(200f, 600f, 300f, 644f), { true }, { true }, onClose = {})
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2000)
        assertEquals(0, photoOnTop())

        shown = asked.copy(exchange = ExchangeFace(friend = photo, asked = true, answered = true))
        mainClock.advanceTimeBy(100)
        val mine = photoOnTop()
        mainClock.advanceTimeBy(2000)
        assertTrue(mine > 0, "my own photo is under a cover")
        assertEquals(mine, photoOnTop())
        assertEquals(emptySet(), seen.expiries.value.keys)

        shown = asked.copy(exchange = ExchangeFace(photo, photo, asked = true, answered = true))
        mainClock.advanceTimeBy(2000)
        assertTrue(photoOnTop() > mine, "the friend's photo stayed covered")
        assertEquals(setOf(asked.sticker.id.hex()), seen.expiries.value.keys)
    }

    @Test
    fun photosThatArriveInAnOpenViewerOpenTheirCoversAndSoDoesTheNextExchangeInFront() = onMain {
        mainClock.autoAdvance = false
        val photo = ImageBitmap(8, 8).also { Canvas(it).drawRect(Rect(0f, 0f, 8f, 8f), Paint().apply { color = Color.Green }) }
        val at = Instant.fromEpochSeconds(1_800_000_000)
        val closed = List(2) { StickerUi(note(it + 1), "Maya", at = at, exchange = ExchangeFace()) }
        val opened = closed.map { it.copy(exchange = ExchangeFace(photo, photo)) }
        val seen = MemorySeenMedia()
        var pile by mutableStateOf(closed)
        setContent {
            Scene {
                CompositionLocalProvider(LocalSeenMedia provides seen) {
                    Box(Modifier.size(360.dp, 700.dp)) {
                        StickerViewer(pile, 1, Rect(200f, 600f, 300f, 644f), { true }, { true }, onClose = {})
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2000)
        assertEquals(0, photoOnTop())
        assertEquals(emptySet(), seen.expiries.value.keys)

        pile = opened
        mainClock.advanceTimeBy(100)
        val partly = photoOnTop()
        mainClock.advanceTimeBy(2000)
        val whole = photoOnTop()
        assertTrue(whole > 0, "the covers stayed over the photos")
        assertTrue(partly < whole, "$partly of $whole was open at once")
        assertEquals(setOf(opened[1].sticker.id.hex()), seen.expiries.value.keys)

        onNodeWithTag("pile-note-0").performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(3000)
        assertTrue(photoOnTop() > whole / 2, "the exchange brought to the front stayed covered")
        assertEquals(opened.map { it.sticker.id.hex() }.toSet(), seen.expiries.value.keys)
    }

    @Test
    fun aNoteDrawnAtThePileSizeCastsTheShadowOfARowNote() = runComposeUiTest {
        val ground = Color(0xFF808080)
        val note = StickerUi(note(5), "Maya")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Column(Modifier.background(ground).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    StickerNote(note, { 0f }, { 0f }, Modifier.size(NoteSize).testTag("row"))
                    StickerNote(note, { 0f }, { 0f }, Modifier.size(NoteSize).testTag("scaled"), big = BigNote(250.dp))
                }
            }
        }
        val pixels = onRoot().captureToImage().toPixelMap()
        fun shade(tag: String, within: Dp, beyond: Dp = 0.dp): Float {
            val box = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val outer = with(density) { within.toPx() }.toInt()
            val inner = with(density) { beyond.toPx() }.toInt()
            fun inside(x: Int, y: Int, by: Int) =
                x in box.left.toInt() - by until box.right.toInt() + by && y in box.top.toInt() - by until box.bottom.toInt() + by
            val outline = Path().apply { addOutline(stickerShape().createOutline(box.size, LayoutDirection.Ltr, density)) }.asSkiaPath()
            var sum = 0f
            for (x in box.left.toInt() - outer until box.right.toInt() + outer) {
                for (y in box.top.toInt() - outer until box.bottom.toInt() + outer) {
                    if (beyond > 0.dp && inside(x, y, inner)) continue
                    if (outline.contains(x - box.left + 0.5f, y - box.top + 0.5f)) continue
                    val pixel = pixels[x, y]
                    val neutral = abs(pixel.red - pixel.green) < 0.02f && abs(pixel.green - pixel.blue) < 0.02f
                    if (neutral) sum += (ground.luminance() - pixel.luminance()).coerceAtLeast(0f)
                }
            }
            return sum
        }
        val row = shade("row", within = 4.dp)
        val scaled = shade("scaled", within = 4.dp)
        assertTrue(row > 0.5f, "a row note casts no shadow: $row")
        assertTrue(scaled in row * 0.8f..row * 2.5f, "the scaled note's shadow is $scaled against $row on a row note")
        val halo = shade("row", within = 8.dp, beyond = 3.dp)
        assertTrue(halo < row * 0.1f, "the shadow is a tight contact edge, not a halo: $halo beyond 3 dp against $row")
    }

    @Test
    fun theEditorRefusesAStrokePastTheBudget() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        val random = Random(7)
        var taken = 0
        while (draft.addStroke(List(40) { GridPoint(random.nextInt(0, 1001), random.nextInt(0, 1001)) })) taken++
        assertTrue(taken > 0)
        assertTrue(draft.full)
        assertTrue(draft.size <= STICKER_MAX_BYTES, "draft at ${draft.size} bytes")
        assertFalse(draft.addStroke(listOf(GridPoint(10, 10), GridPoint(20, 20))))
        assertEquals(draft.size, stickerSize(draft.sticker()))
    }

    @Test
    fun theEditorBudgetIncludesTheLargestTimestampEncoding() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        val random = Random(7)
        val path = List(STICKER_MAX_BYTES) { GridPoint(random.nextInt(0, 1001), random.nextInt(0, 1001)) }
        var length = 800
        while (true) {
            if (!draft.addStroke(path.take(length))) break
            draft.undo()
            length++
        }
        val filled = StickerDraft(Sample.friends, Sample.theo, "Theo")
        assertTrue(filled.addStroke(path.take(length - 1)))
        for (seconds in listOf(-62_135_596_800L, 1_800_000_000L, 253_402_300_799L)) {
            val stamped = filled.sticker().copy(made_at = Instant.fromEpochSeconds(seconds, 999_999_999).toWire())
            assertTrue(stickerSize(stamped) <= STICKER_MAX_BYTES)
            assertTrue(stickerSize(stamped) <= filled.size)
        }
    }

    @Test
    fun undoFreesTheBudgetForTheNextStroke() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        val random = Random(7)
        var fits = true
        while (fits) fits = draft.addStroke(List(40) { GridPoint(random.nextInt(0, 1001), random.nextInt(0, 1001)) })
        draft.undo()
        assertFalse(draft.full)
        assertTrue(draft.addStroke(listOf(GridPoint(10, 10), GridPoint(20, 20))))
    }

    @Test
    fun tappingThePickedInkCyclesTheMarkerWidthAndAnotherInkKeepsIt() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        val start = draft.width
        draft.pickInk(draft.ink)
        assertEquals(MarkerWidths[(MarkerWidths.indexOf(start) + 1) % MarkerWidths.size], draft.width)
        val cycled = draft.width
        draft.pickInk(Ink.INK_RED)
        assertEquals(Ink.INK_RED, draft.ink)
        assertEquals(cycled, draft.width)
        repeat(MarkerWidths.size) { draft.pickInk(Ink.INK_RED) }
        assertEquals(cycled, draft.width)
    }

    @Test
    fun anInkTappedWithTheEraserReturnsToTheMarkerWithoutCyclingTheWidth() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        val width = draft.width
        draft.tool = StickerTool.ERASER
        draft.pickInk(draft.ink)
        assertEquals(StickerTool.PEN, draft.tool)
        assertEquals(width, draft.width)
    }

    @Test
    fun theCardCarriesWhetherTheViewerMayTearItsTopSticker() {
        val model = sampleModel(DEMO_START)
        fun cards(of: app.fresence.model.AppModel) = checkNotNull(roomUi(of, Sample.friends, DEMO_START)).cards.filterIsInstance<PersonUi>()
        val shown = cards(model)
        assertTrue(shown.first { it.me }.canTear, "the owner tears any top sticker")
        assertTrue(shown.first { it.account == Sample.theo }.canTear, "the author tears their own top sticker")
        val feed = model.feed.getValue(Sample.friends)
        val mine = feed.first { it.author == Sample.me && it.content.note?.target == Sample.theo.bytes }
        val buried = model.copy(feed = model.feed + (Sample.friends to feed - mine + mine.copy(seq = 1, firstSeq = 1)))
        assertFalse(cards(buried).first { it.account == Sample.theo }.canTear, "a friend's sticker on top is not the viewer's to tear")
    }

    @Test
    fun aHoldOnAFriendsCardWithStickersStartsAStickerForThem() = runBare {
        val asked = mutableListOf<HoldTarget.Friend>()
        menu.stickerEntry { asked += it }
        card()
        onNodeWithTag("card").performTouchInput { down(Offset(40f, 40f)) }
        mainClock.advanceTimeBy(1000)
        assertFalse(menu.open)
        assertEquals(listOf<HoldTarget>(theo), asked)
    }

    @Test
    fun aHoldOnTheNotesLeavesTheMenuClosed() = runBare {
        card(HoldTarget.Own)
        onNodeWithContentDescription("first", substring = true).performTouchInput { down(Offset(8f, 8f)) }
        mainClock.advanceTimeBy(1000)
        assertFalse(menu.open)
    }

    @Test
    fun aTapOnANoteOpensItInTheViewer() = runBare {
        val opened = mutableListOf<Int>()
        card(onOpen = { opened += it })
        onNodeWithContentDescription("first", substring = true).performTouchInput { click(center) }
        waitForIdle()
        assertEquals(listOf(0), opened)
    }

    @Test
    fun aNoteOnTheCardIsOneAccessibleButtonWithItsWords() = runBare {
        val opened = mutableListOf<Int>()
        card(onOpen = { opened += it })
        onNode(hasContentDescription("first", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf(0), opened)
    }

    @Test
    fun aDragStartingOnTheFrontNoteScrollsTheList() = runComposeUiTest {
        val scroll = ScrollState(0)
        val opened = mutableListOf<Int>()
        card(scroll = scroll, onOpen = { opened += it })
        onNodeWithContentDescription("top", substring = true).performTouchInput {
            down(Offset(8f, height - 8f))
            repeat(10) { moveBy(Offset(2f, -20f)) }
            up()
        }
        mainClock.advanceTimeBy(1500)
        assertTrue(scroll.value > 0, "the list did not scroll")
        assertEquals(emptyList(), opened)
        assertEquals(0, felt(Haptic.STICKER_TORN))
    }

    private fun ComposeUiTest.tip(tag: String = "pile-top", original: Int = 1, tilt: Float = stickerTilt(original) * FRONT_TILT_SHARE): Offset {
        val bounds = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        return bounds.center + turned(stickerEdge().restTip(bounds.width), tilt)
    }

    private fun ComposeUiTest.pullTip(by: Offset, original: Int = 1, hold: Boolean = false, settle: Boolean = true) {
        val from = tip(original = original)
        onRoot().performTouchInput {
            down(from)
            repeat(10) { moveBy(by / 10f) }
            if (!hold) up()
        }
        if (settle) mainClock.advanceTimeBy(1500)
    }

    private fun ComposeUiTest.frontImage() = onNodeWithTag("pile-top").captureToImage().toPixelMap()

    @Test
    fun aTearableFrontShowsADogEarAtItsTipAndAnUntearableOneDoesNot() {
        fun render(canTear: Boolean): androidx.compose.ui.graphics.PixelMap {
            lateinit var image: androidx.compose.ui.graphics.PixelMap
            runComposeUiTest {
                viewer(canTear = canTear)
                mainClock.advanceTimeBy(2000)
                image = frontImage()
            }
            return image
        }
        val tearable = render(true)
        val plain = render(false)
        val differing = (0 until plain.width).flatMap { x -> (0 until plain.height).map { y -> x to y } }.filter { (x, y) -> plain[x, y] != tearable[x, y] }
        assertTrue(differing.size > 20, "the dog-ear is not drawn: ${differing.size} pixels differ")
        val outside = differing.count { (x, y) -> !(x > plain.width / 2 && y > plain.height / 2) }
        assertTrue(outside < plain.width * plain.height / 30, "the render differs outside the bottom-right quarter in $outside pixels")
    }

    @Test
    fun theDogEarDoesNotPopInOrOutWhereTheNoteMeetsTheRow() {
        fun render(canTear: Boolean): Pair<androidx.compose.ui.graphics.PixelMap, androidx.compose.ui.graphics.PixelMap> {
            lateinit var opening: androidx.compose.ui.graphics.PixelMap
            var last: androidx.compose.ui.graphics.PixelMap? = null
            runComposeUiTest {
                var closed = false
                mainClock.autoAdvance = false
                viewer(canTear = canTear, onClose = { closed = true })
                mainClock.advanceTimeBy(16)
                opening = onRoot().captureToImage().toPixelMap()
                mainClock.advanceTimeBy(2000)
                onRoot().performTouchInput { click(Offset(8f, 60f)) }
                repeat(150) {
                    if (closed) return@repeat
                    last = onRoot().captureToImage().toPixelMap()
                    mainClock.advanceTimeBy(16)
                }
                assertTrue(closed, "the viewer did not close")
            }
            return opening to assertNotNull(last)
        }
        fun folded(a: androidx.compose.ui.graphics.PixelMap, b: androidx.compose.ui.graphics.PixelMap) = (0 until a.width).sumOf { x ->
            (0 until a.height).count { y ->
                val p = a[x, y]
                val q = b[x, y]
                maxOf(abs(p.red - q.red), abs(p.green - q.green), abs(p.blue - q.blue)) > 0.12f
            }
        }
        val (tearOpen, tearClose) = render(true)
        val (plainOpen, plainClose) = render(false)
        val opened = folded(tearOpen, plainOpen)
        val closed = folded(tearClose, plainClose)
        assertTrue(opened <= 4, "the first open frame shows a dog-ear the row did not have: $opened pixels")
        assertTrue(closed <= 4, "the last frame before the row takes over still shows a dog-ear: $closed pixels")
    }

    @Test
    fun releasingThePullBeforeTheThresholdSpringsTheCornerBackAndTearsNothing() = runComposeUiTest {
        val torn = mutableListOf<StickerId>()
        viewer(onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        val rest = frontImage()
        pullTip(Offset(-40f, 50f))
        assertEquals(emptyList(), torn)
        assertEquals(0, felt(Haptic.STICKER_TORN))
        topText("top")
        val back = frontImage()
        assertTrue((0 until rest.width).all { x -> (0 until rest.height).all { y -> rest[x, y] == back[x, y] } }, "the corner did not return to rest")
    }

    @Test
    fun theFrontTearsOnceWhenTheFingerLiftsPastTheThresholdAndNotBefore() = runBare {
        val torn = mutableListOf<StickerId>()
        viewer(onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-170f, 240f), hold = true)
        assertEquals(emptyList(), torn, "the sticker tore under a finger that is still down")
        assertEquals(1, felt(Haptic.SWIPE_ARMED))
        assertTrue(felt(Haptic.STICKER_PEEL_TICK) > 1, "the peel did not tick as it moved")
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(2000)
        assertEquals(listOf(StickerId(note(2).id)), torn)
        assertEquals(1, felt(Haptic.STICKER_TORN))
        onNodeWithContentDescription("top", substring = true).assertDoesNotExist()
        topText("first")
    }

    @Test
    fun aStickerPulledFarAndBroughtBackWithoutLiftingStaysInItsPlace() = runComposeUiTest {
        val torn = mutableListOf<StickerId>()
        viewer(onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        val rest = frontImage()
        val far = Offset(-190f, 340f)
        pullTip(far, hold = true)
        onRoot().performTouchInput {
            repeat(10) { moveBy(-far / 10f) }
            up()
        }
        mainClock.advanceTimeBy(2000)
        assertEquals(emptyList(), torn)
        assertEquals(1, felt(Haptic.SWIPE_ARMED))
        assertEquals(1, felt(Haptic.SWIPE_DISARMED))
        assertEquals(0, felt(Haptic.STICKER_TORN))
        topText("top")
        val back = frontImage()
        assertTrue((0 until rest.width).all { x -> (0 until rest.height).all { y -> rest[x, y] == back[x, y] } }, "the sticker did not return to rest")
    }

    @Test
    fun aStickerHeldPastTheThresholdStaysOnItsPlaceWhileTheFingerWanders() = runComposeUiTest {
        viewer()
        mainClock.advanceTimeBy(2000)
        fun place() = onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.center
        val rest = place()
        val limit = with(density) { 17.dp.toPx() }
        pullTip(Offset(-190f, 340f), hold = true)
        assertEquals(1, felt(Haptic.SWIPE_ARMED))
        listOf(Offset(0f, 200f), Offset(-150f, 0f), Offset(300f, 0f)).forEach { by ->
            onRoot().performTouchInput { repeat(10) { moveBy(by / 10f) } }
            mainClock.advanceTimeByFrame()
            val away = (place() - rest).getDistance()
            assertTrue(away <= limit, "the held sticker went $away px from its place, at most $limit is a tug")
        }
        assertEquals(0, felt(Haptic.STICKER_TORN))
    }

    @Test
    fun aStickerPulledAnyWayFoldsInFromItsLowerCornerNoDeeperThanItsShare() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val ids = (1..3).map { "s$it".encodeUtf8() }
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, canTear = { true }, onTear = { true }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val front = ids.map { pile.note(it, 0f) }.last()
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        val side = pile.pose(front).size
        val inward = -front.edge.dir
        assertTrue(inward.x < 0f && inward.y < 0f, "the corner to pull is not the lower right one: $inward")
        listOf(Offset(-300f, 0f), Offset(0f, -300f), Offset(0f, 600f), Offset(600f, 600f), Offset(-600f, -600f)).forEach { pull ->
            val touch = pile.touch(pile.tipStage(front))
            pile.drag(touch, pull)
            mainClock.advanceTimeBy(1000)
            val fold = front.peel()
            val depth = fold.getDistance()
            assertTrue(depth in side * 0.3f..side * 0.69f, "a pull of $pull folds $depth px of $side")
            val along = (fold.x * inward.x + fold.y * inward.y) / depth
            assertTrue(along > cos(39f * PI.toFloat() / 180f), "a pull of $pull turns the fold away from the corner: $fold")
            pile.release(touch, Offset.Zero, cancelled = true)
            mainClock.advanceTimeBy(1500)
            assertTrue(front.peel().getDistance() < 1f, "the let go sticker stays folded by ${front.peel()}")
        }
    }

    @Test
    fun aTornStickerFliesTheSameWhenTheCardDropsItAtOnce() {
        fun flight(dropOnTear: Boolean): List<androidx.compose.ui.graphics.PixelMap> {
            val frames = mutableListOf<androidx.compose.ui.graphics.PixelMap>()
            runComposeUiTest {
                var now by mutableStateOf(stickers)
                mainClock.autoAdvance = false
                viewer(
                    shown = { now },
                    mayTear = { id -> !dropOnTear || now.lastOrNull()?.sticker?.id == id.bytes },
                    onTear = { id ->
                        if (dropOnTear) now = now.filterNot { it.sticker.id == id.bytes }
                        true
                    },
                )
                mainClock.advanceTimeBy(2000)
                pullTip(Offset(-170f, 240f), settle = false)
                repeat(4) {
                    mainClock.advanceTimeByFrame()
                    frames += onRoot().captureToImage().toPixelMap()
                }
            }
            return frames
        }
        val kept = flight(dropOnTear = false)
        val dropped = flight(dropOnTear = true)
        kept.zip(dropped).forEachIndexed { at, (a, b) ->
            val differing = (0 until a.width).sumOf { x -> (0 until a.height).count { y -> a[x, y] != b[x, y] } }
            assertTrue(differing < 20, "frame $at after the tear differs in $differing pixels once the card drops the sticker")
        }
    }

    @Test
    fun aShortPullTicksButNeverTears() = runBare {
        viewer()
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-30f, 60f))
        assertEquals(0, felt(Haptic.STICKER_TORN))
        assertTrue(felt(Haptic.STICKER_PEEL_TICK) >= 1)
    }

    @Test
    fun aFirmPullOfAPalmWidthBendsTheCornerButTheStickerHolds() = runBare {
        val torn = mutableListOf<StickerId>()
        viewer(onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-130f, 180f))
        assertEquals(emptyList(), torn)
        assertEquals(0, felt(Haptic.STICKER_TORN))
        assertTrue(felt(Haptic.STICKER_PEEL_TICK) > 1, "the peel did not tick as it moved")
    }

    @Test
    fun thePeelTicksTightenAsThePullNearsTheTear() = runBare {
        viewer()
        mainClock.advanceTimeBy(2000)
        val from = tip()
        val half = Offset(-65f, 95f)
        onRoot().performTouchInput {
            down(from)
            repeat(20) { moveBy(half / 20f) }
        }
        val near = felt(Haptic.STICKER_PEEL_TICK)
        onRoot().performTouchInput { repeat(20) { moveBy(half / 20f) } }
        val far = felt(Haptic.STICKER_PEEL_TICK) - near
        onRoot().performTouchInput { up() }
        assertEquals(0, felt(Haptic.STICKER_TORN))
        assertTrue(far > near, "the second half of the pull ticked $far times, the first $near")
    }

    @Test
    fun afterATearTheNextRisesWhileTheTornOneIsStillLeavingAndLandsWithAThud() = runBare {
        viewer(shown = { many(10) })
        mainClock.advanceTimeBy(2000)
        val cell = boundsOf("n9x").center
        val slot = boundsOf("n10x").center
        mainClock.autoAdvance = false
        pullTip(Offset(-170f, 240f), original = 9, settle = false)
        val at = mainClock.currentTime
        val moved = mutableListOf<Pair<Long, Float>>()
        repeat(90) {
            mainClock.advanceTimeByFrame()
            moved += (mainClock.currentTime - at) to (boundsOf("n9x").center - cell).getDistance()
        }
        val start = moved.first { it.second > 2f }.first
        val arrived = moved.first { (boundsOf("n9x").center - slot).getDistance() < 1f || it.second > (slot - cell).getDistance() - 1f }.first
        assertTrue(start <= 34L, "the front slot stood empty for $start ms after the tear")
        assertTrue(arrived < 900L, "the next arrived after $arrived ms")
        assertEquals(1, felt(Haptic.STICKER_LANDED))
        onNodeWithContentDescription("n10x", substring = true).assertDoesNotExist()
    }

    @Test
    fun theNextNoteThudsWhenItReachesTheFrontNotWhenTheTornOneLeaves() = runBare {
        viewer(shown = { many(10) })
        mainClock.advanceTimeBy(2000)
        val slot = boundsOf("n10x").center
        val side = boundsOf("n10x").width
        mainClock.autoAdvance = false
        pullTip(Offset(-170f, 240f), original = 9, settle = false)
        var landed: Float? = null
        var narrowest = Float.MAX_VALUE
        repeat(120) {
            mainClock.advanceTimeByFrame()
            val next = boundsOf("n9x")
            if (landed == null && felt(Haptic.STICKER_LANDED) > 0) landed = (next.center - slot).getDistance()
            if (landed != null) narrowest = minOf(narrowest, next.width)
        }
        assertTrue(checkNotNull(landed) < 3f, "the thud played while the next note was $landed px from the front")
        assertTrue(narrowest > side - 3f, "the next note shrank after it arrived: narrowest $narrowest of $side")
    }

    @Test
    fun tearingTheLastStickerClosesThePileAsTheStickerLeavesNotAfterAnEmptyPause() = runBare {
        var closed = -1L
        viewer(shown = { many(1) }, onClose = { closed = mainClock.currentTime })
        mainClock.advanceTimeBy(2000)
        mainClock.autoAdvance = false
        pullTip(Offset(-170f, 240f), original = 0, settle = false)
        val at = mainClock.currentTime
        repeat(120) { if (closed < 0) mainClock.advanceTimeByFrame() }
        assertTrue(closed >= 0, "the pile never closed")
        assertTrue(closed - at < 700L, "the empty pile closed ${closed - at} ms after the tear")
    }

    @Test
    fun aFailedTearRestoresTheStickerAndCanBeRetried() = runBare {
        var attempts = 0
        viewer(onTear = { ++attempts > 1 })
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-170f, 240f))
        mainClock.advanceTimeBy(2000)
        onNodeWithContentDescription("top", substring = true).assertExists()
        topText("top")
        pullTip(Offset(-170f, 240f))
        assertEquals(2, attempts)
        onNodeWithContentDescription("top", substring = true).assertDoesNotExist()
    }

    @Test
    fun theLastNoteStaysAfterAFailedTearAndClosesAfterARetry() = runBare {
        var attempts = 0
        var closed = 0
        viewer(shown = { stickers.takeLast(1) }, onTear = { ++attempts > 1 }, onClose = { closed++ })
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-170f, 240f), original = 0)
        mainClock.advanceTimeBy(2000)
        assertEquals(0, closed)
        onNodeWithContentDescription("top", substring = true).assertExists()
        pullTip(Offset(-170f, 240f), original = 0)
        mainClock.advanceTimeBy(2000)
        assertEquals(2, attempts)
        assertEquals(1, closed)
        onNodeWithContentDescription("top", substring = true).assertDoesNotExist()
    }

    @Test
    fun removingTheTopFromTheRoomRevealsTheNextNote() = runBare {
        var shown by mutableStateOf(stickers)
        viewer(shown = { shown })
        runOnIdle { shown = shown.dropLast(1) }
        onNodeWithTag("pile-top").assert(hasAnyDescendant(hasContentDescription("first", substring = true)))
        onNodeWithContentDescription("top", substring = true).assertDoesNotExist()
    }

    @Test
    fun onlyTheFrontStickerPeelsAGridStickerScrollsInstead() = runBare {
        val torn = mutableListOf<StickerId>()
        viewer(shown = { many(10) }, onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        val cell = boundsOf("n3x")
        val from = cell.center + turned(stickerEdge().restTip(cell.width), 0f)
        onRoot().performTouchInput { swipe(from, from + Offset(-170f, 240f), 300) }
        mainClock.advanceTimeBy(2000)
        assertEquals(emptyList(), torn)
        assertEquals(0, felt(Haptic.STICKER_TORN))
    }

    private fun ComposeUiTest.viewer(
        canTear: Boolean = true,
        mayTear: (StickerId) -> Boolean = { canTear },
        shown: () -> List<StickerUi> = { stickers },
        onTear: suspend (StickerId) -> Boolean = { true },
        onClose: () -> Unit = {},
        back: TestBack? = null,
        initialOrder: List<ByteString> = emptyList(),
        onOrder: (List<ByteString>) -> Unit = {},
        onNotesMount: () -> Unit = {},
        open: () -> Boolean = { true },
        onPink: (Color) -> Unit = {},
        actions: () -> FrontActions = { FrontActions() },
    ) {
        setContent {
            val pink = tonedPaper(Paper.PAPER_PINK)
            SideEffect { onPink(pink) }
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher, back) {
                if (back != null) dispatcher?.addInput(back)
                onDispose { if (back != null) dispatcher?.removeInput(back) }
            }
            Scene {
                Box(Modifier.fillMaxSize()) {
                    val now = shown()
                    if (open()) {
                        StickerViewer(
                            now,
                            start = now.lastIndex,
                            rowBounds = Rect(262f, 366f, 328f, 410f),
                            canTear = mayTear,
                            onTear = onTear,
                            onClose = onClose,
                            savedOrder = SavedOrder(initialOrder, onOrder),
                            onNotesMount = onNotesMount,
                            actions = actions(),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun aClosedExchangeOpensAndPeelsAndSaysToAnswerFromAPhoneOnlyWithoutAViewfinder() = runBare {
        val line = "Update or answer from a phone"
        var viewfinder by mutableStateOf(false)
        val torn = mutableListOf<StickerId>()
        val pile = listOf(stickers[0], stickers[1].copy(exchange = ExchangeFace()))
        viewer(
            shown = { pile },
            onTear = {
                torn += it
                true
            },
            actions = { FrontActions(viewfinder = viewfinder) },
        )
        mainClock.advanceTimeBy(2000)
        onNodeWithText(line).assertExists()
        viewfinder = true
        mainClock.advanceTimeBy(2000)
        onNodeWithText(line).assertDoesNotExist()
        viewfinder = false
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-170f, 240f))
        mainClock.advanceTimeBy(2000)
        assertEquals(listOf(StickerId(note(2).id)), torn)
        onNodeWithText(line).assertDoesNotExist()
    }

    @Test
    fun anExchangeIsReportedOnlyInFrontAndAgainWhenItsPhotosCome() = runBare {
        val shown = mutableListOf<StickerId>()
        var pile by mutableStateOf(listOf(stickers[0].copy(exchange = ExchangeFace()), stickers[1]))
        viewer(shown = { pile }, actions = { FrontActions(onExchange = { shown += it }) })
        mainClock.advanceTimeBy(2000)
        assertEquals(emptyList(), shown)
        pile = listOf(stickers[0], stickers[1].copy(exchange = ExchangeFace()))
        mainClock.advanceTimeBy(500)
        assertEquals(listOf(StickerId(note(2).id)), shown)
        pile = listOf(stickers[0], stickers[1].copy(exchange = ExchangeFace(answered = true)))
        mainClock.advanceTimeBy(500)
        assertEquals(List(2) { StickerId(note(2).id) }, shown)
    }

    @Test
    fun onlyTheOwnerOfAClosedExchangeAnswersItAndNobodyDrawsOnAnExchange() {
        val plain = stickers.first()
        val closed = plain.copy(exchange = ExchangeFace())
        val elsewhere = FrontActions(viewfinder = false)
        assertTrue(elsewhere.on(closed))
        assertFalse(elsewhere.on(closed.copy(owner = "Theo")))
        assertFalse(elsewhere.on(plain))
        val drawing = FrontActions(StickBack(taken = false, offered = { true }, onOpen = { _, _, _ -> }))
        assertTrue(drawing.on(plain))
        assertFalse(drawing.on(closed))
    }

    @Test
    fun theOrderTheViewerLeavesIsReportedForTheRow() = runBare {
        val orders = mutableListOf<List<ByteString>>()
        viewer(onOrder = { orders += it })
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(note(1).id, note(2).id), orders.last())
        tapNote("first")
        assertEquals(listOf(note(2).id, note(1).id), orders.last())
    }

    private fun ComposeUiTest.tapNote(text: String) {
        onNodeWithContentDescription(text, substring = true).performTouchInput { click(center) }
        mainClock.advanceTimeBy(2000)
    }

    private fun ComposeUiTest.boundsOf(text: String) = onNodeWithContentDescription(text, substring = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun theOpenSpreadsTheStackIntoALargeFrontAndAGridOfTheRest() = runBare {
        viewer(shown = { many(10) })
        mainClock.advanceTimeBy(2000)
        val front = boundsOf("n10x")
        val cells = (1..9).map { boundsOf("n${it}x") }
        assertTrue(front.width > cells.maxOf { it.width } * 1.8f, "the front is not large: ${front.width} against ${cells.first().width}")
        assertEquals(3, cells.map { (it.center.x / 10f).roundToInt() }.distinct().size, "the rest is not in three columns")
        assertTrue(cells.all { it.bottom < front.top }, "a cell sits beside the front")
    }

    @Test
    fun tappingAGridStickerBringsItToTheFrontAndTheOldFrontReturnsToItsCell() = runBare {
        viewer(shown = { many(10) })
        mainClock.advanceTimeBy(2000)
        val cell = boundsOf("n3x")
        val front = boundsOf("n10x")
        tapNote("n3x")
        topText("n3x")
        assertEquals(front.center.x, boundsOf("n3x").center.x, 1f)
        assertEquals(front.width, boundsOf("n3x").width, 12f)
        assertEquals(cell.center.x, boundsOf("n10x").center.x, 1f)
        assertEquals(cell.width, boundsOf("n10x").width, 12f)
        tapNote("n3x")
        topText("n3x")
    }

    @Test
    fun aDogEarKeepsItsChordShortAndOnlyARoundCornerFoldsDeeperThanThatAllows() {
        val plain = stickerEdge()
        assertTrue(plain.chord(plain.fold) <= 0.171f, "plain chord ${plain.chord(plain.fold)} at ${plain.fold}")
        val bauble = stickerEdge(StickerShape.STICKER_SHAPE_BAUBLE)
        assertEquals(0.028f, bauble.fold, 1e-4f, "the bauble corner is faint")
        assertTrue(bauble.chord(0.012f) > 0.17f, "the bauble would fit the chord, it needs no deeper fold")
    }

    @Test
    fun theNotesAlreadyInTheRowMakeRoomWhileTheNewOneIsStillFlyingNotAfterItLands() = runBare {
        val four = many(4)
        var incoming by mutableStateOf(true)
        var shown by mutableStateOf(four.take(3))
        setContent { Scene { WithRunner { StickerRow(shown, Modifier.offset { IntOffset(100, 100) }, incoming = incoming) } } }
        mainClock.advanceTimeBy(2000)
        val before = (1..3).associateWith { boundsOf("n${it}x") }
        shown = four
        incoming = false
        mainClock.advanceTimeBy(2000)
        (1..3).forEach { assertEquals(before.getValue(it).left, boundsOf("n${it}x").left, 0.5f, "note $it moved after the new one landed") }
    }

    @Test
    fun theRowBuildsTheFoldEdgesOfItsPapersBeforeATap() = runBare {
        val edges = StickerEdges(EmptyCoroutineContext)
        setContent { Scene { WithRunner { StickerRow(stickers, warm = edges::warm) } } }
        waitForIdle()
        assertTrue(stickers.all { edges.built(it.sticker.shape) }, "the row did not warm the fold edges of its shapes")
    }

    @Test
    fun aStickerSwappingWithTheFrontStaysOpaqueAllTheWay() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val ids = (1..10).map { "s$it".encodeUtf8() }
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val notes = ids.map { pile.note(it, 0f) }
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        val tapped = notes[2]
        val oldFront = notes.last()
        assertEquals(1f, pile.alphaOf(tapped), 0.01f)
        pile.order = ids - tapped.id + tapped.id
        scope.launch { pile.regroup() }
        val back = (0 until 60).map {
            mainClock.advanceTimeByFrame()
            assertEquals(1f, pile.alphaOf(tapped), 0.01f, "the tapped sticker faded at frame $it")
            pile.alphaOf(oldFront)
        }
        assertTrue(back.zipWithNext().all { (a, b) -> b <= a + 0.001f }, "the old front did not fade straight to its cell: $back")
    }

    @Test
    fun aRefusedStickerTornAgainAtOnceDoesNotFadeOnTheClockOfTheRefusedTear() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        var attempts = 0
        val ids = (1..3).map { "s$it".encodeUtf8() }
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, canTear = { true }, onTear = { ++attempts > 1 }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val front = ids.map { pile.note(it, 0f) }.last()
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        fun tear() = pile.tearOff(front)
        tear()
        mainClock.advanceTimeBy(100)
        tear()
        assertTrue(front.free, "the second pull did not tear the refused sticker")
        mainClock.advanceTimeBy(200)
        assertEquals(1f, front.alpha.value, "the sticker faded before its own flight had run")
    }

    @Test
    fun aRefusalWhileTheNextNoteRisesDoesNotLeaveItUnderTheRestoredOne() = runBare {
        val answer = CompletableDeferred<Boolean>()
        viewer(onTear = { answer.await() })
        mainClock.advanceTimeBy(2000)
        val cell = boundsOf("first")
        mainClock.autoAdvance = false
        pullTip(Offset(-170f, 240f), settle = false)
        mainClock.advanceTimeBy(80)
        runOnUiThread { answer.complete(false) }
        mainClock.advanceTimeBy(3000)
        topText("top")
        assertEquals(cell, boundsOf("first"), "the next note did not go back to its cell")
    }

    @Test
    fun aTornStickerUnfoldsInFlightAndFliesOffFaceUp() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val ids = (1..3).map { "s$it".encodeUtf8() }
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, canTear = { true }, onTear = { true }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val front = ids.map { pile.note(it, 0f) }.last()
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        pile.tearOff(front)
        assertTrue(front.free, "the pull did not tear the front")
        assertUnfolds(front)
    }

    private fun ComposeUiTest.assertUnfolds(note: PileNote) {
        var fold = note.peel().getDistance()
        assertTrue(fold > 0f, "the torn sticker was never folded")
        repeat(30) {
            mainClock.advanceTimeByFrame()
            val now = note.peel().getDistance()
            assertTrue(now <= fold + 0.5f, "the fold grew from $fold to $now $it frames after the tear")
            fold = now
        }
        assertTrue(fold < 1f, "the torn sticker still flies folded by $fold px")
    }

    @Test
    fun theLastTornStickerGoesOnUnfoldingWhileThePileClosesUnderIt() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val id = "s1".encodeUtf8()
        var listed by mutableStateOf(listOf(id))
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { listed }, canTear = { true }, onTear = { true }, initialOrder = listOf(id)) }
        }
        pile.grid = PileGrid(1280f, 900f, 1f)
        val front = pile.note(id, 0f)
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        pile.tearOff(front)
        assertTrue(front.free, "the pull did not tear the front")
        listed = emptyList()
        scope.launch { pile.close() }
        assertUnfolds(front)
        assertEquals(1f, pile.folded(front), "the close took the torn sticker back to the row")
    }

    @Test
    fun aSlowlyTornStickerIsThrownAtAnEvenPaceInsteadOfJumpingOffScreen() = assertEvenThrow(300f)

    @Test
    fun aFlungStickerIsThrownNoFasterThanTheCap() = assertEvenThrow(20_000f)

    private fun StickerPile.tearOff(note: PileNote, velocity: Offset = Offset.Zero) {
        val touch = touch(tipStage(note))
        drag(touch, Offset(-300f, 0f))
        release(touch, velocity)
    }

    private fun assertEvenThrow(finger: Float) = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val ids = (1..3).map { "s$it".encodeUtf8() }
        setContent {
            scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, canTear = { true }, onTear = { true }, initialOrder = ids) }
        }
        pile.grid = PileGrid(1280f, 900f, 1f)
        val front = ids.map { pile.note(it, 0f) }.last()
        scope.launch { pile.open() }
        mainClock.advanceTimeBy(2000)
        pile.tearOff(front, Offset(-finger, 0f))
        assertTrue(front.free, "the pull did not tear the front")
        val frame = 16f / 1000f
        var last = front.pos.value
        val steps = (1..12).map {
            mainClock.advanceTimeByFrame()
            val now = front.pos.value
            (now - last).getDistance().also { last = now }
        }
        assertTrue(steps.all { it <= 3000f * frame * 1.2f }, "a ${finger.toInt()} px/s tear jumps: $steps")
        assertTrue(steps.all { it >= 1000f / 120f }, "a ${finger.toInt()} px/s tear stalls: $steps")
    }

    @Test
    fun theFrontMovesAheadOfTheBackOnOpenWithAStagger() = runBare {
        mainClock.autoAdvance = false
        viewer(shown = { many(10) })
        repeat(4) { mainClock.advanceTimeByFrame() }
        val row = Offset(328f - 44f, 366f)
        fun gone(text: String) = (boundsOf(text).topLeft - row).getDistance()
        mainClock.advanceTimeBy(100)
        assertTrue(gone("n10x") > gone("n1x") + 20f, "the front did not lead: ${gone("n10x")} against ${gone("n1x")}")
    }

    @Test
    fun theFrontStickerSitsAtTheBottomUnderTheThumbAndTenFitAboveIt() = runBare {
        val grid = PileGrid(390f, 844f, 1f)
        assertEquals(0f..0f, grid.scrollRange(9), "ten stickers do not fit a phone")
        viewer(shown = { many(10) })
        mainClock.advanceTimeBy(2000)
        val front = boundsOf("n10x")
        val screen = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(front.center.y > screen.center.y, "the front sticker is at ${front.center}, in the upper half")
        (1..9).forEach { assertTrue(boundsOf("n${it}x").center.y < front.top, "sticker $it is not above the front one") }
    }

    @Test
    fun theNameStandsAboveTheFrontStickerAndTheButtonsClearTheRestOfThePile() {
        val phone = PileGrid(390f, 844f, 1f)
        assertTrue(phone.nameY + 24f <= phone.front.top, "the name at ${phone.nameY} runs into the sticker at ${phone.front.top}")
        assertTrue(phone.cellCentre(0).y + phone.cellSide / 2f <= phone.nameY, "the name at ${phone.nameY} runs into the row above it")
        val computer = PileGrid(1280f, 900f, 1f, upward = false)
        assertTrue(computer.nameY + 24f <= computer.front.top, "the name at ${computer.nameY} runs into the sticker at ${computer.front.top}")
        val rowTop = computer.cellCentre(0).y - computer.cellSide / 2f
        assertTrue(computer.actionsY + 56f <= rowTop, "the buttons at ${computer.actionsY} run into the row at $rowTop")
    }

    @Test
    fun aRefusedFrontStickerRisesToLeaveRoomForItsButtons() = runBare {
        lateinit var pile: StickerPile
        val ids = listOf("sent".encodeUtf8(), "refused".encodeUtf8())
        setContent {
            val scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, acted = { it == ids[1] }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val raised = pile.grid.actionsY
        pile.order = ids.reversed()
        assertTrue(raised + 64f <= pile.grid.actionsY, "the buttons of a refused sticker are at $raised, a sent one ends at ${pile.grid.actionsY}")
    }

    @Test
    fun aGridTallerThanTheScreenScrollsDownToItsTopRow() = runBare {
        mainClock.autoAdvance = false
        lateinit var pile: StickerPile
        val ids = (1..10).map { "s$it".encodeUtf8() }
        setContent {
            val scope = rememberCoroutineScope()
            val motion = MaterialTheme.motionScheme
            pile = remember { StickerPile(scope, motion, 1f, ids = { ids }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 560f, 1f)
        val end = pile.grid.scrollRange(9).start
        assertTrue(end < 0f, "the short screen has nothing to scroll")
        pile.drag(pile.touch(Offset(2f, 10f)), Offset(0f, 2000f))
        assertEquals(end, pile.scroll.value)
        assertEquals(0f, PileGrid(1280f, 900f, 1f, upward = false).scrollRange(3).endInclusive)
    }

    @Test
    fun aDragOnTheFrontStickerOnlyGivesARubberNudgeAndLeavesTheViewerOpen() = runBare {
        var closed = 0
        viewer(onClose = { closed++ })
        mainClock.advanceTimeBy(2000)
        val rest = boundsOf("top").center
        onNodeWithTag("pile-top").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, 30f)) }
        }
        mainClock.advanceTimeBy(100)
        assertTrue((boundsOf("top").center - rest).getDistance() < 12f, "the front followed the finger")
        onNodeWithTag("pile-top").performTouchInput { up() }
        mainClock.advanceTimeBy(2000)
        assertEquals(rest.y, boundsOf("top").center.y, 1f)
        assertEquals(0, closed)
    }

    private fun many(count: Int) = (1..count).map { StickerUi(note(it, "n${it}x"), "Maya") }

    @Test
    fun theViewerOpensOnTheOrderTheRowKept() = runBare {
        viewer(initialOrder = listOf(note(2).id, note(1).id))
        onNodeWithTag("pile-top").assert(hasAnyDescendant(hasContentDescription("top", substring = true)))
    }

    @Test
    fun aKeptOrderDropsTornNotesAndAppendsNewOnes() {
        val a = note(1).id
        val b = note(2).id
        val c = note(3).id
        assertEquals(listOf(b, a, c), reconcileOrder(listOf(b, a), listOf(a, b, c)))
        assertEquals(listOf(b), reconcileOrder(listOf(c, b, a), listOf(b)))
        assertEquals(listOf(a, b), reconcileOrder(emptyList(), listOf(a, b)))
    }

    @Test
    fun closingLandsOnTheRowSlotWithoutOvershootOrASnap() = runBare {
        viewer()
        mainClock.advanceTimeBy(1500)
        mainClock.autoAdvance = false
        val start = onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.topLeft
        onRoot().performTouchInput { click(Offset(8f, 60f)) }
        val slot = Offset(262f, 366f)
        val path = buildList {
            repeat(150) {
                mainClock.advanceTimeBy(8)
                add(onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.topLeft)
            }
        }
        val heading = (slot - start) / (slot - start).getDistance()
        val past = path.maxOf { (it.x - slot.x) * heading.x + (it.y - slot.y) * heading.y }
        assertTrue(past <= 1f, "overshoots the slot by $past")
        val steps = path.zipWithNext { a, b -> (b - a).getDistance() }
        val settled = path.indexOfFirst { (it - slot).getDistance() < 0.25f }
        assertTrue(settled >= 0, "never reaches the slot")
        assertTrue(steps.drop(settled).none { it > 0.25f }, "moves after reaching the slot")
    }

    @Test
    fun aRefusedNoteAtTheFrontOfTheViewerOffersSendAgainAndDelete() = runComposeUiTest {
        val write = PendingWrite(
            PendingKind.Sticker,
            PendingTarget.Sticker(Sample.friends, StickerId("a".encodeUtf8())),
            PendingState.Failed(ClientError.Limit("too_large", null)),
        )
        val sent = mutableListOf<PendingWrite>()
        val deleted = mutableListOf<PendingWrite>()
        setContent {
            Scene {
                Box(Modifier.fillMaxSize()) {
                    StickerViewer(
                        listOf(stickers.first(), stickers.last().copy(refused = write)),
                        start = 1,
                        rowBounds = Rect(262f, 366f, 328f, 410f),
                        canTear = { false },
                        onTear = { true },
                        onClose = {},
                        actions = FrontActions { RefusedActions(onResend = { sent += it }, onDiscard = { deleted += it }) },
                    )
                }
            }
        }
        mainClock.advanceTimeBy(1500)

        onNodeWithText("Send again").performClick()
        onNodeWithText("Delete").performClick()

        assertEquals(listOf(write), sent)
        assertEquals(listOf(write), deleted)
    }

    @Test
    fun theWordsOfALandedNoteDoNotShiftWhenTheRowTakesOver() = runComposeUiTest {
        val three = stickers + StickerUi(note(3, "sleep!"), "Nika")
        var open by mutableStateOf(true)
        setContent {
            Scene {
                Box(Modifier.fillMaxSize()) {
                    if (open) {
                        StickerViewer(
                            three,
                            start = three.lastIndex,
                            rowBounds = Rect(262f, 366f, 328f, 410f),
                            canTear = { false },
                            onTear = { true },
                            onClose = { open = false },
                        )
                    } else {
                        StickerRow(three, Modifier.offset { IntOffset(240, 366) })
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1500)
        mainClock.autoAdvance = false
        onRoot().performTouchInput { click(Offset(8f, 60f)) }
        var landed: androidx.compose.ui.graphics.PixelMap? = null
        repeat(300) {
            if (!open) return@repeat
            mainClock.advanceTimeByFrame()
            if (open && it > 20) landed = onRoot().captureToImage().toPixelMap()
        }
        assertFalse(open, "the viewer never closed")
        mainClock.advanceTimeByFrame()
        val row = onRoot().captureToImage().toPixelMap()
        val last = assertNotNull(landed)
        val moved = (230 until 340).sumOf { x ->
            (356 until 420).count { y ->
                val p = last[x, y]
                val q = row[x, y]
                maxOf(abs(p.red - q.red), abs(p.green - q.green), abs(p.blue - q.blue)) > 0.12f
            }
        }
        assertTrue(moved <= 4, "the row redraws $moved pixels of the notes the viewer had landed")
    }

    private fun ComposeUiTest.topText(text: String) {
        onNodeWithTag("pile-top").assert(hasAnyDescendant(hasContentDescription(text, substring = true)))
    }

    @Test
    fun theViewerSubcomposesNothingInTheFrameItOpensIn() = runBare {
        mainClock.autoAdvance = false
        val subcomposed = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if ("BoxWithConstraints" in info || "SubcomposeLayout" in info) subcomposed += info.substringBefore(" (")
            }
            override fun traceEventEnd() {}
        })
        try {
            viewer()
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
        } finally {
            Composer.setTracer(null)
        }
        assertTrue(subcomposed.isEmpty(), "the viewer composes through a SubcomposeLayout in layout, inside the tap's frame: $subcomposed")
    }

    @Test
    fun theFrameOfTheTapComposesTheViewerAndNoneOfItsNotes() = runBare {
        mainClock.autoAdvance = false
        var open by mutableStateOf(false)
        var drawn = 0
        viewer(open = { open }, onNotesMount = { drawn++ })
        mainClock.advanceTimeByFrame()
        val runs = composedFrames(6) { if (it == 0) open = true }
        val inTapFrame = listOf("StickerViewer", "StickerNote", "TearCorner").associateWith { runs.count(it, 0) }
        assertEquals(1, inTapFrame.getValue("StickerViewer"), "the viewer did not compose in the tap frame: $inTapFrame")
        assertEquals(0, inTapFrame.getValue("StickerNote") + inTapFrame.getValue("TearCorner"), "the notes composed in the tap frame: $inTapFrame")
        val noteFrames = runs.framesComposing("StickerNote", afterFrame = -1)
        assertTrue(noteFrames.isNotEmpty() && noteFrames.first() in 1..3, "the notes did not follow in the next frames: $noteFrames")
        assertEquals(1, drawn)
    }

    @Test
    fun theOpenAndTheCloseLogTheProgressOfThePile() = runBare {
        val written = mutableListOf<Pair<FrameAction, List<Float>>>()
        FrameMarks.motionLog = MotionLog { action, samples -> written += action to samples.values.copyOf(samples.size).toList() }
        val back = TestBack()
        try {
            viewer(back = back)
            waitForIdle()
            runOnIdle { back.back() }
            waitForIdle()
        } finally {
            FrameMarks.motionLog = null
        }
        val pile = written.filter { it.first == FrameAction.STICKER_PILE }.map { it.second }
        assertEquals(2, pile.size, "the open and the close are not two logged episodes: $written")
        val (open, close) = pile
        assertTrue(open.first() < 0.5f && open.last() == 1f, "the open does not run from the row to rest: $open")
        assertTrue(close.first() > 0.5f && close.last() == 0f, "the close does not run from rest to the row: $close")
    }

    @Test
    fun theFrameThatMountsThePileAlreadyDrawsItOnItsWay() = runComposeUiTest {
        var open by mutableStateOf(false)
        mainClock.autoAdvance = false
        viewer(open = { open })
        mainClock.advanceTimeByFrame()
        fun scrim() = onRoot().captureToImage().toPixelMap()[4, 4].alpha
        assertEquals(0f, scrim())
        open = true
        mainClock.advanceTimeByFrame()
        val mount = scrim()
        mainClock.advanceTimeByFrame()
        val next = scrim()
        assertTrue(mount > 0f, "the frame that mounts the pile draws it at rest")
        assertTrue(next > mount, "the frame after the mount does not move on: $mount then $next")
    }

    @Test
    fun theCardRowDoesNotDimForAFrameBeforeThePileNotesDraw() = runComposeUiTest {
        var open by mutableStateOf(false)
        mainClock.autoAdvance = false
        viewer(open = { open })
        mainClock.advanceTimeByFrame()
        open = true
        mainClock.advanceTimeByFrame()
        val mount = onRoot().captureToImage().toPixelMap()
        assertTrue(mount[4, 4].alpha > 0f, "the tap frame draws no veil at all")
        assertEquals(0f, mount[324, 396].alpha, "the veil dims the card row in the frame before the pile notes cover it")
    }

    @Test
    fun theOpenComposesNoNoteWhileItMoves() = runBare {
        mainClock.autoAdvance = false
        viewer()
        mainClock.advanceTimeByFrame()
        val runs = composedFrames(30) {}
        runs.assertCalm(setOf("StickerViewer", "StickerNote", "TearCorner"), perFrame = 0, afterFrame = 2)
    }

    @Test
    fun theArtOfANoteIsLaidOutOnceAtThePileSizeAndOnlyScaledWhileThePileOpensAndCloses() = runBare {
        mainClock.autoAdvance = false
        val back = TestBack()
        viewer(back = back)
        val art = { onAllNodesWithContentDescription("top", substring = true, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() }
        fun frames() = (1..30).mapNotNull {
            mainClock.advanceTimeByFrame()
            art()?.let { it.size to it.boundsInRoot.width }
        }
        val open = frames()
        runOnIdle { back.back() }
        val close = frames()
        val sizes = (open + close).map { it.first }.distinct()
        assertEquals(1, sizes.size, "the art was laid out at ${sizes.size} sizes: $sizes")
        assertTrue(open.first().second < open.last().second && close.first().second > close.last().second, "the note did not grow and shrink: $open $close")
    }

    @Test
    fun tappingTheBackdropClosesOnce() = runBare {
        var closed = 0
        viewer(onClose = { closed++ })
        onRoot().performTouchInput { click(Offset(8f, 60f)) }
        mainClock.advanceTimeBy(2000)
        assertEquals(1, closed)
    }

    @Test
    fun backClosesThePileOnce() = runBare {
        var closed = 0
        val back = TestBack()
        viewer(onClose = { closed++ }, back = back)
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(2000)
        assertEquals(1, closed)
    }

    @Test
    fun theViewerHasNoDogEarNorTearGestureForWhoMayNotTear() = runBare {
        val torn = mutableListOf<StickerId>()
        viewer(canTear = false, onTear = {
            torn += it
            true
        })
        mainClock.advanceTimeBy(2000)
        pullTip(Offset(-170f, 240f))
        mainClock.advanceTimeBy(2000)
        assertTrue(torn.isEmpty())
        assertEquals(0, felt(Haptic.STICKER_TORN))
        topText("top")
    }

    private fun ComposeUiTest.editor(
        typed: Boolean = false,
        fill: (StickerDraft) -> Unit = {},
        onClose: () -> Unit = {},
        onStick: suspend (Sticker) -> Boolean,
    ): StickerDraft {
        var draft by mutableStateOf<StickerDraft?>(null)
        var target: LayoutCoordinates? = null
        setContent {
            Scene {
                WithRunner {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.size(300.dp, 150.dp).testTag("theo").onGloballyPositioned { target = it })
                        draft?.let { StickerDraftLayers(it, onStick = { _, sticker -> onStick(sticker) }, onClose = onClose) }
                    }
                }
            }
        }
        waitForIdle()
        val made = StickerDraft(Sample.friends, Sample.theo, "Theo", target).also {
            if (typed) it.write("see you") else it.items += StickerItem(ink = it.ink, text = StickerText("see you", 100, 300, 150, -2))
            fill(it)
        }
        draft = made
        waitForIdle()
        return made
    }

    private fun ComposeUiTest.pressStick() {
        onNodeWithText("Stick").performClick()
        mainClock.advanceTimeBy(3000)
    }

    private fun ComposeUiTest.theoCenter() = onNodeWithTag("theo").fetchSemanticsNode().boundsInRoot.center

    @Test
    fun theStickButtonSticksTheSticker() = runBare {
        val stuck = mutableListOf<Sticker>()
        editor {
            stuck += it
            true
        }
        pressStick()
        assertEquals("see you", stuck.single().items.single().text?.text)
        assertEquals(1, felt(Haptic.STICKER_LANDED))
    }

    @Test
    fun textStillBeingTypedIsStuckByTheButton() = runBare {
        val stuck = mutableListOf<Sticker>()
        editor(typed = true) {
            stuck += it
            true
        }
        pressStick()
        assertEquals("see you", stuck.single().items.single().text?.text?.split(Regex("\\s+"))?.joinToString(" ")?.trim())
    }

    @Test
    fun theLandingPressesFromTheLiftToRestWithOneDipAndNoDrift() = runBare {
        var sent = false
        val gate = CompletableDeferred<Unit>()
        editor {
            sent = true
            gate.await()
            true
        }
        mainClock.autoAdvance = false
        onNodeWithText("Stick").performClick()
        class Frame(val centre: Offset, val width: Float, val landed: Boolean)
        val frames = mutableListOf<Frame>()
        repeat(400) {
            if (sent) return@repeat
            mainClock.advanceTimeBy(8)
            val bounds = onAllNodesWithContentDescription("see you").fetchSemanticsNodes().last().boundsInRoot
            frames += Frame(bounds.center, bounds.width, felt(Haptic.STICKER_LANDED) > 0)
        }
        assertTrue(sent, "the press never comes to rest")
        val after = frames.dropWhile { !it.landed }
        assertTrue(after.isNotEmpty(), "no contact")
        val rest = after.last()
        val tilt = Math.toRadians(stickerTilt(0).toDouble())
        val side = NoteSize.value * (abs(cos(tilt)) + abs(sin(tilt))).toFloat()
        assertEquals(side, rest.width, 0.5f, "rests at scale 1")
        val scales = after.map { it.width / rest.width }
        val contactDrift = 0.5f / NoteSize.value
        assertEquals(LAND_LIFT, scales.first(), contactDrift + 0.002f, "lifted at contact")
        assertEquals(0.98f, scales.min(), 0.006f, "one dip under the rest size")
        val dips = scales.zipWithNext().zipWithNext().count { (a, b) -> b.first < a.first && b.first < b.second && b.first < 0.995f }
        assertEquals(1, dips, "one overshoot only")
        val drift = after.maxOf { (it.centre - rest.centre).getDistance() }
        assertTrue(drift < 1f, "drifts $drift dp after contact")
        gate.complete(Unit)
        mainClock.advanceTimeBy(500)
    }

    @Test
    fun theCardMakesRoomWhileTheNoteIsInFlight() = runBare {
        val draft = editor { true }
        onNodeWithText("Stick").performClick()
        mainClock.advanceTimeBy(48)
        assertTrue(draft.flying)
    }

    @Test
    fun aFailedStickKeepsTheDraftForAnotherTry() = runBare {
        val sent = mutableListOf<Sticker>()
        val draft = editor {
            sent += it
            sent.size > 1
        }
        pressStick()
        assertFalse(draft.flying, "the card gives back the room it made")
        assertEquals(1, sent.size)
        onNodeWithContentDescription("see you").assertExists()
        pressStick()
        assertEquals(2, sent.size)
        assertEquals(sent.first(), sent.last())
    }

    @Test
    fun drawingOnThePaperNeverSticks() = runBare {
        val stuck = mutableListOf<Sticker>()
        val draft = editor {
            stuck += it
            true
        }
        val paper = onNodeWithContentDescription("see you").fetchSemanticsNode().boundsInRoot.center
        val target = theoCenter()
        onRoot().performTouchInput { down(paper) }
        mainClock.advanceTimeBy(800)
        onRoot().performTouchInput {
            repeat(12) { i -> moveTo(paper + (target - paper) * ((i + 1) / 12f)) }
            up()
        }
        mainClock.advanceTimeBy(3000)
        assertEquals(emptyList(), stuck)
        assertEquals(2, draft.items.size)
    }

    private fun ComposeUiTest.strokeOnPaper(from: Offset, to: Offset) {
        onNodeWithContentDescription("see you").performTouchInput {
            fun at(f: Offset) = Offset(width * f.x, height * f.y)
            down(at(from))
            repeat(8) { i -> moveTo(at(from + (to - from) * ((i + 1) / 8f))) }
            up()
        }
        waitForIdle()
    }

    private fun StickerDraft.strokes() = items.mapNotNull { it.strokes }.flatMap { checkNotNull(unpackStrokes(it)) }

    @Test
    fun theEraserRemovesAWholeStrokeItCrosses() = runBare {
        val draft = editor(fill = {
            it.addStroke(listOf(GridPoint(100, 200), GridPoint(900, 200)))
            it.addStroke(listOf(GridPoint(100, 800), GridPoint(900, 800)))
        }) { true }
        onNodeWithContentDescription("Eraser").performClick()
        strokeOnPaper(Offset(0.7f, 0.2f), Offset(0.7f, 0.35f))
        assertEquals(listOf(listOf(GridPoint(100, 800), GridPoint(900, 800))), draft.strokes().map { it.points })
        onNodeWithContentDescription("Undo").performClick()
        assertEquals(2, draft.strokes().size)
    }

    @Test
    fun aStrokeReachesTheEdgesOfThePaperPastTheTextInset() = runComposeUiTest {
        val draft = editor { true }
        strokeOnPaper(Offset(0.01f, 0.5f), Offset(0.99f, 0.5f))
        val xs = draft.strokes().single().points.map { it.x }
        assertTrue(xs.first() < -150 && xs.last() > STICKER_GRID + 150, "the stroke stopped at the inset: $xs")
        assertEquals(GridPoint(-STICKER_BLEED, -STICKER_BLEED), Offset.Zero.toGrid(500f))
        assertEquals(GridPoint(STICKER_GRID + STICKER_BLEED, STICKER_GRID + STICKER_BLEED), Offset(500f, 500f).toGrid(500f))
    }

    private fun lobeTip(): Offset {
        val side = 200
        val bitmap = ImageBitmap(side, side)
        val size = Size(side.toFloat(), side.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), size) {
            drawOutline(stickerShape().createOutline(size, LayoutDirection.Ltr, this), Color.White)
        }
        val pixels = bitmap.toPixelMap()
        val margin = 4
        val outer = 0.08f
        fun solid(x: Int, y: Int) = (-margin..margin).all { dx -> (-margin..margin).all { dy -> pixels[x + dx, y + dy].alpha > 0.99f } }
        val tip = (margin until side - margin).flatMap { x -> (margin until side - margin).map { y -> x to y } }.first { (x, y) ->
            val fx = x / side.toFloat()
            val fy = y / side.toFloat()
            (fx < outer || fx > 1 - outer || fy < outer || fy > 1 - outer) && solid(x, y)
        }
        return Offset(tip.first / side.toFloat(), tip.second / side.toFloat())
    }

    @Test
    fun aStrokeStartedOnALobeOutsideTheInnerSquareKeepsItsPointsAndIsDrawnThere() = runComposeUiTest {
        val draft = editor { true }
        val tip = lobeTip()
        val paper = onNodeWithContentDescription("see you")
        val before = paper.captureToImage().toPixelMap()

        strokeOnPaper(tip, Offset(0.5f, 0.5f))

        val strokes = draft.strokes()
        val first = strokes.single().points.first()
        fun grid(fraction: Float) = ((fraction - STICKER_INSET) / (1 - 2 * STICKER_INSET) * STICKER_GRID).roundToInt()
        val expected = GridPoint(grid(tip.x), grid(tip.y))
        assertTrue(expected.x !in 0..STICKER_GRID || expected.y !in 0..STICKER_GRID, "the lobe tip $tip is inside the inner square")
        assertTrue(abs(first.x - expected.x) <= 20 && abs(first.y - expected.y) <= 20, "the stroke starts at $first, the finger was at $expected")
        assertEquals(strokes, unpackStrokes(packStrokes(strokes)))

        val after = paper.captureToImage().toPixelMap()
        val at = IntOffset((tip.x * after.width).roundToInt(), (tip.y * after.height).roundToInt())
        assertNotEquals(before[at.x, at.y], after[at.x, at.y], "nothing is drawn on the lobe at $at")
    }

    @Test
    fun theWidthPopupStaysOpenAfterADragOrATapOnItsEdge() = runBare {
        editor { true }
        mainClock.advanceTimeBy(1000)
        val button = onNode(hasContentDescription("Line width") and hasClickAction())
        button.performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag(WIDTH_TAG).performTouchInput { swipeUp() }
        mainClock.advanceTimeBy(500)
        onNodeWithTag(WIDTH_TAG).performTouchInput { click(Offset(-5f, centerY)) }
        mainClock.advanceTimeBy(500)
        onNodeWithTag(WIDTH_TAG).assertExists()
        button.performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag(WIDTH_TAG).assertDoesNotExist()
    }

    @Test
    fun eachStrokeKeepsTheMarkerWidthItWasDrawnWith() = runBare {
        val draft = editor { true }
        slideWidth(pastEnd = -1f)
        strokeOnPaper(Offset(0.2f, 0.6f), Offset(0.8f, 0.6f))
        slideWidth(pastEnd = 1f)
        strokeOnPaper(Offset(0.2f, 0.8f), Offset(0.8f, 0.8f))
        assertEquals(listOf(widthAt(1f), widthAt(0f)), draft.strokes().map { it.width })
    }

    private fun ComposeUiTest.slideWidth(pastEnd: Float) {
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        val button = onNode(hasContentDescription("Line width") and hasClickAction())
        button.performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag(WIDTH_TAG).performTouchInput { swipe(center, center + Offset(0f, pastEnd * height)) }
        button.performClick()
        mainClock.advanceTimeBy(500)
    }
}
