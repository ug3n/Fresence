package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.fresence.card.tile.CompanionCat
import app.fresence.card.tile.CompanionPose
import app.fresence.card.tile.RoundedTile
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.isSymbolName
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.sheetSurface
import fresence.content.v1.PlanAct
import fresence.content.v1.PlanActKind
import fresence.content.v1.PlanKind

internal data class Stub(
    val phrase: String,
    val shows: PlanKind = PlanKind.PLAN_KIND_UNSPECIFIED,
    private val givenIcon: String = "",
    val act: PlanAct? = null,
    val source: String = "",
) {
    val subjectIcon: String? = givenIcon.takeIf(::isSymbolName)
    val icon: String? = subjectIcon ?: shows.icon
    private val lines = listOf(phrase, act?.words.orEmpty(), source).filter { it.isNotEmpty() }
    val spoken = lines.joinToString()
    val hint = lines.joinToString("\n")
}

private val PlanKind.icon: String?
    get() = when (this) {
        PlanKind.PLAN_KIND_UNSPECIFIED -> null
        PlanKind.PLAN_KIND_NUMBER -> "tag"
        PlanKind.PLAN_KIND_GOAL -> "flag"
        PlanKind.PLAN_KIND_BY_DAYS -> "bar_chart"
        PlanKind.PLAN_KIND_OVER_TIME -> "show_chart"
        PlanKind.PLAN_KIND_MADE_OF -> "donut_large"
        PlanKind.PLAN_KIND_LIST -> "format_list_bulleted"
        PlanKind.PLAN_KIND_TODO -> "check"
        PlanKind.PLAN_KIND_TIME_LEFT -> "hourglass_bottom"
        PlanKind.PLAN_KIND_STREAK -> "local_fire_department"
        PlanKind.PLAN_KIND_TEXT -> "format_quote"
        PlanKind.PLAN_KIND_PEOPLE -> "group"
        PlanKind.PLAN_KIND_PICTURE -> "landscape"
        PlanKind.PLAN_KIND_PLACE -> "location_on"
        PlanKind.PLAN_KIND_PLAYER -> "play_arrow"
        PlanKind.PLAN_KIND_GAME -> "sports_esports"
        PlanKind.PLAN_KIND_CHARACTER -> "pets"
    }

internal val PlanAct.icon: String?
    get() = when (kind) {
        PlanActKind.PLAN_ACT_KIND_TAP -> "touch_app"
        PlanActKind.PLAN_ACT_KIND_WRITE -> "edit"
        PlanActKind.PLAN_ACT_KIND_OPEN -> "open_in_full"
        PlanActKind.PLAN_ACT_KIND_UNSPECIFIED -> null
    }

private val Inset = 12.dp
private val SmallInset = 8.dp
private val LineGap = 2.dp
private val Header = 56.dp
private val FlatInset = 13.dp
private val ActInset = 10.dp
private val NarrowCell = 80.dp
private val LeastSketch = 12.dp
private val SmallIcon = 39.dp
private const val SMALL_ICON_SHARE = 0.475f
private val LargestGlyph = 44.dp
private const val GLYPH_OF_OUTLINE = 0.8f
private const val MARK = 0.62f
private const val WORDS_BESIDE = 0.64f
private const val CAT_TALL = 1.14f
private const val GOAL_ICON = 0.55f
private val WideKinds = setOf(PlanKind.PLAN_KIND_GOAL, PlanKind.PLAN_KIND_TIME_LEFT)

/** `cols` and `rows` choose the layout, `modifier` gives the size. What the tile has no room to say is in its tooltip and its spoken label. */
@Composable
internal fun StubTile(stub: Stub, cols: Int, rows: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val pen = remember(colors) { StubPen(colors.sheetSurface, colors.onSurface, colors.outline) }
    val small = cols == 1 && rows == 1
    Hinted(if (rows == 1) stub.hint else stub.source, modifier) {
        StubPlate(stub, pen, pen.line) {
            when {
                small -> SmallStub(stub, pen, maxWidth, maxHeight)
                stub.icon == null -> Words(stub, pen, maxHeight - Inset * 2, Modifier.padding(Inset))
                rows == 1 -> FlatStub(stub, pen, maxHeight)
                else -> TallStub(stub, pen, maxHeight, narrow = cols == 1)
            }
        }
    }
}

