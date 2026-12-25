package app.fresence.card.tile

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.media.PosterChipRadius
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.ui.app.ColdCache
import app.fresence.ui.app.NEVER_DECODED
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TileShape
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val END_MS = 10400L
private const val SETTLE_MS = 1400L
private const val ART_WAIT_MS = 600L
private const val TEXT_LUMA = 0.5f
private const val FULL_INK = 0.95f
private const val SHIFT_PX = 24
private const val ART_GAP = 14
private const val PRESENT_SHARE = 0.03f
private const val FLASH_GAP_MS = 48L
private const val PHONE_WIDTH_DP = 360
private val ChipBand = 24.dp
private val MaxStep = 4.dp

private data class Tune(
    val title: String,
    val artist: String,
    val art: Cover?,
    val playing: Boolean = true,
    val progress: Float = 0.3f,
    val idle: Boolean = false,
) {
    val text get() = copy(playing = true, progress = 0f)
}

private class Cover(val name: String, val dark: Color, val light: Color, val hold: Long? = null) {
    lateinit var path: String
    val file get() = name + when (hold) {
        null -> ""
        NEVER_DECODED -> "_never"
        else -> "_d$hold"
    } + ".png"
}

private enum class StressSize(val cols: Int, val rows: Int, val vinyl: Boolean = false) {
    Poster(2, 2),
    Wide(4, 1),
    Strip(2, 1),
    Vinyl(2, 2, vinyl = true),
    ;

    fun dp(): DpSize {
        val cell = cellSize(PHONE_WIDTH_DP.dp)
        return DpSize(span(cols, cell), span(rows, cell))
    }
}

private val Neon = Cover("neon", Color(0xFF6A123A), Color(0xFF2A0A55))
private val Blue = Cover("blue", Color(0xFF0D2A6A), Color(0xFF084A7A))
private val Green = Cover("green", Color(0xFF1B4D2A), Color(0xFF0E3014))
private val Amber = Cover("amber", Color(0xFF8A3B00), Color(0xFF5A2805))
private val Violet = Cover("violet", Color(0xFF4A0D6A), Color(0xFF2A0D3A))
private val Teal = Cover("teal", Color(0xFF003A35), Color(0xFF005A50))
private val Late = Cover("late", Color(0xFF6A1A0A), Color(0xFF401030), hold = ART_WAIT_MS / STRESS_FRAME_MS)
private val Ghost = Cover("ghost", Color(0xFF550000), Color(0xFF000055), hold = NEVER_DECODED)
private val Arts = listOf(Neon, Blue, Green, Amber, Violet, Teal, Late, Ghost)

private val NeonHighway = Tune("Neon Highway", "Midnight Drive", Neon)
private val BlueLagoon = Tune("Blue Lagoon", "Coral Reef", Blue)
private val GreenHill = Tune("Green Hill", "Meadow Tones", Green)
private val AmberDusk = Tune("Amber Dusk", "Sunset Choir", Amber)
private val VioletRain = Tune("Violet Rain", "Storm Era", Violet)
private val LongTitle = Tune("A Very Long Song Title That Will Not Fit In One Line (Remastered 2024)", "Archive Band", Teal)
private val TiredOfFighting = Tune("Aren't You Tired of Fighting", "aerune", Amber)
private val UrFake = Tune("ur fake", "5hy, Sence", Green)
private val Idle = Tune("", "", null, playing = false, idle = true)

