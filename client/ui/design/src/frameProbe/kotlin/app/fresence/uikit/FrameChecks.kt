@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.uikit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.fail

private const val POP_SHARE = 0.6f
private const val MIN_INK = 0.02f
private const val BLINK_INK = 0.03f
private const val BLANK_FRAMES = 2
private const val HOLD_SHARE = 0.5f
private const val JUMP_RATIO = 3f
private const val MIN_JUMP_DP = 4f
private const val RETREAT_DP = 1f
private const val STILL_DP = 0.5f
private const val STAYS_PUT_DP = 1.5f
private const val INK_STANDS_OUT = 0.2f
private const val MOVING_DP = 0.05f
internal const val CORNER_JUMP_DP = 1.85f
private const val CORNER_DEFICIT = 0.2146018f
private const val SAME_PICTURE_OKLAB = 3f
private const val HARD_CUT = 0.6f
private const val LAND_TOLERANCE_PX = 1f
private const val FULL_SCREEN_SHARE = 0.8f
private const val GHOST_TOLERANCE = 0.02f
private const val GHOST_MIN_PX = 40
private const val GHOST_EDGE_PX = 2f
private const val GHOST_FIT_STEP = 4
private const val GHOST_FIT_SPAN = 0.3f
private const val PAGE_SLACK_PX = 2f
private val PATCH_GRID = listOf(0.3f, 0.5f, 0.7f)

internal class FrameTrace(val density: Float, val size: Pair<Int, Int>) {
    val bounds = mutableMapOf<String, MutableList<Rect?>>()
    val series = mutableMapOf<String, MutableList<Float>>()
    val images = mutableListOf<PixelMap>()

    val frames get() = images.size.takeIf { it > 0 } ?: bounds.values.firstOrNull()?.size ?: series.values.firstOrNull()?.size ?: 0

    fun regionOf(tag: String): Rect = bounds.getValue(tag).filterNotNull().reduceOrNull { a, b ->
        Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    } ?: fail("no node tagged \"$tag\" was ever present")

    fun assertNoPop(tag: String, popShare: Float = POP_SHARE, minInk: Float = MIN_INK) {
        popProblem(tag, inkOf(regionOf(tag)), popShare, minInk)?.let { fail(it) }
    }

    fun assertNoPop(name: String, region: Rect, window: IntRange = images.indices, popShare: Float = POP_SHARE, minInk: Float = MIN_INK) {
        popProblem(name, inkOf(region, window), popShare, minInk, window.first)?.let { fail(it) }
    }

    fun assertNoHold(name: String, region: Rect, within: Int, window: IntRange = images.indices, share: Float = HOLD_SHARE, minInk: Float = MIN_INK) {
        holdProblem(name, inkOf(region, window), within, share, minInk, window.first)?.let { fail(it) }
    }

    fun assertNoBlink(name: String, region: Rect, window: IntRange = images.indices, tolerance: Float = BLINK_INK) {
        blinkProblem(name, inkOf(region, window), tolerance, window.first)?.let { fail(it) }
    }

    fun assertBoundedBlank(
        name: String,
        region: Rect,
        behind: List<Color>,
        maxFrames: Int = BLANK_FRAMES,
        window: IntRange = images.indices,
        tolerance: Float = SAME_PICTURE_OKLAB,
    ) {
        blankProblem(name, window.map { patchOf(region, it) }, behind, maxFrames, tolerance, window.first)?.let { fail(it) }
    }

