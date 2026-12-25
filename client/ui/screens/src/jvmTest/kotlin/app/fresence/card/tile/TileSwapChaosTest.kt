package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.art
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DEMO_START
import app.fresence.demo.SwapKind
import app.fresence.demo.TileSwapFixtures
import app.fresence.model.WidgetView
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

private const val FRAME_MS = 16L
private const val SETTLE_FRAMES = 200
private const val WALK_FRAMES = 70
private const val MAX_GAP_FRAMES = 40
private const val REST_TOLERANCE_DP = 1f
private const val SLOT_PREFIX = "slot_"
private const val FILLER_ROW = 3
private const val SWAP_FRAMES = 60
private const val GRID_HEIGHT_DP = 400
private val Ported = setOf("game", "player", "vinyl", "battery")
private val Seeds = listOf(20261219L, 20261220L)

private sealed interface Step {
    data class Show(val state: String) : Step

    data class Hold(val frames: Int) : Step

    data class Seen(val on: Boolean) : Step

    data object Insert : Step
}

private enum class Judge { STEPS, NO_REPLAY }

private class Timeline(val cause: String, val kind: SwapKind, val seed: Long, val initial: String, val steps: List<Step>, val judge: Judge = Judge.STEPS) {
    override fun toString() = "$cause on ${kind.name}, seed $seed: start $initial, $steps"
}

private data class Slot(val tag: String, val node: Int) {
    override fun toString() = "$tag#$node"
}

private fun Map<Slot, Rect>.byTag(): Map<String, List<Rect>> = entries.groupBy({ it.key.tag }, { it.value })

