package app.fresence.card.builtin

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.fresence.card.media.BACKDROP_ALPHA
import app.fresence.card.media.BADGE_SCRIM_ALPHA
import app.fresence.card.media.CELL_DISC
import app.fresence.card.media.DECK_CENTER_X
import app.fresence.card.media.DECK_CENTER_Y
import app.fresence.card.media.DISC_OF_SIDE
import app.fresence.card.media.GROOVE_ALPHA
import app.fresence.card.media.GrooveRadii
import app.fresence.card.media.IdleLayout
import app.fresence.card.media.PEEK_CENTER_PAST_EDGE
import app.fresence.card.media.PEEK_RADIUS
import app.fresence.card.media.PEEK_TEXT_CLEAR
import app.fresence.card.media.PLATTER_LINE_ALPHA
import app.fresence.card.media.PLATTER_RIM_STROKE
import app.fresence.card.media.PLATTER_RING_STROKE
import app.fresence.card.media.PLATTER_SPINDLE_ALPHA
import app.fresence.card.media.PLATTER_SPINDLE_FRACTION
import app.fresence.card.media.PLAYER_ART_SHARE
import app.fresence.card.media.PlayerLayout
import app.fresence.card.media.RECORD_DROP_LIFT
import app.fresence.card.media.RESTING_ARM_LEAN
import app.fresence.card.media.RESTING_ARM_LENGTH
import app.fresence.card.media.RESTING_ARM_TURN
import app.fresence.card.media.RESTING_ARM_WIDTH
import app.fresence.card.media.RESTING_HEAD_DROP
import app.fresence.card.media.RESTING_HEAD_LENGTH
import app.fresence.card.media.RESTING_HEAD_WIDTH
import app.fresence.card.media.RESTING_LABEL_FRACTION
import app.fresence.card.media.RESTING_PIVOT_RADIUS
import app.fresence.card.media.RESTING_PIVOT_X
import app.fresence.card.media.RESTING_PIVOT_Y
import app.fresence.card.media.RISING_CENTER_X
import app.fresence.card.media.RISING_CENTER_Y
import app.fresence.card.media.RISING_SIDE
import app.fresence.card.media.SPIN_TURN_MS
import app.fresence.card.media.VINYL_GLYPH_FRACTION
import app.fresence.card.media.VINYL_HOLE_FRACTION
import app.fresence.card.media.VINYL_LABEL_FRACTION
import app.fresence.card.media.VinylBlack
import app.fresence.card.media.art
import app.fresence.card.media.idleLayout
import app.fresence.card.media.needleTurn
import app.fresence.card.media.playerLayout
import app.fresence.card.scene.LoopEase
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.tile.BACKDROP_SCRIM_ALPHA
import app.fresence.card.tile.FitLineHeight
import app.fresence.card.tile.FitReports
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.card.tile.RuleSlots
import app.fresence.card.tile.TILE_MAX_FONT_SCALE
import app.fresence.card.tile.TRACK_ALPHA
import app.fresence.card.tile.artlessSeed
import app.fresence.card.tile.fitSizes
import app.fresence.card.tile.idle
import app.fresence.card.tile.shortArtistName
import app.fresence.card.tile.shortTrackTitle
import app.fresence.card.tile.smallestFit
import app.fresence.card.tile.textForms
import app.fresence.card.tile.tileInset
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.protocol.SlotFallback
import fresence.content.v1.Media
import fresence.content.v1.TileShape

internal class MusicSpace(
    val cols: Int,
    val rows: Int,
    val width: Float,
    val height: Float,
    val textScale: Float,
    val rtl: Boolean = false,
    val reserve: Float = 0f,
    val shape: TileShape = TileShape.TILE_SHAPE_ROUNDED,
    val candidates: List<RuleSlots> = listOf(RuleSlots(null, null, FitReports())),
)

/** [backdrop] is the file of the tile's background picture; everything over it is drawn in white, not in [role]. */
internal class MusicInks(val plate: String, role: String, val backdrop: String? = null) {
    val content = if (backdrop == null) role else ON_SCRIM
}