    // Degrees run clockwise from 3 o'clock. A layer smaller than the ring cuts its sides and leaves its diagonals.
    fun assertWholeRing(name: String, center: Offset, radius: Float, degrees: List<Int>, window: IntRange = images.indices) {
        val points = degrees.map {
            val angle = it * PI / 180
            val x = (center.x + radius * cos(angle)).toInt()
            val y = (center.y + radius * sin(angle)).toInt()
            inkOf(Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f), window)
        }
        val frames = window.mapIndexed { index, _ -> points.map { it[index] } }
        val drawn = frames.filter { it.max() > BLINK_INK }
        if (drawn.isEmpty()) fail("$name: the ring was never drawn, the check would pass on its own")
        val cut = frames.indexOfFirst { it.max() > BLINK_INK && it.min() < it.max() / 2 }
        if (cut >= 0) fail("$name is cut at frame ${window.first + cut}: ink at $degrees degrees ${frames[cut]}")
    }

    fun framesWhere(at: Pair<Int, Int>, matches: (androidx.compose.ui.graphics.Color) -> Boolean): List<Int> =
        images.indices.filter { matches(images[it][at.first, at.second]) }

    fun inkOf(region: Rect, window: IntRange = images.indices): List<Float> {
        check(images.isNotEmpty()) { "the trace holds no images, pass pixels = true" }
        val left = region.left.toInt().coerceIn(0, size.first)
        val right = region.right.toInt().coerceIn(left, size.first)
        val top = region.top.toInt().coerceIn(0, size.second)
        val bottom = region.bottom.toInt().coerceIn(top, size.second)
        val area = ((right - left) * (bottom - top)).coerceAtLeast(1)
        val first = images[window.first]
        return window.map { images[it] }.map { image ->
            var sum = 0f
            for (x in left until right) for (y in top until bottom) sum += channelDistance(image.argbAt(x, y), first.argbAt(x, y))
            sum / area
        }
    }

    // Ink is what differs from the region's top left pixel. Its top and bottom edges stay where the first frame had them.
    fun assertStaysPut(name: String, region: Rect, window: IntRange = images.indices, toleranceDp: Float = STAYS_PUT_DP) {
        val rows = window.map { inkRows(images[it], region) }
        staysPutProblem(name, rows.map { it?.let { (top, bottom) -> top / density to bottom / density } }, toleranceDp, window.first)?.let { fail(it) }
    }

    private fun inkRows(image: PixelMap, region: Rect): Pair<Int, Int>? {
        val columns = region.left.toInt().coerceIn(0, image.width - 1)..<region.right.toInt().coerceIn(0, image.width)
        val top = region.top.toInt().coerceIn(0, image.height - 1)
        val behind = image.argbAt(columns.first, top)
        val inked = (top..<region.bottom.toInt().coerceIn(0, image.height)).filter { y ->
            columns.any { x -> channelDistance(image.argbAt(x, y), behind) > INK_STANDS_OUT }
        }
        return if (inked.isEmpty()) null else inked.first() to inked.last()
    }

    fun assertContinuous(
        vararg tags: String,
        bystanders: List<String> = emptyList(),
        jumpRatio: Float = JUMP_RATIO,
        minJumpDp: Float = MIN_JUMP_DP,
        retreatDp: Float = RETREAT_DP,
        stillDp: Float = STILL_DP,
    ) {
        for (tag in tags) {
            val rects = bounds.getValue(tag)
            val edges = listOf<Pair<String, (Rect) -> Float>>("left" to { it.left }, "top" to { it.top }, "right" to { it.right }, "bottom" to { it.bottom })
            val steps = rects.zipWithNext { a, b -> if (a == null || b == null) null else edges.maxOf { (_, edge) -> abs(edge(b) - edge(a)) } / density }
            jumpProblem(tag, steps, jumpRatio, minJumpDp)?.let { fail(it) }
            for ((name, edge) in edges) {
                val path = rects.map { it?.let(edge)?.div(density) }
                retreatProblem("$tag.$name", path, retreatDp)?.let { fail(it) }
            }
        }
        for (tag in bystanders) {
            val rects = bounds.getValue(tag)
            val moved = rects.zipWithNext().withIndex().filter { (_, pair) ->
                val (a, b) = pair
                a != null && b != null &&
                    listOf(abs(b.left - a.left), abs(b.top - a.top), abs(b.right - a.right), abs(b.bottom - a.bottom)).max() / density > stillDp
            }
            if (moved.isNotEmpty()) {
                fail(
                    "bystander \"$tag\" moved on frames ${moved.map {
                        it.index + 1
                    }}: ${moved.map { (i, _) -> "${rects[i]} -> ${rects[i + 1]}" }}",
                )
            }
        }
    }

    fun patchOf(region: Rect, frame: Int): List<Color> {
        val image = images[frame]
        return PATCH_GRID.flatMap { fy ->
            PATCH_GRID.map { fx ->
                val x = (region.left + region.width * fx).toInt().coerceIn(0, image.width - 1)
                val y = (region.top + region.height * fy).toInt().coerceIn(0, image.height - 1)
                image[x, y]
            }
        }
    }

    fun assertDrawnOnce(
        name: String,
        thumbRegion: Rect,
        flightTag: String,
        itemRegion: Rect,
        itemFrame: Int = 0,
        emptyLook: Color? = null,
        tolerance: Float = SAME_PICTURE_OKLAB,
    ) {
        val thumb = images.indices.map { patchOf(thumbRegion, it) }
        val item = patchOf(itemRegion, itemFrame)
        drawnOnceProblem(name, thumb, item, bounds.getValue(flightTag), thumbRegion, tolerance)?.let { fail(it) }
        if (emptyLook != null) lostInkProblem(name, thumb, emptyLook, tolerance)?.let { fail(it) }
    }

    fun assertFlightLands(tag: String, landing: Rect, screenWidth: Float? = null, landedCornerPx: Float? = null) {
        flightLandsProblem(tag, bounds.getValue(tag), landing, density, screenWidth, landedCornerPx)?.let { fail(it) }
    }

    fun assertContinuousValue(name: String, jumpRatio: Float = JUMP_RATIO, minJump: Float = MIN_JUMP_DP, retreat: Float = RETREAT_DP) {
        val values = series.getValue(name)
        jumpProblem(name, values.zipWithNext { a, b -> abs(b - a) }, jumpRatio, minJump)?.let { fail(it) }
        retreatProblem(name, values, retreat)?.let { fail(it) }
    }
}

