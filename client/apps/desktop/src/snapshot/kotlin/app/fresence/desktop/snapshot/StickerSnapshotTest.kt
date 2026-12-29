package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.onlyTheo
import app.fresence.desktop.pileRoom
import app.fresence.desktop.roomsHome
import app.fresence.desktop.stickerId
import app.fresence.desktop.theoStack
import app.fresence.desktop.withSticker
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.GridPoint
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.StickerId
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.ui.room.sticker.MarkerWidths
import app.fresence.ui.room.sticker.PHONE_FIELD_TAG
import app.fresence.ui.room.sticker.PLACE_PAPER_TAG
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerTool
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.season.Season
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.CoroutineScope
import org.junit.Rule
import kotlin.random.Random
import kotlin.test.Test

private const val COMPUTER_WIDTH = 1100
private const val COMPUTER_HEIGHT = 700
private const val PLACE_WIDTH = 720
private const val PLACE_HEIGHT = 480
private const val PHONE_WIDTH = 360
private const val NARROW_WIDTH = 320
private val Keyboard = 270.dp
private const val PHONE_HEIGHT = 760
private const val FULL_STACK = 10
private const val PENDING_SEED = 90
private val DynamicSeed = Color(0xFF00897B)
private const val SHAPED = "seasonal-look#seasonal-sticker-shapes-outlive-the-season/season-ends"