private val Playlist = listOf(
    StressStep(0, "rest: Neon Highway", NeonHighway),
    StressStep(400, "change 1/5: Blue Lagoon", BlueLagoon),
    StressStep(592, "change 2/5 (+190 ms): Green Hill", GreenHill),
    StressStep(704, "change 3/5 (+110 ms): Amber Dusk", AmberDusk),
    StressStep(960, "change 4/5 (+250 ms): Violet Rain", VioletRain),
    StressStep(1104, "change 5/5 (+140 ms): long title", LongTitle),
    StressStep(1808, "A to B: Blue Lagoon", BlueLagoon, still = true),
    StressStep(1904, "B back to A mid-swap: long title", LongTitle),
    StressStep(2512, "pause", LongTitle.copy(playing = false), still = true),
    StressStep(2656, "resume at 40%", LongTitle.copy(progress = 0.4f), still = true),
    StressStep(3008, "change: Green Hill at 50%", GreenHill.copy(progress = 0.5f)),
    StressStep(3104, "pause mid-swap", GreenHill.copy(progress = 0.5f, playing = false), still = true),
    StressStep(3264, "resume", GreenHill.copy(progress = 0.5f), still = true),
    StressStep(3600, "playing to idle", Idle),
    StressStep(3808, "idle to playing (+200 ms): Amber Dusk", AmberDusk),
    StressStep(4208, "art decodes in 600 ms: Late Bloomer", Tune("Late Bloomer", "Slow Fade", Late)),
    StressStep(4464, "change before the late art lands: Violet Rain", VioletRain),
    StressStep(5008, "art never arrives: Ghost Tune", Tune("Ghost Tune", "No Cover", Ghost)),
    StressStep(6200, "back to Neon Highway", NeonHighway),
    StressStep(7400, "two-line title: Aren't You Tired of Fighting", TiredOfFighting),
    StressStep(8600, "one-line title: ur fake", UrFake),
)

private const val ONE_TEXT = "one text at a time, no two titles or artists drawn over each other"
private const val NOT_CUT = "a shown text is never cut"
private const val NO_PLACEHOLDER = "the art never drops to a flat placeholder"
private const val CHIP = "the chip keeps its bottom and moves its top at most 4 dp a frame"
private const val TITLES_MOVE = "titles move at most 4 dp a frame"
private const val STILL = "pause, resume and a value back inside the hold change nothing but the bar"
private const val BAR = "the bar stays lit while a track plays on"
private const val NO_FLASH = "an art that left never comes back unasked"
private const val AGREE = "a fully shown text sits over its own art"
private const val REST = "a settled frame equals a cold render"
private const val CHIP_HOLDS = "the chip never shrinks below the smallest chip of a settled track"
private const val DISC_STILL = "the vinyl disc keeps its place and size"
private const val LINES_TOGETHER = "the title and the artist line of a track show together"
private const val SHOWN_STAYS = "a shown title stays put, the box glides while its text is hidden"
private val Rules = listOf(
    ONE_TEXT, NOT_CUT, NO_PLACEHOLDER, CHIP, TITLES_MOVE, STILL, BAR, NO_FLASH, AGREE, REST, CHIP_HOLDS, DISC_STILL, LINES_TOGETHER, SHOWN_STAYS,
)
private const val APART_MS = 150L
private const val LINE_INK_PX = 12

class MediaTileStressTest {
    private val cold = ColdCache(holdOf = { name -> Arts.firstOrNull { it.file == name }?.hold })

    init {
        val dir = File(repoRoot(), "unsynced/tile-stress/art")
        Arts.forEach { it.path = checker(File(dir, it.file), it.dark, it.light) }
    }

    private fun view(size: StressSize, track: Tune): WidgetView {
        val widget = tile(
            WidgetKind.MEDIA,
            Place(col = 0, row = 0, cols = size.cols, rows = size.rows),
            form = if (size.vinyl) Form.FORM_VINYL else null,
            shape = TileShape.TILE_SHAPE_ROUNDED,
        )
        val media = if (track.idle) {
            Media(kind = MediaKind.MEDIA_KIND_MUSIC)
        } else {
            Media(
                kind = MediaKind.MEDIA_KIND_MUSIC,
                playing = track.playing,
                title = track.title,
                artist = track.artist,
                art_url = track.art?.path.orEmpty(),
                length = 200.seconds.toWire(),
                position = (200 * track.progress).roundToInt().seconds.toWire(),
                position_at = stressNow().toWire(),
            )
        }
        return listOf(widget).views(elements { media(media) }).single()
    }

