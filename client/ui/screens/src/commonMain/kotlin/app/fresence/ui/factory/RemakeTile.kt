package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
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

/** What the user calls a built-in tile. */
@Composable
internal fun Widget.shownName(): String = label.ifEmpty { source?.let { sourceName(it) } ?: stringResource(kind.label) }