@OptIn(ExperimentalTestApi::class)
class StickerSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()
    private val phonePlatform = object : Platform by platform {
        override val hasHover = false
    }

    @Test
    @Snapshot("stickers#notes-in-a-row-on-the-card/one-sticker")
    fun oneSticker() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(1) })

    @Test
    @Snapshot("stickers#notes-in-a-row-on-the-card/one-sticker")
    fun oneStickerLight() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(1) }, dark = false)

    @Test
    @Snapshot("stickers#curl-to-tear/author-tears")
    fun threeStickers() = phone(roomsHome(Sample.friends) { it.onlyTheo() })

    @Test
    @Snapshot("stickers#curl-to-tear/author-tears")
    fun threeStickersLight() = phone(roomsHome(Sample.friends) { it.onlyTheo() }, dark = false)

    @Test
    @Snapshot("stickers#curl-to-tear/author-tears")
    fun threeStickersDynamic() = phone(roomsHome(Sample.friends) { it.onlyTheo() }, dark = true, dynamic = true)

    @Test
    @Snapshot("stickers#curl-to-tear/author-tears")
    fun threeStickersDynamicLight() = phone(roomsHome(Sample.friends) { it.onlyTheo() }, dark = false, dynamic = true)

    @Test
    @Snapshot("stickers#notes-in-a-row-on-the-card/full-stack")
    fun tenStickers() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(FULL_STACK) })

    @Test
    @Snapshot("stickers#notes-in-a-row-on-the-card/full-stack")
    fun tenStickersLight() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(FULL_STACK) }, dark = false)

    @Test
    @Snapshot("stickers#curl-to-tear/owner-tears")
    fun ownCard() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(0) })

    @Test
    @Snapshot("stickers#a-sticker-is-a-room-feed-op-of-its-author/author-offline")
    fun pendingCopy() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(1).pendingOnTheo() })

    @Test
    @Snapshot("stickers#a-sticker-is-a-room-feed-op-of-its-author/author-offline")
    fun notSentCopy() = phone(roomsHome(Sample.friends) { it.onlyTheo().theoStack(1).notSentOnTheo() })

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun viewer() = pile(3)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileOne() = pile(1)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileOneLight() = pile(1, dark = false)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileThree() = pile(3)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileThreeLight() = pile(3, dark = false)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileTen() = pile(FULL_STACK)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileTenLight() = pile(FULL_STACK, dark = false)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileThreeDynamic() = pile(3, dark = true, dynamic = true)

    @Test
    @Snapshot("stickers#sticker-viewer/open-a-sticker")
    fun pileThreeDynamicLight() = pile(3, dark = false, dynamic = true)

    @Test
    @Snapshot("stickers#play-with-the-pile/scatter")
    fun pileScattered() = pile(FULL_STACK, scattered = true)

    @Test
    @Snapshot("stickers#play-with-the-pile/scatter")
    fun pileScatteredLight() = pile(FULL_STACK, dark = false, scattered = true)

    private fun pile(count: Int, dark: Boolean = true, dynamic: Boolean = false, scattered: Boolean = false) = rule.still().screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark,
        make = roomsHome(Sample.friends) { it.pileRoom().theoStack(count) },
        scheme = schemeOf(dark, dynamic),
        act = {
            onAllNodesWithText("Maya").onLast().performScrollTo()
            onAllNodesWithContentDescription(if (count == 3) "sleep!" else "gg", substring = true).onLast().performScrollTo().performClick()
            mainClock.advanceTimeBy(2000)
            if (scattered) {
                onAllNodes(isRoot()).onLast().performTouchInput { down(Offset(4f, 4f)) }
                mainClock.advanceTimeBy(700)
                onAllNodes(isRoot()).onLast().performTouchInput { up() }
                mainClock.advanceTimeBy(2000)
            }
        },
        check = TextsLaidOut,
    ) { home -> RoomsScreen(home.rooms, phonePlatform, {}, {}, home.status, {}, {}) }

    @Test
    @Snapshot("stickers#stick-back/sticker-on-the-own-card")
    fun backOffered() = back(dark = true) {}

    @Test
    @Snapshot("stickers#stick-back/sticker-on-the-own-card")
    fun backOfferedLight() = back(dark = false) {}

    @Test
    @Snapshot("stickers#stick-back/drawing-over")
    fun backDrawn() = back(dark = true) { drawsOver() }

    @Test
    @Snapshot("stickers#stick-back/drawing-over")
    fun backDrawnLight() = back(dark = false) { drawsOver() }

    @Test
    @Snapshot("stickers#stick-back/sticker-on-the-own-card")
    fun backOfferedOnAComputer() = backOnAComputer {}

    @Test
    @Snapshot("stickers#stick-back/drawing-over")
    fun backDrawnOnAComputer() = backOnAComputer { drawsOver(PLACE_PAPER_TAG) }

    private fun backOnAComputer(act: ComposeUiTest.() -> Unit) = rule.still().screen(
        COMPUTER_WIDTH,
        COMPUTER_HEIGHT,
        dark = true,
        make = roomsHome(Sample.friends),
        act = {
            onAllNodesWithContentDescription("lunch?", substring = true).onFirst().performScrollTo().performClick()
            mainClock.advanceTimeBy(2000)
            act()
        },
    ) { home -> RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}) }

    private fun ComposeUiTest.drawsOver(paper: String = "sticker-canvas") {
        onNodeWithText("Draw on it").performClick()
        mainClock.advanceTimeBy(2000)
        onNodeWithTag(paper).performTouchInput { swipe(Offset(width * 0.25f, height * 0.75f), Offset(width * 0.75f, height * 0.8f)) }
        mainClock.advanceTimeBy(1000)
    }

    private fun back(dark: Boolean, act: ComposeUiTest.() -> Unit) = rule.still().screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark,
        make = roomsHome(Sample.friends),
        act = {
            onAllNodesWithContentDescription("lunch?", substring = true).onFirst().performScrollTo().performClick()
            mainClock.advanceTimeBy(2000)
            act()
        },
    ) { home -> RoomsScreen(home.rooms, phonePlatform, {}, {}, home.status, {}, {}) }

    @Test
    @Snapshot("stickers#entry-from-the-hold-menu/card-with-stickers")
    fun holdMenuOnACardWithStickers() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = roomsHome(Sample.friends) { it.onlyTheo() }, act = {
        onAllNodesWithText("Theo")[0].holdWithMouse()
        mainClock.advanceTimeBy(1000)
    }, pointerHeld = true, check = TextsLaidOut) { home -> RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {}) }

    @Test
    @Snapshot(SHAPED)
    fun shapedStickersOnACard() = shaped(dark = true)

    @Test
    @Snapshot(SHAPED)
    fun shapedStickersOnACardLight() = shaped(dark = false)

    private fun shaped(dark: Boolean) = phone(roomsHome(Sample.friends) { it.onlyTheo().shapedOnTheo() }, dark = dark)

    private fun AppModel.shapedOnTheo(): AppModel {
        val shapes = Season.NEW_YEAR.shapes
        val entries = feed.getValue(Sample.friends)
        var next = 0
        val marked = entries.map { entry ->
            val note = entry.content.note
            val sticker = note?.sticker
            if (note == null || sticker == null || note.target != Sample.theo.bytes) {
                entry
            } else {
                entry.copy(content = entry.content.copy(note = note.copy(sticker = sticker.copy(shape = shapes[next++ % shapes.size]))))
            }
        }
        return copy(feed = feed + (Sample.friends to marked))
    }

    @Test
    @Snapshot("stickers#sticker-editor/empty-editor")
    fun editorEmpty() = editor(dark = true, tool = StickerTool.TEXT) {}

    @Test
    @Snapshot("stickers#sticker-editor/empty-editor")
    fun editorEmptyLight() = editor(dark = false, tool = StickerTool.TEXT) {}

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorDrawn() = editor(dark = true, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorDrawnLight() = editor(dark = false, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorTyping() = editor(dark = false, tool = StickerTool.TEXT) {
        sketched(it)
        check(it.write("see you at eight by the corner cafe, bring the book"))
    }

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorEraser() = editor(dark = true) {
        drawn(it)
        it.tool = StickerTool.ERASER
    }

    @Test
    @Snapshot("stickers#sticker-format/editor-budget")
    fun editorFull() = editor(dark = true, fill = ::filled)

    @Test
    @Snapshot("stickers#sticker-format/editor-budget")
    fun editorFullLight() = editor(dark = false, fill = ::filled)

    private fun drawn(draft: StickerDraft) {
        sketched(draft)
        draft.items += StickerItem(ink = draft.ink, text = StickerText("see you at 8?", 150, 700, 150, 2))
    }

    private fun sketched(draft: StickerDraft) {
        draft.ink = Ink.INK_BLUE
        draft.width = MarkerWidths[2]
        draft.addStroke(
            listOf(
                GridPoint(170, 470),
                GridPoint(220, 270),
                GridPoint(390, 190),
                GridPoint(550, 300),
                GridPoint(690, 190),
                GridPoint(850, 260),
                GridPoint(820, 440),
            ),
        )
        draft.ink = Ink.INK_BLACK
        draft.width = MarkerWidths[1]
        draft.addStroke(listOf(GridPoint(260, 520), GridPoint(370, 620), GridPoint(530, 640), GridPoint(680, 560)))
    }

    private fun filled(draft: StickerDraft) {
        draft.items += StickerItem(ink = draft.ink, text = StickerText("see you at 8?", 80, 120, 150, -2))
        val random = Random(SnapshotSeed)
        var at = GridPoint(500, 500)
        fun step(v: Int) = (v + random.nextInt(-90, 91)).coerceIn(0, 1000)
        var fits = true
        while (fits) fits = draft.addStroke(List(24) { GridPoint(step(at.x), step(at.y)).also { at = it } })
    }

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorDrawnDynamic() = editor(dark = true, dynamic = true, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorDrawnDynamicLight() = editor(dark = false, dynamic = true, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorBlueBurst() = editor(dark = true, dynamic = true, paper = Paper.PAPER_BLUE, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorGreenArch() = editor(dark = true, dynamic = true, paper = Paper.PAPER_GREEN, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorPinkClover() = editor(dark = false, paper = Paper.PAPER_PINK, fill = ::drawn)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorWritten() = written(dark = true, "coffee at eight?")

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorWrittenLight() = written(dark = false, "coffee at eight?")

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorWrittenLong() = written(dark = true, "the last tram leaves at half past eleven, take the blue umbrella with you")

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorWrittenNarrow() = written(dark = true, "coffee at eight?", width = NARROW_WIDTH)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorPicked() = written(dark = true, "coffee at eight?", ::turned)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorPickedLight() = written(dark = false, "coffee at eight?", ::turned)

    @Test
    @Snapshot("stickers#sticker-editor/drawn-sticker")
    fun editorDrawnNarrow() = editor(dark = true, width = NARROW_WIDTH, fill = ::drawn)

    private fun turned(draft: StickerDraft) {
        draft.carryWords()?.run {
            to(start.transformed(start.centre, Offset(0f, 60f), turn = 20f, zoom = 1.2f))
            end(cancelled = false)
        }
        draft.words.picked = true
    }

    private fun written(dark: Boolean, text: String, then: (StickerDraft) -> Unit = {}, width: Int = PHONE_WIDTH) =
        editor(dark, width = width, tool = StickerTool.TEXT, paper = Paper.PAPER_BLUE) { draft ->
            draft.write(text)
            then(draft)
        }

    private fun editor(
        dark: Boolean,
        dynamic: Boolean = false,
        paper: Paper = Paper.PAPER_YELLOW,
        width: Int = PHONE_WIDTH,
        tool: StickerTool = StickerTool.PEN,
        fill: (StickerDraft) -> Unit,
    ) = rule.screen(
        width,
        PHONE_HEIGHT,
        dark,
        make = roomsHome(Sample.friends) { it.onlyTheo() },
        scheme = schemeOf(dark, dynamic),
        check = if (width == NARROW_WIDTH) ({}) else TextsLaidOut,
        act = { if (tool == StickerTool.TEXT) onNodeWithTag(PHONE_FIELD_TAG).requestFocus() },
    ) { home ->
        val layout = rememberWordsLayout()
        val draft = remember {
            StickerDraft(Sample.friends, Sample.theo, "Theo", roomName = "Friends", tool = tool).also {
                it.paper = paper
                it.words.layout = layout
            }.also(fill)
        }
        Box(Modifier.fillMaxSize()) {
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
            Box(Modifier.fillMaxSize().padding(bottom = if (tool == StickerTool.TEXT) Keyboard else 0.dp)) {
                StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = {})
            }
        }
    }

    @Test
    @Snapshot("stickers#sticker-placed-on-the-card-with-a-mouse/a-long-text")
    fun placeWrittenLong() = placed("the last tram leaves at half past eleven, take the blue umbrella with you")

    @Test
    @Snapshot("stickers#sticker-placed-on-the-card-with-a-mouse/a-long-text")
    fun placePicked() = placed("coffee at eight?\n", dark = false)

    private fun placed(text: String, dark: Boolean = true) = rule.screen(
        PLACE_WIDTH,
        PLACE_HEIGHT,
        dark,
        make = roomsHome(Sample.friends) { it.onlyTheo() },
        check = TextsLaidOut,
        act = {
            onNodeWithTag("sticker-place-field").performTextInput(text.trim())
            if (text.endsWith("\n")) onNodeWithTag("sticker-place-field").performImeAction()
        },
    ) { home ->
        val draft = remember { StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = true) }
        Box(Modifier.fillMaxSize()) {
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
            StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = {})
        }
    }

    private fun schemeOf(dark: Boolean, dynamic: Boolean): ColorScheme? = if (dynamic) dynamicColorScheme(seedColor = DynamicSeed, isDark = dark) else null

    private fun phone(make: (CoroutineScope) -> RoomsHomeHolders, dark: Boolean = true, dynamic: Boolean = false) =
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark, make = make, scheme = schemeOf(dark, dynamic), check = TextsLaidOut) { home ->
            RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
        }

    private fun AppModel.notSentOnTheo(): AppModel {
        val queued = pendingOnTheo()
        val id = StickerId(stickerId(PENDING_SEED))
        val stuck = PendingWrite(PendingKind.Sticker, PendingTarget.Sticker(Sample.friends, id), PendingState.Failed(ClientError.UpgradeRequired("99.0.0")))
        return queued.copy(pending = queued.pending + stuck)
    }

    private fun AppModel.pendingOnTheo(): AppModel {
        val entries = feed.getValue(Sample.friends)
        val sample = entries.first { it.content.note?.target == Sample.theo.bytes }
        val sent = Sticker(
            id = stickerId(PENDING_SEED),
            made_at = sample.content.note?.sticker?.made_at,
            paper = Paper.PAPER_PINK,
            items = listOf(StickerItem(ink = Ink.INK_RED, text = StickerText("on my way", 100, 380, 170, -3))),
        )
        val queued = sample.copy(author = Sample.me, pending = true).withSticker(sent.id, seq = 0, sticker = sent)
        return copy(feed = feed + (Sample.friends to entries + queued))
    }
}
