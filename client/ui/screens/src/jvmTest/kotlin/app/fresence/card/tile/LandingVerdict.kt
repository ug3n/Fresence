package app.fresence.card.tile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import app.fresence.ui.editor.height
import app.fresence.uikit.blinkProblem
import app.fresence.uikit.cornerProblem
import app.fresence.uikit.cornerRadiusPx
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.popProblem
import kotlin.math.abs
import kotlin.math.sqrt

internal class LandingShot(val flying: Boolean, val pixels: PixelMap)

internal class MarkerMask(val width: Int, val height: Int, val on: BooleanArray) {
    operator fun get(x: Int, y: Int) = on[y * width + x]
}

internal class MarkerPicture(val bounds: Rect?, val ink: Int, val blobs: Int, val centre: List<Color>) {
    override fun toString() = "bounds=$bounds ink=$ink blobs=$blobs centre=${centre.map { it.toArgb().toUInt().toString(16) }}"
}

internal class LandingRests(val source: PixelMap, val destination: PixelMap, val density: Float)

internal enum class LegKind { OPEN, CLOSE }

internal object LandingLimits {
    const val LANDING_DP = 2f
    const val SHADE_STEP = 0.02f
    const val TILELESS_SETTLE_EDGE = 4f
    const val OUTLINE_SEARCH = 12
    const val MIN_INK = 16
    const val BLOB_CELL = 4
    const val MIN_BLOB_CELLS = 3
    const val MARKER_MIN_CHROMA = 0.40f
    const val MARKER_HUE_SLACK = 0.025f
}

internal fun landingProblems(
    label: String,
    kind: LegKind,
    tileless: Boolean,
    shots: List<LandingShot>,
    marker: Color,
    destination: Rect?,
    landing: Float,
    rests: LandingRests,
    trace: StringBuilder = StringBuilder(),
    save: (PixelMap, Int) -> Unit = { _, _ -> },
): List<String> {
    val masks = shots.map { it.pixels.mask(marker) }
    val pictures = shots.mapIndexed { index, shot -> shot.pixels.picture(marker, mask = masks[index]) }
    pictures.forEachIndexed { index, picture -> trace.appendLine("  frame=$index flying=${shots[index].flying} $picture") }
    val vanishes = tileless && kind == LegKind.CLOSE
    val problems = mutableListOf<String>()
    val doubled = pictures.indices.filter { pictures[it].blobs > 1 }
    if (doubled.isNotEmpty()) problems += "$label showed two pictures on frames $doubled"
    val appears = if (tileless && kind == LegKind.OPEN) pictures.indexOfFirst { it.ink > 0 }.coerceAtLeast(0) else 0
    val ink = pictures.drop(appears).map { it.ink.toFloat() }
    if (vanishes) {
        blinkProblem(label, ink.reversed(), tolerance = 0f)?.let { problems += "$it (frames reversed)" }
    } else {
        blinkProblem(
            label,
            ink,
            tolerance = if (tileless) LandingLimits.TILELESS_SETTLE_EDGE else 0f,
            from = appears,
            mustStayVisible = !tileless || kind != LegKind.OPEN || appears == 0,
        )?.let { problems += it }
    }
    popProblem(label, pictures.map { picture -> picture.bounds?.let { it.width * it.height } ?: 0f }, minInk = 1f)?.let { problems += it }
    val lastFlight = shots.indexOfLast { it.flying }
    if (lastFlight !in 0 until shots.lastIndex) return problems + "$label: no flight-to-rest handover, last flying frame $lastFlight of ${shots.size}"
    val shownFlight = (0..lastFlight).filter { shots[it].flying && pictures[it].ink > 0 }
    if (shownFlight.isNotEmpty()) {
        val first = shownFlight.first()
        val final = shownFlight.last()
        val departing = rests.source.corner(marker)
        val arriving = rests.destination.corner(marker)
        val firstCorner = shots[first].pixels.corner(marker, masks[first])
        val finalCorner = shots[final].pixels.corner(marker, masks[final])
        trace.appendLine(
            "  $label corners departing=${departing?.div(rests.density)} firstflight=${firstCorner?.div(rests.density)} " +
                "lastflight=${finalCorner?.div(rests.density)} arriving=${arriving?.div(rests.density)} frames=$first..$final",
        )
        cornerProblem("$label first flight frame $first against the source at rest", departing, firstCorner, rests.density)?.let { problems += it }
        cornerProblem("$label last flight frame $final against the destination at rest", finalCorner, arriving, rests.density)?.let { problems += it }
    }
    if (vanishes) {
        val last = pictures.lastOrNull { it.bounds != null }?.bounds
        if (last != null && destination != null && destination.inflate(landing).intersect(last) != last) {
            problems += "$label: the last visible picture $last is outside where it grew from $destination"
        }
        if (pictures.last().ink > 0) problems += "$label: the picture is still drawn at rest: ${pictures.last()}"
        return problems
    }
    val rest = pictures.drop(lastFlight)
    jumpProblem("$label landing", rest.zipWithNext { a, b -> edgeStep(a.bounds, b.bounds) }, minJumpDp = landing, referenceSteps = listOf(0f))?.let {
        problems +=
            it
    }
    val flightShade = rest.first().centre
    val shade = rest.drop(1).mapNotNull { picture ->
        picture.centre.takeIf { it.size == flightShade.size && it.isNotEmpty() }?.zip(flightShade)?.maxOf { (a, b) -> oklabDistance(a, b) }
    }.maxOrNull()
    if (shade == null) {
        problems += "$label: no shade to compare at the landing"
    } else if (shade >= LandingLimits.SHADE_STEP) {
        problems += "$label landing stepped the shade by ${"%.3f".format(shade)} oklab (limit ${LandingLimits.SHADE_STEP})"
    }
    val (outline, where) = outlineStep(masks[lastFlight], masks[lastFlight + 1])
    if (outline > landing) {
        listOf(lastFlight, lastFlight + 1).forEach { save(shots[it].pixels, it) }
        problems += "$label landing moved the outline by ${"%.1f".format(outline)} px at frame ${lastFlight + 1}, $where (limit $landing)"
    }
    val landed = pictures.last().bounds
    if (destination != null && (landed == null || edgeStep(landed, destination)!! > landing)) {
        problems += "$label rests at $landed instead of its destination $destination"
    }
    return problems
}

