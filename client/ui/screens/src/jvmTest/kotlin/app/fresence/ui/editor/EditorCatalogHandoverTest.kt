@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.batteryTile
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.weatherTile
import app.fresence.ui.platform.LayoutClass
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.SceneTile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.Color as WireColor

private const val INK_DISTANCE = 40f
private const val INK_JUMP = 2f
private const val SAME_PLACE_PX = 0.05f
private const val SKY_RUN_MS = 6_000L
private const val SKY_DROP_RUN_MS = 30_000L
private const val LOOK_STEP_LIMIT = 1f
private const val LANDED_INSET = 16f
private const val EARLY_RELEASE_MS = 80L
private const val EARLY_STEP_LIMIT = 2f
private const val EARLY_JUMP_LIMIT = 30f
private const val EDGE_JUMP_LIMIT = 6f
private const val LIFT_STEP_LIMIT = 2f
private const val TURN_SEEN = 4f
private const val OFF_CENTER_PX = 30f
private const val BELOW_CELL_PX = 5f
private const val OPAQUE = 0.98f
private const val SAME_SIZE_PX = 12f
private const val TURN_STEP_SHARE = 0.35f
private const val PLACED_MID_FLIGHT = 8
private const val PLACED_AT_THE_END = 25
private const val BLOCKS = 6
private const val MOVED_PIXEL = 10f
private const val MOVED_PIXELS_LIMIT = 0.004f
private const val CORNER_INSET = 48f
private const val SHEET_DROP_INSET = 70f
private const val ROOM_SWITCH_MS = 2_000L
private const val ROOM_SWITCH_LIMIT = 0.5f
private const val SKY_HANDOVER_LIMIT = 1f
private const val RENDERED_AFTER_FRAMES = 40
private const val INK_KEPT = 0.5f
private const val CARRIED_LOOKS = 3
private const val CARRIED_LOOKS_APART_MS = 370L
private const val WATER_LUMINANCE = 0.6f
private const val SAME_SCALE = 0.02f
private val Water = SceneTile(ref = ElementRef(element = "${TILE_PREFIX}water"))
private val oneRowLeft = (0 until 5).filter { it != 2 }.flatMap { r -> (0 until 4).map { c -> Clock1.at(col = c, row = r) } }

@OptIn(ExperimentalTestApi::class)
class EditorCatalogHandoverTest : EditorCatalogScenes() {
    private var placed = 0