/** An answer to a question: its phrase is read whole and the sketch takes the room that is left. */
@Composable
internal fun StubChoice(stub: Stub, picked: Boolean, flat: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val open = remember(colors) { StubPen(colors.sheetSurface, colors.onSurface, colors.outline) }
    val filled = remember(colors) { StubPen(colors.primary, colors.onPrimary, colors.onPrimary) }
    Box(modifier) {
        ChoicePlate(stub, open, open.line, flat)
        AnimatedVisibility(picked, Modifier.clearAndSetSemantics {}, fadeIn(Motion.swapInOverlap), fadeOut(Motion.swapOut)) {
            ChoicePlate(stub, filled, filled.plate, flat)
        }
    }
}

@Composable
private fun ChoicePlate(stub: Stub, pen: StubPen, edge: Color, flat: Boolean) {
    StubPlate(stub, pen, edge) {
        when {
            stub.icon == null -> Words(stub, pen, maxHeight - Inset * 2, Modifier.padding(Inset))
            flat -> FlatStub(stub, pen, maxHeight)
            else -> TallStub(stub, pen, maxHeight, narrow = false, whole = true)
        }
    }
}

@Composable
private fun StubPlate(stub: Stub, pen: StubPen, edge: Color, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .semantics { contentDescription = stub.spoken }
            .clip(RoundedTile)
            .background(pen.plate)
            .border(StubLine, edge, RoundedTile),
        content = content,
    )
}

@Composable
internal fun Hinted(hint: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (hint.isEmpty()) Box(modifier) { content() } else Tooltip(hint, modifier, content)
}

@Composable
private fun BoxScope.SmallStub(stub: Stub, pen: StubPen, width: Dp, height: Dp) {
    val icon = stub.icon
    val act = stub.act?.icon
    if (icon != null) {
        StubIcon(icon, min(SmallIcon, width * SMALL_ICON_SHARE), pen, Modifier.align(Alignment.Center))
    } else {
        val room = height - SmallInset * 2 - if (act == null) 0.dp else 16.dp
        Phrase(stub, pen, MaterialTheme.typography.labelMedium, room, Modifier.padding(SmallInset))
    }
    if (act != null) Symbol(act, size = 16.dp, tint = pen.quiet, modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp))
}

@Composable
private fun TallStub(stub: Stub, pen: StubPen, height: Dp, narrow: Boolean, whole: Boolean = false) {
    val title = with(MaterialTheme.typography) { if (narrow) labelMedium else titleSmall }
    val atMost = when {
        whole -> Int.MAX_VALUE
        narrow -> 3
        else -> 2
    }
    val room = if (whole) height - Inset * 2 else height / 2
    Column {
        Words(stub, pen, room, Modifier.heightIn(min = Header).padding(Inset, Inset, Inset, 4.dp), atMost, title)
        Sketch(stub, pen, flat = false, Modifier.weight(1f).fillMaxWidth().padding(start = Inset, end = Inset, bottom = Inset))
    }
}

@Composable
private fun FlatStub(stub: Stub, pen: StubPen, height: Dp) {
    if (stub.shows in WideKinds && stub.act == null) {
        Column {
            Words(stub, pen, height, Modifier.padding(Inset, Inset, Inset, 6.dp), atMost = 1)
            Sketch(stub, pen, flat = true, Modifier.weight(1f).fillMaxWidth().padding(start = Inset, end = Inset, bottom = 11.dp))
        }
    } else {
        val edge = when {
            height < NarrowCell -> SmallInset
            stub.act != null -> ActInset
            else -> Inset
        }
        Row {
            Words(stub, pen, height - edge * 2, Modifier.weight(WORDS_BESIDE).padding(Inset, edge, 4.dp, edge))
            Sketch(stub, pen, flat = true, Modifier.weight(1 - WORDS_BESIDE).padding(top = FlatInset, end = FlatInset, bottom = FlatInset))
        }
    }
}