internal fun popProblem(name: String, ink: List<Float>, popShare: Float = POP_SHARE, minInk: Float = MIN_INK, from: Int = 0): String? {
    val peak = ink.maxOrNull() ?: return "$name: no frames"
    val steps = ink.zipWithNext { a, b -> abs(b - a) }
    val largest = steps.withIndex().maxByOrNull { it.value } ?: return "$name: one frame"
    val moved = ink.maxOf { it } - ink.minOf { it }
    if (moved < minInk) return "$name: nothing changed in the region (peak $peak, ink $ink), the check would pass on its own"
    if (largest.value >= popShare * moved) {
        return "$name popped between frames ${from + largest.index} and ${from + largest.index + 1}: a step of ${"%.3f".format(
            largest.value,
        )} of a ${"%.3f".format(moved)} change; ink per frame ${ink.map {
            "%.3f".format(it)
        }}"
    }
    return null
}

// An accelerating change sits still for most of its time and lands in a few frames, which reads as a jump.
internal fun holdProblem(name: String, ink: List<Float>, within: Int, share: Float = HOLD_SHARE, minInk: Float = MIN_INK, from: Int = 0): String? {
    val moved = ink.lastOrNull() ?: return "$name: no frames"
    if (moved < minInk) return "$name: nothing changed in the region (ink $ink), the check would pass on its own"
    val early = ink[within.coerceAtMost(ink.lastIndex)]
    if (early >= share * moved) return null
    return "$name held: $within frames after frame $from it had moved ${"%.3f".format(early)} of a ${"%.3f".format(moved)} change; ink per frame ${ink.map {
        "%.3f".format(it)
    }}"
}

