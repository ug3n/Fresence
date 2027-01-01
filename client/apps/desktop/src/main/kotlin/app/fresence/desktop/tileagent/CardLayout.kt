package app.fresence.desktop.tileagent

import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.CHESS_ELEMENT
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.card.tile.fits
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programTile
import app.fresence.model.storedTiles
import app.fresence.ui.editor.builtinShape
import app.fresence.ui.editor.formsOffered
import app.fresence.ui.editor.offers
import app.fresence.ui.editor.preferredSizes
import fresence.content.v1.AirTile
import fresence.content.v1.Background
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.GameTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private const val COLUMNS = 4
private const val DETAIL_ROWS = 4
private const val MAIN_CELLS = 4
private const val CUSTOM_MAX = 8
private const val OWN_KIND = "own"

private val CardMakeup.fewestCustom: Int
    get() = when (this) {
        CardMakeup.MIX -> 2
        CardMakeup.OWN -> 4
    }

private class Builtin(val name: String, val about: String, val source: String? = null, val widget: Widget.() -> Widget)

private fun ref(element: String) = ElementRef(element = element)

private fun measure(name: String, about: String) = Builtin(name, about, name) { copy(measure = MeasureTile(ref = ref(name))) }

private val builtins = listOf(
    Builtin("media", "what plays now: cover, track, artist") {
        copy(media = MediaTile(ref = ref(MEDIA_ELEMENT)), background = Background(element = ref(MEDIA_ELEMENT)))
    },
    Builtin("weather", "the weather outside") { copy(weather = WeatherTile(ref = ref(WEATHER_ELEMENT))) },
    Builtin("clock", "the user's local time") { copy(clock = ClockTile(ref = ref(TIME_ZONE_ELEMENT))) },
    Builtin("game", "the game that runs now") { copy(game = GameTile(ref = ref(GAME_ELEMENT))) },
    Builtin("chess", "the chess rating") { copy(chess = ChessTile(ref = ref(CHESS_ELEMENT))) },
    Builtin("air", "the air quality") { copy(air = AirTile(ref = ref(AIR_ELEMENT))) },
    Builtin("battery", "the battery of the phone") { copy(battery = BatteryTile()) },
    Builtin("computer", "load of the computer: processor, memory, disk") { copy(computer = ComputerTile(elements = listOf("cpu", "memory", "disk"))) },
    measure("steps", "steps today"),
    measure("sleep", "how long the user slept"),
    measure("app", "the application in front"),
    measure("uptime", "how long the computer runs"),
    measure("cpu", "processor load"),
    Builtin("text", "a few words of the user, in `text`") { copy(text = TextTile(text = " ")) },
).associateBy { it.name }

private fun Form.word() = name.removePrefix("FORM_").lowercase()

private fun GridSize.word() = "${cols}x$rows"

internal fun TileSize.word() = "${cols}x$rows"

/** A size as `2x2`, null for one no tile of a card has. */
internal fun tileSize(word: String): TileSize? {
    val (cols, rows) = Regex("(\\d)x(\\d)").matchEntire(word)?.destructured ?: return null
    return TileSize(cols.toInt(), rows.toInt()).takeIf { it.cols in 1..COLUMNS && it.rows in 1..DETAIL_ROWS }
}

private fun Builtin.draws(widget: Widget): Boolean = widget().let { it.kind == widget.kind && it.source == widget.source }

private fun Builtin.widget(): Widget = Widget().widget()

/** The inverse of the grids [cardLayout] reads: the tiles of `card` as card_put takes them. */
internal fun cardGrid(card: String, widgets: List<Widget>): JsonArray = buildJsonArray {
    widgets.forEach { tile ->
        val own = tile.ownTileRef?.element?.removePrefix("$TILE_PREFIX$card-")
        val kind = if (own != null) OWN_KIND else builtins.values.firstOrNull { it.draws(tile) }?.name ?: return@forEach
        val place = tile.place ?: Place()
        addJsonObject {
            put("kind", kind)
            own?.let { put("id", it) }
            put("col", place.col)
            put("row", place.row)
            put("cols", place.cols)
            put("rows", place.rows)
            putSettings(tile)
        }
    }
}

private fun JsonObjectBuilder.putSettings(tile: Widget) {
    tile.forms.firstOrNull()?.let { put("form", it.word()) }
    if (tile.color != Color.COLOR_UNSPECIFIED) put("color", tile.color.name.removePrefix("COLOR_").lowercase())
    tile.text?.let { put("text", it.text) }
}

