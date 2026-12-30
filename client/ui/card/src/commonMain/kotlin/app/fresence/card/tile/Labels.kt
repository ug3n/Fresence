package app.fresence.card.tile

import androidx.compose.runtime.Composable
import app.fresence.card.resources.Res
import app.fresence.card.resources.device_kind_desktop
import app.fresence.card.resources.device_kind_laptop
import app.fresence.card.resources.device_kind_other
import app.fresence.card.resources.device_kind_phone
import app.fresence.card.resources.device_kind_tablet
import app.fresence.card.resources.source_app
import app.fresence.card.resources.source_battery
import app.fresence.card.resources.source_cpu
import app.fresence.card.resources.source_disk
import app.fresence.card.resources.source_dnd
import app.fresence.card.resources.source_memory
import app.fresence.card.resources.source_sleep
import app.fresence.card.resources.source_steps
import app.fresence.card.resources.source_time_zone
import app.fresence.card.resources.source_uptime
import app.fresence.card.resources.tile_unrecognized
import app.fresence.card.resources.type_air
import app.fresence.card.resources.type_chess
import app.fresence.card.resources.type_clip
import app.fresence.card.resources.type_clock
import app.fresence.card.resources.type_computer
import app.fresence.card.resources.type_flight
import app.fresence.card.resources.type_game
import app.fresence.card.resources.type_image
import app.fresence.card.resources.type_media
import app.fresence.card.resources.type_media_short
import app.fresence.card.resources.type_photo
import app.fresence.card.resources.type_scene
import app.fresence.card.resources.type_season
import app.fresence.card.resources.type_text
import app.fresence.card.resources.type_value
import app.fresence.card.resources.type_weather
import app.fresence.card.sky.at
import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.model.ACCESSORY_MOUSE
import app.fresence.model.BatteryRow
import app.fresence.model.PUSHED_PREFIX
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.time.agoText
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

val WidgetKind.label: StringResource
    get() = when (this) {
        WidgetKind.BATTERY -> Res.string.source_battery
        WidgetKind.MEASURE -> Res.string.type_value
        WidgetKind.MEDIA -> Res.string.type_media
        WidgetKind.GAME -> Res.string.type_game
        WidgetKind.WEATHER -> Res.string.type_weather
        WidgetKind.CHESS -> Res.string.type_chess
        WidgetKind.PHOTOS -> Res.string.type_photo
        WidgetKind.CLIPS -> Res.string.type_clip
        WidgetKind.IMAGE -> Res.string.type_image
        WidgetKind.CLOCK -> Res.string.type_clock
        WidgetKind.COMPUTER -> Res.string.type_computer
        WidgetKind.SEASON -> Res.string.type_season
        WidgetKind.SCENE -> Res.string.type_scene
        WidgetKind.TEXT -> Res.string.type_text
        WidgetKind.AIR -> Res.string.type_air
        WidgetKind.FLIGHT -> Res.string.type_flight
        WidgetKind.UNKNOWN -> Res.string.tile_unrecognized
    }

val WidgetKind.symbol: String
    get() = when (this) {
        WidgetKind.BATTERY -> BATTERY_SYMBOL
        WidgetKind.MEASURE -> "data_usage"
        WidgetKind.MEDIA -> "music_note"
        WidgetKind.GAME -> "sports_esports"
        WidgetKind.WEATHER -> "partly_cloudy_day"
        WidgetKind.CHESS -> CHESS_SYMBOL
        WidgetKind.PHOTOS -> "photo_camera"
        WidgetKind.CLIPS -> "video_camera_front"
        WidgetKind.IMAGE -> "image"
        WidgetKind.CLOCK -> "schedule"
        WidgetKind.COMPUTER -> "desktop_windows"
        WidgetKind.SEASON -> "ac_unit"
        WidgetKind.SCENE -> "widgets"
        WidgetKind.TEXT -> "edit_note"
        WidgetKind.AIR -> "air"
        WidgetKind.FLIGHT -> "flight"
        WidgetKind.UNKNOWN -> UNRECOGNIZED_SYMBOL
    }