internal fun blinkProblem(name: String, ink: List<Float>, tolerance: Float = BLINK_INK, from: Int = 0, mustStayVisible: Boolean = false): String? {
    if (mustStayVisible) {
        val gone = ink.indexOfFirst { it <= tolerance }
        return if (gone < 0) null else "$name blinked: no ink at frame ${from + gone}; ink per frame $ink"
    }
    val first = ink.withIndex().firstOrNull { it.value > tolerance } ?: return null
    val peak = ink.withIndex().drop(first.index).maxByOrNull { it.value } ?: return null
    val back = ink.drop(peak.index + 1).minOrNull() ?: return null
    if (peak.value - back <= tolerance) return null
    return "$name blinked: its ink left the first frame by ${"%.3f".format(
        peak.value,
    )} at frame ${from + peak.index} and fell back to ${"%.3f".format(back)}; ink per frame ${ink.map {
        "%.3f".format(it)
    }}"
}

internal fun blankProblem(
    name: String,
    patches: List<List<Color>>,
    behind: List<Color>,
    maxFrames: Int = BLANK_FRAMES,
    tolerance: Float = SAME_PICTURE_OKLAB,
    from: Int = 0,
): String? {
    val blank = patches.indices.filter { samePicture(patches[it], behind, tolerance) }
    return if (blank.size <= maxFrames) null else "$name shows what is behind it on ${blank.size} frames, more than $maxFrames: ${blank.map { from + it }}"
}

internal fun jumpProblem(
    name: String,
    steps: List<Float?>,
    ratio: Float = JUMP_RATIO,
    minJumpDp: Float = MIN_JUMP_DP,
    referenceSteps: List<Float>? = null,
): String? {
    val reference = referenceSteps?.maxOrNull()
    for (i in steps.indices) {
        val step = steps[i] ?: continue
        if (step <= minJumpDp) continue
        val around = reference?.let { listOf(it) } ?: listOfNotNull(steps.getOrNull(i - 1), steps.getOrNull(i + 1))
        if (around.isEmpty() || step > ratio * around.max()) {
            return "$name jumped $step between frames $i and ${i + 1}, its neighbouring steps are $around; steps ${steps.map {
                it?.let { s -> "%.1f".format(s) }
            }}"
        }
    }
    return null
}

internal fun retreatProblem(name: String, path: List<Float?>, tolerance: Float = RETREAT_DP): String? {
    val known = path.filterNotNull()
    if (known.size < 2) return null
    val start = known.first()
    val net = known.last() - start
    val direction = if (abs(net) < tolerance) {
        0f
    } else if (net > 0) {
        1f
    } else {
        -1f
    }
    var furthest = 0f
    for ((i, value) in path.withIndex()) {
        if (value == null) continue
        val along = (value - start) * direction
        if (direction == 0f) {
            if (abs(value - start) >
                tolerance
            ) {
                return "$name left its place by ${"%.1f".format(abs(value - start))} and came back (frame $i): ${path.map {
                    it?.let { v -> "%.1f".format(v) }
                }}"
            }
            continue
        }
        if (along <
            furthest - tolerance
        ) {
            return "$name went back by ${"%.1f".format(
                furthest - along,
            )} after reaching ${"%.1f".format(furthest)} (frame $i, net ${"%.1f".format(net)}): ${path.map {
                it?.let { v -> "%.1f".format(v) }
            }}"
        }
        furthest = maxOf(furthest, along)
    }
    return null
}

internal fun staysPutProblem(name: String, edges: List<Pair<Float, Float>?>, tolerance: Float = STAYS_PUT_DP, from: Int = 0): String? {
    val home = edges.firstOrNull() ?: return "$name was not drawn on the first frame"
    val moved = edges.indexOfFirst { it != null && (abs(it.first - home.first) > tolerance || abs(it.second - home.second) > tolerance) }
    if (moved >= 0) return "$name left its place at frame ${from + moved}: top and bottom ${edges[moved]}, on the first frame $home"
    val gone = edges.indexOf(null)
    return if (gone < 0) null else "$name was gone at frame ${from + gone}"
}

