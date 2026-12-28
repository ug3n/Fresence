package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.cols
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.rows
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
import app.fresence.model.scene.TileSize
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_remake
import app.fresence.ui.resources.factory_remake_look
import app.fresence.ui.resources.factory_remake_request
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource

/** The built-in tiles whose data a program can read; it draws no pictures, so photos and clips are not among them. */
internal val Widget.remakable: Boolean
    get() = when (kind) {
        WidgetKind.MEASURE, WidgetKind.BATTERY, WidgetKind.COMPUTER, WidgetKind.MEDIA, WidgetKind.GAME, WidgetKind.WEATHER,
        WidgetKind.CHESS, WidgetKind.CLOCK, WidgetKind.TEXT, WidgetKind.AIR,
        -> true

        WidgetKind.PHOTOS, WidgetKind.CLIPS, WidgetKind.IMAGE, WidgetKind.FLIGHT, WidgetKind.SEASON, WidgetKind.SCENE, WidgetKind.UNKNOWN -> false
    }

private val LabelledFrom = 68.dp
private val CellCorner = 14.dp
private val CellInset = 4.dp

/** The last cell among the looks of a built-in tile: a look the user's agent draws. */
@Composable
internal fun RemakeCell(widget: Widget, own: EditorTiles, size: DpSize) {
    val colors = MaterialTheme.colorScheme
    val name = widget.label.ifEmpty { widget.source?.let { sourceName(it) } ?: stringResource(widget.kind.label) }
    val request = stringResource(Res.string.factory_remake_request, name) + " "
    val action = stringResource(Res.string.factory_remake)
    Box(
        Modifier
            .size(size)
            .padding(CellInset)
            .clip(RoundedCornerShape(CellCorner))
            .background(colors.primaryContainer)
            .pressable {
                own.field?.remake(widget.id, request)
                    ?: own.onFactory(FactoryVisit(null, TileSize(widget.cols, widget.rows), widget.id, request))
            }
            .semantics { contentDescription = action },
        Alignment.Center,
    ) {
        Column(
            Modifier.clearAndSetSemantics { },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Symbol("design_services", size = 24.dp, tint = colors.onPrimaryContainer)
            if (size.width >= LabelledFrom) {
                Text(
                    stringResource(Res.string.factory_remake_look),
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}