internal class MusicStrings(val length: String?)

private const val TALL_ART = 120f
private const val TIMES_MIN_TEXT = 168f
private const val ART_CORNER = 10f
private const val CHIP_CORNER = 12f
private const val CHIP_MARGIN = 6f
private const val CHIP_SIDE = 10f
private const val SHAPED_CHIP_SIDE = 6f
private const val CHIP_TOP = 7f
private const val TITLE_GAP = 1f
private const val PROGRESS_GAP = 6f
private const val BAR_HEIGHT = 10f
private const val BAR_STROKE = 4f
private const val BAR_GAP = 4f
private const val TIME_GAP = 8f
private const val IDLE_NOTE = 0.6f
private const val NOTE_ALPHA = 0.45f
private const val PLACEHOLDER = "@0.1"
private const val MUTED = "@$MUTED_ALPHA"
private const val FACE = "body"
private const val SQUARE = "round:1:0"
private const val CHIP_SCRIM = "#000000@$BADGE_SCRIM_ALPHA"
private const val ON_SCRIM = "#ffffff"
private const val BACKDROP_SCRIM = "#000000@$BACKDROP_SCRIM_ALPHA"
private const val NOTE_SYMBOL = "music_note"
private const val HEADPHONES_SYMBOL = "headphones"
private const val MS = 1000L
private const val FULL_TURN = 360f
private const val RECORD_EDGE = 10f
private const val TITLE_MIN = 12f
private const val STRIP_ARTIST_MIN = 11f
private const val ROW_GAP = 12f
private const val SESSION_GAP = 16f

private enum class Anchor { START, CENTRE, END }

private const val TITLE = 14f
private const val MEDIUM_TITLE = 16f
private const val SESSION_TITLE = 22f
private const val ARTIST = 12f
private const val LENGTH = 11f
private const val LENGTH_LINE = 16f

private class Frame(val start: Float, val top: Float, val width: Float, val height: Float)

private class TextSpot(val start: Float, val middle: Float, val room: Float, val anchor: Anchor = Anchor.START)

private class Fitted(val text: String, val size: Float, val lines: Int = 1)

private class Titles(val title: Fitted, val artist: Fitted?)

private enum class Idle { NOTE, HEADPHONES }

/** The music tile of a player that is not a video: [media] is what the tile shows, the idle one and the last played one included. */
internal fun musicScene(media: Media, space: MusicSpace, inks: MusicInks, strings: MusicStrings, measure: (text: String, face: String) -> Float): Scene = Scene(
    space.width,
    space.height,
    inks.plate,
    backdrop(space, inks.backdrop) + space.firstWhole { MusicDrawing(media, space, it, inks, strings, measure).nodes() },
)

/** The record form of the same [media]. [onRecord] puts the arm on the record: it is the track being played, not the last played one. */
internal fun recordScene(media: Media, onRecord: Boolean, space: MusicSpace, inks: MusicInks, measure: (text: String, face: String) -> Float): Scene {
    val record = space.firstWhole { MusicDrawing(media, space, it, inks, MusicStrings(null), measure).record(onRecord && !media.idle) }
    return Scene(space.width, space.height, inks.plate, backdrop(space, inks.backdrop) + record)
}

private fun MusicSpace.firstWhole(draw: (RuleSlots) -> List<SceneNode>): List<SceneNode> =
    candidates.firstNotNullOfOrNull { slots -> draw(slots).takeIf { slots.reports?.whole != false } } ?: draw(candidates.last())

private fun backdrop(space: MusicSpace, file: String?): List<SceneNode> {
    if (file == null) return emptyList()
    val x = space.width / 2
    val y = space.height / 2
    return listOf(
        picture("backdrop", x, y, space.width, space.height, file),
        shape("backdropScrim", x, y, space.width, space.height, BACKDROP_SCRIM, SQUARE),
    )
}

