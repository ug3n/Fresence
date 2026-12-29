@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toRect
import app.fresence.card.media.MediaStageRig
import app.fresence.card.media.ScreenBackdrop
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_FIGURE
import app.fresence.card.media.VIEWER_HEADER
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_PANEL
import app.fresence.card.media.headerShade
import app.fresence.card.media.without
import app.fresence.card.media.withoutHeaderShade
import app.fresence.media.ViewerPhase
import app.fresence.ui.app.inUiModules
import app.fresence.ui.editor.height
import app.fresence.uikit.ColorMatch
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.MotionLog
import app.fresence.uikit.boundsOf
import app.fresence.uikit.captureToImage
import app.fresence.uikit.captureWindowLayers
import app.fresence.uikit.ghostProblem
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.traceFrames
import java.util.TreeMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

internal enum class FlightEntry { TILE, PILL }

internal enum class FlightExit { BACK, CLOSE_BUTTON, DRAG, SWIPE }

internal data class Flight(val entry: FlightEntry, val exit: FlightExit) {
    val name get() = "$entry/$exit"
}

internal object MediaFlights {
    val all = FlightEntry.entries.flatMap { entry -> FlightExit.entries.map { Flight(entry, it) } }

    val sources = mapOf(
        "CardGrid.kt" to setOf(FlightEntry.TILE),
        "Tiles.kt" to setOf(FlightEntry.TILE),
        "TilelessViewer.kt" to setOf(FlightEntry.PILL),
        "PostLayer.kt" to setOf(FlightEntry.TILE),
    )

    val startingCalls = listOf(
        Regex("""(?<!fun )\brememberSeriesViewer\("""),
        Regex("""(?<!fun )\brememberMediaViewing\("""),
        Regex("""(?<!fun )\bOpensFullScreen\("""),
    )
}