/** The kind and the settings of a built-in tile the agent is asked to draw another way. */
internal fun builtinSettings(tile: Widget): JsonObject = buildJsonObject {
    put("kind", tile.measure?.ref?.element ?: tile.kind.name.lowercase())
    tile.place?.let { put("size", TileSize(it.cols, it.rows).word()) }
    if (tile.label.isNotEmpty()) put("label", tile.label)
    if (tile.icon.isNotEmpty()) put("icon", tile.icon)
    putSettings(tile)
    tile.text?.subtext?.takeIf { it.isNotEmpty() }?.let { put("subtext", it) }
    tile.computer?.let { computer -> putJsonArray("elements") { computer.elements.forEach { add(it) } } }
}

/** An agent's layout does not name the look of a built-in tile, so the tile takes it from the same one in the saved card. */
internal fun Layout.keepingLooks(saved: SavedCard?): Layout {
    val before = saved?.layout ?: return this
    val held = saved.storedTiles.keys
    val left = (before.row + before.detail).filterTo(mutableListOf()) { it.ownTileRef == null && it.programTile in held }
    fun Widget.withLook(): Widget {
        val same = left.filter { it.kind == kind && it.source == source }
        val from = same.firstOrNull { it.place == place } ?: same.firstOrNull() ?: return this
        left -= from
        return copy(drawn = from.drawn)
    }
    return copy(row = row.map(Widget::withLook), detail = detail.map(Widget::withLook), style = before.style)
}

private fun Builtin.forms(): List<Form?> = formsOffered(Widget().widget().kind, source, builtinShape(source)).ifEmpty { listOf(null) }

private fun Builtin.sizes(form: Form?): List<GridSize> {
    val made = Widget(forms = listOfNotNull(form)).widget()
    return preferredSizes(made.kind, form, source, deviceCount = made.computer?.elements?.size ?: 1).filter { size ->
        val placed = made.copy(place = Place(cols = size.cols, rows = size.rows))
        size.rows <= DETAIL_ROWS && offers(made.kind, form, made.source, size) && (made.battery != null || placed.fits(size))
    }
}

/** The built-in kinds with the forms and sizes the editor offers, a line each. */
internal fun builtinKinds(): String = builtins.values.joinToString("\n") { builtin ->
    val forms = builtin.forms().joinToString("; ") { form ->
        listOfNotNull(form?.let { "`${it.word()}`" }, builtin.sizes(form).joinToString(" ") { it.word() }).joinToString(" ")
    }
    "- `${builtin.name}`, ${builtin.about}. $forms"
}

/** A tile of a layout the agent sent; `custom` is the short name of a tile it wrote, null for a built-in one. */
private class Placed(val kind: String, val custom: String?, val widget: Widget) {
    val place get() = widget.place ?: Place()
    val name get() = custom ?: kind
    val size get() = TileSize(place.cols, place.rows)
    val cells get() = (place.row until place.row + place.rows).flatMap { row -> (place.col until place.col + place.cols).map { it to row } }

    override fun toString() = "$name ${place.cols}x${place.rows} at ${place.col},${place.row}"
}

/** A card as the agent asked for it. Any of `faults` keeps it from being stored; `notes` are for the agent to weigh. */
internal class CardLayout(
    val layout: Layout,
    /** By account id, the size the place of each custom tile has. */
    val custom: Map<String, TileSize>,
    val faults: List<String>,
    val notes: List<String>,
)

private fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotEmpty)

private fun JsonObject.number(name: String) = (get(name) as? JsonPrimitive)?.intOrNull

private class Reading(val card: String, val makeup: CardMakeup) {
    val faults = mutableListOf<String>()

    fun grid(value: Any?): List<Placed> = (value as? JsonArray).orEmpty().mapNotNull { tile -> (tile as? JsonObject)?.let(::placed) }

    private fun fault(text: String): Nothing? {
        faults += text
        return null
    }

