package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
import app.fresence.model.scene.lookRefs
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

/** The kind of tile a program that says it is a look of `lookOf` is drawn over. */
internal fun lookKind(lookOf: String?): WidgetKind? = when (lookOf) {
    "battery" -> WidgetKind.BATTERY
    "computer" -> WidgetKind.COMPUTER
    "measure" -> WidgetKind.MEASURE
    "media" -> WidgetKind.MEDIA
    "game" -> WidgetKind.GAME
    "chess" -> WidgetKind.CHESS
    "air" -> WidgetKind.AIR
    "weather" -> WidgetKind.WEATHER
    "text" -> WidgetKind.TEXT
    else -> null
}

/** A measure tile of a date or of the time of day has no reading to draw a look from. */
internal fun Widget.takesLook(lookOf: String?): Boolean = kind == lookKind(lookOf) && (measure == null || lookRefs != null)

/** What the user calls a built-in tile. */
@Composable
internal fun Widget.shownName(): String = label.ifEmpty { source?.let { sourceName(it) } ?: stringResource(kind.label) }