// [at] are shares of the region's width and height.
internal fun PixelMap.patchAt(region: Rect, at: List<Offset>): List<Color> = at.map {
    this[(region.left + region.width * it.x).toInt().coerceIn(0, width - 1), (region.top + region.height * it.y).toInt().coerceIn(0, height - 1)]
}

// Catches both a blank region and one that lets what lies behind show through: [drawn] says what may be seen there.
internal fun notDrawnProblem(name: String, patch: List<Color>, drawn: (Color) -> Boolean): String? {
    val wrong = patch.indices.filterNot { drawn(patch[it]) }
    return if (wrong.isEmpty()) null else "$name is blank or seen through at points $wrong: ${wrong.map { patch[it] }}"
}

// A crossfade takes several frames; a channel moving further than [limit] in one is a cut.
internal fun hardCutProblem(name: String, before: List<Color>, after: List<Color>, limit: Float = HARD_CUT): String? {
    val cut = before.indices.filter { channelDistance(before[it].toArgb(), after[it].toArgb()) > limit }
    return if (cut.isEmpty()) null else "$name cut in one frame at points $cut: ${cut.map { before[it] }} -> ${cut.map { after[it] }}"
}

private val unit255 = FloatArray(256) { it / 255f }

private fun PixelMap.argbAt(x: Int, y: Int) = buffer[bufferOffset + y * stride + x]

private fun premultiplied(argb: Int, shift: Int) = unit255[argb shr shift and 0xFF] * unit255[argb ushr 24]

internal fun channelDistance(a: Int, b: Int) = maxOf(
    abs(premultiplied(a, 16) - premultiplied(b, 16)),
    abs(premultiplied(a, 8) - premultiplied(b, 8)),
    abs(premultiplied(a, 0) - premultiplied(b, 0)),
)

internal fun List<Rect>.growBy(px: Float) = map { Rect(it.left - px, it.top - px, it.right + px, it.bottom + px) }

private fun channelsOf(argb: Int) = floatArrayOf(unit255[argb shr 16 and 0xFF], unit255[argb shr 8 and 0xFF], unit255[argb and 0xFF])

// During a flight outside the flying page and the places the caller names (the tile, the chrome) the window is the card under the
// backdrop: every pixel is the card's own pixel mixed toward the backdrop by one share per frame. A pixel that is not is a page
// drawn where no page flies, whatever its alpha.
internal fun ghostProblem(
    name: String,
    card: PixelMap,
    frame: PixelMap,
    allowed: List<Rect>,
    backdrop: Color = Color.Black,
    tolerance: Float = GHOST_TOLERANCE,
    minPixels: Int = GHOST_MIN_PX,
): String? {
    val width = minOf(card.width, frame.width)
    val height = minOf(card.height, frame.height)
    val skip = allowed.growBy(GHOST_EDGE_PX)
    val toward = floatArrayOf(backdrop.red, backdrop.green, backdrop.blue)
    val blocked = BooleanArray(width * height)
    for (rect in skip) {
        for (y in maxOf(0, ceil(rect.top).toInt()) until minOf(height, ceil(rect.bottom).toInt())) {
            for (x in maxOf(0, ceil(rect.left).toInt()) until minOf(width, ceil(rect.right).toInt())) blocked[y * width + x] = true
        }
    }
    fun outside(x: Int, y: Int) = !blocked[y * width + x]
    val shares = ArrayList<Float>()
    for (y in 0 until height step GHOST_FIT_STEP) {
        for (x in 0 until width step GHOST_FIT_STEP) {
            if (!outside(x, y)) continue
            val was = channelsOf(card.argbAt(x, y))
            val now = channelsOf(frame.argbAt(x, y))
            val channel = (0..2).maxBy { abs(was[it] - toward[it]) }
            val span = was[channel] - toward[channel]
            if (abs(span) > GHOST_FIT_SPAN) shares += (was[channel] - now[channel]) / span
        }
    }
    val share = shares.sorted().getOrElse(shares.size / 2) { 0f }.coerceIn(0f, 1f)
    var wrong = 0
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (!outside(x, y)) continue
            val was = channelsOf(card.argbAt(x, y))
            val now = channelsOf(frame.argbAt(x, y))
            if ((0..2).any { abs(now[it] - (was[it] + (toward[it] - was[it]) * share)) > tolerance }) {
                wrong++
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
    }
    if (wrong < minPixels) return null
    return "$name: $wrong px outside the flying page differ from the card by more than its dim (${"%.2f".format(share)}), in x $left..$right y $top..$bottom"
}

