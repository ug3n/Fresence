package app.fresence.card.scene

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.flexFamily
import app.fresence.uikit.theme.flexFamilyFor
import org.jetbrains.compose.resources.Font
import kotlin.math.ceil

internal const val CAP = 0.7f
internal const val LINE_PITCH = 20f / 14f
private const val ROLL = 0.42f
private const val MAX_LAYOUTS = 1024
private const val MEASURE_SIZE = 100f
private const val CYRILLIC_SAMPLE = "\u0430"
private val Cyrillic = '\u0400'..'\u04FF'
private val OwnGlyphs = setOf("icon", "mono")

internal class FlexFace(val width: Float, val weight: Int, val round: Float = 0f)

internal val FlexFaces = mapOf(
    "body" to FlexFace(100f, 500),
    "strong" to FlexFace(100f, 700),
    "hero" to FlexFace(100f, 800, round = 100f),
    "tall" to FlexFace(50f, 800, round = 100f),
    "wide" to FlexFace(140f, 800, round = 100f),
    "light" to FlexFace(100f, 300),
)

@Composable
internal fun rememberSceneTexts(): SceneTexts {
    val faces = FlexFaces.mapValues { (_, face) -> flexFamily(face.width, face.weight, face.round) } + mapOf(
        "mono" to MonoFamily,
        "icon" to (LocalSymbolFamily.current ?: Font(Res.font.material_symbols_rounded).let { font -> remember(font) { FontFamily(font) } }),
    )
    val cyrillic = flexFamilyFor(CYRILLIC_SAMPLE, 100f, 500)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    return remember(measurer, faces.values.toList(), cyrillic) { SceneTexts(measurer, faces, cyrillic) }
}

internal class LiveText {
    var text = ""
        private set
    var before: String? = null
        private set
    var face = "strong"
        private set
    private val turn = Lag()

    val progress: Float get() = 1f - turn.value
    fun aim(next: String, nextFace: String, animate: Boolean) {
        face = nextFace
        if (next == text) return
        if (animate && text.isNotEmpty()) {
            before = text
            turn.add(1f - turn.value)
        }
        text = next
    }

    fun step(dt: Float): Boolean {
        turn.step(dt, Motion.sceneTone, rest = 0.004f)
        if (turn.resting) before = null
        return !turn.resting
    }
}

internal fun interface PlacedText {
    fun put(layout: TextLayoutResult, at: Offset, scale: Float, alpha: Float)
}

internal class SceneTexts(private val measurer: TextMeasurer, private val faces: Map<String, FontFamily>, private val cyrillic: FontFamily? = null) {
    private val layouts = LinkedHashMap<LayoutKey, TextLayoutResult>()

    private data class LayoutKey(val text: String, val face: String, val size: Float, val block: Block?, val tabular: Boolean)

    internal data class Block(val lines: Int, val width: Int?, val align: TextAlign, val lineHeight: Float)

    private fun family(text: String, face: String): FontFamily {
        val fallback = cyrillic.takeIf { face !in OwnGlyphs && text.any { it in Cyrillic } }
        return fallback ?: faces[face] ?: faces.getValue("strong")
    }

    private fun layout(text: String, face: String, size: Float, block: Block? = null, tabular: Boolean = false): TextLayoutResult =
        layouts.getOrPut(LayoutKey(text, face, size, block, tabular)) {
            if (layouts.size > MAX_LAYOUTS) layouts.remove(layouts.keys.first())
            val style = TextStyle(
                fontFamily = family(text, face),
                fontSize = size.sp,
                fontWeight = weights[face],
                fontFeatureSettings = "tnum".takeIf { tabular },
                lineHeight = block?.lineHeight?.sp ?: TextUnit.Unspecified,
                textAlign = block?.align ?: TextAlign.Unspecified,
                textDirection = if (block == null) TextDirection.Unspecified else TextDirection.Content,
            )
            measurer.measure(
                text,
                style,
                overflow = if (block == null) TextOverflow.Clip else TextOverflow.Ellipsis,
                softWrap = block != null && block.lines > 1,
                maxLines = block?.lines ?: 1,
                constraints = block?.width?.let { Constraints(minWidth = it, maxWidth = it) } ?: Constraints(),
                density = Density(1f),
                layoutDirection = LayoutDirection.Ltr,
            )
        }

    fun widthOf(text: String, face: String): Float = widthOf(text, face, tabular = false)

