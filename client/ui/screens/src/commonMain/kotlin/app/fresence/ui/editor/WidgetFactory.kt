package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.size
import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.CHESS_ELEMENT
import app.fresence.card.tile.FLIGHT_ELEMENT
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.comingNewYear
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.withGridPlace
import app.fresence.model.BATTERY_ROWS_MAX
import app.fresence.model.PUSHED_PREFIX
import app.fresence.model.computerElements
import app.fresence.model.rowCount
import fresence.content.v1.AirTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.PhotosTile
import fresence.content.v1.SceneTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.WeatherTile
import okio.ByteString
import kotlin.random.Random
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.OnMissing as WireOnMissing
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.TileShape as WireTileShape
import fresence.content.v1.Widget as WireWidget

internal const val MIN_COMPUTER_PARTS = 2

fun WireWidget.withKind(kind: WidgetKind, source: String? = null, device: ByteString? = null): WireWidget? {
    if (unknownFields.size > 0 || kind == WidgetKind.MEASURE && source == "battery") return null
    val bare = copy(
        measure = null, battery = null, computer = null, media = null, game = null, weather = null, chess = null,
        clock = null, photos = null, image = null, text = null, air = null, flight = null, season = null, scene = null, program = null, drawn = null,
    )
    fun ref(element: String) = ElementRef(element = element, device = device?.takeIf { element.startsWith(PUSHED_PREFIX) } ?: ByteString.EMPTY)
    return when (kind) {
        WidgetKind.MEASURE -> bare.copy(measure = MeasureTile(ref = source?.let(::ref)))
        WidgetKind.BATTERY -> bare.copy(battery = BatteryTile(devices = listOfNotNull(device)))
        WidgetKind.COMPUTER -> bare.copy(computer = ComputerTile(device = device ?: ByteString.EMPTY, elements = computerElements))
        WidgetKind.MEDIA -> bare.copy(media = MediaTile(ref = ref(MEDIA_ELEMENT)))
        WidgetKind.GAME -> bare.copy(game = GameTile(ref = ref(GAME_ELEMENT)))
        WidgetKind.WEATHER -> bare.copy(weather = WeatherTile(ref = ref(WEATHER_ELEMENT)))
        WidgetKind.CHESS -> bare.copy(chess = ChessTile(ref = ref(CHESS_ELEMENT)))
        WidgetKind.CLOCK -> bare.copy(clock = ClockTile(ref = ref(TIME_ZONE_ELEMENT)))
        WidgetKind.PHOTOS -> bare.copy(photos = PhotosTile())
        WidgetKind.IMAGE -> bare.copy(image = ImageTile())
        WidgetKind.TEXT -> bare.copy(text = TextTile())
        WidgetKind.AIR -> bare.copy(air = AirTile(ref = ref(AIR_ELEMENT)))
        WidgetKind.FLIGHT -> bare.copy(flight = FlightTile(ref = ref(FLIGHT_ELEMENT)))
        WidgetKind.SEASON -> bare.copy(season = season ?: SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, comingNewYear()))
        WidgetKind.SCENE -> source?.let { bare.copy(scene = SceneTile(ref = ElementRef(element = it, device = device ?: ByteString.EMPTY))) }
        WidgetKind.CLIPS, WidgetKind.UNKNOWN -> null
    }
}

private const val TILE_ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
private const val TILE_ID_CHARS = 13

fun newTileId(): String {
    var bits = Random.nextLong()
    return CharArray(TILE_ID_CHARS) {
        TILE_ID_ALPHABET[(bits and 31L).toInt()].also { bits = bits ushr 5 }
    }.concatToString()
}

fun Layout.withNewIds(): Layout = copy(row = row.map { it.copy(id = newTileId()) }, detail = detail.map { it.copy(id = newTileId()) })

fun newTile(kind: WidgetKind, source: String?, shape: ValueShape = builtinShape(source), label: String? = null, device: ByteString? = null): WireWidget? =
    WireWidget(
        place = WirePlace(col = 0, row = 0, cols = 1, rows = 1),
        forms = listOfNotNull(formsOffered(kind, source, shape).firstOrNull()),
        icon = newTileIcon(kind, source).orEmpty(),
        label = label.orEmpty(),
        on_missing = WireOnMissing.ON_MISSING_DIM,
    ).withKind(kind, source, device)