    private fun run(size: StressSize) {
        val stage = StressStage<Tune>(size.dp(), cold) { WidgetTile(view(size, it), null, null, false, Modifier.fillMaxSize()) }
        val values = Playlist.map { it.value.text }.distinct()
        val frames = stressOut()?.let { File(it, "frames-${size.name.lowercase()}") }
        val restShot = stage.rest(values, frames?.let { File(it.path + "-rest") })
        val rests = values.withIndex().associate { (i, value) -> value to restShot.lanes[i] }
        val w = restShot.subject.bounds.width.roundToInt()
        val h = restShot.subject.bounds.height.roundToInt()
        val region = BooleanArray(w * h).also { r -> rests.values.forEach { textRegion(it, w, h, r) } }
        val masks = rests.mapValues { (_, lane) -> TextMask.of(restShot.px, lane, region, w, h) }
        val contract = Contract(Rules)
        val restAt = Playlist.restPoints(END_MS, SETTLE_MS).toMap()
        val seen = HashMap<Cover, Long>()
        val asked = HashMap<Cover, Long>()
        var before: Shot? = null
        var beforeText: Pair<Tune, Fit>? = null
        val tracks = rests.filterKeys { !it.idle }.values
        val smallestChip = tracks.mapNotNull { it.slots["chip"]?.height }.minOrNull()
        val restDisc = tracks.firstNotNullOfOrNull { it.slots["disc"] }
        var apartSince: Long? = null
        var shownTitleTop: Float? = null
        stage.play(Playlist, END_MS, frames) { shot ->
            val t = shot.t
            val steps = Playlist.filter { it.t <= t }
            val target = steps.last()
            steps.forEach { step -> step.value.art?.let { asked[it] = step.t } }
            val subject = shot.subject
            val origin = subject.bounds
            val holdsText = subject.textHolder()
            val text = pixels(shot.px, origin, w, h) { x, y ->
                region[y * w + x] && shot.px.luma(origin.ix + x, origin.iy + y) > TEXT_LUMA && holdsText(x, y)
            }
            val match = masks.bestFit(text)
            if (match.second.unexplained > maxOf(6, text.size * 3 / 100)) {
                contract.fail(ONE_TEXT, t, "${match.second.unexplained} of ${text.size} text pixels fit no single text")
            }
            val (matched, fit) = match
            val inked = fit.coverage > 0.8f && masks.getValue(matched).ink(shot.px, origin, fit.dy) > FULL_INK
            if (inked && fit.cutRows > 0) contract.fail(NOT_CUT, t, "${matched.title.ifEmpty { "idle" }} lost ${fit.cutRows} rows")
            val art = subject.artRegion()
            val sinceIdle = Playlist.lastOrNull { it.t <= t && it.value.idle }?.t
            val idleNear = target.value.idle || (sinceIdle != null && t - sinceIdle < SETTLE_MS)
            if (!size.vinyl && art != null && t >= ART_WAIT_MS + 100 && !idleNear) {
                val flat = shot.px.flatShare(art, listOfNotNull(subject.slots["chip"]?.chipBand()))
                if (flat > 0.9f) contract.fail(NO_PLACEHOLDER, t, "art region ${(flat * 100).roundToInt()}% one colour")
            }
            val shares = art?.let { artShares(shot.px, it, subject.slots["chip"]?.chipBand()) }.orEmpty()
            shares.filter { it.value >= PRESENT_SHARE }.keys.forEach { a ->
                val last = seen[a]
                if (last != null && t - last > FLASH_GAP_MS &&
                    (asked[a] ?: -1) < last
                ) {
                    contract.fail(NO_FLASH, t, "${a.name} came back ${t - last} ms after it left")
                }
                seen[a] = t
            }
            val artOfMatch = matched.art?.takeUnless { it.hold == NEVER_DECODED }
            if (inked && art != null) {
                val need = if (size.vinyl) 0.05f else 0.15f
                val foreign = shares.filter { it.key != artOfMatch && it.value >= need }.keys
                if ((shares[artOfMatch] ?: 0f) < need &&
                    foreign.isNotEmpty()
                ) {
                    contract.fail(AGREE, t, "${matched.title.ifEmpty { "idle" }} shown over ${foreign.joinToString { it.name }}")
                }
            }
            before?.subject?.let { prev ->
                val a = prev.slots["chip"]
                val b = subject.slots["chip"]
                if (a != null && b != null) {
                    if (abs(a.bottom - b.bottom) > 1f) contract.fail(CHIP, t, "bottom moved ${abs(a.bottom - b.bottom).roundToInt()} px")
                    if (abs(a.top - b.top) > MaxStep.value.dpPx) contract.fail(CHIP, t, "top jumped ${abs(a.top - b.top).roundToInt()} px")
                }
            }
            val seenText = beforeText
            if (seenText != null && seenText.first == matched && seenText.second.coverage > 0.5f && fit.coverage > 0.5f) {
                val jump = abs(seenText.second.dy - fit.dy)
                if (jump > MaxStep.value.dpPx) contract.fail(TITLES_MOVE, t, "${matched.title.ifEmpty { "idle" }} jumped $jump px")
            }
            beforeText = matched to fit
            val chipNow = subject.slots["chip"]
            if (smallestChip != null && chipNow != null && !idleNear && chipNow.height < smallestChip - 1f) {
                contract.fail(CHIP_HOLDS, t, "chip ${chipNow.height.roundToInt()} px, the smallest settled one ${smallestChip.roundToInt()} px")
            }
            val disc = subject.slots["disc"]
            if (restDisc != null && disc != null && !idleNear && (abs(disc.top - restDisc.top) > 1f || abs(disc.height - restDisc.height) > 1f)) {
                val settled = "${restDisc.top.roundToInt()}+${restDisc.height.roundToInt()}"
                contract.fail(DISC_STILL, t, "disc ${disc.top.roundToInt()}+${disc.height.roundToInt()}, settled $settled")
            }
            val title = subject.lineInk(shot.px, "title")
            val artist = subject.lineInk(shot.px, "artist")
            val apart = !idleNear && title != null && artist != null && (title >= LINE_INK_PX) != (artist >= LINE_INK_PX)
            val since = if (apart) apartSince ?: t else null
            apartSince = since
            if (since != null && t - since > APART_MS) contract.fail(LINES_TOGETHER, t, "title $title px of ink, artist $artist px for ${t - since} ms")
            val titleTop = subject.slots["title"]?.top?.takeIf { !idleNear && title != null && title >= LINE_INK_PX }
            val lastTop = shownTitleTop
            if (titleTop != null && lastTop != null && abs(titleTop - lastTop) > 1f) {
                contract.fail(SHOWN_STAYS, t, "shown title moved from ${lastTop.roundToInt()} to ${titleTop.roundToInt()}")
            }
            shownTitleTop = titleTop
            val control = shot.lanes[1]
            val moved = stillGap(shot.px, subject, control, w, h)
            if (moved > 12) contract.fail(STILL, t, "$moved pixels differ from the lane that never paused")
            val playsOn = !target.value.idle && inked && matched == target.value.text && t > ART_WAIT_MS
            if (playsOn && !size.vinyl) {
                val bar = subject.slots["progress"]
                if (bar == null) {
                    contract.fail(BAR, t, "bar gone")
                } else {
                    var lit = 0f
                    bar.forEachPixel(shot.px) { x, y -> lit = maxOf(lit, shot.px.luma(x, y)) }
                    if (lit < 0.35f) contract.fail(BAR, t, "bar ink at luma ${(lit * 100).roundToInt()}%")
                }
            }
            restAt[t]?.let { value ->
                val off = restGap(shot.px, subject, restShot.px, rests.getValue(value.text), w, h)
                if (off > w * h / 200) contract.fail(REST, t, "$off pixels off the cold render of ${value.title.ifEmpty { "idle" }}")
            }
            before = shot
        }
        val out = stressOut()
        if (out != null && frames != null) encodeClips(frames, out, "media-${size.name.lowercase()}", Playlist.map { it.t to it.label })
        val report = contract.report("media ${size.name} ${size.cols}x${size.rows}")
        println(report)
        assertTrue(contract.passed, report)
    }