private val SourceNames = mapOf(
    "cpu" to Res.string.source_cpu,
    "memory" to Res.string.source_memory,
    "disk" to Res.string.source_disk,
    "battery" to Res.string.source_battery,
    "steps" to Res.string.source_steps,
    "sleep" to Res.string.source_sleep,
    "app" to Res.string.source_app,
    "uptime" to Res.string.source_uptime,
    "dnd" to Res.string.source_dnd,
    WEATHER_ELEMENT to Res.string.type_weather,
    MEDIA_ELEMENT to Res.string.type_media_short,
    TIME_ZONE_ELEMENT to Res.string.source_time_zone,
)

private val SourceKinds = mapOf(
    "game" to WidgetKind.GAME,
    "chess" to WidgetKind.CHESS,
    "air" to WidgetKind.AIR,
    "flight" to WidgetKind.FLIGHT,
    WEATHER_ELEMENT to WidgetKind.WEATHER,
    TIME_ZONE_ELEMENT to WidgetKind.CLOCK,
)

private fun sourceKind(id: String): WidgetKind? = SourceKinds[id] ?: WidgetKind.SCENE.takeIf { id.startsWith(TILE_PREFIX) }

fun sourceSymbol(id: String, shape: ValueShape): String = builtinSymbol(id) ?: sourceKind(id)?.symbol ?: when (shape) {
    ValueShape.TEXT -> "text_fields"
    ValueShape.FILL -> "data_usage"
    ValueShape.TIME -> "timer"
}

@Composable
fun sourceName(id: String): String = (SourceNames[id] ?: sourceKind(id)?.label)?.let { stringResource(it) } ?: id.removePrefix(PUSHED_PREFIX)

private val AccessoryIcons = mapOf(ACCESSORY_HEADPHONES to "headphones", ACCESSORY_MOUSE to "mouse")

fun accessoryIcon(kind: String): String = AccessoryIcons[kind] ?: "devices_other"

internal val BatteryRow.accessoryIcon: String? get() = accessory?.let { accessoryIcon(element?.element?.accessory?.kind.orEmpty()) }

@Composable
fun elementName(element: Element): String = element.accessory?.run { name.ifBlank { stringResource(Res.string.device_kind_other) } } ?: sourceName(element.id)

fun elementSymbol(element: Element): String =
    element.accessory?.let { accessoryIcon(it.kind) } ?: sourceSymbol(element.id, element.reading()?.shape ?: ValueShape.TEXT)

@Composable
fun elementText(element: Element): String? {
    val reading = element.reading() ?: return namedText(element)
    reading.time?.let { return agoText(it) }
    reading.minutes?.let { return sleptTexts(Night.Slept(it, reading.estimate)).full }
    return bytesText(reading) ?: reading.text ?: percentOf(reading)
}

@Composable
private fun namedText(element: Element): String? {
    val weather = element.weather
    val temp = weather?.let { derivedAtMinute(it) { now -> it.at(now)?.tempText } }
    val parts = listOf(weather?.place, temp, element.game?.name, element.chess?.user, element.air?.city, element.flight?.callsign)
    return parts.filterNot { it.isNullOrEmpty() }.joinToString().ifEmpty { null }
}

@Composable
fun deviceKindName(kind: DeviceKind): String = stringResource(deviceKindResource(kind))

internal fun deviceKindResource(kind: DeviceKind) = when (kind) {
    DeviceKind.DEVICE_KIND_PHONE -> Res.string.device_kind_phone
    DeviceKind.DEVICE_KIND_TABLET -> Res.string.device_kind_tablet
    DeviceKind.DEVICE_KIND_LAPTOP -> Res.string.device_kind_laptop
    DeviceKind.DEVICE_KIND_UNSPECIFIED -> Res.string.device_kind_other
    else -> Res.string.device_kind_desktop
}

fun kindIcon(kind: DeviceKind): String = when (kind) {
    DeviceKind.DEVICE_KIND_PHONE -> "smartphone"
    DeviceKind.DEVICE_KIND_TABLET -> "tablet"
    DeviceKind.DEVICE_KIND_LAPTOP -> "laptop"
    DeviceKind.DEVICE_KIND_DESKTOP -> "desktop_windows"
    else -> "devices"
}
