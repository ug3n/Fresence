@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.card.tile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Cubic
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.geometry.GridSize
import app.fresence.card.motion.tileMotion
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_script_empty
import app.fresence.card.resources.tile_script_empty_short
import app.fresence.card.resources.tile_script_of
import app.fresence.card.resources.tile_script_today
import app.fresence.model.ScriptView
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRuleSlot
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.flexFamilyFor
import app.fresence.uikit.theme.restingWithin
import app.fresence.uikit.time.agoText
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.ValueColor
import fresence.content.v1.ValueMood
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Instant
import androidx.compose.ui.graphics.lerp as lerpColor
import app.fresence.uikit.resources.Res as KitRes
import fresence.content.v1.Color as ColorRole

private val SystemSources = setOf("dnd", "time_zone")
private val Weights = listOf(500, 600, 700, 750, 800)
private val ClockPair = Regex("(\\d{1,2}):(\\d{2})")

private const val CAP_TO_EM = 0.7f
private const val LEADING = 1.9f
private const val TIGHT_LEADING = 1.55f
private const val PARAGRAPH_HEIGHT = 84f
internal const val SENTENCE_CHARS = 16

// A value a script or a command publishes, drawn on one row of a rounded tile. A null reading is a value not published yet.
internal class ScriptFace(
    val label: String,
    val reading: MeasureReading?,
    val staleSince: Instant?,
    val cols: Int,
    val role: ColorRole,
    source: String = "",
    shape: TileShape = TileShape.TILE_SHAPE_ROUNDED,
) {
    val slots: Map<String, TileRuleSlot> = textRuleSlots(label, cols, source, shape)

    private val view: ScriptView? get() = reading?.look?.view.takeIf { staleSince == null }

    // One cell draws the shape itself as the tile, with no plate behind.
    val bare: Boolean get() = cols == 1 && (view == ScriptView.Days || view == ScriptView.Level || view is ScriptView.Agent)

    fun tint(scheme: ColorScheme): ScriptTint {
        val quiet = reading == null || staleSince != null
        val picked = if (role != ColorRole.COLOR_UNSPECIFIED) scheme.tileColors(role) else null
        val base = when {
            quiet -> ScriptTint(scheme.surfaceContainerHighest, scheme.onSurfaceVariant, scheme.outlineVariant, scheme.onSurfaceVariant)
            picked != null -> ScriptTint(picked.first, picked.second, picked.second, picked.first)
            else -> scheme.scriptTint(reading.look?.color ?: defaultColor())
        }
        // A bare shape has no plate to swap with, and a picked role already fills it.
        val burst = waiting && !(bare && picked != null)
        val strong = !quiet && (burst || !bare && view == ScriptView.Plain && clockPair() != null)
        return if (strong) ScriptTint(base.solid, base.onSolid, base.pale, base.onPale) else base
    }

    private val waiting: Boolean get() = (view as? ScriptView.Agent)?.mood == ValueMood.VALUE_MOOD_WAITING

    fun clockPair(): Pair<String, String>? = reading?.text?.let(ClockPair::matchEntire)?.destructured?.let { (a, b) -> a to b }

    private fun defaultColor(): ValueColor = when (val v = view) {
        ScriptView.Days -> ValueColor.VALUE_COLOR_PRIMARY
        ScriptView.Level, ScriptView.Bars -> ValueColor.VALUE_COLOR_SECONDARY
        is ScriptView.Slots -> ValueColor.VALUE_COLOR_TERTIARY
        is ScriptView.Agent -> when (v.mood) {
            ValueMood.VALUE_MOOD_WAITING -> ValueColor.VALUE_COLOR_TERTIARY
            ValueMood.VALUE_MOOD_DONE -> ValueColor.VALUE_COLOR_PRIMARY
            else -> ValueColor.VALUE_COLOR_SECONDARY
        }
        ScriptView.Plain, null -> if (clockPair() != null) ValueColor.VALUE_COLOR_PRIMARY else ValueColor.VALUE_COLOR_SECONDARY
    }
}

private fun textRuleSlots(label: String, cols: Int, source: String, shape: TileShape): Map<String, TileRuleSlot> {
    val conditions = setOfNotNull(TileCondition.LABELED.takeIf { label.isNotEmpty() })
    val target = Target(Form.FORM_TEXT, source, GridSize(cols.coerceAtMost(2), 1), shape)
    return ValueRule.layoutFor(target, conditions)?.activeSlots(conditions).orEmpty().associateBy { it.id }
}

internal class ScriptTint(val pale: Color, val onPale: Color, val solid: Color, val onSolid: Color)

private const val MIN_ACCENT_CONTRAST = 2f
private const val DIM_ACCENT = 0.25f

private fun ColorScheme.scriptTint(color: ValueColor): ScriptTint = when (color) {
    ValueColor.VALUE_COLOR_SECONDARY -> accented(secondaryContainer, onSecondaryContainer, secondary, onSecondary)
    ValueColor.VALUE_COLOR_TERTIARY -> accented(tertiaryContainer, onTertiaryContainer, tertiary, onTertiary)
    else -> accented(primaryContainer, onPrimaryContainer, primary, onPrimary)
}

// Some palettes make a container as light as its accent, where a shape of one melts into the other.
private fun ColorScheme.accented(container: Color, onContainer: Color, accent: Color, onAccent: Color): ScriptTint {
    val light = maxOf(container.luminance(), accent.luminance())
    val dark = minOf(container.luminance(), accent.luminance())
    if ((light + 0.05f) / (dark + 0.05f) >= MIN_ACCENT_CONTRAST) return ScriptTint(container, onContainer, accent, onAccent)
    return ScriptTint(lerpColor(surfaceContainerHighest, accent, DIM_ACCENT), onSurface, accent, onAccent)
}