    private fun Lane.artRegion(): Rect? = slots["art"] ?: slots["disc"]

    private fun Lane.lineInk(px: PixelMap, slot: String): Int? {
        val region = slots[slot] ?: return null
        var ink = 0
        region.forEachPixel(px) { x, y -> if (px.luma(x, y) > TEXT_LUMA) ink++ }
        return ink
    }

    private fun textRegion(lane: Lane, w: Int, h: Int, into: BooleanArray) {
        val origin = lane.bounds
        val art = lane.slots["art"]
        val disc = lane.slots["disc"]
        val chip = lane.slots["chip"]
        for (y in 0 until h) {
            for (x in 0 until w) {
                val gx = origin.ix + x
                val gy = origin.iy + y
                val outside = art?.has(gx, gy) != true && disc?.has(gx, gy) != true
                if (outside || chip?.has(gx, gy) == true) into[y * w + x] = true
            }
        }
    }

    private fun Rect.chipBand() = copy(top = top - ChipBand.value.dpPx)

    private fun artShares(px: PixelMap, region: Rect, chip: Rect?): Map<Cover, Float> {
        val dark = IntArray(Arts.size)
        val light = IntArray(Arts.size)
        var n = 0
        var last = 0
        var lastDark = NO_ART
        var lastLight = NO_ART
        region.forEachPixel(px) { x, y ->
            if (chip?.has(x, y) == true) return@forEachPixel
            val c = px.argb(x, y)
            if (n == 0 || c != last) {
                last = c
                lastDark = ArtDarks.indexOfFirst { channelGap(c, it) <= ART_GAP }
                lastLight = ArtLights.indexOfFirst { channelGap(c, it) <= ART_GAP }
            }
            n++
            if (lastDark != NO_ART) dark[lastDark]++
            if (lastLight != NO_ART) light[lastLight]++
        }
        return Arts.indices.filter { dark[it] > 0 && light[it] > 0 }.associate { Arts[it] to 2f * minOf(dark[it], light[it]) / n }
    }

