package app.fresence.card.tile

import app.fresence.card.geometry.GridSize
import app.fresence.card.media.fromVideoSite
import app.fresence.card.media.isBareVideo
import app.fresence.card.media.isLive
import app.fresence.model.toDuration
import app.fresence.protocol.LayoutShape
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRule
import app.fresence.protocol.TileRuleLayout
import app.fresence.protocol.TileRuleSlot
import app.fresence.uikit.time.mediaProgress
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlin.time.Instant

data class Target(val form: Form?, val source: String?, val size: GridSize, val shape: TileShape)

internal fun mediaTarget(widget: Widget, media: Media?): Target {
    val form = if (media == null) fresence.content.v1.Form.FORM_PLAYER else widget.shownForm
    return Target(form, null, GridSize(widget.cols, widget.rows), widget.shownShape)
}

internal fun Widget.ruleTarget(): Target = Target(null, null, GridSize(cols, rows), shownShape)

internal val app.fresence.protocol.Form.wire: String get() = name.removePrefix("FORM_").lowercase()

val GridSize.wire: String get() = "${cols}x$rows"

fun TileRuleLayout.matches(target: Target): Boolean = (form?.let { it.wire == target.form?.name?.removePrefix("FORM_")?.lowercase() } ?: true) &&
    sources.allowsOrAny(target.source) &&
    sizes.allowsOrAny(target.size.wire) &&
    when (shape) {
        null -> true
        LayoutShape.ROUNDED -> target.shape == TileShape.TILE_SHAPE_ROUNDED
        LayoutShape.POLYGON -> target.shape != TileShape.TILE_SHAPE_ROUNDED
    }

private fun List<String>?.allowsOrAny(value: String?): Boolean = this == null || value in this

fun TileRule.layoutFor(target: Target, conditions: Set<TileCondition>): TileRuleLayout? =
    layouts.firstOrNull { it.matches(target) && (it.condition == null || it.condition in conditions) }

fun TileRuleLayout.activeSlots(conditions: Set<TileCondition>): List<TileRuleSlot> = slots.filter { it.condition == null || it.condition in conditions }

internal fun mediaConditions(widget: Widget, media: Media?, now: Instant, ownerAway: Boolean = false): Set<TileCondition> =
    TileCondition.entries.filterTo(mutableSetOf()) { condition ->
        when (condition) {
            TileCondition.LABELED -> widget.label.isNotEmpty() || widget.ownDate != null
            TileCondition.ICON -> widget.icon.isNotEmpty()
            TileCondition.VIDEO -> media?.fromVideoSite == true
            TileCondition.LIVE -> media?.isLive == true && !ownerAway
            TileCondition.BARE_VIDEO -> media?.isBareVideo == true
            TileCondition.TRACKED -> media != null && mediaProgress(media, now) != null
            TileCondition.TIMED -> media?.length?.toDuration()?.isPositive() == true
            else -> false
        }
    }