    @Test
    fun aCatalogTileFlyingBackHandsOverToItsThumbnailWithoutItsContentJumping() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        val home = dateThumb()
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val thumb = Rect(offer.left, offer.top, offer.right, home.y + (home.y - offer.top)).deflate(EDGE_INSET * 2)
        dragDate(to = home + Offset(-home.x / 2, 0f), release = false)
        onRoot().performTouchInput { up() }
        val text = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        fun textBounds(tile: String) = onAllNodes(text and hasAnyAncestor(hasTestTag(tile)), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.boundsInRoot }
        var last = onRoot().captureToImage().toPixelMap()
        var flown = emptyList<Rect>()
        var frames = 0
        while (onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty() && frames++ < SETTLE_MS / FRAME_MS) {
            last = onRoot().captureToImage().toPixelMap()
            flown = textBounds(LIFTED_TILE_TAG)
            mainClock.advanceTimeBy(FRAME_MS)
        }
        settle()
        val after = onRoot().captureToImage().toPixelMap()
        val resting = textBounds("$OFFER_TILE_TAG:Date")
        fun Rect.samePlace(other: Rect) = (topLeft - other.topLeft).getDistance() < SAME_PLACE_PX &&
            (bottomRight - other.bottomRight).getDistance() < SAME_PLACE_PX
        assertTrue(
            flown.isNotEmpty() && flown.size == resting.size && flown.zip(resting).all { (a, b) -> a.samePlace(b) },
            "the returning tile drew its text at $flown and its thumbnail draws it at $resting",
        )
        val spots = (thumb.left.toInt() until thumb.right.toInt()).flatMap { x -> (thumb.top.toInt() until thumb.bottom.toInt()).map { y -> x to y } }
        fun PixelMap.ink(): Offset {
            val ink = spots.filter { (x, y) -> oklabDistance(this[x, y], Color.Black) < INK_DISTANCE }
            assertTrue(ink.isNotEmpty(), "no ink in the thumbnail at $thumb")
            return Offset(ink.sumOf { it.first }.toFloat(), ink.sumOf { it.second }.toFloat()) / ink.size.toFloat()
        }
        val jump = (after.ink() - last.ink()).getDistance()
        assertTrue(jump < INK_JUMP, "the thumbnail content jumped by $jump px when the returning tile handed over to it")
    }

    @Test
    fun aWeatherSkyFlyingBackToTheCatalogHandsOverWithoutItsCloudsJumping() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(
            agent,
            object : BarePlatform() {
                override val hasHover = true
            },
        )
        val lists = onAllNodes(hasScrollToKeyAction())
        lists[lists.fetchSemanticsNodes().lastIndex].performScrollToKey(GalleryGroup.TIME.name)
        mainClock.advanceTimeBy(SKY_RUN_MS)
        val home = offerThumb("Weather")
        val offer = onNodeWithText("Weather").fetchSemanticsNode().boundsInRoot
        val thumb = Rect(offer.left, offer.top, offer.right, home.y + (home.y - offer.top)).deflate(EDGE_INSET * 2)
        onRoot().performMouseInput {
            moveTo(home)
            press()
        }
        for (step in 1..MOVE_STEPS) {
            onRoot().performMouseInput { moveTo(home + (Offset(EDGE_INSET * 2, home.y) - home) * (step / MOVE_STEPS.toFloat())) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        settle()
        assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty(), "a mouse drag on the weather offer lifted nothing")
        onRoot().performMouseInput { release() }
        var last = onRoot().captureToImage().toPixelMap()
        var frames = 0
        while (onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty() && frames++ < SETTLE_MS / FRAME_MS) {
            last = onRoot().captureToImage().toPixelMap()
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val handed = onRoot().captureToImage().toPixelMap()
        var sum = 0f
        var n = 0
        for (x in thumb.left.toInt() until thumb.right.toInt()) {
            for (y in thumb.top.toInt() until thumb.bottom.toInt()) {
                sum += oklabDistance(last[x, y], handed[x, y])
                n++
            }
        }
        val step = sum / n
        assertTrue(step < SKY_HANDOVER_LIMIT, "the sky changed by $step oklab per pixel when the returning tile handed over to its thumbnail")
    }

    @Test
    fun aWeatherSkyDroppedOnTheCardKeepsItsCloudsInsteadOfRestartingThem() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        aDropLandsAsItFlew("Weather", GalleryGroup.TIME, cols = 2)
    }

    @Test
    fun aValueTileDroppedOnAnEmptyCardDoesNotChangeItsLookAsItLands() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        aDropLandsAsItFlew("Date", null, cols = 2, crowded = false)
    }

    @Test
    fun aPhotoTileDroppedOnTheCardDoesNotChangeItsLookAsItLands() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        aDropLandsAsItFlew("Photos", GalleryGroup.PHOTO, cols = 2)
    }

    @Test
    fun aPlayingTracksWaveDoesNotJumpInPhaseAsItsDroppedTileLands() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        aDropLandsAsItFlew("Music and video", GalleryGroup.ACTIVITY, cols = 2, crowded = false, thinLines = true)
    }

    @Test
    fun releasingBeforeTheLiftSettlesDoesNotDropTheGalleryLookInOneFrame() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val (home, target) = openWithHole("Date", null, cols = 1, crowded = true)
        onRoot().performMouseInput {
            moveTo(home)
            press()
        }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performMouseInput { moveTo(target) }
        mainClock.advanceTimeBy(EARLY_RELEASE_MS)
        val held = onRoot().captureToImage().toPixelMap()
        val heldAt = checkNotNull(bounds(LIFTED_TILE_TAG)) { "a mouse drag on the Date offer lifted nothing" }
        onRoot().performMouseInput {
            release()
            moveTo(Offset.Zero)
        }
        mainClock.advanceTimeBy(FRAME_MS)
        val releasedAt = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the Date tile did not fly to its cell" }
        val released = onRoot().captureToImage().toPixelMap()
        val left = (target - heldAt.center).getDistance()
        val jump = (releasedAt.center - heldAt.center).getDistance()
        assertTrue(left > EARLY_JUMP_LIMIT * 2, "the lift had settled before the release, $left px were left")
        assertTrue(jump < EARLY_JUMP_LIMIT, "the tile jumped by $jump px in the frame of an early release")
        val step = lookStep(held.blocks(heldAt), released.blocks(releasedAt))
        assertTrue(step < EARLY_STEP_LIMIT, "the gallery look changed by $step oklab per block in the frame of an early release")
    }

    @Test
    fun aTileDroppedOnACardTileOfItsKindTurnsIntoThatTileOverTheFlightAndNotInOneFrame() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val own = clockTile(row = 1, cols = 2).copy(forms = listOf(Form.FORM_DAY), color = WireColor.COLOR_TERTIARY)
        val leavesNoRoomToGrow = listOf(place(0, 2, 1, 1), place(2, 1, 1, 1)).map { batteryTile(Sample.mayaLaptop, it) }
        val (home, target) = openOver("Clock", GalleryGroup.TIME, leavesNoRoomToGrow + own, cols = 2)
        fun residentIds() = onAllNodes(SemanticsMatcher.keyIsDefined(RememberedTileId), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[RememberedTileId] }
        val resident = residentIds()
        liftOver("Clock", home, target + Offset(0f, OFF_CENTER_PX))
        fun shot() = onRoot().captureToImage().toPixelMap()
        fun PixelMap.look(at: Rect) = blocks(at.deflate(LANDED_INSET))
        var at = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the Clock tile was not lifted" }
        val looks = mutableListOf(shot().look(at))
        val flown = mutableListOf<Pair<Rect, PixelMap>>()
        drop()
        mainClock.advanceTimeBy(FRAME_MS)
        while (looks.size < SETTLE_MS / FRAME_MS) {
            at = bounds(LIFTED_TILE_TAG) ?: break
            flown += at to shot()
            looks += flown.last().second.look(at)
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val landed = shot()
        looks += landed.look(at)
        assertEquals(resident, residentIds(), "the drop added a tile instead of replacing the look")
        val grown = flown.first().first.let { maxOf(abs(it.width - at.width), abs(it.height - at.height)) }
        assertTrue(grown < SAME_SIZE_PX, "the drop changed the tile's size by $grown, from ${flown.first().first} to $at")
        val turn = lookStep(looks.first(), looks.last())
        assertTrue(turn > TURN_SEEN, "the card tile looks as the gallery one, $turn oklab per block apart")
        val steps = looks.zipWithNext(::lookStep)
        assertTrue(steps.max() < turn * TURN_STEP_SHARE, "of $turn oklab one frame took ${steps.max()}: $steps")
        val belowTheCell = flown
            .filter { (rect) -> rect.bottom - at.bottom > BELOW_CELL_PX }
            .map { (rect, shot) -> shot[at.center.x.toInt(), rect.bottom.toInt() - 3].alpha }
        assertTrue(belowTheCell.size > 2, "the flight was over its cell from the start: ${flown.map { it.first }}")
        assertTrue(belowTheCell.min() > OPAQUE, "the flying tile turned see-through on its way, its alpha below its cell: $belowTheCell")
    }

    @Test
    fun aTileReleasedInItsOwnGridShrinksFromTheLiftOverFrames() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(weatherTile(place(0, 0, 2, 1))), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        settle()
        fun width() = checkNotNull(bounds(GRID_TILE_TAG)) { "the tile is not in its grid" }.width
        val resting = width()
        val from = tileBounds().single().center
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, from + Offset(grids().row.step, 0f))
        settle()
        val widths = mutableListOf(width())
        assertTrue(widths.single() > resting + LIFT_STEP_LIMIT * 2, "the held tile is ${widths.single()} px wide, at rest $resting")
        onRoot().performTouchInput { up() }
        repeat((SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            widths += width()
        }
        val step = widths.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(step < LIFT_STEP_LIMIT, "the released tile changed its width by $step px in one frame: $widths")
        assertTrue(abs(widths.last() - resting) < SAME_PLACE_PX, "the released tile rests at ${widths.last()} px, not $resting")
    }

    @Test
    fun aTileCarriedPastTheEdgeOfTheOtherGridStartsItsFlightWhereItWasDrawn() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(weatherTile(place(0, 0, 2, 1))), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        settle()
        val from = tileBounds().single().center
        val inside = grids().detail.cellCenter(col = 0, row = 1, cols = 2, rows = 1)
        val pastTheEdge = Offset(EDGE_INSET, inside.y)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, inside)
        glide(inside, pastTheEdge)
        settle()
        val carried = onNode(SemanticsMatcher.keyIsDefined(DrawnTileId), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(carried.center.x - pastTheEdge.x > EDGE_JUMP_LIMIT * 2, "the carried tile is not held at the edge of the grid")
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
        val released = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the tile did not fly from the other grid" }
        val jump = (released.center - carried.center).getDistance()
        assertTrue(jump < EDGE_JUMP_LIMIT, "the tile jumped by $jump px as it was released")
    }

    @Test
    fun aYoursTileStandsDrawnInItsCellWhileItsWriteIsHeldAndDoesNotMoveWhenItEnds() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val written = CompletableDeferred<Unit>()
        val (agent, _) = liftYours(written)
        val carried = wateriness(checkNotNull(bounds(LIFTED_TILE_TAG)))
        drop()
        settle()
        val cell = tileBounds().single()
        assertTrue(wateriness(cell) > carried * INK_KEPT, "the cell is blank while the write is held")
        mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS + FRAME_MS)
        assertEquals(emptyList(), agent.layout().detail, "the card was sent before its tile was written")
        written.complete(Unit)
        repeat(((EDITOR_SAVE_DELAY_MS + SETTLE_MS) / FRAME_MS).toInt()) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            assertEquals(listOf(cell), tileBounds(), "the tile moved in frame $frame after its write")
            assertTrue(wateriness(cell) > carried * INK_KEPT, "the tile went blank in frame $frame after its write")
        }
        assertEquals(listOf("${TILE_PREFIX}water"), agent.layout().detail.map { it.scene?.ref?.element }, "the held tile never reached the card")
        assertEquals(1, placed, "one drop was written $placed times")
    }

    @Test
    fun aYoursTileThatCouldNotBeWrittenLeavesTheCardAndItsNeighbourReturns() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val written = CompletableDeferred<Unit>()
        val (agent, _) = liftYours(written, detail = listOf(Clock1.at(col = 0, row = 1)))
        val home = grids(wide = true).detail.cellCenter(col = 0, row = 1, cols = 1, rows = 1)
        fun fromHome() = tileBounds().minOf { (it.center - home).getDistance() }
        drop()
        settle()
        assertEquals(2, tileBounds().size, "the dropped tile is not on the card while its write is held")
        assertTrue(fromHome() > SAME_SIZE_PX, "the neighbour did not make room")
        written.completeExceptionally(ClientError.Offline)
        settle()
        assertEquals(1, tileBounds().size, "the tile that was not written is still on the card")
        assertTrue(fromHome() < SAME_SIZE_PX, "the neighbour stands ${fromHome()} px from its cell")
        assertEquals(1, agent.layout().detail.size)
    }

    @Test
    fun aTileCarriedPastTheAnimationLimitDoesNotStandStill() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        liftYours(CompletableDeferred(Unit))
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds)
        assertKeepsMoving(checkNotNull(bounds(LIFTED_TILE_TAG)))
    }

    @Test
    fun aTileHeldInItsOwnGridPastTheAnimationLimitDoesNotStandStill() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        liftYours(CompletableDeferred(Unit))
        drop()
        settleAndSave()
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds)
        val from = tileBounds().single().center
        onRoot().performMouseInput {
            moveTo(from)
            press()
            moveBy(Offset(grids(wide = true).detail.step * 2, 0f))
        }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        val held = checkNotNull(bounds(GRID_TILE_TAG))
        assertTrue(held.center.x > from.x + held.width / 2, "the tile was not carried along its grid")
        assertKeepsMoving(held)
    }

    @Test
    fun anUnselectedTileResizedPastTheAnimationLimitDoesNotStandStill() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        liftYours(CompletableDeferred(Unit), detail = listOf(Clock1.at(col = 3, row = 0)))
        drop()
        settleAndSave()
        onRoot().performMouseInput { click(grids(wide = true).detail.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) }
        settleAndSave()
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds)
        fun water() = tileBounds().maxBy { it.width }
        val before = water()
        onRoot().performMouseInput { moveTo(before.center) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        onRoot().performMouseInput {
            moveTo(before.bottomCenter)
            press()
            moveBy(Offset(0f, grids(wide = true).detail.step))
        }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        assertTrue(water().height > before.height + before.height / 4, "the tile was not stretched by its handle: $before to ${water()}")
        assertKeepsMoving(before)
    }

    private fun ComposeUiTest.assertKeepsMoving(tile: Rect) {
        val area = tile.deflate(LANDED_INSET)
        val looks = List(CARRIED_LOOKS) {
            mainClock.advanceTimeBy(CARRIED_LOOKS_APART_MS)
            val pixels = onRoot().captureToImage().toPixelMap()
            (area.left.toInt() until area.right.toInt()).flatMap { x ->
                (area.top.toInt() until area.bottom.toInt()).map { y -> pixels[x, y] }
            }
        }
        assertTrue(looks.distinct().size > 1, "the held tile stood still once the animation limit had passed")
    }

    @Test
    fun aYoursTileDroppedOnTheCardIsNotDrawnEmptyWhileItsPreviewIsRendered() = aYoursTileIsNeverDrawnEmpty(detail = emptyList(), row = 1)

    @Test
    fun aYoursTileDroppedOnItsTwinIsNotDrawnEmptyWhileItsPreviewIsRendered() =
        aYoursTileIsNeverDrawnEmpty(listOf(WireWidget(id = "twin", place = place(0, 0, 2, 2), scene = Water)), row = 0)

    @Test
    fun aYoursTileOfferedForTheRowKeepsItsSizeOnTheCardBelow() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val (agent, _) = liftYours(CompletableDeferred(Unit))
        drop()
        settleAndSave()
        val landed = agent.layout().detail.single().gridPlace
        assertEquals(2 to 2, landed.cols to landed.rows, "the 2x2 Water tile landed as $landed")
    }

    private fun aYoursTileIsNeverDrawnEmpty(detail: List<WireWidget>, row: Int) = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val renders = MutableStateFlow(true)
        val (agent, _) = liftYours(CompletableDeferred(Unit), detail, row, renders)
        val carried = wateriness(checkNotNull(bounds(LIFTED_TILE_TAG)))
        renders.value = false
        drop()
        var at = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the Water tile did not fly to its cell" }
        val inks = List((SETTLE_MS / FRAME_MS).toInt()) { frame ->
            if (frame == RENDERED_AFTER_FRAMES) renders.value = true
            mainClock.advanceTimeBy(FRAME_MS)
            at = bounds(LIFTED_TILE_TAG) ?: at
            wateriness(at)
        }
        settleAndSave()
        assertEquals(1, agent.layout().detail.size, "the dropped tile never reached the card")
        assertTrue(inks.min() > carried * INK_KEPT, "of $carried of the tile in the colour of its water a frame kept ${inks.min()}: $inks")
    }

    private fun ComposeUiTest.wateriness(area: Rect): Float {
        val pixels = onRoot().captureToImage().toPixelMap()
        val inside = area.deflate(LANDED_INSET)
        val spots = (inside.left.roundToInt() until inside.right.roundToInt()).flatMap { x ->
            (inside.top.roundToInt() until inside.bottom.roundToInt()).map { y -> pixels[x, y] }
        }
        return spots.count { it.luminance() < WATER_LUMINANCE }.toFloat() / spots.size
    }

    @Test
    fun aYoursTilePlacedInTheMiddleOfItsFlightTurnsIntoTheCardTileOverFrames() = aYoursTilePlacedInFlightTurnsOverFrames(PLACED_MID_FLIGHT)

    @Test
    fun aYoursTilePlacedAsItsFlightEndsTurnsIntoTheCardTileOverFrames() = aYoursTilePlacedInFlightTurnsOverFrames(PLACED_AT_THE_END)

    private fun aYoursTilePlacedInFlightTurnsOverFrames(placedAfterFrames: Int) = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val written = CompletableDeferred<Unit>()
        val (_, carried) = liftYours(written, oneRowLeft, row = 2)
        drop()
        val looks = mutableListOf(carried)
        var at = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the Water tile did not fly to its cell" }
        while (looks.size < SETTLE_MS / FRAME_MS) {
            if (looks.size == placedAfterFrames) written.complete(Unit)
            mainClock.advanceTimeBy(FRAME_MS)
            val flown = bounds(LIFTED_TILE_TAG)
            at = flown ?: at
            looks += onRoot().captureToImage().toPixelMap().blocks(at.deflate(LANDED_INSET))
            if (flown == null) break
        }
        assertTrue(looks.size > placedAfterFrames + 2, "the flight was over before the tile was placed, after ${looks.size} frames")
        val turn = lookStep(looks.first(), looks.last())
        assertTrue(turn > TURN_SEEN, "the card tile looks as the gallery one, $turn oklab per block apart")
        val steps = looks.zipWithNext(::lookStep)
        assertTrue(steps.max() < turn * TURN_STEP_SHARE, "of $turn oklab one frame took ${steps.max()}: $steps")
    }

    private fun ComposeUiTest.liftYours(
        written: CompletableDeferred<Unit>,
        detail: List<WireWidget> = emptyList(),
        row: Int = 1,
        renders: Flow<Boolean> = flowOf(true),
    ): Pair<SampleAgent, List<Color>> {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = detail, commands = emptyList()) }
        val held = object : CustomTiles by agent.customTiles {
            override fun tilePreviews(looks: Flow<TileLook>) = agent.customTiles.tilePreviews(looks).onStart { renders.first { it } }

            override suspend fun placeTile(look: TileLook, approvedLine: String?): ElementRef {
                placed++
                written.await()
                return agent.customTiles.placeTile(look, approvedLine)
            }
        }
        mainClock.autoAdvance = false
        openGallery(
            agent,
            object : BarePlatform() {
                override val hasHover = true
            },
            customTiles = held,
        )
        val lists = onAllNodes(hasScrollToKeyAction())
        lists[lists.fetchSemanticsNodes().lastIndex].performScrollToKey("yours")
        mainClock.advanceTimeBy(FRAME_MS)
        val home = offerThumb("Water")
        val target = grids(wide = true).detail.cellCenter(col = 0, row = row, cols = 2, rows = 2)
        liftOver("Water", home, target)
        val lifted = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the Water tile was not lifted" }
        return agent to onRoot().captureToImage().toPixelMap().blocks(lifted.deflate(LANDED_INSET))
    }

    private fun lookStep(before: List<Color>, after: List<Color>) = before.zip(after) { a, b -> oklabDistance(a, b) }.average()

    private fun PixelMap.blocks(area: Rect): List<Color> {
        fun edge(start: Float, length: Float, i: Int) = (start + length * i / BLOCKS).roundToInt()
        return (0 until BLOCKS).flatMap { column ->
            (0 until BLOCKS).map { row ->
                val spots = (edge(area.left, area.width, column) until edge(area.left, area.width, column + 1)).flatMap { x ->
                    (edge(area.top, area.height, row) until edge(area.top, area.height, row + 1)).map { y -> this[x, y] }
                }
                Color(spots.map { it.red }.average().toFloat(), spots.map { it.green }.average().toFloat(), spots.map { it.blue }.average().toFloat())
            }
        }
    }

    @Test
    fun aRefusedMoveDoesNotChangeItsLookAsItIsReleasedAndFliesBack() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(weatherTile(place(0, 0, 2, 1))), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        mainClock.advanceTimeBy(SKY_RUN_MS)
        val from = tileBounds().single().center
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, grids().detail.cellCenter(col = 0, row = 1, cols = 2, rows = 1))
        mainClock.advanceTimeBy(SKY_RUN_MS)
        val overSheet = Offset(from.x, PHONE_TALL_HEIGHT - SHEET_DROP_INSET)
        glide(grids().detail.cellCenter(col = 0, row = 1, cols = 2, rows = 1), overSheet)
        mainClock.advanceTimeBy(SKY_RUN_MS)
        val carried = onRoot().captureToImage().toPixelMap()
        val carriedAt = onNode(SemanticsMatcher.keyIsDefined(DrawnTileId), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
        val releasedAt = checkNotNull(bounds(LIFTED_TILE_TAG)) { "the refused tile did not fly back" }
        val released = onRoot().captureToImage().toPixelMap()
        val step = distance(carried, carriedAt.deflate(LANDED_INSET), released, releasedAt.deflate(LANDED_INSET))
        assertTrue(step < EARLY_STEP_LIMIT, "the refused tile changed by $step oklab per pixel as it was released")
        assertLandsAsItFlew("weather")
        settle()
        assertTrue(agent.layout().row.size == 1 && agent.layout().detail.isEmpty(), "the move was not refused: ${agent.layout()}")
    }

    @Test
    fun aSquareTilesGalleryLookIsNotStretchedOrCutInItsFlightToAWideCell() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val written = CompletableDeferred<Unit>()
        liftYours(written, oneRowLeft, row = 2)
        fun lookScale(): Size {
            val look = onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription) and hasAnyAncestor(hasTestTag(LIFTED_TILE_TAG)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().single().layoutInfo.coordinates
            val drawn = look.findRootCoordinates().localBoundingBoxOf(look, clipBounds = false)
            return Size(drawn.width / look.size.width, drawn.height / look.size.height)
        }
        val held = lookScale()
        drop()
        val scales = mutableListOf<Size>()
        val flights = mutableListOf<Rect>()
        while (scales.size < SETTLE_MS / FRAME_MS) {
            if (scales.size == PLACED_MID_FLIGHT) written.complete(Unit)
            mainClock.advanceTimeBy(FRAME_MS)
            flights += bounds(LIFTED_TILE_TAG) ?: break
            scales += lookScale()
        }
        assertTrue(flights.last().width > flights.last().height * 2, "the Water tile did not fly to a wide cell: ${flights.last()}")
        assertTrue(scales.all { abs(it.width - it.height) < SAME_SCALE }, "the gallery look was stretched: $scales")
        assertTrue(scales.all { it.height < held.height + SAME_SCALE }, "the gallery look outgrew its flight from $held: $scales")
    }

    @Test
    fun aLandingFaceKeepsItsAspectInAFlightOfAnotherShape() {
        val face = Size(100f, 100f)
        val box = Size(100f, 100f)
        val flown = Size(210f, 100f)
        val scale = faceScale(face, box, flown)
        val drawn = Size(face.width * scale.width * flown.width / box.width, face.height * scale.height * flown.height / box.height)
        assertTrue(abs(drawn.width - drawn.height) < SAME_PLACE_PX, "a square face is drawn $drawn in a flight of $flown")
        assertTrue(drawn.width > flown.width - SAME_PLACE_PX && drawn.height > flown.height - SAME_PLACE_PX, "$drawn does not cover $flown")
    }

    private fun ComposeUiTest.openWithHole(title: String, group: GalleryGroup?, cols: Int, crowded: Boolean): Pair<Offset, Offset> {
        val hole = (0 until cols).map { it to 2 }
        val filled = (0 until 5).flatMap { r -> (0 until 4).map { c -> c to r } }.filterNot { it in hole }.map { (c, r) -> Clock1.at(col = c, row = r) }
        return openOver(title, group, filled.takeIf { crowded }.orEmpty(), cols)
    }

    private fun ComposeUiTest.openOver(title: String, group: GalleryGroup?, detail: List<WireWidget>, cols: Int): Pair<Offset, Offset> {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = detail, commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(
            agent,
            object : BarePlatform() {
                override val hasHover = true
            },
        )
        if (group != null) {
            val lists = onAllNodes(hasScrollToKeyAction())
            lists[lists.fetchSemanticsNodes().lastIndex].performScrollToKey(group.name)
        }
        mainClock.advanceTimeBy(SKY_DROP_RUN_MS)
        mainClock.autoAdvance = true
        val offer = onAllNodes(hasText(title)).onLast()
        offer.performScrollTo()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(FRAME_MS)
        val card = offer.fetchSemanticsNode().boundsInRoot
        val home = Offset(card.center.x, card.top + card.height * THUMB_SHARE)
        return home to grids(wide = true).detail.cellCenter(col = 0, row = 1, cols = cols, rows = 1)
    }

    private fun ComposeUiTest.aDropLandsAsItFlew(title: String, group: GalleryGroup?, cols: Int, crowded: Boolean = true, thinLines: Boolean = false) {
        val (home, target) = openWithHole(title, group, cols, crowded)
        liftOver(title, home, target)
        drop()
        assertLandsAsItFlew(title, thinLines)
    }

    private fun ComposeUiTest.drop() = onRoot().performMouseInput {
        release()
        moveTo(Offset.Zero)
    }

    private fun ComposeUiTest.liftOver(title: String, home: Offset, target: Offset) {
        onRoot().performMouseInput {
            moveTo(home)
            press()
        }
        for (step in 1..MOVE_STEPS) {
            onRoot().performMouseInput { moveTo(home + (target - home) * (step / MOVE_STEPS.toFloat())) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        settle()
        val first = checkNotNull(bounds(LIFTED_TILE_TAG)) { "a mouse drag on the $title offer lifted nothing" }
        onRoot().performMouseInput { moveTo(target + (target - first.center)) }
        settle()
    }

    @Test
    fun aTileCarriedToTheOtherGridDoesNotChangeItsLookAsItIsReleasedAndLands() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        val row = listOf(weatherTile(place(0, 0, 2, 1)), batteryTile(Sample.mayaLaptop, place(2, 0, 1, 1)))
        runBlocking { agent.setLayout(row = row, detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        mainClock.advanceTimeBy(SKY_RUN_MS)
        for ((name, cols, targetRow) in listOf(Triple("weather", 2, 1), Triple("battery", 1, 2))) {
            val from = tileBounds().first { (it.width > it.height * 1.5f) == (cols == 2) }.center
            val to = grids().detail.cellCenter(col = 0, row = targetRow, cols = cols, rows = 1)
            onRoot().performTouchInput { down(from) }
            mainClock.advanceTimeBy(CATALOG_HOLD_MS)
            glide(from, to)
            mainClock.advanceTimeBy(SKY_RUN_MS)
            val carried = onRoot().captureToImage().toPixelMap()
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(FRAME_MS)
            val released = checkNotNull(bounds(LIFTED_TILE_TAG)) { "$name did not fly from the other grid" }
            val step = distance(carried, onRoot().captureToImage().toPixelMap(), released.deflate(LANDED_INSET))
            assertTrue(step < LOOK_STEP_LIMIT, "the $name tile changed by $step oklab per pixel as it was released")
            assertLandsAsItFlew(name)
            settle()
        }
    }

    private fun ComposeUiTest.assertLandsAsItFlew(name: String, thinLines: Boolean = false) {
        var last = onRoot().captureToImage().toPixelMap()
        var rect = checkNotNull(bounds(LIFTED_TILE_TAG)) { "$name did not fly to its cell" }
        var frames = 0
        while (onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty() && frames++ < SETTLE_MS / FRAME_MS) {
            last = onRoot().captureToImage().toPixelMap()
            rect = checkNotNull(bounds(LIFTED_TILE_TAG))
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val landed = onRoot().captureToImage().toPixelMap()
        val step = distance(last, landed, rect.deflate(LANDED_INSET))
        assertTrue(step < LOOK_STEP_LIMIT, "the $name tile changed by $step oklab per pixel as it landed at $rect")
        if (!thinLines) return
        val underTheCornerButton = Rect(rect.left + LANDED_INSET, rect.top + CORNER_INSET, rect.right - LANDED_INSET, rect.bottom - LANDED_INSET)
        val moved = changed(last, landed, underTheCornerButton)
        assertTrue(moved < MOVED_PIXELS_LIMIT, "$moved of the $name tile's pixels changed as it landed at $rect")
    }

    private fun changed(before: PixelMap, after: PixelMap, area: Rect): Float {
        val xs = area.left.toInt() until area.right.toInt()
        val ys = area.top.toInt() until area.bottom.toInt()
        val moved = xs.sumOf { x -> ys.count { y -> oklabDistance(before[x, y], after[x, y]) > MOVED_PIXEL } }
        return moved.toFloat() / (xs.count() * ys.count())
    }

    private fun distance(before: PixelMap, after: PixelMap, area: Rect) = distance(before, area, after, area)

    private fun distance(before: PixelMap, from: Rect, after: PixelMap, to: Rect): Float {
        var sum = 0f
        var n = 0
        for (x in from.left.toInt() until from.right.toInt()) {
            for (y in from.top.toInt() until from.bottom.toInt()) {
                val ax = (to.left + (x - from.left) / from.width * to.width).roundToInt()
                val ay = (to.top + (y - from.top) / from.height * to.height).roundToInt()
                sum += oklabDistance(before[x, y], after[ax, ay])
                n++
            }
        }
        return sum / n
    }

    @Test
    fun switchingTheEditorRoomLeavesTheCatalogTilesWhereTheyWereAndAsTheyWereDrawn() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        mainClock.autoAdvance = false
        var editor: EditorState? = null
        showCardEditor(agent, DesktopSourcesPlatform, LayoutClass.DESKTOP, startBrowsing = true, start = Sample.friends, onState = { editor = it })
        settle()
        editor!!.editBy { it.copy(row = it.row.drop(1), detail = it.detail.drop(1)) }
        settle()
        onNodeWithText("Uptime").performScrollTo()
        settle()
        val thumb = onNodeWithTag("$OFFER_TILE_TAG:Uptime", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (tab in listOf("All rooms", "Friends")) {
            val before = onRoot().captureToImage().toPixelMap()
            onNodeWithText(tab).performClick()
            var worst = 0f
            var frame = 0
            repeat((ROOM_SWITCH_MS / FRAME_MS).toInt()) { i ->
                mainClock.advanceTimeBy(FRAME_MS)
                val shot = onRoot().captureToImage().toPixelMap()
                var sum = 0f
                var n = 0
                for (x in thumb.left.toInt() until thumb.right.toInt()) {
                    for (y in thumb.top.toInt() until thumb.bottom.toInt()) {
                        sum += oklabDistance(before[x, y], shot[x, y])
                        n++
                    }
                }
                if (sum / n > worst) {
                    worst = sum / n
                    frame = i
                }
            }
            val after = onRoot().captureToImage().toPixelMap()
            val cardMoved = (70 until 590 step 3).sumOf { x -> (80 until 600 step 3).count { y -> before[x, y] != after[x, y] } }
            assertTrue(cardMoved > 0 || tab == "Friends", "switching to $tab did not change the card")
            assertTrue(
                worst < ROOM_SWITCH_LIMIT,
                "switching to $tab: cardMoved=$cardMoved the Uptime offer at $thumb changed by $worst oklab per pixel at frame $frame",
            )
        }
    }
}