// plate is where the colours are heading, ink the animated ones, to be read while drawing.
internal class DrawnScript(val face: ScriptFace, target: ScriptTint, val ink: () -> ScriptTint) {
    val plate: Pair<Color, Color> = target.pale to target.onPale
}

internal fun DrawScope.drawPlate(script: DrawnScript?, fill: Color) {
    if (script?.face?.bare != true) drawRect(script?.ink?.invoke()?.pale ?: fill)
}

@Composable
internal fun drawnScript(view: WidgetView): DrawnScript? {
    val face = scriptFace(view) ?: return null
    val target = face.tint(MaterialTheme.colorScheme)
    return DrawnScript(face, target, target.animated())
}

// Null where the tile keeps the built-in look.
@Composable
private fun scriptFace(view: WidgetView): ScriptFace? {
    val widget = view.widget
    val source = widget.source
    if (source == null || !widget.takesScriptLook()) return null
    val place = widget.place
    val state = view.state
    if (state !is WidgetState.Shown && state !is WidgetState.Absent) return null
    val reading = heldValue(view.reading())
    if (reading != null && reading.look == null) return null
    val element = (state as? WidgetState.Shown)?.elements?.get(source)
    val staleSince = element?.observedAt?.takeIf { element.stale }
    if (staleSince == null && reading?.time != null) return null
    return ScriptFace(widget.label, reading, staleSince, place?.cols ?: 1, widget.color, source, widget.shownShape)
}

// The forms the editor fills in when it adds a value's tile; any other one is the owner's choice.
private val EditorFilledForms = setOf(Form.FORM_TEXT, Form.FORM_RING, Form.FORM_CLOCK, Form.FORM_TIMER)

internal fun Widget.takesScriptLook(): Boolean {
    val published = measure != null && !ownsDate && source?.let { builtinSymbol(it) == null && it !in SystemSources } == true
    return published && (place?.rows ?: 1) == 1 && shownShape == TileShape.TILE_SHAPE_ROUNDED && shownForm in EditorFilledForms
}

// Shapes are drawn, the words over them are text composables placed in the same coordinates.
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun BoxWithConstraintsScope.ScriptTile(face: ScriptFace, ink: () -> ScriptTint) {
    if (constraints.maxHeight <= 0) return
    val latin = Weights.associateWith { flexFamilyFor("", 100f, it) }
    val cyrillic = flexFamilyFor("я", 100f, Weights.first())
    val symbols = Font(KitRes.font.material_symbols_rounded)
    val icons = remember(symbols) { FontFamily(symbols) }
    val measurer = tileTextMeasurer()
    val words = ScriptWords(
        today = stringResource(Res.string.tile_script_today),
        empty = stringResource(Res.string.tile_script_empty),
        emptyShort = stringResource(Res.string.tile_script_empty_short),
        of = (face.reading?.look?.view as? ScriptView.Slots)?.let { stringResource(Res.string.tile_script_of, it.max) }.orEmpty(),
        ago = face.staleSince?.let { agoText(it) }.orEmpty(),
        time = face.reading?.time?.let { agoText(it) }.orEmpty(),
    )
    val motion = scriptMotion(face)
    val morphs = remember { HashMap<Pair<RoundedPolygon, RoundedPolygon>, Morph>() }
    val wordless = face.bare && face.staleSince == null && face.reading?.look?.view is ScriptView.Agent
    val spoken = if (wordless) listOfNotNull(face.label, face.reading.text).filter(String::isNotEmpty).joinToString(", ") else ""
    Canvas(Modifier.fillMaxSize().then(if (wordless) Modifier.semantics { contentDescription = spoken } else Modifier)) {
        clipRect { Pen(this, measurer, icons, ink(), motion, morphs).draw(face) }
    }
    val u = constraints.maxHeight / 100f
    ScriptPage(u, constraints.maxWidth / u, LocalDensity.current, measurer, latin, cyrillic, ink(), words, motion, face.slots).Write(face)
}

internal fun TextMeasurer.fitted(
    text: String,
    style: TextStyle,
    max: TextUnit,
    width: Int,
    density: Density,
    min: TextUnit = minOf(TILE_FLOOR_SP, max.value).sp,
    lines: (TextUnit) -> Int,
): TextLayoutResult {
    fun layout(size: TextUnit): TextLayoutResult {
        val most = lines(size)
        return measure(
            text,
            style.copy(fontSize = size),
            TextOverflow.Ellipsis,
            softWrap = most > 1,
            maxLines = most,
            constraints = Constraints(maxWidth = width),
            density = density,
        )
    }
    val size = fitFontSize(min, max, density.fontScale, ::layout)
    return layout(minOf(size.value, max.value).sp)
}

internal class ScriptWords(val today: String, val empty: String, val emptyShort: String, val of: String, val ago: String, val time: String)

