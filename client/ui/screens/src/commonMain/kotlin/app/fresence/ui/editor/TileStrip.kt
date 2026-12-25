package app.fresence.ui.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.span
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.cols
import app.fresence.card.tile.fits
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.source
import app.fresence.card.tile.takesBackground
import app.fresence.card.tile.takesColor
import app.fresence.card.tile.usedBackground
import app.fresence.card.tile.withGridPlace
import app.fresence.model.WidgetView
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.color_default
import app.fresence.ui.resources.editor_no_color
import app.fresence.uikit.Disclosed
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Color
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal class TileFace(val name: StringResource, val widget: Widget, val chosen: Boolean, val background: BackgroundKind? = null)

/** What the tile can look like at its size. [opened] is the tile as its panel opened, so a look left behind stays on offer. */
internal fun Widget.faces(opened: Widget, shape: ValueShape, typedUrl: String?): List<TileFace> {
    val size = GridSize(cols, rows)
    val current = usedBackground
    val plain = copy(background = null, color = if (color == Color.COLOR_UNSPECIFIED) opened.color else color)
    val resets = plain.takesColor && plain.color != Color.COLOR_UNSPECIFIED
    val isReset = resets && current == null && color == Color.COLOR_UNSPECIFIED

    val offered = formsOffered(kind, source, shape)
    val retired = listOfNotNull(opened.shownForm, shownForm) - offered.toSet()
    val forms = (retired + offered).distinct()
        .filter { it == shownForm || (size in preferredSizes(kind, it, source) && offers(kind, it, source, size)) }
    val plains = forms.map { TileFace(it.label, plain.copy(forms = listOf(it)), current == null && !isReset && it == shownForm) }
        .ifEmpty { listOf(TileFace(Res.string.color_default, plain, current == null && !isReset)) }
    val reset = TileFace(Res.string.editor_no_color, copy(background = null, color = Color.COLOR_UNSPECIFIED), isReset).takeIf { resets }
    val backgrounds = if (takesBackground) backgroundKinds else emptyList()
    return plains + listOfNotNull(reset) +
        backgrounds.map {
            val kept = current?.takeIf { used -> used.kind == it }
            TileFace(it.label, copy(background = kept ?: it.background(current, typedUrl)), kept != null, it)
        }
}

private val StripLow = 56.dp
private val StripHigh = 152.dp
private val StripFieldsGap = 8.dp

private class GrownHeight(var px: Int = 0)

/**
 * [strip] over [fields]. Given the [room] a sheet leaves, the strip fills what the fields do not need;
 * it only grows while the panel is open, so a field that unfolds does not resize the copies under the finger.
 */
@Composable
internal fun StripOverFields(room: Dp?, strip: (@Composable (Modifier) -> Unit)?, modifier: Modifier = Modifier, fields: @Composable () -> Unit) {
    val grown = remember { GrownHeight() }
    Layout(
        content = {
            Box { Disclosed(strip) { it(Modifier.padding(bottom = StripFieldsGap)) } }
            Box { fields() }
        },
        modifier = modifier,
    ) { (above, below), constraints ->
        val placedFields = below.measure(constraints.copy(minHeight = 0))
        val height = if (room == null) {
            constraints.maxHeight
        } else {
            val free = (room - StripFieldsGap).roundToPx() - placedFields.height
            grown.px = maxOf(grown.px, free.coerceIn(StripLow.roundToPx(), StripHigh.roundToPx()))
            grown.px + StripFieldsGap.roundToPx()
        }
        val placedStrip = above.measure(constraints.copy(minHeight = 0, maxHeight = height))
        layout(constraints.maxWidth, placedStrip.height + placedFields.height) {
            placedStrip.place(0, 0)
            placedFields.place(0, placedStrip.height)
        }
    }
}

private val TwoRowsFrom = 108.dp
private const val FEW = 3
private const val NextShown = 0.25f
private val SideInTwoRows = 84.dp
private val SideThatPeeks = 96.dp
private val SideOfFew = 120.dp
private val StripGap = 8.dp
private val ColumnGap = 12.dp
private val StripCell = 80.dp
private val LoneCopyHeight = 220.dp
private val Ring = 2.dp
private val RingGap = 2.dp
private val Frame = (Ring + RingGap) * 2
private val FaceCorner = 14.dp
private val EdgePad = 16.dp - Ring - RingGap

/**
 * [fewestFaces] is the shortest strip any of its looks leads to: laid out for it and filled by columns, the strip keeps every copy in place on a choice.
 * [last] is a cell after the copies.
 */