private class MusicDrawing(
    private val media: Media,
    private val space: MusicSpace,
    private val slots: RuleSlots,
    private val inks: MusicInks,
    private val strings: MusicStrings,
    private val measure: (String, String) -> Float,
) {
    private val textScale = space.textScale.coerceAtMost(TILE_MAX_FONT_SCALE)
    private val pad = tileInset(space.width.dp, space.height.dp, space.shape).value
    private val bleeds = space.shape == TileShape.TILE_SHAPE_ROUNDED
    private val tracked = media.length?.toDuration()?.isPositive() == true && media.position != null

    fun nodes(): List<SceneNode> = when {
        space.rows >= space.cols -> if (space.height >= TALL_ART && slots.shows("title")) {
            poster(times = false)
        } else {
            cover(Frame(0f, 0f, space.width, space.height))
        }
        playerLayout(space.cols, space.rows) == PlayerLayout.SESSION -> beside(space.height - pad * 2, SESSION_TITLE, times = true)
        space.rows == 1 -> beside(space.height - pad * 2, TITLE, times = space.cols > 2)
        else -> player()
    }

    fun record(armed: Boolean): List<SceneNode> = when (idleLayout(space.cols, space.rows)) {
        IdleLayout.GLYPH -> cellRecord()
        IdleLayout.STRIP -> peekingRecord(armed)
        IdleLayout.ROW -> recordBeside(armed, ROW_GAP, TITLE)
        IdleLayout.SQUARE -> risingRecord(armed)
        IdleLayout.SESSION -> recordBeside(armed, SESSION_GAP, MEDIUM_TITLE)
    }

    private fun cellRecord(): List<SceneNode> {
        val side = space.width * CELL_DISC / (2 * DISC_OF_SIDE)
        return deck(space.width / 2 - side * DECK_CENTER_X, space.width / 2 - side * DECK_CENTER_Y, side, armed = null)
    }

    private fun peekingRecord(armed: Boolean): List<SceneNode> {
        val side = space.height * PEEK_RADIUS / DISC_OF_SIDE
        val left = space.width + space.height * PEEK_CENTER_PAST_EDGE - side * DECK_CENTER_X
        val room = space.width - space.height * PEEK_TEXT_CLEAR - RECORD_EDGE * 2
        val oneLine = fits(media.title, room, TITLE_MIN)
        val size = if (oneLine) {
            shrunk(media.title, room, TITLE, TITLE_MIN)
        } else {
            stepsDown(TITLE, TITLE_MIN).firstOrNull { linesOf(media.title, room, it) <= 2 } ?: TITLE_MIN
        }
        val artist = media.artist.takeIf { oneLine && !media.idle && it.isNotEmpty() }?.let { Fitted(it, shrunk(it, room, ARTIST, STRIP_ARTIST_MIN)) }
        val titles = Titles(Fitted(media.title, size, if (oneLine) 1 else 2), artist)
        val words = words(titles, RECORD_EDGE, (space.height - heightOf(titles)) / 2, room, inks.content)
        return deck(left, space.height / 2 - side * DECK_CENTER_Y, side, armed) + words
    }

    private fun risingRecord(armed: Boolean): List<SceneNode> {
        val side = space.width * RISING_SIDE
        val left = space.width * RISING_CENTER_X - side * DECK_CENTER_X
        val top = space.width * RISING_CENTER_Y - side * DECK_CENTER_Y
        val room = space.width - RECORD_EDGE * 2
        val artist = media.artist.takeIf { !media.idle && it.isNotEmpty() }?.let { Fitted(it, ARTIST) }
        val titles = Titles(Fitted(media.title, shrunk(media.title, room, MEDIUM_TITLE, TITLE_MIN)), artist)
        return deck(left, top, side, armed) + words(titles, RECORD_EDGE, RECORD_EDGE, room, inks.content)
    }

    private fun recordBeside(armed: Boolean, gap: Float, titleSize: Float): List<SceneNode> {
        val side = space.height - pad * 2
        val start = pad + side + gap
        val room = space.width - start - pad
        val titles = titles(room, side, titleSize)
        val words = words(titles, start, (space.height - heightOf(titles)) / 2, room, inks.content, anchor = Anchor.CENTRE)
        return deck(pad, pad, side, armed) + words
    }

    private fun pitch(words: Fitted) = pitch(words.size)

    private fun pitch(size: Float) = size * FitLineHeight.value * textScale

    private fun heightOf(titles: Titles) = pitch(titles.title) * titles.title.lines + (titles.artist?.let { TITLE_GAP + pitch(it) * it.lines } ?: 0f)

    private fun fits(text: String, room: Float, size: Float) = measure(text, FACE) * size * textScale <= room

    /** The lines [text] takes when it breaks only between words; [Int.MAX_VALUE] when a word is wider than [room]. */
    private fun linesOf(text: String, room: Float, size: Float): Int {
        var lines = 1
        var line = ""
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            val longer = if (line.isEmpty()) word else "$line $word"
            line = when {
                fits(longer, room, size) -> longer
                fits(word, room, size) -> word.also { lines++ }
                else -> return Int.MAX_VALUE
            }
        }
        return lines
    }

    private fun shrunk(text: String, room: Float, size: Float, smallest: Float) = (room / (measure(text, FACE) * textScale)).coerceIn(smallest, size)

    /** The deck in a square of [side] at [left] and [top]; no arm when [armed] is null. */
    private fun deck(left: Float, top: Float, side: Float, armed: Boolean?): List<SceneNode> {
        val x = (if (space.rtl) space.width - left - side else left) + side * DECK_CENTER_X
        val y = top + side * DECK_CENTER_Y
        val radius = side * DISC_OF_SIDE
        val line = "${inks.content}@$PLATTER_LINE_ALPHA"
        val platter = listOf(
            disc("platter", x, y, radius * 2, "${inks.content}@$BACKDROP_ALPHA", line, PLATTER_RIM_STROKE.value),
            disc("platterRing", x, y, radius * 2 * RESTING_LABEL_FRACTION, stroke = line, width = PLATTER_RING_STROKE.value),
            disc("spindle", x, y, radius * 2 * PLATTER_SPINDLE_FRACTION, "${inks.content}@$PLATTER_SPINDLE_ALPHA"),
        )
        return platter + vinyl(x, y, radius) + listOfNotNull(armed?.let { arm(x, y, radius, it) })
    }

    private fun vinyl(x: Float, y: Float, radius: Float): SceneNode {
        val black = VinylBlack.hex()
        val grooves = GrooveRadii.mapIndexed { index, share ->
            disc("groove$index", 0f, 0f, radius * 2 * share, stroke = "$ON_SCRIM@$GROOVE_ALPHA", width = 1f)
        }
        val children = listOf(disc("vinyl", 0f, 0f, radius * 2, black)) + grooves +
            listOfNotNull(label(radius).takeUnless { media.idle }) +
            disc("hole", 0f, 0f, radius * 2 * VINYL_HOLE_FRACTION, black)
        val on = !media.idle
        val nums = mapOf("x" to x, "y" to y, "alpha" to if (on) 1f else 0f, "scale" to if (on) 1f else 1f + RECORD_DROP_LIFT)
        return group("record", nums.mapValues { Num.Rest(it.value) }, children)
    }

    /** Keyed by the track, so the next one comes as a new node and the old one leaves instead of spinning to the new angle. */
    private fun label(radius: Float): SceneNode {
        val diameter = radius * 2 * VINYL_LABEL_FRACTION
        val file = media.art
        val blank = if (file == null) artlessSeed(media).hex() else "${inks.content}@$BACKDROP_ALPHA"
        val picture = picture("cover", 0f, 0f, diameter, diameter, file, disc("coverClip", 0f, 0f, diameter))
        val note = node(
            "note",
            NodeKind.ICON,
            mapOf("x" to Num.Rest(0f), "y" to Num.Rest(0f), "size" to Num.Rest(radius * 2 * VINYL_GLYPH_FRACTION)),
            "text" to NOTE_SYMBOL,
            "face" to "icon",
            "fill" to ON_SCRIM,
        )
        // A looping number is what makes the player draw every frame, and the turn follows the clock only then.
        val awake = if (media.playing) Num.Loop(listOf(1f, 1f), SPIN_TURN_MS / MS.toFloat(), 0f, LoopEase.LINEAR) else Num.Rest(1f)
        val nums = mapOf("x" to Num.Rest(0f), "y" to Num.Rest(0f), "rotate" to turn(), "alpha" to awake)
        val children = listOfNotNull(disc("blank", 0f, 0f, diameter, blank), picture, note.takeIf { file == null })
        return group("label:${(media.title to media.art_url).hashCode()}", nums, children)
    }

    /** The angle is tied to the position in the track, so a pause stops the record where it is. */
    private fun turn(): Num {
        if (tracked) {
            val turns = (media.length?.toDuration()?.inWholeMilliseconds ?: 0L).toFloat() / SPIN_TURN_MS
            return moving { share -> share * turns * FULL_TURN }
        }
        return if (media.playing) {
            Num.Loop(listOf(0f, FULL_TURN), SPIN_TURN_MS / MS.toFloat(), 0f, LoopEase.LINEAR)
        } else {
            Num.Rest(FULL_TURN)
        }
    }

    private fun arm(x: Float, y: Float, radius: Float, armed: Boolean): SceneNode {
        val turn = when {
            !armed -> Num.Rest(RESTING_ARM_TURN)
            tracked -> moving { needleTurn(radius, it) }
            else -> Num.Rest(needleTurn(radius, 0f))
        }
        val ink = inks.content + MUTED
        val tipX = -radius * RESTING_ARM_LEAN
        val tipY = radius * RESTING_ARM_LENGTH
        val children = listOf(
            stroke("armStick", listOf(0f, 0f, tipX, tipY), radius * RESTING_ARM_WIDTH, ink),
            stroke(
                "armHead",
                listOf(tipX, tipY, tipX - radius * RESTING_HEAD_LENGTH, tipY + radius * RESTING_HEAD_DROP),
                radius * RESTING_HEAD_WIDTH,
                ink,
            ),
            disc("armPivot", 0f, 0f, radius * 2 * RESTING_PIVOT_RADIUS, ink),
        )
        val pivot = mapOf("x" to Num.Rest(x + radius * RESTING_PIVOT_X), "y" to Num.Rest(y - radius * RESTING_PIVOT_Y), "rotate" to turn)
        return group("arm", pivot, children)
    }

    private fun player(): List<SceneNode> {
        val side = minOf(space.height - pad * 2, space.width * PLAYER_ART_SHARE)
        val textRoom = space.width - (if (bleeds) space.height else side + pad) - pad * 2
        if (textRoom < TIMES_MIN_TEXT && space.height >= TALL_ART) return poster(times = true)
        val art = if (bleeds) {
            cover(Frame(0f, 0f, space.height, space.height), idle = Idle.HEADPHONES)
        } else {
            cover(Frame(pad, (space.height - side) / 2, side, side), ART_CORNER, Idle.HEADPHONES)
        }
        val start = if (bleeds) space.height + pad else pad + side + pad
        return art + column(Frame(start, pad, space.width - start - pad, space.height - pad * 2), TITLE, times = true)
    }

    private fun beside(side: Float, titleSize: Float, times: Boolean): List<SceneNode> {
        val start = pad + side + pad
        return cover(Frame(pad, pad, side, side), ART_CORNER) +
            column(Frame(start, pad, space.width - start - pad, side), titleSize, times)
    }

    private fun poster(times: Boolean): List<SceneNode> {
        val margin = if (bleeds) CHIP_MARGIN else pad
        val inner = if (bleeds) CHIP_SIDE else SHAPED_CHIP_SIDE
        val width = space.width - margin * 2
        val barred = tracked && (times || slots.shows("progress"))
        val bar = if (barred) PROGRESS_GAP + barRow(times) else 0f
        val titles = titles(width - inner * 2 - space.reserve, space.height - margin * 2 - CHIP_TOP * 2 - bar, TITLE)
        val titlesHeight = heightOf(titles)
        val height = CHIP_TOP * 2 + titlesHeight + bar
        val top = space.height - margin - height
        val art = cover(Frame(0f, 0f, space.width, space.height), lift = if (media.idle) 0f else height + margin, noteShare = IDLE_NOTE)
        val chip = shape("chip", space.width / 2, top + height / 2, width, height, CHIP_SCRIM, roundOutline(width, height, CHIP_CORNER))
        val start = margin + inner
        val text = words(titles, start, top + CHIP_TOP, width - inner * 2 - space.reserve, ON_SCRIM)
        val progress = if (barred) {
            progress(start, top + CHIP_TOP + titlesHeight + PROGRESS_GAP, width - inner * 2, times, ON_SCRIM)
        } else {
            emptyList()
        }
        return art + chip + text + progress
    }

    private fun column(at: Frame, titleSize: Float, times: Boolean): List<SceneNode> {
        val room = at.width - space.reserve
        val bar = if (tracked) barRow(times) else 0f
        val titles = titles(room, at.height - bar, titleSize)
        val top = if (tracked) at.top else at.top + (at.height - heightOf(titles)) / 2
        val text = words(titles, at.start, top, room, inks.content)
        return if (tracked) text + progress(at.start, at.top + at.height - bar, at.width, times, inks.content) else text
    }

    /** The artist is measured first and the title takes the height it leaves, as in the native column. */
    private fun titles(room: Float, height: Float, titleSize: Float): Titles {
        val withAlbum = slots.shows("artist_album")
        val id = if (withAlbum) "artist_album" else "artist"
        val subtitle = listOfNotNull(media.artist, media.album.takeIf { withAlbum }).filter { it.isNotEmpty() }.joinToString(" · ")
        val artist = subtitle.takeIf { it.isNotEmpty() && slots.shows(id) }
            ?.let { fitted(id, it, media.artist.shortArtistName(), ARTIST, room, height - TITLE_GAP) }
        val left = height - (artist?.let { TITLE_GAP + pitch(it) * it.lines } ?: 0f)
        return Titles(fitted("title", media.title, media.title.shortTrackTitle(), titleSize, room, left), artist)
    }

    /** Picks what the native tile's `TextMeasurer.pick` does for the same slot. */
    private fun fitted(id: String, text: String, short: String, largest: Float, room: Float, height: Float): Fitted {
        val slot = slots.spec(id)
        val forms = slot.textForms(text, mapOf(SlotFallback.SHORT to short))
        val sizes = slot.fitSizes(numeralScale = 1f, largest)
        val maxLines = slot?.maxLines ?: 1
        fun fits(form: String, size: Float): Boolean {
            val lines = linesOf(form, room, size)
            return lines <= maxLines && pitch(size) * lines <= height
        }
        val form = forms.firstOrNull { fits(it, sizes.endInclusive) } ?: forms.last()
        val smallest = smallestFit(sizes.start, textScale)
        val size = (stepsDown(sizes.endInclusive, smallest) + smallest).firstOrNull { fits(form, it) }
        slots.reports?.report(id, size != null)
        val shown = size ?: smallest
        val roomFor = minOf(maxLines, (height / pitch(shown)).toInt()).coerceAtLeast(1)
        return Fitted(form, shown, minOf(linesOf(form, room, shown), roomFor))
    }

    private fun words(titles: Titles, start: Float, top: Float, room: Float, ink: String, anchor: Anchor = Anchor.START): List<SceneNode> {
        val line = pitch(titles.title)
        val titleSpot = TextSpot(start, top + line / 2, room, anchor)
        val title = text("title", titles.title.text, titleSpot, titles.title.size * textScale, ink, titles.title.lines, line)
        val artist = titles.artist?.let {
            val artistLine = pitch(it)
            val spot = TextSpot(start, top + line * titles.title.lines + TITLE_GAP + artistLine / 2, room, anchor)
            text("artist", it.text, spot, it.size * textScale, ink + MUTED, it.lines, artistLine)
        }
        return listOfNotNull(title, artist)
    }

    private fun showsLength(times: Boolean) = times && slots.shows("duration") && strings.length != null

    private fun barRow(times: Boolean) = if (showsLength(times)) maxOf(BAR_HEIGHT, LENGTH_LINE * textScale) else BAR_HEIGHT

    private fun progress(start: Float, top: Float, width: Float, times: Boolean, content: String): List<SceneNode> {
        val middle = top + barRow(times) / 2
        val length = strings.length.takeIf { showsLength(times) }
        val lengthWidth = length?.let { measure(it, FACE) * LENGTH * textScale } ?: 0f
        val bar = (width - if (length != null) lengthWidth + TIME_GAP else 0f).coerceAtLeast(BAR_STROKE)
        val label = length?.let {
            val at = start + width - lengthWidth
            text("length", it, TextSpot(at, middle, lengthWidth, Anchor.END), LENGTH * textScale, content + MUTED, lines = 0)
        }
        val left = if (space.rtl) space.width - start - bar else start
        val ink = if (media.playing) content else content + MUTED
        return meter(left, middle, bar, ink) + listOfNotNull(label)
    }

    private fun meter(left: Float, middle: Float, width: Float, ink: String): List<SceneNode> {
        val cap = BAR_STROKE / 2
        // A paused ink is translucent, so each part is painted once: a whole bar sliding under its own outline.
        val outline = roundOutline(width, BAR_STROKE, cap)
        fun sliding(part: String, id: String, fill: String, start: Float): SceneNode {
            val side = Num.Rest(width)
            val at = mapOf("x" to moving { start + width * it }, "y" to Num.Rest(middle), "w" to side, "h" to side)
            val bar = node(id, NodeKind.SHAPE, at, "shape" to outline, "fill" to fill)
            val clip = shape("${part}Clip", left + width / 2, middle, width, BAR_STROKE, null, outline)
            return SceneNode(part, NodeKind.GROUP, emptyMap(), emptyMap(), emptyMap(), listOf(bar), clip)
        }
        val track = sliding("track", "trackBar", "$ink@$TRACK_ALPHA", left + BAR_GAP + width / 2)
        val played = sliding("played", "fill", ink, left - width / 2)
        return listOf(track, played)
    }

    /** A value that is linear in the share of the track played: it runs on the viewer's clock while the track plays. */
    private fun moving(at: (share: Float) -> Float): Num {
        val length = media.length?.toDuration()?.inWholeMilliseconds ?: 0L
        val position = media.position?.toDuration()?.inWholeMilliseconds ?: 0L
        val since = media.position_at?.toInstant()?.toEpochMilliseconds()
        if (!media.playing || since == null) return Num.Rest(at((position.toFloat() / length).coerceIn(0f, 1f)))
        val start = since - position
        return Num.Span(at(0f), at(1f), start, start + length)
    }

    private fun cover(at: Frame, corner: Float = 0f, idle: Idle = Idle.NOTE, lift: Float = 0f, noteShare: Float = 1f): List<SceneNode> {
        val x = if (space.rtl) space.width - at.start - at.width / 2 else at.start + at.width / 2
        val y = at.top + at.height / 2
        val outline = if (corner > 0f) roundOutline(at.width, at.height, corner) else SQUARE
        val file = media.art?.takeUnless { media.idle }
        val artless = file == null && !media.idle
        val blank = if (artless) artlessSeed(media).hex() else inks.content + PLACEHOLDER
        val back = shape("blank", x, y, at.width, at.height, blank, outline)
        val clip = if (corner > 0f) shape("coverClip", 0f, 0f, at.width, at.height, null, outline) else null
        val picture = picture("cover", x, y, at.width, at.height, file, clip)
        if (file != null) return listOf(back, picture)
        val symbol = if (media.idle && idle == Idle.HEADPHONES) HEADPHONES_SYMBOL else NOTE_SYMBOL
        val side = minOf(at.width, at.height) * noteShare * IDLE_NOTE
        val note = node(
            "note",
            NodeKind.ICON,
            mapOf("x" to Num.Rest(x), "y" to Num.Rest(y - lift / 2), "size" to Num.Rest(side)),
            "text" to symbol,
            "face" to "icon",
            "fill" to if (artless) ON_SCRIM else "${inks.content}@$NOTE_ALPHA",
        )
        return listOf(back, picture, note)
    }

    private fun text(id: String, value: String, at: TextSpot, size: Float, ink: String, lines: Int, lineHeight: Float? = null): SceneNode {
        val fromStart = when (at.anchor) {
            Anchor.START -> at.start
            Anchor.CENTRE -> at.start + at.room / 2
            Anchor.END -> at.start + at.room
        }
        val x = if (space.rtl) space.width - fromStart else fromStart
        val align = when {
            at.anchor == Anchor.CENTRE -> "center"
            (at.anchor == Anchor.END) != space.rtl -> "end"
            else -> "start"
        }
        return SceneNode(
            id,
            NodeKind.TEXT,
            mapOf("x" to Num.Rest(x), "y" to Num.Rest(at.middle), "size" to Num.Rest(size), "maxW" to Num.Rest(at.room.coerceAtLeast(0f))),
            mapOf("text" to value, "face" to FACE, "align" to align, "base" to "mid", "fill" to ink),
            emptyMap(),
            emptyList(),
            null,
            lines = lines,
            lineHeight = lineHeight,
        )
    }
}