// Coordinates are in hundredths of the tile height. align is the part of the text width that lies left of x.
internal class ScriptPage(
    val u: Float,
    val w: Float,
    val density: Density,
    val measurer: TextMeasurer,
    private val latin: Map<Int, FontFamily>,
    private val cyrillic: FontFamily,
    val t: ScriptTint,
    val words: ScriptWords,
    val motion: ScriptMotion,
    private val slots: Map<String, TileRuleSlot>,
) {
    fun style(text: String, weight: Int, leading: Float = LEADING) = TextStyle(
        fontFamily = if (text.any { it in '\u0400'..'\u04FF' }) cyrillic else latin.getValue(weight),
        fontWeight = FontWeight(weight),
        lineHeight = (CAP_TO_EM * leading).em,
    )

    fun size(cap: Float): TextUnit = with(density) { (cap * u / CAP_TO_EM).toSp() }

    fun room(units: Float): Int = ceil(units * u).toInt().coerceAtLeast(0)

    private fun sizes(slot: String, cap: Float): ClosedRange<Float> {
        val largest = size(cap).value
        return slots[slot]?.fitSizes(1f, largest) ?: (minOf(TILE_FLOOR_SP, largest)..largest)
    }

    // A number keeps its drawn size past the rule's maximum, a sentence does not.
    private fun heroSizes(slot: String, cap: Float): ClosedRange<Float> {
        val ruled = sizes(slot, cap)
        return if (slot == "value") ruled.start..maxOf(size(cap).value, ruled.start) else ruled
    }

    // Remembered: a new layout lambda on each pass would recompose a text whose inputs did not change.
    @Composable
    private fun placedAt(slot: String, x: Float, base: Float, align: Float, room: Float): Modifier = remember(u, slot, x, base, align, room) {
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(Constraints(maxWidth = room(room)))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place((x * u - placeable.width * align).roundToInt(), (base * u - placeable[FirstBaseline]).roundToInt())
            }
        }.slot(slot)
    }

    @Composable
    fun Line(
        slot: String,
        text: String,
        x: Float,
        base: Float,
        cap: Float,
        color: Color,
        modifier: Modifier = Modifier,
        weight: Int = 600,
        align: Float = 0f,
        room: Float = w - 20f,
    ) {
        if (text.isEmpty()) return
        val sizes = heroSizes(slot, cap)
        FitText(
            text,
            modifier.then(placedAt(slot, x, base, align, room)),
            style(text, weight),
            color,
            minSize = sizes.start.sp,
            maxSize = sizes.endInclusive.sp,
        )
    }

    // The old value leaves upwards while the new one rises into its place.
    @Composable
    @Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:content-slot-reused")
    fun Rolling(cap: Float, text: @Composable (value: String, modifier: Modifier) -> Unit) {
        val shift = motion.words
        fun progress() = shift.progress.coerceIn(0f, 1f)
        if (shift.running) {
            text(
                shift.from,
                Modifier.graphicsLayer {
                    translationY = -progress() * cap * u
                    alpha = (1f - progress() * 2).coerceAtLeast(0f)
                }.clearAndSetSemantics {},
            )
        }
        text(
            shift.to,
            Modifier.graphicsLayer {
                translationY = (1f - progress()) * cap * u
                alpha = progress()
            },
        )
    }

    @Composable
    fun Label(label: String, room: Float = w - 28f) = Line("label", label, 14f, 25f, 10f, t.onPale, room = room)

    @Composable
    private fun FallbackLine(
        slot: String,
        text: String,
        x: Float,
        base: Float,
        cap: Float,
        weight: Int,
        align: Float,
        room: Float,
        modifier: Modifier = Modifier,
        short: String? = null,
    ) {
        FallbackText(slot, text, cap, weight, modifier.then(placedAt(slot, x, base, align, room)), short)
    }

    @Composable
    private fun FallbackText(slot: String, text: String, cap: Float, weight: Int, modifier: Modifier = Modifier, short: String? = null) {
        if (text.isEmpty()) return
        val sizes = sizes(slot, cap)
        FitText(
            listOfNotNull(text, short),
            modifier,
            style(text, weight),
            t.onPale,
            minSize = sizes.start.sp,
            maxSize = sizes.endInclusive.sp,
            dropWhenNoneFits = slot == "label",
        )
    }

    @Composable
    private fun NamedEmpty(label: String) {
        Layout({
            Box { FallbackText("label", label, 11f, 700, Modifier.slot("label")) }
            Box { FallbackText("value", words.empty, 8f, 500, Modifier.slot("value"), words.emptyShort) }
        }) { (above, below), constraints ->
            val line = Constraints(maxWidth = room(80f))
            val name = above.measure(line)
            val value = below.measure(line)
            fun Placeable.left() = (50f * u - width * 0.5f).roundToInt()
            fun Placeable.top(base: Float) = (base * u - this[FirstBaseline]).roundToInt()
            layout(constraints.maxWidth, constraints.maxHeight) {
                val valueTop = value.top(68f)
                value.place(value.left(), valueTop)
                if (name.height > 0 && name.top(50f) + name.height <= valueTop) name.place(name.left(), name.top(50f))
            }
        }
    }

    @Composable
    private fun BoxScope.Empty(label: String, cols: Int) {
        if (cols == 1) return NamedEmpty(label)
        FallbackLine("label", label, 14f, 25f, 10f, 600, 0f, w - 92f)
        FallbackLine("value", if (cols == 2) words.emptyShort else words.empty, 13f, 78f, 18f, 700, 0f, w - 92f, short = words.emptyShort)
    }

    @Composable
    private fun BoxScope.Stale(label: String, value: String, cols: Int) {
        val room = if (cols == 1) 80f else w - 105f
        val x = if (cols == 1) 50f else 14f
        val align = if (cols == 1) 0.5f else 0f
        Line("label", label, x, 25f, 10f, t.onPale, weight = 500, align = align, room = room)
        Line("value", value, x, 60f, 21f, t.onPale, weight = 500, align = align, room = room)
        Line("caption", words.ago, x, 84f, 10f, t.onPale, weight = 500, align = align, room = room)
    }

    @Composable
    private fun BoxScope.Days(label: String, cols: Int) {
        if (cols == 1) {
            Rolling(20f) { today, rolled -> Line("value", today, 50f, 58f, 32f, t.onSolid, rolled, 800, 0.5f, 62f) }
            Line("label", label, 50f, 75f, 8f, t.onSolid, weight = 700, align = 0.5f, room = 56f)
            return
        }
        Label(label, w - 118f)
        Rolling(18f) { today, rolled -> Line("value", today, w - 52f, 57f, 28f, t.onSolid, rolled, 800, 0.5f, 56f) }
        Line("caption", words.today, w - 52f, 75f, 8.5f, t.onSolid, weight = 700, align = 0.5f, room = 54f)
    }

    @Composable
    private fun BoxScope.Slots(label: String, cols: Int) {
        if (cols == 1) {
            Label(label, 72f)
            Rolling(22f) { count, rolled -> Line("value", count, 50f, 66f, 34f, t.onPale, rolled, 800, 0.5f, 80f) }
            return
        }
        Label(label, if (cols == 2) 84f else 120f)
        CountOfTotal(left = if (cols == 2) 104f else 140f)
    }

    // The total follows the right edge of the count while one count rolls into another.
    @Composable
    private fun CountOfTotal(left: Float) {
        Layout({
            val total = size(10f)
            FitText(words.of, Modifier.slot("unit"), style(words.of, 600), t.onPale, minSize = minOf(TILE_FLOOR_SP, total.value).sp, maxSize = total)
            Rolling(26f) { count, rolled ->
                val max = size(42f)
                FitText(count, rolled.slot("value"), style(count, 800), t.onPale, minSize = minOf(TILE_FLOOR_SP, max.value).sp, maxSize = max)
            }
        }) { measurables, constraints ->
            val total = measurables.first().measure(Constraints(maxWidth = room(left - 26f)))
            val countRoom = Constraints(maxWidth = minOf(room(left - 22f) - total.width, room(60f)).coerceAtLeast(0))
            val counts = measurables.drop(1).map { it.measure(countRoom) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                val base = 84f * u
                counts.forEach { it.place((13f * u).roundToInt(), (base - it[FirstBaseline]).roundToInt()) }
                val width = lerp(counts.first().width, counts.last().width, motion.words.progress.coerceIn(0f, 1f))
                total.place((17f * u).roundToInt() + width, (base - total[FirstBaseline]).roundToInt())
            }
        }
    }

    // Up to two lines standing on the bottom edge.
    @Composable
    private fun Wrapped(slot: String, text: String, room: Float, cap: Float, weight: Int, modifier: Modifier = Modifier) {
        if (text.isEmpty()) return
        val sizes = sizes(slot, cap)
        val placed = remember(u, slot, room) {
            Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints(maxWidth = room(room)))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((13f * u).roundToInt(), (constraints.maxHeight - 10f * u - placeable.height).roundToInt())
                }
            }.slot(slot)
        }
        FitText(
            text,
            modifier.then(placed),
            style(text, weight, TIGHT_LEADING),
            t.onPale,
            maxLines = 2,
            minSize = sizes.start.sp,
            maxSize = sizes.endInclusive.sp,
        )
    }

    @Composable
    private fun BoxScope.Agent(label: String, cols: Int) {
        if (cols == 1) return
        val room = agentTextRoom(motion.mood.to, w - 48f)
        Label(label, room)
        Rolling(12f) { value, rolled -> Wrapped("value", value, room, 17f, 750, rolled) }
    }

    // One text in two colours: the wave recolours whatever of the digits it covers.
    @Composable
    private fun BoxScope.Level(label: String, reading: MeasureReading, cols: Int) {
        val target = reading.fraction.coerceIn(0f, 1f)
        val percent by remember(motion.level) { derivedStateOf { (motion.level.value.coerceIn(0f, 1f) * 100).roundToInt() } }
        val r = levelRadius(cols)
        val x = if (cols == 1) 50f else w - 50f
        val follow = Modifier.graphicsLayer { translationY = (motion.levelText?.value ?: levelTextMiddle(target, cols)) * u }
        Box(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                clipPath(levelWave(x, r, target, motion.level.value.coerceIn(0f, 1f), u)) { drawRect(t.onSolid, blendMode = BlendMode.SrcAtop) }
            },
        ) {
            if (cols == 1) {
                Line("value", "$percent%", 50f, 3f, 17f, t.onPale, follow, 800, 0.5f, 66f)
                FallbackLine("label", label, 50f, 16f, 7.5f, 700, 0.5f, 60f, follow)
            } else {
                Line("percent", "$percent%", x, 9f, 18f, t.onPale, follow, 800, 0.5f, 62f)
            }
        }
        if (cols == 1) return
        val room = w - 50f - r - 20f
        Label(label, room)
        Line("value", reading.text ?: "$percent%", 13f, 62f, 21f, t.onPale, weight = 800, room = room)
        Line("subtext", reading.subtext.orEmpty(), 14f, 84f, 10f, t.onPale, room = room)
    }

    @Composable
    private fun BoxScope.Bars(label: String, reading: MeasureReading, cols: Int) {
        val hero = reading.text ?: percentOf(reading).orEmpty()
        if (cols == 1) {
            Label(label, 72f)
            Line("value", hero, 50f, 66f, 22f, t.onPale, weight = 800, align = 0.5f, room = 82f)
            return
        }
        Label(label, 80f)
        Line("value", hero, 13f, 84f, 22f, t.onPale, weight = 800, room = 80f)
    }

    @Composable
    private fun BoxScope.Plain(face: ScriptFace, reading: MeasureReading) {
        val cols = face.cols
        val value = reading.text ?: words.time
        val pair = face.clockPair()
        if (pair != null) return Pair(face.label, pair, reading.subtext.orEmpty(), cols)
        if (value.length > SENTENCE_CHARS) {
            val inset = if (cols == 1) 10f else 14f
            return Paragraph(value, inset, if (cols == 1) 9f else 12.6f, w - 2 * inset, if (cols == 1) 4 else 3)
        }
        val x = if (cols == 1) 50f else 14f
        val align = if (cols == 1) 0.5f else 0f
        val room = w - if (cols == 1) 20f else 28f
        Line("label", face.label, x, 25f, 10f, t.onPale, align = align, room = room)
        Line("value", value, x, if (reading.subtext == null) 80f else 62f, 24f, t.onPale, weight = 800, align = align, room = room)
        Line("subtext", reading.subtext.orEmpty(), x, 84f, 10f, t.onPale, align = align, room = room)
    }

    @Composable
    private fun BoxScope.Paragraph(text: String, x: Float, cap: Float, room: Float, lines: Int) {
        val style = style(text, 700)
        val most = slots["value"]?.maxLines ?: lines
        fun linesAt(size: TextUnit) = (PARAGRAPH_HEIGHT * u / (with(density) { size.toPx() } * CAP_TO_EM * LEADING)).toInt().coerceIn(1, most)
        val sizes = sizes("value", cap)
        val fitted = measurer.fitted(text, style, sizes.endInclusive.sp, room(room), density, sizes.start.sp) { linesAt(it) }
        val size = fitted.layoutInput.style.fontSize
        FitText(
            text,
            Modifier.matchParentSize().layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints(maxWidth = room(room)))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place((x * u).roundToInt(), (constraints.maxHeight - placeable.height) / 2) }
            }.slot("value"),
            style,
            t.onPale,
            maxLines = linesAt(size),
            minSize = size,
            maxSize = size,
        )
    }

    @Composable
    private fun BoxScope.Pair(label: String, pair: Pair<String, String>, subtext: String, cols: Int) {
        if (cols == 1) {
            Line("hours", pair.first, 33f, 37f, 17f, t.onSolid, weight = 800, align = 0.5f, room = 36f)
            Line("minutes", pair.second, 66f, 64f, 17f, t.pale, weight = 800, align = 0.5f, room = 36f)
            Line("label", label, 50f, 94f, 8f, t.onPale, weight = 700, align = 0.5f, room = 72f)
            return
        }
        val room = w - 154f
        Label(label, room)
        Wrapped("subtext", subtext, room, 13f, 600)
        Line("hours", pair.first, w - 104f, 60f, 21f, t.onSolid, weight = 800, align = 0.5f, room = 46f)
        Line("minutes", pair.second, w - 38f, 60f, 21f, t.pale, weight = 800, align = 0.5f, room = 46f)
    }

    @Composable
    @Suppress("ktlint:compose:modifier-missing-check")
    fun Write(face: ScriptFace) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            val reading = face.reading
            val cols = face.cols
            when {
                reading == null -> Empty(face.label, cols)
                face.staleSince != null -> Stale(face.label, reading.text ?: percentOf(reading).orEmpty(), cols)
                else -> when (reading.look?.view) {
                    ScriptView.Days -> Days(face.label, cols)
                    is ScriptView.Slots -> Slots(face.label, cols)
                    is ScriptView.Agent -> Agent(face.label, cols)
                    ScriptView.Level -> Level(face.label, reading, cols)
                    ScriptView.Bars -> Bars(face.label, reading, cols)
                    ScriptView.Plain, null -> Plain(face, reading)
                }
            }
        }
    }
}