    private fun placed(tile: JsonObject): Placed? {
        val kind = tile.word("kind") ?: return fault("a tile has no `kind`")
        val (col, row, cols, rows) = listOf("col", "row", "cols", "rows").map { tile.number(it) ?: return fault("$kind has no number `$it`") }
        if (col < 0 || row < 0 || cols < 1 || rows < 1) return fault("$kind: `col` and `row` start at 0, `cols` and `rows` at 1")
        if (cols > COLUMNS || rows > DETAIL_ROWS) return fault("$kind is ${cols}x$rows, a tile is at most ${COLUMNS}x$DETAIL_ROWS")
        val color = tile.word("color")?.let { word ->
            Color.entries.firstOrNull { it.name == "COLOR_${word.uppercase()}" } ?: fault("$kind: there is no color `$word`")
        }
        val base = Widget(
            place = Place(col = col, row = row, cols = cols, rows = rows),
            color = color ?: Color.COLOR_UNSPECIFIED,
            on_missing = OnMissing.ON_MISSING_DIM,
        )
        return if (kind == OWN_KIND) custom(tile, base) else builtin(kind, tile, base)
    }

    private fun custom(tile: JsonObject, base: Widget): Placed? {
        val name = tile.word("id")?.removePrefix("$card-") ?: return fault("an own tile has no `id`")
        return Placed(OWN_KIND, name, base.copy(scene = SceneTile(ref = ref("$TILE_PREFIX$card-$name"))))
    }

    private fun builtin(kind: String, tile: JsonObject, base: Widget): Placed? {
        val builtin = builtins[kind] ?: return fault("there is no kind `$kind`")
        if (makeup == CardMakeup.OWN) fault("$kind is built in, this card has own tiles only")
        val forms = builtin.forms()
        val word = tile.word("form")
        val form = if (word == null) {
            forms.first()
        } else {
            forms.firstOrNull { it?.word() == word } ?: return fault("$kind has no form `$word`, only ${forms.mapNotNull { it?.word() }}")
        }
        val sizes = builtin.sizes(form)
        val size = GridSize(base.place?.cols ?: 0, base.place?.rows ?: 0)
        if (size !in sizes) fault("$kind is not made in ${size.word()}, only in ${sizes.joinToString(" ") { it.word() }}")
        val made = base.copy(forms = listOfNotNull(form)).run(builtin.widget)
        return Placed(kind, null, if (made.text == null) made else made.copy(text = TextTile(text = tile.word("text").orEmpty())))
    }

    fun gridFaults(grid: String, tiles: List<Placed>, rows: Int) {
        val taken = mutableMapOf<Pair<Int, Int>, Placed>()
        for (tile in tiles) {
            if (tile.place.col + tile.place.cols > COLUMNS || tile.place.row + tile.place.rows > rows) {
                fault("$grid: $tile goes out of the ${COLUMNS}x$rows grid")
            }
            tile.cells.mapNotNull { taken.put(it, tile) }.distinct().forEach { fault("$grid: $tile overlaps $it") }
        }
        val filled = taken.keys.map { it.second }.toSet()
        (0 until (filled.maxOrNull() ?: 0)).filterNot { it in filled }.forEach { fault("$grid: row $it is empty") }
    }

    fun countFaults(all: List<Placed>) {
        all.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys.forEach { fault("$it stands on the card more than once") }
        val custom = all.mapNotNull { it.custom }.distinct().size
        if (custom > CUSTOM_MAX) fault("$custom own tiles, a card has at most $CUSTOM_MAX")
    }
}

private fun notes(planned: Boolean, makeup: CardMakeup, detail: List<Placed>, custom: Int): List<String> = listOfNotNull(
    "there is no `plan`".takeIf { !planned },
    "no tile is the main one: give one 2x2 or 4x2 in `detail`".takeIf { detail.none { it.cells.size >= MAIN_CELLS } },
    "$custom own tiles, this card wants at least ${makeup.fewestCustom}".takeIf { custom < makeup.fewestCustom },
)

internal fun cardLayout(arguments: JsonObject, card: String, makeup: CardMakeup, keptPlan: String = ""): CardLayout {
    val reading = Reading(card, makeup)
    val row = reading.grid(arguments["row"])
    val detail = reading.grid(arguments["detail"])
    if (row.isEmpty()) reading.faults += "the row is empty"
    reading.gridFaults("row", row, 1)
    reading.gridFaults("detail", detail, DETAIL_ROWS)
    val all = row + detail
    reading.countFaults(all)
    val custom = all.mapNotNull { tile -> tile.custom?.let { "$card-$it" to tile.size } }.toMap()
    return CardLayout(
        layout = Layout(row = row.map { it.widget }, detail = detail.map { it.widget }),
        custom = custom,
        faults = reading.faults,
        notes = notes(arguments.word("plan") != null || keptPlan.isNotEmpty(), makeup, detail, custom.size),
    )
}