    fun widthOf(text: String, face: String, tabular: Boolean): Float =
        layout(text, face, MEASURE_SIZE, tabular = tabular).let { it.getLineRight(0) - it.getLineLeft(0) } / MEASURE_SIZE

    fun measure(text: String, face: String): Float = widthOf(filled(text, SceneTime(wallMs = 0L)), face, runs(text))

    fun draw(scope: DrawScope, live: LiveText, node: ScenePlayer.LiveNode, unit: Float, alpha: Float, color: Color, time: SceneTime) =
        place(live, node, unit, alpha, time) { layout, at, k, shown -> scope.scale(k, k, Offset.Zero) { drawText(layout, color, at, shown) } }

    fun place(live: LiveText, node: ScenePlayer.LiveNode, unit: Float, alpha: Float, time: SceneTime, out: PlacedText) {
        val size = node.num("size", 16f, time) * unit
        val goal = (node.nums["size"]?.rest(time) ?: 16f) * unit
        val room = node.nums["maxW"]?.now(time)?.times(unit)
        val icon = node.kind == NodeKind.ICON
        val place = Place(node.word("align") ?: if (icon) "center" else "start", node.word("base") ?: if (icon) "mid" else "base", icon)
        val block = blockOf(if (icon) 0 else node.lines, room, place.align, node.lineHeight?.times(unit) ?: (goal * LINE_PITCH))
        fun fit(raw: String): Fitted {
            val text = filled(raw, time)
            val tabular = !icon && runs(raw)
            return if (block == null) fitted(text, live.face, goal, room, tabular) else boxed(text, live.face, goal, block, tabular)
        }
        val next = fit(live.text)
        val old = live.before?.let(::fit)
        val scale = size / goal
        val progress = live.progress.coerceIn(0f, 1f)
        when {
            old == null -> out.put(next.layout, place.corner(next), scale, alpha)
            block == null -> out.turn(old, next, place, scale, alpha, progress)
            else -> out.roll(old, next, place, scale, alpha, progress)
        }
    }

    private class Place(val align: String, val base: String, val icon: Boolean)

    private class Fitted(val layout: TextLayoutResult, val text: String, val size: Float, val face: String, val tabular: Boolean, val boxed: Boolean = false)

    private fun blockOf(lines: Int, room: Float?, align: String, lineHeight: Float): Block? {
        if (lines <= 0) return null
        val textAlign = when (align) {
            "center" -> TextAlign.Center
            "end" -> TextAlign.Right
            else -> TextAlign.Left
        }
        return Block(lines, room?.let { ceil(it).toInt().coerceAtLeast(0) }, textAlign, lineHeight)
    }

    private fun boxed(text: String, face: String, size: Float, block: Block, tabular: Boolean) =
        Fitted(layout(text, face, size, block, tabular), text, size, face, tabular, boxed = true)

    private fun fitted(text: String, face: String, size: Float, room: Float?, tabular: Boolean): Fitted {
        val natural = widthOf(text, face, tabular) * size
        val fit = if (room != null && natural > room) size * room / natural else size
        return Fitted(layout(text, face, fit, tabular = tabular), text, fit, face, tabular)
    }

    private fun Place.corner(of: Fitted): Offset {
        val left = if (of.boxed) 0f else of.layout.getLineLeft(0)
        val width = if (of.boxed) of.layout.size.width.toFloat() else of.layout.getLineRight(0) - left
        val x = when (align) {
            "center" -> -width / 2
            "end" -> -width
            else -> 0f
        }
        if (icon) return Offset(x - left, -of.layout.multiParagraph.height / 2)
        val baseline = of.layout.firstBaseline
        val y = when (base) {
            "top" -> of.size * CAP - baseline
            "mid" -> of.size * CAP / 2 - baseline
            else -> -baseline
        }
        return Offset(x - left, y)
    }