private const val BAR_PITCH = 27f
private const val MIN_BAR_PITCH = 18f

internal fun agentTextRoom(mood: ValueMood, x: Float): Float = x - 13f - 5f - when (mood) {
    ValueMood.VALUE_MOOD_WAITING -> 50f
    ValueMood.VALUE_MOOD_DONE -> 43f
    else -> 42f
}

private fun polygonPath(cubics: List<Cubic>, b: FloatArray, x: Float, y: Float, r: Float, u: Float): Path {
    val scale = 2 * r * u / maxOf(b[2] - b[0], b[3] - b[1])
    fun px(v: Float) = x * u + (v - (b[0] + b[2]) / 2) * scale
    fun py(v: Float) = y * u + (v - (b[1] + b[3]) / 2) * scale
    return Path().apply {
        cubics.first().let { moveTo(px(it.anchor0X), py(it.anchor0Y)) }
        cubics.forEach { cubicTo(px(it.control0X), py(it.control0Y), px(it.control1X), py(it.control1Y), px(it.anchor1X), py(it.anchor1Y)) }
        close()
    }
}

// The wave slides with the distance left to go and stands as drawn at rest.
internal fun levelWave(x: Float, r: Float, target: Float, fill: Float, u: Float): Path {
    val top = 50f + r - 2 * r * fill
    val phase = (target - fill) * 4 * PI.toFloat()
    return Path().apply {
        moveTo((x - r) * u, 100 * u)
        for (i in 0..100) lineTo((x - r + 2 * r * i / 100) * u, (top + 2.6f * sin(i / 100f * 6 * PI.toFloat() + phase)) * u)
        lineTo((x + r) * u, 100 * u)
        close()
    }
}