private fun stepsDown(from: Float, to: Float) = generateSequence(from) { it - 1 }.takeWhile { it >= to }

private fun roundOutline(width: Float, height: Float, radius: Float): String {
    val side = maxOf(width, height, 1f)
    return "round:${width / height.coerceAtLeast(1f)}:${radius / side}"
}

private fun picture(id: String, x: Float, y: Float, width: Float, height: Float, file: String?, clip: SceneNode? = null) = SceneNode(
    id,
    NodeKind.PICTURE,
    mapOf("x" to Num.Rest(x), "y" to Num.Rest(y), "w" to Num.Rest(width), "h" to Num.Rest(height), "saturation" to Num.Rest(1f)),
    emptyMap(),
    emptyMap(),
    emptyList(),
    clip,
    file = file,
)

/** A `round:` outline is drawn in a square of the longer side, a plain square or circle takes the box it is given. */
private fun shape(id: String, x: Float, y: Float, width: Float, height: Float, fill: String?, outline: String): SceneNode {
    val own = outline.startsWith("round:") && outline != SQUARE
    val side = maxOf(width, height)
    val nums = mapOf("x" to Num.Rest(x), "y" to Num.Rest(y), "w" to Num.Rest(if (own) side else width), "h" to Num.Rest(if (own) side else height))
    return SceneNode(id, NodeKind.SHAPE, nums, listOfNotNull("shape" to outline, fill?.let { "fill" to it }).toMap(), emptyMap(), emptyList(), null)
}

