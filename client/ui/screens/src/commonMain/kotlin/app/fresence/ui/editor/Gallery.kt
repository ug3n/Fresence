package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.overlaps
import app.fresence.card.sky.symbol
import app.fresence.card.tile.UPTIME_SOURCE
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.symbol
import app.fresence.model.IQAIR
import app.fresence.model.PUSHED_PREFIX
import app.fresence.model.computerElements
import app.fresence.model.toWire
import app.fresence.ui.platform.CommandShell
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.example_book
import app.fresence.ui.resources.example_current_user
import app.fresence.ui.resources.example_date
import app.fresence.ui.resources.example_note
import app.fresence.ui.resources.example_ping
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.MeasureTile
import fresence.content.v1.TextValue
import fresence.content.v1.TimeMode
import fresence.content.v1.Value
import fresence.local.v1.Command
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt
import kotlin.time.Instant

fun pack(sizes: List<GridSize>, columns: Int = GRID_COLUMNS): List<Place> {
    val taken = mutableListOf<Place>()
    return sizes.map { size ->
        val cols = size.cols.coerceAtMost(columns)
        generateSequence(0) { it + 1 }
            .flatMap { row -> (0..columns - cols).asSequence().map { col -> Place(col = col, row = row, cols = cols, rows = size.rows) } }
            .first { place -> taken.none { it.overlaps(place) } }
            .also(taken::add)
    }
}

private fun otherWidths(kind: WidgetKind, variant: TileVariant): List<TileVariant> {
    val sizes = preferredSizes(kind, variant.form, variant.source).filter { it.rows == variant.size.rows && it.cols != variant.size.cols }
    return sizes.filter { offers(kind, variant.form, variant.source, it) }.map { variant.copy(size = it) }
}

private fun emptyCells(variants: List<TileVariant>): Int {
    val places = pack(variants.map { it.size })
    return (places.maxOfOrNull { it.row + it.rows } ?: 0) * GRID_COLUMNS - places.sumOf { it.cols * it.rows }
}

private const val LAST_TILES_THAT_GIVE_WAY = 12

internal fun withFullRows(tiles: List<Pair<WidgetKind, TileVariant>>): List<TileVariant> {
    val offered = tiles.map { it.second }
    val changes = tiles.withIndex().toList().takeLast(LAST_TILES_THAT_GIVE_WAY).flatMap { (i, tile) ->
        val (kind, variant) = tile
        otherWidths(kind, variant).filter { kind to it !in tiles }.map { i to it }
    }
    val single = changes.asSequence().map { listOf(it) }
    val pairs = changes.asSequence().flatMapIndexed { at, first ->
        changes.asSequence().drop(at + 1).filter { it.first != first.first }.map { listOf(first, it) }
    }
    var best = offered
    var fewest = emptyCells(offered)
    for (change in single + pairs) {
        if (fewest == 0) break
        val next = offered.toMutableList().apply { change.forEach { (i, variant) -> set(i, variant) } }
        val empty = emptyCells(next)
        if (empty < fewest) {
            best = next
            fewest = empty
        }
    }
    return best
}

data class GalleryEntry(val kind: WidgetKind, val source: String?, val variant: TileVariant, val needs: String? = null)

// A value a local program pushed on this device: its tile is bound to that device.
data class PushedEntry(val name: String, val value: Value, val entry: GalleryEntry, val device: ByteString?) {
    val shape: ValueShape get() = value.shape
}

val Value.shape: ValueShape
    get() = when {
        text != null -> ValueShape.TEXT
        time != null -> ValueShape.TIME
        else -> ValueShape.FILL
    }

enum class GalleryGroup(val icon: String) { SYSTEM("memory"), ACTIVITY("play_circle"), TIME("partly_cloudy_day"), PHOTO("photo_camera") }

private val HiddenSources = setOf("window", "alarm", "meeting") + computerElements

private val SourceGroups = mapOf(
    "cpu" to GalleryGroup.SYSTEM,
    "disk" to GalleryGroup.SYSTEM,
    "memory" to GalleryGroup.SYSTEM,
    "battery" to GalleryGroup.SYSTEM,
    "uptime" to GalleryGroup.SYSTEM,
    "app" to GalleryGroup.ACTIVITY,
    "steps" to GalleryGroup.ACTIVITY,
    "sleep" to GalleryGroup.ACTIVITY,
)

private val KindGroups = mapOf(
    WidgetKind.MEDIA to GalleryGroup.ACTIVITY,
    WidgetKind.GAME to GalleryGroup.ACTIVITY,
    WidgetKind.CHESS to GalleryGroup.ACTIVITY,
    WidgetKind.CLOCK to GalleryGroup.TIME,
    WidgetKind.WEATHER to GalleryGroup.TIME,
    WidgetKind.AIR to GalleryGroup.TIME,
    WidgetKind.FLIGHT to GalleryGroup.ACTIVITY,
    WidgetKind.SEASON to GalleryGroup.TIME,
    WidgetKind.PHOTOS to GalleryGroup.PHOTO,
    WidgetKind.IMAGE to GalleryGroup.PHOTO,
)

fun galleryGroup(kind: WidgetKind, source: String?): GalleryGroup = source?.let { SourceGroups[it] } ?: KindGroups[kind] ?: GalleryGroup.SYSTEM

val GalleryEntry.group: GalleryGroup get() = galleryGroup(kind, source)

data class ValueEntry(val id: String, val entry: GalleryEntry)

enum class ValueKind { TEXT, FILL, DATE, COMMAND }

data class CommandSample(val command: Command, val output: String)