@OptIn(ExperimentalTestApi::class)
class MediaFlightMatrixTest : MediaFlightRig() {
    @Test
    fun everyFileThatStartsAMediaFlightIsRegisteredWithItsEntryKind() {
        val files = inUiModules("src/commonMain/kotlin/app/fresence").flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }
        val starting = files.filter { file ->
            file.readText().let { text -> MediaFlights.startingCalls.any { it.containsMatchIn(text) } }
        }.map { it.name }.toSortedSet()
        assertEquals(
            MediaFlights.sources.keys.toSortedSet(),
            starting,
            "a new file starts a media flight: register its entry kind in MediaFlights.sources so the flight matrix flies it, or drop the stale entry",
        )
        assertEquals(FlightEntry.entries.toSet(), MediaFlights.sources.values.flatten().toSet(), "an entry kind no source starts")
    }

    @Test
    fun theMatrixFliesEveryEntryKindOutOfEveryExit() {
        assertEquals(FlightEntry.entries.size * FlightExit.entries.size, MediaFlights.all.size)
    }

    @Test
    fun everyTileFlightOpensAndClosesWithoutAPopAndRestsWhereItStarted() = flyAll(FlightEntry.TILE)

    @Test
    fun noNeighbourPageShowsOverTheCardWhenAPageMovesDuringTheOpenFlightOrTheCloseFollowsASwipe() {
        assertEquals(emptyList<String>(), flyPageMoves())
    }

    @Test
    fun thePageLeftShowsNothingOverTheCardWhenBackLandsInTheFrameAStepStartsAndPagesHaveMixedAspects() {
        val tall = IntSize(SHORT_SIDE, LONG_SIDE)
        val wide = IntSize(LONG_SIDE, SHORT_SIDE)
        val problems = listOf(tall, wide).flatMap { shown ->
            val beside = if (shown == tall) wide else tall
            photoSizes = PhotoColors.indices.map { if ((PhotoColors.size - 1 - it) % 2 == 0) shown else beside }
            flyPageMoves().map { "shown $shown, beside $beside: $it" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    private companion object {
        const val LONG_SIDE = 400
        const val SHORT_SIDE = 220
    }
}

@OptIn(ExperimentalTestApi::class)
class MediaFlightPillMatrixTest : MediaFlightRig() {
    @Test
    fun everyPillFlightOpensAndClosesWithoutAPopAndRestsWhereItStarted() = flyAll(FlightEntry.PILL)
}

@OptIn(ExperimentalTestApi::class)
abstract class MediaFlightRig : MediaStageRig() {
    internal fun flyAll(entry: FlightEntry) {
        val problems = MediaFlights.all.filter { it.entry == entry }.flatMap { fly(it) }
        assertEquals(emptyList<String>(), problems.filterNot { problem -> KnownFlightBugs.keys.any { problem.startsWith(it) } }, "flights of $entry")
        val gone = KnownFlightBugs.keys.filter { it.startsWith("$entry/") && problems.none { problem -> problem.startsWith(it) } }
        assertEquals(emptyList<String>(), gone, "a known flight bug no longer reproduces, remove it from KnownFlightBugs")
    }

    internal fun flyPageMoves(): List<String> = fly("TILE page moves") { pageMoves() }

    private fun ComposeUiTest.pageMoves(): List<String> {
        openSeries()
        repeat(SETTLE_FRAMES) { frame() }
        stage = "close for the card"
        flyFrames("close for the card") { if (it == 0) pressBack() }
        repeat(SETTLE_FRAMES) { frame() }
        restsAsTheCard(FlightEntry.TILE)
        val problems = mutableListOf<String>()
        stage = "swipe during the open flight"
        for (later in listOf(true, false)) {
            val label = "TILE open, page swiped ${if (later) "later" else "earlier"} at frame $SWIPE_DURING_OPEN"
            flyFrames(label) { frame ->
                if (frame == 0) onNodeWithContentDescription(PHOTO_TILE).performTouchInput { click() }
                swipeStep(frame - SWIPE_DURING_OPEN, later)
            }
            repeat(SETTLE_FRAMES) { frame() }
            stage = "close after the swipe"
            flyFrames("$label, closed") { if (it == 0) pressBack() }
            repeat(SETTLE_FRAMES) { frame() }
        }
        for (exit in FlightExit.entries) {
            stage = "$exit right after a swipe"
            reopen()
            repeat(SETTLE_FRAMES) { frame() }
            val pager = checkNotNull(screen?.shown?.pager) { "the viewer is not shown" }
            val later = pager.currentPage < pager.pageCount - 1 && (pager.currentPage == 0 || exit.ordinal % 2 == 0)
            val label = "TILE $exit right after a swipe ${if (later) "later" else "earlier"} from page ${pager.currentPage}"
            val close = exitDrive(exit)
            flyFrames(label) { frame ->
                swipeStep(frame, later)
                close(frame - SWIPE_STEPS - 2)
            }
            repeat(SETTLE_FRAMES) { frame() }
        }
        for (next in listOf(true, false)) {
            stage = "back in the frame a step ${if (next) "on" else "back"} starts"
            reopen()
            repeat(SETTLE_FRAMES) { frame() }
            val pager = checkNotNull(screen?.shown?.pager) { "the viewer is not shown" }
            val on = if (next) pager.currentPage < pager.pageCount - 1 else pager.currentPage == 0
            flyFrames("TILE back in the frame a step ${if (on) "on" else "back"} from page ${pager.currentPage} starts") { frame ->
                if (frame == 0) {
                    step(on)
                    pressBack()
                }
            }
            repeat(SETTLE_FRAMES) { frame() }
        }
        return problems + ghostProblems()
    }

    private fun ComposeUiTest.step(on: Boolean) {
        val stage = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions), useUnmergedTree = true).fetchSemanticsNode()
        stage.config[SemanticsActions.CustomActions].first { it.label == if (on) "Next" else "Previous" }.action()
    }

    private fun ComposeUiTest.swipeStep(step: Int, later: Boolean) {
        val at = Offset(PhoneWindow.width / 2, PhoneWindow.height * GRAB_AT)
        val sign = if (later) -1f else 1f
        when (step) {
            0 -> onRoot().performTouchInput { down(at) }
            in 1..SWIPE_STEPS -> onRoot().performTouchInput { moveTo(at + Offset(sign * SWIPE_PX * step, 0f)) }
            SWIPE_STEPS + 1 -> onRoot().performTouchInput { up() }
        }
    }

    private var stage = "setup"

    private fun fly(flight: Flight): List<String> = fly(flight.name) { flyThrough(flight) }

    private fun fly(name: String, run: ComposeUiTest.() -> List<String>): List<String> {
        screen = null
        flown.clear()
        ghosts.clear()
        card = null
        phases.clear()
        pillOpen = false
        places.clear()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) {
                for (i in 0 until samples.size) samples.drawn[i]?.let { places[samples.frameNanos[i] / NANOS_PER_MS - PLACE_FRAME_MS] = it }
            }
        }
        val problems = mutableListOf<String>()
        try {
            runSkikoComposeUiTest(PhoneWindow, testTimeout = 5.minutes) {
                now = { mainClock.currentTime }
                try {
                    problems += run()
                } catch (broken: AssertionError) {
                    problems += "$name stopped at $stage: ${broken.message?.take(MESSAGE_CUT)}"
                }
            }
        } finally {
            FrameMarks.motionLog = null
        }
        return problems
    }

    private fun ComposeUiTest.flyThrough(flight: Flight): List<String> {
        val problems = mutableListOf<String>()
        val name = flight.name
        val startsOpen = flight.entry != FlightEntry.PILL
        when (flight.entry) {
            FlightEntry.TILE -> openSeries()
            FlightEntry.PILL -> openPill(open = false)
        }
        repeat(SETTLE_FRAMES) { frame() }
        var closedAtStart = restPhoto().takeUnless { startsOpen }
        if (!startsOpen) restsAsTheCard(flight.entry)
        stage = "cold open"
        if (!startsOpen) problems += flyOpen("$name cold open", flight.entry)
        val openedFirst = restPhoto()
        stage = "close"
        problems += flyClose(flight)
        if (startsOpen) restsAsTheCard(flight.entry)
        val closedAfter = restPhoto()
        if (startsOpen) closedAtStart = closedAfter
        if (!sameRest(closedAtStart, closedAfter)) {
            problems +=
                "$name close ended with the picture at $closedAfter, the start state of the open flight is $closedAtStart"
        }
        stage = "reopen"
        problems += flyOpen("$name reopen", flight.entry)
        val openedAgain = restPhoto()
        if (!sameRest(openedFirst, openedAgain)) problems += "$name reopen ended with the picture at $openedAgain, the first open ended at $openedFirst"
        if (startsOpen) {
            stage = "second close"
            problems += flyClose(flight)
            val closedTwice = restPhoto()
            if (!sameRest(closedAtStart, closedTwice)) {
                problems +=
                    "$name second close ended with the picture at $closedTwice, the first close ended at $closedAtStart"
            }
        }
        return problems + ghostProblems()
    }

    private fun ComposeUiTest.flyOpen(label: String, entry: FlightEntry): List<String> {
        val trace = flyFrames(label) {
            if (it == 0) {
                when (entry) {
                    FlightEntry.TILE -> onNodeWithContentDescription(PHOTO_TILE).performTouchInput { click() }
                    FlightEntry.PILL -> pillOpen = true
                }
            }
        }
        repeat(SETTLE_FRAMES) { frame() }
        val problems = trace.problems(label, retreats = false).toMutableList()
        if (phases.last() !is ViewerPhase.Open) problems += "$label ended in ${phases.last()}"
        return problems
    }

    private fun ComposeUiTest.flyClose(flight: Flight): List<String> {
        val label = "${flight.name} close"
        val trace = flyFrames(label, exitDrive(flight.exit))
        repeat(SETTLE_FRAMES) { frame() }
        val problems = trace.problems(label, retreats = flight.exit == FlightExit.BACK || flight.exit == FlightExit.CLOSE_BUTTON).toMutableList()
        val closed = if (flight.entry == FlightEntry.TILE) phases.last() is ViewerPhase.Closed else checkNotNull(screen).opened.isEmpty()
        if (!closed) problems += "$label left the viewer open: ${phases.last()}"
        return problems
    }

    private class Flown(val label: String, val trace: FrameTrace, val times: List<Long>)

    private val flown = mutableListOf<Flown>()
    private val places = TreeMap<Long, Rect>()
    private var card: PixelMap? = null
    private var tile: Rect? = null

    private fun ComposeUiTest.flyFrames(label: String, drive: (Int) -> Unit): FrameTrace {
        judgeFlown()
        val times = mutableListOf<Long>()
        val trace = traceFrames(FLIGHT_FRAMES, pixels = true, tags = ChromeTags, probes = mapOf(SHADES to { screen?.headerShade ?: 0f })) {
            times += mainClock.currentTime
            drive(it)
        }
        times += mainClock.currentTime
        val rows = trace.bounds.getValue(VIEWER_DOTS)
        trace.bounds["photo"] = trace.images.mapIndexed { i, image -> image.without(rows[i]).photoBounds() }.toMutableList()
        flown += Flown(label, trace, times)
        return trace
    }

    private fun ComposeUiTest.restsAsTheCard(entry: FlightEntry) {
        card = captureWindowLayers()
        tile = when (entry) {
            FlightEntry.TILE -> onAllNodes(SlotCell, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
            FlightEntry.PILL -> PILL
        }
    }

    private val ghosts = mutableListOf<String>()

    private fun judgeFlown() {
        val rest = card ?: return
        for (flight in flown) {
            var judged = 0
            val faults = flight.trace.images.indices.mapNotNull { i ->
                val time = flight.times[i]
                val page = places.floorEntry(time)?.takeIf { time - it.key < PLACE_HOLD_MS }?.value ?: return@mapNotNull null
                judged++
                val chrome = ChromeTags.mapNotNull { flight.trace.bounds.getValue(it)[i] }
                val lit = flight.trace.images[i].withoutHeaderShade(flight.trace.series.getValue(SHADES)[i], flight.trace.density)
                ghostProblem("${flight.label} frame $i", rest, lit, listOfNotNull(page, tile) + chrome, ScreenBackdrop)
            }
            if (judged < MIN_JUDGED_FRAMES) {
                ghosts += "${flight.label}: only $judged frames of the flight had a place to judge a ghost by"
            } else {
                ghosts += faults.take(GHOSTS_REPORTED)
            }
        }
        flown.clear()
    }

    private fun ghostProblems(): List<String> {
        judgeFlown()
        return if (card == null) listOf("no frame of the card at rest was taken") else ghosts.toList()
    }

    private fun ComposeUiTest.exitDrive(exit: FlightExit): (Int) -> Unit {
        val at = Offset(PhoneWindow.width / 2, PhoneWindow.height * GRAB_AT)
        return { frame ->
            when (exit) {
                FlightExit.BACK -> if (frame == 0) pressBack()
                FlightExit.CLOSE_BUTTON -> if (frame == 0) onNodeWithTag(VIEWER_CLOSE).performTouchInput { click() }
                FlightExit.DRAG -> when (frame) {
                    0 -> onRoot().performTouchInput { down(at) }
                    in 1..DRAG_STEPS -> onRoot().performTouchInput { moveTo(at + Offset(0f, DRAG_STEP * frame)) }
                    DRAG_STEPS + 1 -> onRoot().performTouchInput { up() }
                }
                FlightExit.SWIPE -> when (frame) {
                    0 -> onRoot().performTouchInput { down(at) }
                    1 -> onRoot().performTouchInput { moveTo(at + Offset(0f, SWIPE_STEP), delayMillis = SWIPE_MS) }
                    2 -> onRoot().performTouchInput { moveTo(at + Offset(0f, 2 * SWIPE_STEP), delayMillis = SWIPE_MS) }
                    3 -> onRoot().performTouchInput { up() }
                }
            }
        }
    }

    private fun FrameTrace.problems(label: String, retreats: Boolean): List<String> = buildList {
        fun check(what: String, block: () -> Unit) = try {
            block()
        } catch (failed: AssertionError) {
            add("$label $what: ${failed.message?.take(MESSAGE_CUT)}")
        }
        check("picture bounds") { assertContinuous("photo", retreatDp = if (retreats) RETREAT_DP else Float.MAX_VALUE) }
        check("picture gap") {
            val seen = bounds.getValue("photo").withIndex().filter { it.value != null }.map { it.index }
            assertTrue(
                seen.isEmpty() || seen.last() - seen.first() + 1 == seen.size,
                "the picture is missing on frames ${(seen.first()..seen.last()) - seen.toSet()}",
            )
        }
        check("pop") { assertNoPop("screen", Rect(0f, 0f, this@problems.size.first.toFloat(), this@problems.size.second.toFloat())) }
    }

    private fun ComposeUiTest.restPhoto(): Rect? = onRoot().captureToImage().toPixelMap().photoBounds()

    private fun sameRest(a: Rect?, b: Rect?) = if (a == null || b == null) {
        a == b
    } else {
        abs(a.left - b.left) <= REST_SLACK_PX && abs(a.top - b.top) <= REST_SLACK_PX && abs(a.right - b.right) <= REST_SLACK_PX &&
            abs(a.bottom - b.bottom) <= REST_SLACK_PX
    }

    private fun PixelMap.photoBounds(): Rect? = boundsOf(PhotoMatch, runsOver = STRIP_THUMB_WIDTH)?.toRect()

    private companion object {
        val PhotoMatch = ColorMatch(PhotoColors, COLOR_SLACK)
        const val FLIGHT_FRAMES = 60
        const val STRIP_THUMB_WIDTH = 60
        const val GRAB_AT = 0.4f
        const val DRAG_STEPS = 12
        const val DRAG_STEP = 16f
        const val SWIPE_STEP = 140f
        const val SWIPE_MS = 16L
        const val RETREAT_DP = 1f
        const val MESSAGE_CUT = 400
        val ChromeTags =
            BottomTags + listOf(VIEWER_DOTS, POST_RING_NAME, POST_RING_AGE, VIEWER_HEADER, VIEWER_PANEL, VIEWER_FIGURE, VIEWER_METER, VIEWER_DELETE)
        const val SHADES = "header shade"
        val SlotCell = SemanticsMatcher.expectValue(TileSlot, "cell")
        const val SWIPE_DURING_OPEN = 3
        const val SWIPE_STEPS = 4
        const val SWIPE_PX = 25f
        const val GHOSTS_REPORTED = 3
        const val MIN_JUDGED_FRAMES = 8
        const val PLACE_FRAME_MS = 16L
        const val PLACE_HOLD_MS = 2 * PLACE_FRAME_MS
        const val NANOS_PER_MS = 1_000_000L
    }
}

internal val KnownFlightBugs = emptyMap<String, String>()