    private fun stillGap(px: PixelMap, a: Lane, b: Lane, w: Int, h: Int): Int {
        var moved = 0
        val skipped = BooleanArray(w * h)
        listOf(a, b).forEach { lane -> (lane.bar + listOfNotNull(lane.slots["disc"])).forEach { it.markInto(skipped, lane.bounds, w, h) } }
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (skipped[y * w + x]) continue
                if (channelGap(px.argb(a.bounds.ix + x, a.bounds.iy + y), px.argb(b.bounds.ix + x, b.bounds.iy + y)) > 8) moved++
            }
        }
        return moved
    }

    private fun restGap(px: PixelMap, lane: Lane, rest: PixelMap, restLane: Lane, w: Int, h: Int): Int {
        var off = 0
        val skipped = BooleanArray(w * h)
        (lane.bar + listOfNotNull(lane.slots["disc"])).forEach { it.markInto(skipped, lane.bounds, w, h) }
        restLane.bar.forEach { it.markInto(skipped, restLane.bounds, w, h) }
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (skipped[y * w + x]) continue
                if (channelGap(px.argb(lane.bounds.ix + x, lane.bounds.iy + y), rest.argb(restLane.bounds.ix + x, restLane.bounds.iy + y)) > 24) off++
            }
        }
        return off
    }

    @Test
    fun posterPlayerHoldsTheContractUnderStress() = run(StressSize.Poster)

    @Test
    fun widePlayerHoldsTheContractUnderStress() = run(StressSize.Wide)

    @Test
    fun stripPlayerHoldsTheContractUnderStress() = run(StressSize.Strip)

    @Test
    fun vinylHoldsTheContractUnderStress() = run(StressSize.Vinyl)
}

private fun Rect.markInto(cells: BooleanArray, bounds: Rect, w: Int, h: Int) {
    val rows = (top.toInt() - bounds.iy - 1).coerceAtLeast(0) until (bottom.toInt() - bounds.iy + 2).coerceAtMost(h)
    val cols = (left.toInt() - bounds.ix - 1).coerceAtLeast(0) until (right.toInt() - bounds.ix + 2).coerceAtMost(w)
    for (y in rows) for (x in cols) if (has(bounds.ix + x, bounds.iy + y)) cells[y * w + x] = true
}

private fun Lane.textHolder(): (Int, Int) -> Boolean {
    val chip = slots["chip"]?.deflate(1f)
    val radius = PosterChipRadius.value.dpPx - 1f
    return { x, y ->
        val gx = bounds.ix + x
        val gy = bounds.iy + y
        chip?.hasRounded(gx, gy, radius) != false && bar.none { it.has(gx, gy) }
    }
}

private val Color.argbInt: Int
    get() = (0xFF shl 24) or ((red * 255).roundToInt() shl 16) or ((green * 255).roundToInt() shl 8) or (blue * 255).roundToInt()

private const val NO_ART = -1
private val ArtDarks = Arts.map { it.dark.argbInt }.toIntArray()
private val ArtLights = Arts.map { it.light.argbInt }.toIntArray()