fun WireWidget.withData(
    kind: WidgetKind,
    source: String?,
    shape: ValueShape = builtinShape(source),
    label: String? = null,
    device: ByteString? = null,
): WireWidget? {
    val forms = formsOffered(kind, source, shape)
    return withKind(kind, source, device)?.copy(
        shape = WireTileShape.TILE_SHAPE_UNSPECIFIED,
        label = label.orEmpty(),
        forms = listOfNotNull(shownForm?.takeIf { it in forms } ?: forms.firstOrNull()),
    )
}

private val Translit = mapOf(
    'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z",
    'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p",
    'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
    'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
)

private const val FALLBACK_ID = "value"

fun valueIdFor(name: String, taken: Collection<String>): String {
    val latin = name.lowercase().map { Translit[it] ?: it.toString() }.joinToString("")
    val slug = latin.replace(Regex("[^a-z0-9]+"), "_").trim('_')
    val base = when {
        slug.isEmpty() -> FALLBACK_ID
        slug.first().isLetter() -> slug
        else -> "${FALLBACK_ID}_$slug"
    }
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in taken }
}

internal fun samplePictureUrl(kind: WidgetKind): String? = when (kind) {
    WidgetKind.PHOTOS -> CardRes.getUri("drawable/demo_mountains.jpg")
    WidgetKind.IMAGE -> CardRes.getUri("drawable/demo_ferris_wheel.jpg")
    else -> null
}

internal fun WireWidget.togglingBattery(device: ByteString): WireWidget {
    val battery = battery ?: return this
    return withRowsOf(battery.copy(devices = battery.devices.toggling(device)))
}

internal fun WireWidget.togglingAccessory(accessory: ElementRef): WireWidget {
    val battery = battery ?: return this
    return withRowsOf(battery.copy(accessories = battery.accessories.toggling(accessory)))
}

private fun <T> List<T>.toggling(item: T): List<T> = if (item in this) this - item else this + item

private fun WireWidget.withRowsOf(next: BatteryTile): WireWidget {
    if (next.rowCount !in 1..BATTERY_ROWS_MAX) return this
    val preferred = preferredSizes(WidgetKind.BATTERY, null, deviceCount = next.rowCount)
    val current = GridSize(place?.cols ?: 1, place?.rows ?: 1)
    val size = current.takeIf { it in preferred } ?: preferred.firstOrNull { it.cols == current.cols } ?: preferred.first()
    return copy(battery = next, place = (place ?: WirePlace()).copy(cols = size.cols, rows = size.rows))
}

internal fun WireWidget.togglingComputerPart(part: String): WireWidget {
    val computer = computer ?: return this
    val parts = computerElements.filter { (it in computer.elements) != (it == part) }
    if (parts.size !in MIN_COMPUTER_PARTS..computerElements.size) return this
    return copy(computer = computer.copy(elements = parts), place = (place ?: WirePlace()).copy(cols = parts.size, rows = 1))
}

internal fun WireWidget.withComputerParts(count: Int): WireWidget = computer?.let { copy(computer = it.copy(elements = computerElements.take(count))) } ?: this

internal fun Layout.togglingBattery(kind: GridKind, index: Int, device: ByteString): Layout? = changingSize(kind, index) { it.togglingBattery(device) }

internal fun Layout.togglingAccessory(kind: GridKind, index: Int, accessory: ElementRef): Layout? =
    changingSize(kind, index) { it.togglingAccessory(accessory) }

internal fun Layout.togglingComputerPart(kind: GridKind, index: Int, part: String): Layout? = changingSize(kind, index) { it.togglingComputerPart(part) }

private fun Layout.changingSize(kind: GridKind, index: Int, change: (WireWidget) -> WireWidget): Layout? {
    val widgets = widgets(kind)
    val before = widgets.getOrNull(index) ?: return null
    val next = change(before)
    if (next == before) return null
    val size = next.gridPlace.size
    val resized = widgets.resized(index, size, kind) ?: return null
    val changed = resized.mapIndexed { i, tile -> if (i == index) next.withGridPlace(tile.gridPlace) else tile }
    return withWidgets(kind, changed)
}