@Composable
private fun Phrase(stub: Stub, pen: StubPen, style: TextStyle, room: Dp, modifier: Modifier = Modifier, atMost: Int = Int.MAX_VALUE) {
    val fit = with(LocalDensity.current) { (room.toPx() / style.lineHeight.toPx()).toInt() }
    Text(stub.phrase, modifier, color = pen.text, style = style, maxLines = fit.coerceIn(1, atMost), overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Words(
    stub: Stub,
    pen: StubPen,
    room: Dp,
    modifier: Modifier = Modifier,
    atMost: Int = Int.MAX_VALUE,
    title: TextStyle = MaterialTheme.typography.titleSmall,
) {
    val style = MaterialTheme.typography.labelMedium
    val (titleLine, actLine) = with(LocalDensity.current) { title.lineHeight.toDp() to style.lineHeight.toDp() + LineGap }
    val act = stub.act?.takeIf { titleLine + actLine <= room }
    Column(modifier, Arrangement.spacedBy(LineGap)) {
        Phrase(stub, pen, title, if (act == null) room else room - actLine, atMost = atMost)
        if (act != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                act.icon?.let { Symbol(it, size = 14.dp, tint = pen.quiet) }
                Text(act.words, color = pen.quiet, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StubIcon(icon: String, side: Dp, pen: StubPen, modifier: Modifier = Modifier) {
    if (hasOutline(icon)) {
        Canvas(modifier.size(side)) { thinIcon(icon, size.toRect().center, size.width, StubLine.toPx(), pen.line) }
    } else {
        Symbol(icon, modifier, min(side * GLYPH_OF_OUTLINE, LargestGlyph), pen.line)
    }
}

@Composable
private fun Sketch(stub: Stub, pen: StubPen, flat: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        if (maxHeight < LeastSketch) return@BoxWithConstraints
        val icon = stub.icon
        val side = min(maxWidth, maxHeight)
        Canvas(Modifier.fillMaxSize()) { sketch(stub.shows, pen, flat) }
        when (stub.shows) {
            PlanKind.PLAN_KIND_UNSPECIFIED -> when {
                icon == null -> Unit
                hasContour(icon) -> Canvas(Modifier.fillMaxSize()) { figure(contour(icon, size.toRect()), pen) }
                else -> StubIcon(icon, side, pen, Modifier.align(Alignment.Center))
            }
            PlanKind.PLAN_KIND_GOAL -> if (icon != null && !flat) StubIcon(icon, side * GOAL_ICON, pen, Modifier.align(Alignment.Center))
            PlanKind.PLAN_KIND_LIST -> Marks(List(STUB_ROWS) { stub.subjectIcon }, 1f, pen, maxHeight, flat)
            PlanKind.PLAN_KIND_MADE_OF -> if (!flat) Marks(List(STUB_ROWS) { stub.subjectIcon }, 1f, pen, maxHeight, flat = false)
            PlanKind.PLAN_KIND_TODO -> Marks(List(STUB_ROWS - 1) { "check" }, TICK_BOX, pen, maxHeight, flat)
            PlanKind.PLAN_KIND_CHARACTER -> Character(pen, min(maxWidth, maxHeight / CAT_TALL))
            else -> Unit
        }
    }
}

@Composable
private fun Marks(icons: List<String?>, box: Float, pen: StubPen, height: Dp, flat: Boolean) {
    val high = rowHeight(height, flat)
    val side = high * box
    Box(Modifier.fillMaxSize()) {
        for ((at, icon) in icons.withIndex()) {
            if (icon == null) continue
            val top = (high + rowGap(flat)) * at + (high - side) / 2
            Box(Modifier.offset(y = top).size(side), Alignment.Center) { Symbol(icon, size = side * MARK, tint = pen.line) }
        }
    }
}

@Composable
private fun BoxScope.Character(pen: StubPen, width: Dp) {
    val colors = MaterialTheme.colorScheme
    val lines = remember(colors, pen) { colors.copy(primary = pen.plate, primaryContainer = pen.plate, tertiary = pen.line, onPrimary = pen.line) }
    val pose = remember { CompanionPose(shown = 1f) }
    Box(Modifier.align(Alignment.BottomCenter).size(width, width * CAT_TALL)) {
        MaterialTheme(lines) { CompanionCat({ pose }, width = width, edge = pen.line) }
    }
}