private fun node(id: String, kind: NodeKind, nums: Map<String, Num>, vararg words: Pair<String, String>) =
    SceneNode(id, kind, nums, words.toMap(), emptyMap(), emptyList(), null)

private fun group(id: String, nums: Map<String, Num>, children: List<SceneNode>) = SceneNode(id, NodeKind.GROUP, nums, emptyMap(), emptyMap(), children, null)

private fun disc(id: String, x: Float, y: Float, diameter: Float, fill: String? = null, stroke: String? = null, width: Float = 0f): SceneNode {
    val nums = mapOf("x" to Num.Rest(x), "y" to Num.Rest(y), "w" to Num.Rest(diameter), "h" to Num.Rest(diameter), "width" to Num.Rest(width))
    val words = listOfNotNull("shape" to "circle", fill?.let { "fill" to it }, stroke?.let { "stroke" to it }).toMap()
    return SceneNode(id, NodeKind.SHAPE, nums, words, emptyMap(), emptyList(), null)
}

private fun stroke(id: String, points: List<Float>, width: Float, fill: String) = SceneNode(
    id,
    NodeKind.LINE,
    mapOf("width" to Num.Rest(width)),
    mapOf("fill" to fill, "smooth" to "false"),
    mapOf("points" to points.map { Num.Rest(it) }),
    emptyList(),
    null,
)

private fun Color.hex() = "#" + toArgb().toUInt().toString(16).padStart(8, '0')