internal fun edgeStep(a: Rect?, b: Rect?): Float? =
    if (a == null || b == null) null else maxOf(abs(a.left - b.left), abs(a.top - b.top), abs(a.right - b.right), abs(a.bottom - b.bottom))

internal fun outlineStep(a: MarkerMask, b: MarkerMask): Pair<Float, String> {
    var worst = 0f
    var where = ""
    for ((from, to) in listOf(a to b, b to a)) {
        for (y in 0 until from.height) {
            for (x in 0 until from.width) {
                if (!from.edge(x, y)) continue
                val distance = to.nearestEdge(x, y)
                if (distance > worst) {
                    worst = distance
                    where = "edge at ($x, $y)"
                }
            }
        }
    }
    return worst to where
}

private fun MarkerMask.edge(x: Int, y: Int): Boolean =
    this[x, y] && (x == 0 || y == 0 || x == width - 1 || y == height - 1 || !this[x - 1, y] || !this[x + 1, y] || !this[x, y - 1] || !this[x, y + 1])

private fun MarkerMask.nearestEdge(x: Int, y: Int): Float {
    var best = LandingLimits.OUTLINE_SEARCH.toFloat()
    for (dy in -LandingLimits.OUTLINE_SEARCH..LandingLimits.OUTLINE_SEARCH) {
        for (dx in -LandingLimits.OUTLINE_SEARCH..LandingLimits.OUTLINE_SEARCH) {
            val nx = x + dx
            val ny = y + dy
            if (nx !in 0 until width || ny !in 0 until height || !edge(nx, ny)) continue
            best = minOf(best, sqrt((dx * dx + dy * dy).toFloat()))
        }
    }
    return best
}