internal fun pageDrawnProblem(
    name: String,
    rest: Rect,
    pageOffset: Float,
    drawn: Rect?,
    window: Rect,
    slack: Float = PAGE_SLACK_PX,
    corner: Float = 0f,
): String? {
    val placed = rest.translate(pageOffset, 0f)
    if (!placed.overlaps(window)) return null
    val expected = placed.intersect(window)
    if (expected.width <= slack || expected.height <= slack) return null
    if (drawn == null) return "$name: blank, its page puts it at $expected"
    val rounded = cornerInset(corner, expected.width)
    val sides = listOf(drawn.left - expected.left, drawn.right - expected.right)
    val ends = listOf(drawn.top - expected.top, expected.bottom - drawn.bottom)
    if (sides.all { abs(it) <= slack } && ends.all { it >= -slack && it <= rounded + slack }) return null
    return "$name: drawn at $drawn, its page puts it at $expected"
}

private fun cornerInset(corner: Float, shown: Float): Float {
    if (shown >= corner) return 0f
    val short = corner - shown
    return corner - sqrt(corner * corner - short * short)
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.captureWindowLayers(): PixelMap {
    val roots = onAllNodes(isRoot()).fetchSemanticsNodes().size
    if (roots == 1) return onRoot().captureToImage().toPixelMap()
    val layers = (0 until roots).map { onAllNodes(isRoot())[it].captureToImage().toPixelMap() }
    return layers.reduce(::over)
}

internal fun over(below: PixelMap, above: PixelMap): PixelMap {
    val width = minOf(below.width, above.width)
    val height = minOf(below.height, above.height)
    val buffer = IntArray(width * height)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val top = above.argbAt(x, y)
            val bottom = below.argbAt(x, y)
            val topAlpha = unit255[top ushr 24]
            val bottomAlpha = unit255[bottom ushr 24]
            val alpha = topAlpha + bottomAlpha * (1f - topAlpha)
            buffer[y * width + x] = if (alpha == 0f) {
                Color(0f, 0f, 0f, alpha).toArgb()
            } else {
                fun channel(shift: Int): Float {
                    val fromTop = unit255[top shr shift and 0xFF] * topAlpha
                    val fromBottom = unit255[bottom shr shift and 0xFF] * bottomAlpha * (1f - topAlpha)
                    return (fromTop + fromBottom) / alpha
                }
                Color(channel(16), channel(8), channel(0), alpha).toArgb()
            }
        }
    }
    return PixelMap(buffer, width, height, 0, width)
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.traceFrames(
    frames: Int,
    stepMs: Long = 16,
    tags: List<String> = emptyList(),
    pixels: Boolean = false,
    probes: Map<String, () -> Float> = emptyMap(),
    drive: (Int) -> Unit = {},
): FrameTrace {
    val bounds = tags.associateWith { mutableListOf<Rect?>() }
    val series = probes.keys.associateWith { mutableListOf<Float>() }
    val images = mutableListOf<PixelMap>()
    fun sample() {
        for (tag in tags) {
            bounds.getValue(tag) +=
                onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()?.boundsInRoot
        }
        for ((name, probe) in probes) series.getValue(name) += probe()
        if (pixels) images += captureWindowLayers()
    }
    sample()
    repeat(frames) { frame ->
        drive(frame)
        mainClock.advanceTimeBy(stepMs)
        sample()
    }
    return FrameTrace(density.density, images.firstOrNull()?.let { it.width to it.height } ?: (0 to 0)).also {
        it.bounds += bounds
        it.series += series
        it.images += images
    }
}