@Composable
internal fun TileStrip(
    faces: List<TileFace>,
    fewestFaces: Int,
    preview: (Widget) -> WidgetView,
    onChange: (Widget) -> Unit,
    last: (@Composable (DpSize) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fewest = fewestFaces + listOfNotNull(last).size
        val twoRowFace = faces.first().widget.faceWidth(minOf((maxHeight - StripGap) / 2, SideInTwoRows))
        val fillsTwoRows = (twoRowFace + ColumnGap) * ((fewest + 1) / 2) >= maxWidth - EdgePad * 2
        val lines = if (maxHeight >= TwoRowsFrom && fillsTwoRows) 2 else 1
        val most = when {
            lines == 2 -> SideInTwoRows
            fewest > FEW -> SideThatPeeks
            else -> SideOfFew
        }
        val roomiest = faces.first().widget.faceWidth(minOf((maxHeight - StripGap * (lines - 1)) / lines, most))
        val faceWidth = widthShowingTheNext(roomiest, columns = (fewest + lines - 1) / lines, room = maxWidth - EdgePad)
        val side = faces.first().widget.faceHeight(faceWidth)
        val chosenColumn = faces.indexOfFirst { it.chosen }.coerceAtLeast(0) / lines
        val start = with(LocalDensity.current) { ((faceWidth + ColumnGap) * chosenColumn - (maxWidth - faceWidth) / 2).roundToPx() }
        Row(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .horizontalScrollWithWheel(rememberScrollState(start.coerceAtLeast(0)))
                .padding(horizontal = EdgePad)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ColumnGap),
        ) {
            (faces + listOfNotNull(last)).indices.chunked(lines).forEach { column ->
                Column(verticalArrangement = Arrangement.spacedBy(StripGap)) {
                    column.forEach { index ->
                        val face = faces.getOrNull(index)
                        if (face != null) FaceCopy(face, side, preview) { onChange(face.widget) } else last?.invoke(DpSize(minOf(faceWidth, side), side))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedTileStrip(
    faces: List<TileFace>,
    cardCell: Dp?,
    preview: (Widget) -> WidgetView,
    onChange: (Widget) -> Unit,
    last: (@Composable (DpSize) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().animateContentSize(Motion.panel(IntSize.VisibilityThreshold)).padding(horizontal = EdgePad)) {
        val first = faces.first().widget
        val onCard = span(first.stripShape.gridPlace.cols, cardCell ?: StripCell)
        val columns = ((maxWidth + StripGap) / (onCard + StripGap)).roundToInt().coerceIn(2, 3)
        val side = first.faceHeight((maxWidth - StripGap * (columns - 1)) / columns - 1.dp)
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(StripGap),
            verticalArrangement = Arrangement.spacedBy(StripGap),
            maxItemsInEachRow = columns,
        ) {
            faces.forEach { FaceCopy(it, side, preview) { onChange(it.widget) } }
            last?.invoke(DpSize(first.faceWidth(side), side))
        }
    }
}

@Composable
internal fun LoneCopy(widget: Widget, preview: (Widget) -> WidgetView, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        TileThumbnail(preview(widget), DpSize(maxWidth, LoneCopyHeight), RoundedCornerShape(FaceCorner), cell = StripCell)
    }
}

private val Widget.stripShape: Widget
    get() {
        val place = gridPlace
        val narrow = place.copy(cols = minOf(place.cols, place.rows * 2))
        return if (fits(GridSize(narrow.cols, narrow.rows))) withGridPlace(narrow) else this
    }

private val Widget.faceRatio: Float
    get() = stripShape.gridPlace.let { span(it.cols, StripCell) / span(it.rows, StripCell) }

private fun Widget.faceWidth(height: Dp): Dp = (height - Frame) * faceRatio + Frame

private fun Widget.faceHeight(width: Dp): Dp = (width - Frame) / faceRatio + Frame

internal fun widthShowingTheNext(roomiest: Dp, columns: Int, room: Dp): Dp {
    val whole = (room / (roomiest + ColumnGap)).toInt()
    val next = room - (roomiest + ColumnGap) * whole
    if (whole >= columns || next >= roomiest * NextShown) return roomiest
    return (room - ColumnGap * whole) / (whole + NextShown)
}

@Composable
private fun FaceCopy(face: TileFace, height: Dp, preview: (Widget) -> WidgetView, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shown = face.widget.stripShape
    val width = face.widget.faceWidth(height)
    val corner = RoundedCornerShape(FaceCorner)
    val name = stringResource(face.name)
    Box(
        Modifier
            .size(width, height)
            .then(if (face.chosen) Modifier.border(Ring, scheme.primary, RoundedCornerShape(FaceCorner + RingGap)) else Modifier)
            .padding(Ring + RingGap)
            .clip(corner)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                selected = face.chosen
                contentDescription = name
            },
        contentAlignment = Alignment.Center,
    ) {
        if (face.background == BackgroundKind.URL && face.widget.background?.url.isNullOrEmpty()) {
            Box(Modifier.fillMaxSize().border(1.dp, scheme.outlineVariant, corner), contentAlignment = Alignment.Center) {
                Symbol("add_link", size = 22.dp, tint = scheme.onSurfaceVariant)
            }
        } else {
            val box = DpSize(width - Frame, height - Frame)
            Box(Modifier.clearAndSetSemantics { }) {
                TileThumbnail(preview(shown), box, corner, sampleBackdrop = shown.showsSampleBackdrop, cell = StripCell)
            }
            face.background?.let { BackgroundBadge(it, Modifier.align(Alignment.TopEnd)) }
        }
    }
}

@Composable
private fun BackgroundBadge(kind: BackgroundKind, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.padding(4.dp).size(18.dp).background(scheme.surface.copy(alpha = 0.8f), CircleShape), contentAlignment = Alignment.Center) {
        Symbol(kind.symbol, size = 12.dp, tint = scheme.onSurface)
    }
}