internal fun PixelMap.corner(marker: Color, mask: MarkerMask = mask(marker)): Float? = cornerRadiusPx(width, height) { x, y -> mask[x, y] }

internal fun PixelMap.mask(marker: Color): MarkerMask {
    val chroma = marker.chroma()
    val markerLow = minOf(marker.red, marker.green, marker.blue)
    val rr = (marker.red - markerLow) / chroma
    val rg = (marker.green - markerLow) / chroma
    val rb = (marker.blue - markerLow) / chroma
    val raw = BooleanArray(width * height)
    for (y in 0 until height) {
        val row = bufferOffset + y * stride
        for (x in 0 until width) {
            val argb = buffer[row + x]
            val red = ((argb shr 16) and 0xFF) / 255f
            val green = ((argb shr 8) and 0xFF) / 255f
            val blue = (argb and 0xFF) / 255f
            val low = minOf(red, green, blue)
            val own = maxOf(red, green, blue) - low
            raw[y * width + x] = own >= LandingLimits.MARKER_MIN_CHROMA &&
                maxOf(abs((red - low) / own - rr), abs((green - low) / own - rg), abs((blue - low) / own - rb)) < LandingLimits.MARKER_HUE_SLACK
        }
    }
    val eroded = BooleanArray(width * height) { i ->
        val x = i % width
        val y = i / width
        raw[i] && raw[y * width + (x - 1).coerceAtLeast(0)] && raw[y * width + (x + 1).coerceAtMost(width - 1)] &&
            raw[(y - 1).coerceAtLeast(0) * width + x] && raw[(y + 1).coerceAtMost(height - 1) * width + x]
    }
    return MarkerMask(width, height, eroded)
}

private fun Color.chroma() = maxOf(red, green, blue) - minOf(red, green, blue)

internal fun PixelMap.picture(marker: Color, within: Rect? = null, mask: MarkerMask = mask(marker)): MarkerPicture {
    val area = within ?: Rect(0f, 0f, width.toFloat(), height.toFloat())
    var left = width
    var right = -1
    var top = height
    var bottom = -1
    var ink = 0
    for (y in area.top.toInt().coerceAtLeast(0) until area.bottom.toInt().coerceAtMost(height)) {
        for (x in area.left.toInt().coerceAtLeast(0) until area.right.toInt().coerceAtMost(width)) {
            if (!mask[x, y]) continue
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            ink++
        }
    }
    if (ink < LandingLimits.MIN_INK) return MarkerPicture(null, 0, 0, emptyList())
    val bounds = Rect(left.toFloat(), top.toFloat(), right + 1f, bottom + 1f)
    val centre = bounds.center
    val patch = (centre.y.toInt() - 1..centre.y.toInt() + 1).flatMap { y ->
        (centre.x.toInt() - 1..centre.x.toInt() + 1).map { x -> this[x.coerceIn(0, width - 1), y.coerceIn(0, height - 1)] }
    }
    return MarkerPicture(bounds, ink, mask.blobs(), patch)
}

private fun MarkerMask.blobs(): Int {
    val cell = LandingLimits.BLOB_CELL
    val columns = width / cell
    val rows = height / cell
    val cells = BooleanArray(columns * rows) { index ->
        val cx = index % columns * cell
        val cy = index / columns * cell
        var count = 0
        for (y in cy until cy + cell) for (x in cx until cx + cell) if (this[x, y]) count++
        count >= cell
    }
    val visited = BooleanArray(cells.size)
    var blobs = 0
    for (start in cells.indices) {
        if (!cells[start] || visited[start]) continue
        var size = 0
        val stack = ArrayDeque(listOf(start))
        visited[start] = true
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            size++
            val cx = current % columns
            val cy = current / columns
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val nx = cx + dx
                    val ny = cy + dy
                    if (nx !in 0 until columns || ny !in 0 until rows) continue
                    val next = ny * columns + nx
                    if (cells[next] && !visited[next]) {
                        visited[next] = true
                        stack.addLast(next)
                    }
                }
            }
        }
        if (size >= LandingLimits.MIN_BLOB_CELLS) blobs++
    }
    return blobs
}
