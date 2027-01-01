package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.Fallback
import fresence.content.v1.Widget

private val measureNames = mapOf(
    "battery" to "Battery",
    "cpu" to "CPU",
    "memory" to "Memory",
    "disk" to "Disk",
    "uptime" to "Uptime",
    "steps" to "Steps",
    "sleep" to "Sleep",
)

fun Card.withFallback(): Card = copy(
    layout = layout?.copy(
        row = layout.row.map { it.withFallback() },
        detail = layout.detail.map { it.withFallback() },
        off_card = layout.off_card.map { it.withFallback() },
    ),
)

fun Widget.withFallback(): Widget = copy(fallback = fallbackFor(this))

fun fallbackFor(widget: Widget): Fallback {
    val base = kindFallback(widget)
    return Fallback(
        icon = widget.icon.ifEmpty { base.icon },
        label = widget.label.ifEmpty { base.label },
        text = base.text,
    )
}

private fun kindFallback(widget: Widget): Fallback {
    val measure = widget.measure
    return when {
        measure != null -> Fallback(icon = "monitoring", label = measure.ref?.element?.let { measureNames[it] ?: it }.orEmpty())
        widget.battery != null -> Fallback(icon = "battery_full", label = "Battery")
        widget.computer != null -> Fallback(icon = "computer", label = "Computer")
        widget.media != null -> Fallback(icon = "music_note", label = "Music")
        widget.game != null -> Fallback(icon = "sports_esports", label = "Game")
        widget.weather != null -> Fallback(icon = "partly_cloudy_day", label = "Weather")
        widget.chess != null -> Fallback(icon = "extension", label = "Chess")
        widget.clock != null -> Fallback(icon = "schedule", label = "Clock")
        widget.photos != null -> Fallback(icon = "photo_library", label = "Photos and clips")
        widget.air != null -> Fallback(icon = "air", label = "Air quality")
        widget.flight != null -> Fallback(icon = "flight", label = "Flight")
        widget.scene != null || widget.program != null -> Fallback(icon = "widgets", label = "Custom tile")
        widget.image != null -> Fallback(icon = "image", label = "Image")
        widget.season != null -> Fallback(icon = "ac_unit", label = "New Year", text = "${widget.season.year}")
        widget.text != null -> Fallback(icon = "notes", label = widget.text.text, text = widget.text.subtext)
        else -> Fallback()
    }
}