private class Played(val frames: List<Map<Slot, Rect>>, val finalState: String, val inserted: Boolean, val insertedAt: Int?)

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class TileSwapChaosTest {
    private val now = DEMO_START
    private lateinit var art: String
    private lateinit var missingArt: String

    @BeforeTest
    fun setUp() {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
        val dir = File(root, "unsynced/tile-swap-chaos").apply { mkdirs() }
        val file = File(dir, "art.png")
        Surface.makeRasterN32Premul(64, 64).use { surface ->
            surface.canvas.clear(0xFF43A047.toInt())
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        art = file.path
        missingArt = File(dir, "missing.png").path
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
    }

    @AfterTest
    fun tearDown() = SingletonImageLoader.reset()

    private fun kinds(art: String = this.art) = TileSwapFixtures.kinds(now, art)

    private fun play(kind: SwapKind, initial: String, inserted: Boolean, steps: List<Step>): Played {
        var played: Played? = null
        runComposeUiTest {
            val filler = TileSwapFixtures.kinds(now).first { it.name == "measure" }.state("99").view.let {
                it.copy(widget = it.widget.copy(place = it.widget.place!!.copy(row = FILLER_ROW)))
            }
            var current = initial
            var withFiller = inserted
            var insertedAt: Int? = null
            fun views() = listOfNotNull(filler.takeIf { withFiller }, kind.state(current).view)
            val shown = mutableStateOf(views())
            val seen = mutableStateOf(true)
            setContent {
                TileTime(now) {
                    CompositionLocalProvider(LocalTileMotion provides seen.value) {
                        MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            val frames = mutableListOf(slots())
            fun advance(count: Int) = repeat(count) {
                mainClock.advanceTimeBy(FRAME_MS)
                frames += slots()
            }
            for (step in steps) {
                when (step) {
                    is Step.Show -> current = step.state
                    is Step.Hold -> Unit
                    is Step.Seen -> seen.value = step.on
                    Step.Insert -> {
                        withFiller = true
                        insertedAt = frames.size
                    }
                }
                when (step) {
                    is Step.Hold -> advance(step.frames)
                    else -> {
                        shown.value = views()
                        advance(1)
                    }
                }
            }
            advance(SETTLE_FRAMES)
            played = Played(frames, current, withFiller, insertedAt)
        }
        return played!!
    }

    private fun ComposeUiTest.slots(): Map<Slot, Rect> {
        val matcher = SemanticsMatcher("tile slot") { TileSlot in it.config }
        val scale = 1f / density.density
        return onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).associate {
            val at = it.positionInRoot
            Slot(SLOT_PREFIX + it.config[TileSlot], it.id) to
                Rect(at.x * scale, at.y * scale, (at.x + it.size.width) * scale, (at.y + it.size.height) * scale)
        }
    }

    private fun steps(frames: List<Map<Slot, Rect>>): Map<Slot, List<Float?>> {
        val slots = frames.flatMap { it.keys }.toSet()
        return slots.associateWith { slot ->
            frames.zipWithNext { a, b ->
                val from = a[slot]
                val to = b[slot]
                when {
                    from == null || to == null -> null
                    from.isEmpty && to.isEmpty -> null
                    from.isEmpty -> maxOf(to.width, to.height)
                    to.isEmpty -> maxOf(from.width, from.height)
                    else -> maxOf(abs(to.left - from.left), abs(to.top - from.top), abs(to.right - from.right), abs(to.bottom - from.bottom))
                }
            }
        }
    }

    private fun problems(timeline: Timeline): List<String> {
        val played = play(timeline.kind, timeline.initial, false, timeline.steps)
        val untagged = played.frames.all { it.isEmpty() }
        if (untagged) return listOf("$timeline: no node carries a $SLOT_PREFIX tag, the contents of the tile are not tagged per content")
        val cold = play(timeline.kind, played.finalState, played.inserted, emptyList())
        val found = mutableListOf<String>()
        val rest = played.frames.last().byTag()
        val coldRest = cold.frames.last().byTag()
        if (rest.keys != coldRest.keys) {
            found += "$timeline: at rest the slots are ${rest.keys.sorted()}, a cold render of ${played.finalState} has ${coldRest.keys.sorted()}"
        } else {
            rest.forEach { (tag, boxes) ->
                val others = coldRest.getValue(tag)
                if (boxes.size != others.size) {
                    found += "$timeline: at rest $tag has ${boxes.size} nodes, a cold render has ${others.size}"
                } else {
                    boxes.sortedBy { it.top * 10_000 + it.left }.zip(others.sortedBy { it.top * 10_000 + it.left }).forEach { (box, other) ->
                        val off = maxOf(abs(box.left - other.left), abs(box.top - other.top), abs(box.right - other.right), abs(box.bottom - other.bottom))
                        if (off > REST_TOLERANCE_DP) found += "$timeline: at rest $tag is $box, a cold render has $other"
                    }
                }
            }
        }
        when (timeline.judge) {
            Judge.STEPS -> {
                val shows = listOf(timeline.initial) + timeline.steps.filterIsInstance<Step.Show>().map { it.state }
                val reference = shows.zipWithNext().distinct().flatMap { (from, to) ->
                    steps(play(timeline.kind, from, false, listOf(Step.Show(to))).frames).values.flatMap { it.filterNotNull() }
                }
                steps(played.frames).forEach { (slot, path) -> jumpProblem("$timeline: $slot", path, referenceSteps = reference)?.let { found += it } }
            }
            Judge.NO_REPLAY -> {
                val after = played.frames.drop(played.insertedAt!!).map { it.byTag().keys }
                val replayed = after.indexOfFirst { tags -> tags.any { it !in rest.keys } }
                if (replayed >=
                    0
                ) {
                    found +=
                        "$timeline: frame ${played.insertedAt + replayed} after the insert has slots ${after[replayed].sorted() - rest.keys}, a tile replayed its content"
                }
            }
        }
        return found
    }

    private fun check(cause: String, only: Set<String>? = null, build: (SwapKind, Random, Long) -> Timeline?) {
        val ported = kinds().filter { only == null || it.name in only }
        val found = Seeds.flatMap { seed -> ported.flatMap { kind -> build(kind, Random(seed), seed)?.let(::problems).orEmpty() } }
        assertTrue(found.isEmpty(), "$cause:\n" + found.joinToString("\n"))
    }

    private fun Random.gap() = Step.Hold(nextInt(0, MAX_GAP_FRAMES + 1))

    private fun Random.other(kind: SwapKind, vararg not: String) = kind.states.map { it.name }.filter { it !in not }.random(this)

    @Test
    fun aStateChangingMidMoveContinuesFromWhatIsDrawnInsteadOfJumping() = check("change mid-move", Ported) { kind, random, seed ->
        val a = kind.states.first().name
        val b = random.other(kind, a)
        val c = random.other(kind, b)
        Timeline("change mid-move", kind, seed, a, listOf(Step.Show(b), random.gap(), Step.Show(c)))
    }

    @Test
    fun aStateChangingBackMidMoveReversesFromWhatIsDrawnInsteadOfJumping() = check("A to B to A", Ported) { kind, random, seed ->
        val a = kind.states.first().name
        Timeline("A to B to A", kind, seed, a, listOf(Step.Show(random.other(kind, a)), random.gap(), Step.Show(a)))
    }

    @Test
    fun aTileLeavingTheScreenMidMoveFinishesTheMoveInsteadOfCuttingIt() = check("seen off mid-move", Ported) { kind, random, seed ->
        val a = kind.states.first().name
        Timeline(
            "seen off mid-move",
            kind,
            seed,
            a,
            listOf(Step.Show(random.other(kind, a)), Step.Hold(random.nextInt(3, 21)), Step.Seen(false), Step.Hold(90)),
        )
    }

    @Test
    fun aTileSeenAgainAfterAChangeOffScreenShowsTheFinalStateWithoutAReplay() = check("seen off and on", Ported) { kind, random, seed ->
        val a = kind.states.first().name
        val b = random.other(kind, a)
        Timeline(
            "seen off and on",
            kind,
            seed,
            a,
            listOf(Step.Show(b), random.gap(), Step.Seen(false), Step.Show(random.other(kind, b)), random.gap(), Step.Seen(true)),
        )
    }

    @Test
    fun aTileInsertedBeforeAnotherLeavesTheOtherTilesContentUntouched() = check("insert before", Ported) { kind, random, seed ->
        val a = kind.states.first().name
        Timeline("insert before", kind, seed, a, listOf(Step.Show(random.other(kind, a)), Step.Hold(100), Step.Insert, Step.Hold(60)), Judge.NO_REPLAY)
    }

    @Test
    fun artArrivingLateFadesInInsteadOfRestartingOrPopping() {
        val parts = mapOf(
            "player" to ("first" to "first-with-art"),
            "vinyl" to ("first" to "first-with-art"),
            "game" to ("mothwick-unnamed" to "mothwick"),
            "measure" to ("absent" to "99"),
        )
        check("late part", Ported) { kind, random, seed ->
            parts[kind.name]?.let { (partial, complete) ->
                Timeline(
                    "late part",
                    kind,
                    seed,
                    "absent".takeIf {
                        kind.name != "game"
                    } ?: "idle",
                    listOf(Step.Show(partial), random.gap(), Step.Show(complete)),
                )
            }
        }
    }

    @Test
    fun artThatNeverArrivesLeavesTheTitleMovingOnceInsteadOfReplayingIt() {
        val found = Seeds.flatMap { seed ->
            TileSwapFixtures.kinds(now, missingArt).filter { it.name == "player" || it.name == "vinyl" }.flatMap { kind ->
                problems(Timeline("art never", kind, seed, "absent", listOf(Step.Show("first-with-art"), Random(seed).gap())))
            }
        }
        assertTrue(found.isEmpty(), "art never:\n" + found.joinToString("\n"))
    }

    @Test
    fun aValueCrossingAFitStepOrASlotCandidateResizesWithoutAJump() {
        val walks = mapOf("measure" to listOf("99", "100", "long", "5"), "battery" to listOf("discharging", "full", "low"))
        check("value crossing a step") { kind, random, seed ->
            walks[kind.name]?.let { walk ->
                Timeline("value crossing a step", kind, seed, walk.first(), walk.drop(1).flatMap { listOf(Step.Show(it), random.gap()) })
            }
        }
    }

    @Test
    fun aMediaSourceFlipAndAWholeFaceSwapKeepTheCellContinuous() = check("source flip") { kind, random, seed ->
        Timeline("source flip", kind, seed, "first", listOf(Step.Show("reading"), random.gap(), Step.Show("absent"), random.gap(), Step.Show("first"))).takeIf {
            kind.name ==
                "cell"
        }
    }

    @Test
    fun aBatteryGainingASecondDeviceMovesTheFirstRowContinuously() = check("battery 1 to 2", Ported) { kind, random, seed ->
        Timeline("battery 1 to 2", kind, seed, "charging", listOf(Step.Show("two-devices"), random.gap(), Step.Show("discharging"))).takeIf {
            kind.name ==
                "battery"
        }
    }

    @Test
    fun aBatteryGainingAndLosingAThirdRowKeepsTheOtherRowsContinuous() = check("battery 2 to 3", Ported) { kind, random, seed ->
        Timeline("battery 2 to 3", kind, seed, "two-tall", listOf(Step.Show("three-tall"), random.gap(), Step.Show("two-tall"))).takeIf {
            kind.name ==
                "battery"
        }
    }

    @Test
    fun aTileResizedByItsOwnerKeepsItsContentContinuous() = check("same-kind resize") { kind, random, seed ->
        Timeline("same-kind resize", kind, seed, "99", listOf(Step.Show("99-wide"), random.gap(), Step.Show("99"))).takeIf { kind.name == "measure" }
    }

    @Test
    fun aWholeFaceSwapShowsTheCardThroughTheCellForNoMoreThanTheCrossover() = runComposeUiTest {
        val cell = kinds().first { it.name == "cell" }
        val shown = mutableStateOf<List<WidgetView>>(emptyList())
        setContent {
            TileTime(now) {
                MaterialTheme { Box(Modifier.size(336.dp, GRID_HEIGHT_DP.dp)) { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) } }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val empty = traceFrames(0, pixels = true)
        shown.value = listOf(cell.state("first").view)
        mainClock.advanceTimeBy(1000)
        val face = slots().filterKeys { it.tag == "${SLOT_PREFIX}cell" }.values.single()
        val region = Rect(face.left * density.density, face.top * density.density, face.right * density.density, face.bottom * density.density)
        val trace = traceFrames(SWAP_FRAMES, pixels = true) { if (it == 0) shown.value = listOf(cell.state("reading").view) }
        trace.assertBoundedBlank("whole face swap", region, empty.patchOf(region, 0))
    }

    @Ignore("red until tile-swap-contract 3.3")
    @Test
    fun theOpenTileStaysTheSameTileWhileOthersMove() {
        fail("not built: needs the open-tile rig of MediaStageRig over a grid with a tile inserted before the open one")
    }
}