// The radius of the circle whose corner cuts as much of the picture's bounding box as the picture's own corners do, in px: the area
// between a corner of the box and the picture, summed over the rows of the box's near half, is (1 - pi / 4) r squared.
internal fun cornerRadiusPx(width: Int, height: Int, inside: (x: Int, y: Int) -> Boolean): Float? {
    var left = width
    var right = -1
    var top = height
    var bottom = -1
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (!inside(x, y)) continue
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
        }
    }
    if (right < left || bottom < top) return null
    val rows = minOf(right - left + 1, bottom - top + 1) / 2
    if (rows < 2) return null
    fun cut(row: Int, fromLeft: Boolean): Int {
        val xs = if (fromLeft) left..right else right downTo left
        val first = xs.firstOrNull { inside(it, row) } ?: return (right - left + 1) / 2
        return abs(first - xs.first)
    }
    var deficit = 0
    for (i in 0 until rows) deficit += cut(top + i, true) + cut(top + i, false) + cut(bottom - i, true) + cut(bottom - i, false)
    return kotlin.math.sqrt(deficit / 4f / CORNER_DEFICIT)
}

internal fun cornerProblem(name: String, before: Float?, after: Float?, density: Float, toleranceDp: Float = CORNER_JUMP_DP): String? {
    if (before == null || after == null) return null
    val step = abs(after - before) / density
    if (step <= toleranceDp) return null
    return "$name corner jumped by ${"%.2f".format(
        step,
    )} dp at the hand-off: radius ${"%.2f".format(before / density)} dp -> ${"%.2f".format(after / density)} dp (limit $toleranceDp dp)"
}

internal fun handoverProblem(
    name: String,
    bounds: List<Rect?>,
    patches: List<List<Color>>,
    lastFlight: Int,
    positionTolerance: Float = 1f,
    colorTolerance: Float = 0.7f,
): String? {
    if (lastFlight !in 1 until bounds.lastIndex) return "$name: no flight-to-rest handover ($lastFlight of ${bounds.size} frames)"
    val flight = bounds[lastFlight] ?: return "$name: no marker in last flight frame $lastFlight"
    for (i in lastFlight + 1..bounds.lastIndex) {
        val rest = bounds[i] ?: return "$name: no marker in rest frame $i"
        val step = maxOf(abs(flight.left - rest.left), abs(flight.top - rest.top), abs(flight.right - rest.right), abs(flight.bottom - rest.bottom))
        if (step > positionTolerance) return "$name handover moved $step px at frame $i: $flight -> $rest"
        val a = patches[lastFlight]
        val b = patches[i]
        if (a.isEmpty() || a.size != b.size) return "$name: missing colour patch at handover frame $i"
        val delta = a.zip(b).maxOf { (x, y) -> oklabDistance(x, y) }
        if (delta > colorTolerance) return "$name handover colour stepped by $delta oklab at frame $i (limit $colorTolerance)"
    }
    return null
}

internal fun <T : Any> handoverOrderProblem(name: String, shown: List<T?>, from: T, to: T, gapBefore: Boolean = false): String? {
    val arrived = shown.indexOf(to)
    if (arrived < 0) return "$name never showed $to"
    val wrong = shown.indices.firstOrNull { i ->
        val now = shown[i]
        if (i >= arrived) now != to else now != from && !(gapBefore && now == null)
    } ?: return null
    return "$name shows ${shown[wrong] ?: "nothing"} at frame $wrong of ${shown.size}; $from hands over to $to, first shown at frame $arrived"
}