data class OwnExample(val kind: ValueKind, val name: StringResource, val icon: String, val variant: TileVariant, val command: CommandSample? = null) {
    val previewId: String get() = name.key
}

private const val EXAMPLE_FILL = 0.64
private const val PERCENT = 100

fun OwnExample.note(text: String): String? = when {
    command != null || kind == ValueKind.DATE -> null
    kind == ValueKind.FILL -> "${(EXAMPLE_FILL * PERCENT).roundToInt()}%"
    else -> text
}

private const val EXAMPLE_DAYS = 30

internal fun exampleDate(now: Instant, zone: TimeZone): MeasureTile = MeasureTile(
    at = now.toLocalDateTime(zone).date.plus(EXAMPLE_DAYS, DateTimeUnit.DAY).atStartOfDayIn(zone).toWire(),
    time_mode = TimeMode.TIME_MODE_UNTIL,
)

fun OwnExample.sample(text: String): Value = when {
    command != null -> Value(text = TextValue(text = command.output))
    kind == ValueKind.FILL -> Value(fraction = Fraction(label = TextValue(text = note(text).orEmpty()), fill = EXAMPLE_FILL.toFloat()))
    else -> Value(text = TextValue(text = text))
}

data class Gallery(
    val builtin: List<GalleryEntry>,
    val values: List<ValueEntry>,
    val examples: List<OwnExample>,
    val pushed: List<PushedEntry> = emptyList(),
) {
    val groups: Map<GalleryGroup, List<GalleryEntry>> get() = builtin.groupBy { it.group }
}

val GalleryKinds: List<WidgetKind> =
    listOf(WidgetKind.PHOTOS, WidgetKind.CLOCK, WidgetKind.WEATHER, WidgetKind.MEDIA, WidgetKind.GAME, WidgetKind.CHESS, WidgetKind.IMAGE)

val IntegrationKinds: List<WidgetKind> = listOf(WidgetKind.AIR, WidgetKind.FLIGHT)

val WidgetKind.neededKey: String? get() = if (this == WidgetKind.AIR) IQAIR else null

fun GalleryEntry.lockedBy(held: Set<String>?): String? = needs?.takeIf { held != null && it !in held }

val WidgetKind.fallbackIcon: String? get() = if (this in IntegrationKinds) symbol else null

private val SourceIcons = mapOf(UPTIME_SOURCE to "power_settings_new")

internal fun newTileIcon(kind: WidgetKind, source: String?): String? = kind.fallbackIcon ?: source?.takeIf { kind == WidgetKind.MEASURE }?.let(SourceIcons::get)

private class CommandLook(val icon: String, val form: Form, val output: String)

private val CommandLooks = mapOf(
    Res.string.example_ping to CommandLook("network_ping", Form.FORM_TEXT, "14 ms"),
    Res.string.example_current_user to CommandLook("person", Form.FORM_TEXT, "alex"),
)

fun gallery(
    builtin: List<String>,
    commands: List<Command>,
    stepsSource: Boolean,
    grid: GridKind,
    shell: CommandShell?,
    kinds: Collection<WidgetKind> = GalleryKinds,
    integrations: Boolean = false,
    season: Boolean = false,
): Gallery {
    fun entry(kind: WidgetKind, source: String?) =
        galleryVariant(kind, source, grid, builtinShape(source))?.let { GalleryEntry(kind, source, it, kind.neededKey) }
    fun example(valueKind: ValueKind, name: StringResource, icon: String, form: Form, cols: Int, command: CommandSample? = null) =
        tileLook(form, cols).within(WidgetKind.MEASURE, grid)?.let { OwnExample(valueKind, name, icon, it, command) }
    val commandExamples = shell?.examples().orEmpty().mapNotNull { example ->
        CommandLooks[example.name]?.let { example(ValueKind.COMMAND, example.name, it.icon, it.form, 2, CommandSample(example.command, it.output)) }
    }
    val computer = WidgetKind.COMPUTER.takeIf { builtin.any { it in computerElements } }
    return Gallery(
        builtin = (
            builtin.filter { it !in HiddenSources && offers(it, stepsSource) }
                .sortedBy { SourceOrder[it] ?: SourceOrder.size }
                .mapNotNull { if (it == "battery") entry(WidgetKind.BATTERY, it) else entry(WidgetKind.MEASURE, it) } +
                (
                    listOfNotNull(computer) + GalleryKinds.filter { it in kinds } + IntegrationKinds.filter { integrations } +
                        listOf(WidgetKind.SEASON).filter { season }
                    )
                    .mapNotNull { entry(it, null) }
            ).sortedWith(compareBy({ it.group }, { it.source != null })),
        values = commands.map { it.id }.filter { it !in builtin }.mapNotNull { id -> entry(WidgetKind.MEASURE, id)?.let { ValueEntry(id, it) } },
        examples = listOfNotNull(
            example(ValueKind.TEXT, Res.string.example_note, "edit_note", Form.FORM_TEXT, 2),
            example(ValueKind.FILL, Res.string.example_book, "menu_book", Form.FORM_RING, 2),
            example(ValueKind.DATE, Res.string.example_date, "event", Form.FORM_TIMER, 2),
        ) + commandExamples,
    )
}

fun Gallery.withPushed(values: Map<String, Value>, device: ByteString?, grid: GridKind): Gallery = copy(
    pushed = values.entries.sortedBy { it.key }.mapNotNull { (name, value) ->
        val source = PUSHED_PREFIX + name
        galleryVariant(WidgetKind.MEASURE, source, grid, value.shape)
            ?.let { PushedEntry(name, value, GalleryEntry(WidgetKind.MEASURE, source, it), device) }
    },
)