    private fun PlacedText.turn(old: Fitted, next: Fitted, place: Place, scale: Float, alpha: Float, progress: Float) {
        val from = place.corner(old)
        val to = place.corner(next)
        val shift = next.size * ROLL
        val kept = if (old.face == next.face) old.text.length - next.text.length else null
        for (i in next.text.indices) {
            val j = if (kept == null) -1 else i + kept
            val end = to + Offset(next.layout.getHorizontalPosition(i, true), 0f)
            val glyph = layout(next.text[i].toString(), next.face, next.size, tabular = next.tabular)
            if (j in old.text.indices && old.text[j] == next.text[i]) {
                val start = from + Offset(old.layout.getHorizontalPosition(j, true), 0f)
                put(glyph, Offset(start.x + (end.x - start.x) * progress, end.y), scale, alpha)
            } else {
                put(glyph, end + Offset(0f, shift * (1 - progress)), scale, alpha * arriving(progress))
            }
        }
        for (j in old.text.indices) {
            val i = if (kept == null) -1 else j - kept
            if (i in next.text.indices && old.text[j] == next.text[i]) continue
            val glyph = layout(old.text[j].toString(), old.face, old.size, tabular = old.tabular)
            put(glyph, from + Offset(old.layout.getHorizontalPosition(j, true), -shift * progress), scale, alpha * leaving(progress))
        }
    }

    private fun PlacedText.roll(old: Fitted, next: Fitted, place: Place, scale: Float, alpha: Float, progress: Float) {
        val shift = next.size * ROLL
        put(old.layout, place.corner(old) + Offset(0f, -shift * progress), scale, alpha * leaving(progress))
        put(next.layout, place.corner(next) + Offset(0f, shift * (1 - progress)), scale, alpha * arriving(progress))
    }

    private fun arriving(progress: Float) = (progress * 1.6f - 0.6f).coerceIn(0f, 1f)

    private fun leaving(progress: Float) = (1 - progress * 1.8f).coerceIn(0f, 1f)

    private companion object {
        val weights = mapOf(
            "body" to FontWeight(500),
            "strong" to FontWeight(700),
            "hero" to FontWeight(800),
            "tall" to FontWeight(800),
            "wide" to FontWeight(800),
            "light" to FontWeight(300),
            "mono" to FontWeight(600),
        )
    }
}

internal val Token = Regex("""\{(until|since):(\d+):(\w+)\}""")
private const val MINUTE = 60
private const val SECOND_MS = 1000L
private const val MINUTE_MS = 60_000L
private const val HOUR = 3600
private const val DAY = 86400

internal fun runs(raw: String) = Token.containsMatchIn(raw)

/** `{until:<epoch ms>:<format>}` and `{since:...}` tick on the viewer; formats are `ms` (14:05), `hm` (2:14) and `d` (12). */
internal fun filled(text: String, time: SceneTime): String {
    if ('{' !in text) return text
    return Token.replace(text) { match ->
        val at = match.groupValues[2].toLong()
        val left = (if (match.groupValues[1] == "until") at - time.wallMs else time.wallMs - at).coerceAtLeast(0) / 1000
        when (match.groupValues[3]) {
            "ms" -> "${left / MINUTE}:${(left % MINUTE).toString().padStart(2, '0')}"
            "hm" -> "${left / HOUR}:${(left % HOUR / MINUTE).toString().padStart(2, '0')}"
            else -> "${(left + DAY - 1) / DAY}"
        }
    }
}

internal fun Scene.spokenTexts(wallMs: Long): List<String> {
    val time = SceneTime(wallMs = wallMs)
    fun spoken(node: SceneNode): List<String> =
        listOfNotNull(node.words["text"].takeIf { node.kind == NodeKind.TEXT }?.let { filled(it, time) }) + node.children.flatMap(::spoken)
    return nodes.flatMap(::spoken)
}

/** True when this side will look different later with no new scene: a clock or a change still under way. */
fun Scene.ticks(wallMs: Long): Boolean {
    fun ticks(node: SceneNode): Boolean = node.nums.values.any { it is Num.Span && wallMs < it.endMs } ||
        node.words["text"]?.let { nextTickMs(it, wallMs) } != null ||
        node.clip?.let(::ticks) == true ||
        node.children.any(::ticks)
    return nodes.any(::ticks)
}

internal fun nextTickMs(text: String, wallMs: Long): Long? {
    if ('{' !in text) return null
    return Token.findAll(text).mapNotNull { match ->
        val at = match.groupValues[2].toLong()
        val unit = if (match.groupValues[3] == "ms") SECOND_MS else MINUTE_MS
        when {
            match.groupValues[1] == "until" -> (at - wallMs).takeIf { it > 0 }?.let { it % unit + 1 }
            wallMs < at -> at - wallMs + unit
            else -> unit - (wallMs - at) % unit
        }
    }.minOrNull()
}