private fun samePicture(a: List<Color>, b: List<Color>, tolerance: Float) =
    a.isNotEmpty() && a.size == b.size && a.zip(b).all { (x, y) -> oklabDistance(x, y) <= tolerance }

internal fun drawnOnceProblem(
    name: String,
    thumb: List<List<Color>>,
    item: List<Color>,
    flight: List<Rect?>,
    thumbRegion: Rect,
    tolerance: Float = SAME_PICTURE_OKLAB,
): String? {
    for (i in thumb.indices) {
        val covered = flight.getOrNull(i)?.let { it.contains(thumbRegion.center) } ?: false
        if (!covered && samePicture(thumb[i], item, tolerance)) {
            val at = flight.getOrNull(i)
            return "$name is drawn twice at frame $i: the thumb shows the picture flying elsewhere (flight $at, thumb $thumbRegion)"
        }
    }
    return null
}

internal fun lostInkProblem(name: String, thumb: List<List<Color>>, empty: Color, tolerance: Float = SAME_PICTURE_OKLAB): String? {
    val gone = thumb.indexOfFirst { patch -> patch.isNotEmpty() && patch.all { oklabDistance(it, empty) <= tolerance } }
    return if (gone < 0) null else "$name lost its picture at frame $gone: the region shows only $empty"
}

internal fun playheadProblem(name: String, shown: List<Int?>, playedTo: Int = 0): String? {
    var last = playedTo
    var lastAt = -1
    for ((frame, at) in shown.withIndex()) {
        if (at == null) continue
        if (at < last) {
            val since = if (lastAt < 0) "after it played to $last" else "after $last at frame $lastAt"
            return "$name showed position $at at frame $frame $since: $shown"
        }
        last = at
        lastAt = frame
    }
    return null
}

internal fun playheadStallProblem(name: String, shown: List<Int?>, limit: Int): String? {
    var held = 0
    var last: Int? = null
    for ((frame, at) in shown.withIndex()) {
        if (at == null) continue
        held = if (at == last) held + 1 else 0
        last = at
        if (held > limit) return "$name held position $at for over $limit shown frames up to frame $frame: $shown"
    }
    return null
}

internal fun flightLandsProblem(
    name: String,
    bounds: List<Rect?>,
    landing: Rect,
    density: Float,
    screenWidth: Float? = null,
    landedCornerPx: Float? = null,
    landTolerancePx: Float = LAND_TOLERANCE_PX,
): String? {
    val flight = bounds.dropWhile { it == null }
    val first = flight.firstOrNull() ?: return "$name: the flight was never traced"
    val last = flight.last() ?: return "$name: the flight has no bounds in its last frame"
    val steps = flight.zipWithNext { a, b ->
        if (a == null || b == null) null else maxOf(abs(b.left - a.left), abs(b.top - a.top), abs(b.right - a.right), abs(b.bottom - a.bottom)) / density
    }
    jumpProblem(name, steps)?.let { return it }
    if (screenWidth != null && first.width < FULL_SCREEN_SHARE * screenWidth) {
        return "$name starts ${first.width} px wide, less than ${FULL_SCREEN_SHARE} of the screen ($screenWidth px): the flight does not leave the full-screen photo"
    }
    val miss = maxOf(abs(last.left - landing.left), abs(last.top - landing.top), abs(last.right - landing.right), abs(last.bottom - landing.bottom))
    if (miss > landTolerancePx) return "$name lands at $last, ${"%.1f".format(miss)} px off the picture $landing"
    if (landedCornerPx != null && landedCornerPx < last.minDimension / 2 - landTolerancePx) {
        return "$name lands with a corner radius of ${"%.1f".format(landedCornerPx)} px on a ${last.minDimension} px side: the picture is not a circle"
    }
    return null
}