private inline fun pixels(px: PixelMap, origin: Rect, w: Int, h: Int, take: (Int, Int) -> Boolean): IntArray {
    val out = ArrayList<Int>()
    for (y in 0 until minOf(h, px.height - origin.iy)) for (x in 0 until minOf(w, px.width - origin.ix)) if (take(x, y)) out += y * w + x
    return out.toIntArray()
}

private val Shifts = (0..SHIFT_PX).flatMap { if (it == 0) listOf(0) else listOf(-it, it) }

private class Shift(val unexplained: Int, val dy: Int)

private class Fit(val unexplained: Int, val coverage: Float, val cutRows: Int, val dy: Int)

private fun Map<Tune, TextMask>.bestFit(text: IntArray): Pair<Tune, Fit> {
    var best: Triple<Tune, TextMask, Shift>? = null
    forEach { (track, mask) -> mask.shift(text, best?.third?.unexplained ?: Int.MAX_VALUE)?.let { best = Triple(track, mask, it) } }
    val (track, mask, shift) = checkNotNull(best)
    return track to mask.fit(text, shift)
}

// The text pixels of one settled state in lane coordinates, dilated by a pixel for antialiasing.
private class TextMask(
    private val mask: BooleanArray,
    private val wide: BooleanArray,
    private val luma: FloatArray,
    private val w: Int,
    private val h: Int,
    private val size: Int,
) {
    // Median of shot luma over rest luma on the mask: a fade dims every glyph pixel, a cut keeps the rest at full ink.
    fun ink(px: PixelMap, origin: Rect, dy: Int): Float {
        val ratios = FloatArray(size)
        var n = 0
        for (y in 0 until h) {
            val sy = y + dy
            if (sy !in 0 until h) continue
            for (x in 0 until w) if (mask[y * w + x]) ratios[n++] = px.luma(origin.ix + x, origin.iy + sy) / luma[y * w + x]
        }
        ratios.sort(0, n)
        return if (n == 0) 1f else ratios[n / 2]
    }

    // The shift with the fewest text pixels outside the mask, null when no shift has fewer than `below`.
    fun shift(text: IntArray, below: Int): Shift? {
        var best: Shift? = null
        for (dy in Shifts) {
            val limit = best?.unexplained ?: below
            var miss = 0
            for (p in text) {
                val at = p - dy * w
                if (at !in wide.indices || !wide[at]) if (++miss >= limit) break
            }
            if (miss < limit) best = Shift(miss, dy)
        }
        return best
    }

    fun fit(text: IntArray, shift: Shift): Fit {
        val best = shift.unexplained
        val bestDy = shift.dy
        if (size == 0) return Fit(best, 1f, 0, bestDy)
        val hit = BooleanArray(w * h)
        for (p in text) {
            val y = p / w - bestDy
            if (y in 0 until h) hit[y * w + p % w] = true
        }
        var covered = 0
        var cut = 0
        for (y in 0 until h) {
            var row = 0
            var rowHit = 0
            for (x in 0 until w) {
                if (!mask[y * w + x]) continue
                row++
                if (hit[y * w + x] || (x > 0 && hit[y * w + x - 1]) || (x < w - 1 && hit[y * w + x + 1])) rowHit++
            }
            covered += rowHit
            if (row >= 6 && rowHit < row * 0.05f) cut++
        }
        return Fit(best, covered.toFloat() / size, cut, bestDy)
    }

    companion object {
        fun of(px: PixelMap, lane: Lane, region: BooleanArray, w: Int, h: Int): TextMask {
            val o = lane.bounds
            val mask = BooleanArray(w * h)
            val luma = FloatArray(w * h)
            var size = 0
            val holdsText = lane.textHolder()
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val l = px.luma(o.ix + x, o.iy + y)
                    if (region[y * w + x] && l > TEXT_LUMA && holdsText(x, y)) {
                        mask[y * w + x] = true
                        luma[y * w + x] = l
                        size++
                    }
                }
            }
            val wide = BooleanArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (!mask[y * w + x]) continue
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val nx = x + dx
                            val ny = y + dy
                            if (nx in 0 until w && ny in 0 until h) wide[ny * w + nx] = true
                        }
                    }
                }
            }
            return TextMask(mask, wide, luma, w, h, size)
        }
    }
}