// Coordinates are in hundredths of the tile height.
private class Pen(
    val scope: DrawScope,
    val measurer: TextMeasurer,
    val icons: FontFamily,
    val t: ScriptTint,
    val motion: ScriptMotion,
    val morphs: MutableMap<Pair<RoundedPolygon, RoundedPolygon>, Morph>,
) {
    val u = scope.size.height / 100f
    val w = scope.size.width / u

    fun icon(name: String, x: Float, y: Float, em: Float, color: Color) = with(scope) {
        if (em < 1f) return@with
        val glyph = measurer.measure(name, TextStyle(fontFamily = icons, fontSize = (em * u).toSp()), softWrap = false, maxLines = 1)
        val wide = glyph.getLineRight(0) - glyph.getLineLeft(0)
        drawText(glyph, color, Offset(x * u - wide / 2, (y + em / 2) * u - (glyph.firstBaseline - glyph.getBoundingBox(0).top)))
    }

    private fun path(polygon: RoundedPolygon, x: Float, y: Float, r: Float): Path = polygonPath(polygon.cubics, polygon.calculateBounds(), x, y, r, u)

    private fun morphed(from: RoundedPolygon, to: RoundedPolygon, progress: Float, x: Float, y: Float, r: Float, color: Color, turn: Float = 0f) {
        if (from === to || progress == 1f) return draw(to, x, y, r, color, turn)
        if (progress == 0f) return draw(from, x, y, r, color, turn)
        val start = from.calculateBounds()
        val end = to.calculateBounds()
        val bounds = FloatArray(4) { lerp(start[it], end[it], progress) }
        val cubics = morphs.getOrPut(from to to) { Morph(from, to) }.asCubics(progress)
        scope.rotate(turn, Offset(x * u, y * u)) { drawPath(polygonPath(cubics, bounds, x, y, r, u), color) }
    }

    private fun draw(polygon: RoundedPolygon, x: Float, y: Float, r: Float, color: Color, turn: Float) {
        shape(polygon, x, y, r, color, turn)
    }

    fun shape(polygon: RoundedPolygon, x: Float, y: Float, r: Float, color: Color, turn: Float = 0f, line: Float = 0f) =
        scope.rotate(turn, Offset(x * u, y * u)) {
            drawPath(path(polygon, x, y, r), color, style = if (line > 0) Stroke(line * u) else Fill)
        }

    private fun ring(x: Float, y: Float, r: Float, color: Color, track: Color, line: Float, sweep: Float, phase: Float) {
        fun arc(from: Float, to: Float, amp: Float, ink: Color) {
            val path = Path()
            val steps = 240
            for (i in 0..steps) {
                val turn = (from + (to - from) * i / steps) * 2 * PI.toFloat()
                val far = r + amp * sin(turn * 10 - phase)
                val px = (x + far * sin(turn)) * u
                val py = (y - far * cos(turn)) * u
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            scope.drawPath(path, ink, style = Stroke(line * u, cap = StrokeCap.Round))
        }
        val part = 0.7f * sweep
        if (part <= 0f) return
        val gap = line * 1.7f / (2 * PI.toFloat() * r)
        arc(part + gap, 1f - gap, 0f, track)
        arc(0f, part, line * 0.42f, color)
    }

    fun draw(face: ScriptFace) {
        val reading = face.reading
        val cols = face.cols
        when {
            reading == null -> empty(cols)
            face.staleSince != null -> stale(cols)
            else -> when (val view = reading.look?.view) {
                ScriptView.Days -> days(reading, cols)
                is ScriptView.Slots -> slots(view, cols)
                is ScriptView.Agent -> agent(cols)
                ScriptView.Level -> level(reading, cols)
                ScriptView.Bars -> bars(reading, cols)
                ScriptView.Plain, null -> plain(face, reading)
            }
        }
    }

    private fun empty(cols: Int) {
        if (cols == 1) {
            shape(MaterialShapes.Cookie9Sided, 50f, 50f, 44f, t.solid, line = 4f)
        } else {
            shape(MaterialShapes.Cookie9Sided, w - 42f, 50f, 30f, t.solid, line = 5f)
        }
    }

    private fun stale(cols: Int) {
        if (cols == 1) return
        shape(MaterialShapes.Circle, w - 46f, 50f, 32f, t.solid)
        icon("history", w - 46f, 50f, 36f, t.onSolid)
    }

    // A position between two entries of DayShapes is the morph between them.
    private fun day(position: Float, x: Float, y: Float, r: Float, color: Color) {
        val rest = position.roundToInt()
        if (abs(position - rest) < 0.001f) return draw(DayShapes[rest.coerceIn(0, DayShapes.lastIndex)](), x, y, r, color, 0f)
        val i = position.toInt().coerceIn(0, DayShapes.lastIndex - 1)
        morphed(DayShapes[i](), DayShapes[i + 1](), position - i, x, y, r, color)
    }

    private fun days(reading: MeasureReading, cols: Int) {
        val parts = reading.parts
        val big = motion.dayShapes.lastOrNull()?.value ?: 0f
        if (cols == 1) return day(big, 50f, 50f, 50f, t.solid)
        box(t.pale)
        val wide = cols > 2
        val left = 14f
        val right = w - 104f
        val most = if (wide) 24 else 6
        val days = parts.takeLast(most)
        val rows = if (days.size > most / 2) 2 else 1
        val columns = if (wide) maxOf(12, ceil(days.size / rows.toFloat()).toInt()) else 3
        val pitch = (right - left) / columns
        val reach = minOf(pitch * 0.46f, if (rows == 1) 18f else 13f)
        days.forEachIndexed { i, part ->
            val y = if (rows == 1) 64f else 50f + i % rows * 31f
            val at = parts.size - days.size + i
            val shown = motion.dayParts.getOrNull(at)?.value ?: part
            val position = motion.dayShapes.getOrNull(at)?.value ?: dayIndex(part).toFloat()
            val color = lerpColor(lerpColor(t.pale, t.solid, 0.45f), t.solid, (shown * 6).coerceIn(0f, 1f))
            day(position, left + pitch / 2 + i / rows * pitch, y, reach * (0.45f + 0.55f * shown.coerceAtLeast(0f)), color)
        }
        day(big, w - 52f, 50f, 45f, t.solid)
    }

    private fun box(color: Color) {
        scope.drawRect(color)
    }

    private fun present(): Float = motion.slots.sumOf { it.value.coerceIn(0f, 1f).toDouble() }.toFloat()

    private fun slot(index: Int, x: Float, y: Float, r: Float) {
        val grown = motion.slots[index].value
        if (grown > 0.01f) shape(SlotShapes[index](), x, y, r * grown, t.solid, -90f * (1f - grown))
    }

    private fun slots(view: ScriptView.Slots, cols: Int) {
        val taken = view.count
        val all = view.max
        val present = present()
        if (cols == 1) {
            repeat(SlotShapes.size) { slot(it, 50f + (it - (present - 1) / 2f) * 20f, 83f, 8f) }
            return
        }
        val left = if (cols == 2) 104f else 140f
        val named = minOf(taken, SlotShapes.size)
        val r = if (cols == 2) 15f else 26f
        repeat(SlotShapes.size) { slot(it, left + r + it * (2 * r + 4f), if (all > named) 34f else 50f, r) }
        if (all > named) seats(named, all, if (cols > 2) left + named * (2 * r + 4f) + 8f else left + 4f, cols > 2, left + present * (2 * r + 4f) + 8f)
    }

    // The seats past the named ones are dots; a wide tile lets them follow the named shapes as those grow.
    private fun seats(named: Int, all: Int, rested: Float, wide: Boolean, following: Float) {
        val free = lerpColor(t.pale, t.solid, 0.4f)
        val x = if (wide) following else rested
        val pitch = if (wide) 14f else 11.8f
        val columns = ((w - rested - 10f) / pitch).toInt().coerceAtLeast(1)
        val dots = minOf(all - named, columns * if (wide) 5 else 2)
        val rows = ceil(dots / columns.toFloat()).toInt()
        val top = if (wide) 50f - (rows - 1) * pitch / 2 else 68f
        repeat(dots) {
            val full = (motion.count.value - it - named).coerceIn(0f, 1f)
            val swell = 3.8f * (1f + 0.5f * sin(full * PI.toFloat()))
            shape(MaterialShapes.Circle, x + it % columns * pitch, top + it / columns * if (wide) pitch else 13f, swell, lerpColor(free, t.solid, full))
        }
    }

    private class MoodShape(val polygon: RoundedPolygon, val r: Float, val color: Color, val turn: Float, val glyph: Float, val ink: Color)

    private fun moodShape(mood: ValueMood, cols: Int): MoodShape = when (mood) {
        ValueMood.VALUE_MOOD_WAITING ->
            MoodShape(
                MaterialShapes.SoftBurst,
                50f,
                if (cols == 1) t.pale else t.solid,
                0f,
                if (cols == 1) 40f else 46f,
                if (cols == 1) t.onPale else t.onSolid,
            )
        ValueMood.VALUE_MOOD_DONE -> MoodShape(MaterialShapes.Cookie9Sided, if (cols == 1) 50f else 43f, t.solid, 0f, if (cols == 1) 44f else 56f, t.onSolid)
        else -> MoodShape(MaterialShapes.Cookie4Sided, 23f, t.solid, 20f, 24f, t.onSolid)
    }

    private fun agent(cols: Int) {
        val x = if (cols == 1) 50f else w - 48f
        val from = motion.mood.from
        val to = motion.mood.to
        val settled = from == to
        val p = if (settled) 1f else motion.mood.progress
        val before = moodShape(from, cols)
        val after = moodShape(to, cols)
        val wasWorking = if (from == ValueMood.VALUE_MOOD_WORKING) 1f else 0f
        val isWorking = if (to == ValueMood.VALUE_MOOD_WORKING) 1f else 0f
        val working = lerp(wasWorking, isWorking, p).coerceIn(0f, 1f)
        val beat = motion.beat.value
        if (cols == 1 && working > 0f) shape(MaterialShapes.Circle, x, 50f, 50f * working, t.pale)
        if (working > 0.05f) ring(x, 50f, 38f, t.solid, lerpColor(t.pale, t.solid, 0.35f), 6.5f * working, working, beat * 2 * PI.toFloat())
        // Cookie4Sided repeats every quarter turn and the ring every wave, so a whole beat ends on the same picture.
        val spin = (beat * 90f - 90f * (1f - p)) * isWorking
        val color = lerpColor(before.color, after.color, p.coerceIn(0f, 1f))
        morphed(before.polygon, after.polygon, p, x, 50f, lerp(before.r, after.r, p), color, lerp(before.turn, after.turn, p) + spin)
        if (p < 0.5f) icon(moodSymbol(from), x, 50f, before.glyph * (1f - 2 * p), before.ink)
        val grown = if (settled) 1f else ((p - 0.25f) / 0.75f).coerceAtLeast(0f)
        icon(moodSymbol(to), x, 50f, after.glyph * grown, after.ink)
    }

    private fun level(reading: MeasureReading, cols: Int) {
        val target = reading.fraction.coerceIn(0f, 1f)
        val r = levelRadius(cols)
        val x = if (cols == 1) 50f else w - 50f
        val wave = levelWave(x, r, target, motion.level.value.coerceIn(0f, 1f), u)
        scope.clipPath(path(MaterialShapes.Cookie12Sided, x, 50f, r)) {
            drawRect(lerpColor(t.pale, t.solid, 0.3f))
            drawPath(wave, t.solid)
        }
    }

    private fun bars(reading: MeasureReading, cols: Int) {
        if (cols == 1) return
        val left = 104f
        val pitch = if (cols > 2) ((w - left) / reading.parts.size.coerceAtLeast(1)).coerceIn(MIN_BAR_PITCH, BAR_PITCH) else BAR_PITCH
        val columns = ((w - left) / pitch + 0.01f).toInt().coerceAtLeast(1)
        val parts = reading.parts.take(columns * 3)
        parts.forEachIndexed { i, part ->
            val kind = when {
                part > 0.7f -> MaterialShapes.Sunny
                part > 0.4f -> MaterialShapes.Cookie6Sided
                else -> MaterialShapes.Circle
            }
            val color = if (part > 0.4f) t.solid else lerpColor(t.pale, t.solid, 0.55f)
            val x = w - 15f - (columns - 1 - i % columns) * pitch
            shape(kind, x, 21f + i / columns * 29f, (5f + part * 8f) * pitch / BAR_PITCH, color)
        }
    }

    private fun plain(face: ScriptFace, reading: MeasureReading) {
        val cols = face.cols
        if (face.clockPair() != null) return pair(cols)
        // A text past one row is a paragraph, with a flower in its corner.
        if (reading.text.orEmpty().length > SENTENCE_CHARS) shape(MaterialShapes.Flower, w - 22f, 78f, 50f, lerpColor(t.pale, t.solid, 0.28f))
    }

    private fun pair(cols: Int) {
        if (cols == 1) {
            shape(MaterialShapes.Cookie4Sided, 33f, 30f, 26f, t.solid)
            shape(MaterialShapes.Cookie9Sided, 66f, 57f, 26f, t.onPale)
            return
        }
        shape(MaterialShapes.Cookie4Sided, w - 104f, 50f, 32f, t.solid)
        shape(MaterialShapes.Cookie9Sided, w - 38f, 50f, 32f, t.onPale)
    }
}

private fun moodSymbol(mood: ValueMood): String = when (mood) {
    ValueMood.VALUE_MOOD_WAITING -> "front_hand"
    ValueMood.VALUE_MOOD_DONE -> "check"
    else -> "code"
}

internal val DayShapes: List<() -> RoundedPolygon> = listOf(
    { MaterialShapes.Circle },
    { MaterialShapes.Cookie4Sided },
    { MaterialShapes.Clover4Leaf },
    { MaterialShapes.Cookie6Sided },
    { MaterialShapes.Cookie7Sided },
    { MaterialShapes.Cookie9Sided },
    { MaterialShapes.Sunny },
)

internal val SlotShapes: List<() -> RoundedPolygon> =
    listOf({ MaterialShapes.Cookie9Sided }, { MaterialShapes.Clover4Leaf }, { MaterialShapes.Gem })

// The previous and the current value of something drawn, and the progress between them, 1 at rest.
// A morph starts only from a named shape, so a change landing mid-way waits for the running one to end.
internal class ScriptShift<T>(first: T) {
    var from = first
        private set
    var to = first
        private set
    var legs = 0
        private set
    private var landed by mutableIntStateOf(0)
    private lateinit var animated: State<Float>
    val progress: Float get() = (animated.value - (legs - 1)).coerceAtLeast(0f)
    val running: Boolean get() = landed != legs

    fun aim(target: T) {
        if (target == to || landed != legs) return
        from = to
        to = target
        legs++
    }

    fun land() {
        landed = legs
    }

    @Composable
    fun follow(target: T, spec: FiniteAnimationSpec<Float>): ScriptShift<T> {
        aim(target)
        animated = animateFloatAsState(legs.toFloat(), spec, finishedListener = { land() })
        return this
    }
}

@Composable
private fun <T> shift(target: T, spec: FiniteAnimationSpec<Float>): ScriptShift<T> = remember { ScriptShift(target) }.follow(target, spec)

internal class ScriptMotion(
    val mood: ScriptShift<ValueMood>,
    val words: ScriptShift<String>,
    // Full turns of the working shape: one for every new status of a working agent.
    val beat: State<Float>,
    val level: State<Float>,
    val levelText: State<Float>?,
    val count: State<Float>,
    val slots: List<State<Float>>,
    // The position of each day in DayShapes and its size, both continuous while a day changes.
    val dayShapes: List<State<Float>>,
    val dayParts: List<State<Float>>,
)

@Composable
internal fun scriptMotion(face: ScriptFace): ScriptMotion {
    val moves = tileMotion()
    fun <T> or(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (moves) spec else snap()
    val bouncy = or(Motion.bouncyPart<Float>().restingWithin(Motion.RestFraction))
    val arrive = or(Motion.arrive<Float>(Motion.RestFraction))
    val fill = or(Motion.settle)

    val reading = face.reading
    val view = reading?.look?.view
    val mood = (view as? ScriptView.Agent)?.mood ?: ValueMood.VALUE_MOOD_WORKING
    val value = reading?.text.orEmpty()
    val count = (view as? ScriptView.Slots)?.count ?: 0

    val seen = remember { intArrayOf(0) }
    val beats = remember(value) { seen[0]++ }
    val parts = reading?.parts.orEmpty().takeIf { view == ScriptView.Days }.orEmpty()
    val born = remember { parts.size }

    @Composable
    fun day(index: Int, target: Float): State<Float> {
        var appeared by remember { mutableStateOf(index < born) }
        LaunchedEffect(Unit) { appeared = true }
        return animateFloatAsState(if (appeared) target else 0f, bouncy)
    }

    val level = reading?.fraction?.coerceIn(0f, 1f) ?: 0f
    return ScriptMotion(
        mood = shift(mood, bouncy),
        words = shift(if (view is ScriptView.Slots) count.toString() else value, arrive),
        beat = animateFloatAsState(beats.toFloat(), fill),
        level = animateFloatAsState(level, fill),
        levelText = if (view == ScriptView.Level) animateFloatAsState(levelTextMiddle(level, face.cols), fill) else null,
        count = animateFloatAsState(count.toFloat(), arrive),
        slots = List(SlotShapes.size) { key(it) { animateFloatAsState(if (it < count) 1f else 0f, bouncy) } },
        dayShapes = parts.indices.map { key("shape", it) { day(it, dayIndex(parts[it]).toFloat()) } },
        dayParts = parts.indices.map { key("part", it) { day(it, parts[it]) } },
    )
}

internal fun dayIndex(part: Float): Int = (part * (DayShapes.size - 1)).roundToInt().coerceIn(0, DayShapes.lastIndex)

internal fun levelRadius(cols: Int): Float = if (cols == 1) 50f else 44f

// The digits sit wholly in the larger of the two parts, so the wave never crosses them at rest.
internal fun levelTextMiddle(fill: Float, cols: Int): Float {
    val r = levelRadius(cols)
    val top = 50f + r - 2 * r * fill
    return if (fill >= 0.5f) (maxOf(top + 4f, 30f) + 50f + r - 10f) / 2 else (50f - r + 12f + minOf(top - 4f, 70f)) / 2
}

@Composable
internal fun ScriptTint.animated(): () -> ScriptTint {
    val spec = if (tileMotion()) MaterialTheme.motionScheme.defaultEffectsSpec<Color>() else snap()
    val pale = animateColorAsState(pale, spec)
    val onPale = animateColorAsState(onPale, spec)
    val solid = animateColorAsState(solid, spec)
    val onSolid = animateColorAsState(onSolid, spec)
    return remember(pale, onPale, solid, onSolid) { { ScriptTint(pale.value, onPale.value, solid.value, onSolid.value) } }
}
