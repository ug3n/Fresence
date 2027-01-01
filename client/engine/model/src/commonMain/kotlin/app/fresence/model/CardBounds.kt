package app.fresence.model

import app.fresence.protocol.CARD_COMPUTER_ELEM_MAX
import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_DEVICES_MAX
import app.fresence.protocol.CARD_FORMS_MAX
import app.fresence.protocol.CARD_GRID_COLS
import app.fresence.protocol.CARD_NAME_MAX_CHARS
import app.fresence.protocol.CARD_ROW_GRID_ROWS
import app.fresence.protocol.CARD_SEASON_YEAR_MAX
import app.fresence.protocol.CARD_SEASON_YEAR_MIN
import app.fresence.protocol.CARD_TEXT_MAX_CHARS
import app.fresence.protocol.CARD_URL_MAX_CHARS
import app.fresence.protocol.OFF_CARD_TILES_MAX
import app.fresence.protocol.SCENE_MAX_BYTES
import app.fresence.protocol.SCENE_MAX_GOO
import app.fresence.protocol.SCENE_MAX_GOO_BLOBS
import app.fresence.protocol.SCENE_MAX_LOOP_KEYS
import app.fresence.protocol.SCENE_MAX_NODES
import app.fresence.protocol.SCENE_MAX_PATH_BYTES
import app.fresence.protocol.SCENE_MAX_TAP_VALUE_BYTES
import app.fresence.protocol.SCENE_MAX_TEXT_CHARS
import app.fresence.protocol.SCENE_VERSION
import app.fresence.protocol.SECTION_SCENES_MAX_BYTES
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneSizes
import fresence.content.v1.SeasonKind
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8

// What a viewer takes from a card a member sent: widgets that fit their grid without overlap, texts cut,
// over-long links dropped with what they load, lists cut. The rest of the card stays as sent.
fun boundCard(card: Card): Card {
    val layout = card.layout
    return card.copy(
        name = card.name.cut(CARD_NAME_MAX_CHARS),
        devices = card.devices.take(CARD_DEVICES_MAX).map { it.copy(name = it.name.cut(CARD_TEXT_MAX_CHARS)) },
        incognito = card.incognito?.let { it.copy(note = it.note.cut(CARD_TEXT_MAX_CHARS)) },
        layout = layout?.copy(
            row = fitted(layout.row, CARD_ROW_GRID_ROWS),
            detail = fitted(layout.detail, CARD_DETAIL_GRID_ROWS),
            off_card = layout.off_card.take(OFF_CARD_TILES_MAX).map(::bounded),
        ),
    )
}

fun boundSection(elements: Map<ElementId, Element>): Map<ElementId, Element> {
    var total = 0
    return elements.mapValues { (_, element) ->
        val drawings = element.scene?.drawings ?: return@mapValues element
        val kept = drawings.filter { drawing ->
            val bytes = drawing.scene?.let { Scene.ADAPTER.encodedSize(it) }?.takeIf { it <= SCENE_MAX_BYTES } ?: return@filter true
            total += bytes
            total <= SECTION_SCENES_MAX_BYTES
        }
        if (kept.size == drawings.size) element else element.copy(scene = SceneSizes(kept).takeIf { kept.isNotEmpty() })
    }
}

private fun fitted(widgets: List<Widget>, rows: Int): List<Widget> {
    val taken = BooleanArray(CARD_GRID_COLS * rows)
    return widgets.mapNotNull { widget ->
        val cells = cellsOf(widget, rows) ?: return@mapNotNull null
        if (cells.any { taken[it] }) return@mapNotNull null
        cells.forEach { taken[it] = true }
        bounded(widget)
    }
}

internal fun cellsOf(widget: Widget, rows: Int): List<Int>? {
    val place = widget.place
    val col = place?.col ?: 0
    val row = place?.row ?: 0
    val cols = place?.cols ?: 1
    val height = place?.rows ?: 1
    if (cols < 1 || height < 1 || col + cols > CARD_GRID_COLS || row + height > rows) return null
    return (row until row + height).flatMap { r -> (col until col + cols).map { c -> r * CARD_GRID_COLS + c } }
}

private fun withBoundedRefs(widget: Widget): Widget = widget.copy(
    media = widget.media?.let { it.copy(ref = it.ref?.bounded()) },
    game = widget.game?.let { it.copy(ref = it.ref?.bounded()) },
    weather = widget.weather?.let { it.copy(ref = it.ref?.bounded()) },
    chess = widget.chess?.let { it.copy(ref = it.ref?.bounded()) },
    clock = widget.clock?.let { it.copy(ref = it.ref?.bounded()) },
    air = widget.air?.let { it.copy(ref = it.ref?.bounded()) },
    scene = widget.scene?.let { it.copy(ref = it.ref?.bounded()) },
    drawn = widget.drawn?.let { it.copy(ref = it.ref?.bounded()) },
)

private fun bounded(widget: Widget): Widget {
    val background = widget.background
    val image = widget.image
    return withBoundedRefs(widget).copy(
        label = widget.boundedLabel,
        icon = widget.icon.cut(CARD_TEXT_MAX_CHARS),
        forms = widget.forms.take(CARD_FORMS_MAX),
        fallback = widget.fallback?.let {
            it.copy(icon = it.icon.cut(CARD_TEXT_MAX_CHARS), label = it.label.cut(CARD_TEXT_MAX_CHARS), text = it.text.cut(CARD_TEXT_MAX_CHARS))
        },
        background = background?.takeUnless { it.url.tooLong() }?.let { it.copy(element = it.element?.bounded()) },
        measure = widget.measure?.let { it.copy(ref = it.ref?.bounded(), day = it.pickedDay?.toString()) },
        battery = widget.battery?.bounded(),
        computer = widget.computer?.let { it.copy(elements = it.elements.take(CARD_COMPUTER_ELEM_MAX).map { e -> e.cut(CARD_TEXT_MAX_CHARS) }) },
        image = image?.takeUnless { it.url.tooLong() },
        text = widget.text?.bounded(),
        season = widget.season?.takeIf { it.kind != SeasonKind.SEASON_KIND_UNSPECIFIED && it.year in CARD_SEASON_YEAR_MIN..CARD_SEASON_YEAR_MAX },
        flight = widget.flight?.let {
            it.copy(
                ref = it.ref?.bounded(),
                flight_number = it.flight_number.cut(CARD_TEXT_MAX_CHARS),
                callsign = it.callsign.cut(CARD_TEXT_MAX_CHARS),
                origin = it.origin.cut(CARD_TEXT_MAX_CHARS),
                destination = it.destination.cut(CARD_TEXT_MAX_CHARS),
            )
        },
    )
}

internal val Widget.boundedLabel: String get() = label.cut(CARD_TEXT_MAX_CHARS)

fun TextTile.bounded(): TextTile = copy(text = text.cut(CARD_TEXT_MAX_CHARS), subtext = subtext.cut(CARD_TEXT_MAX_CHARS))

private fun BatteryTile.bounded(): BatteryTile {
    val shown = devices.distinct().take(BATTERY_ROWS_MAX)
    val worn = accessories.filter { it.namesAccessoryBattery() }.distinct()
    return copy(devices = shown, accessories = worn.take(BATTERY_ROWS_MAX - shown.size))
}

private fun ElementRef.namesAccessoryBattery() = device.size > 0 && isAccessoryBattery(element) && element.length <= CARD_TEXT_MAX_CHARS

private fun ElementRef.bounded(): ElementRef = copy(element = element.cut(CARD_TEXT_MAX_CHARS))

private fun String?.tooLong(): Boolean = this != null && length > CARD_URL_MAX_CHARS

private fun String.cut(max: Int): String {
    if (length <= max) return this
    val end = if (this[max - 1].isHighSurrogate()) max - 1 else max
    return substring(0, end)
}

enum class SceneBound { VERSION, BYTES, NODES, GOO, BLOBS, TEXT, PATH, LOOP_KEYS, TAP }

/** The first bound of `scene.proto` the scene breaks, the grid size aside. */
fun Scene.brokenBound(): SceneBound? {
    if (version > SCENE_VERSION) return SceneBound.VERSION
    val sent = allNodes()
    return when {
        sent.size > SCENE_MAX_NODES -> SceneBound.NODES
        sent.count { it.goo != null } > SCENE_MAX_GOO -> SceneBound.GOO
        sent.any { (it.goo?.blobs?.size ?: 0) > SCENE_MAX_GOO_BLOBS * 3 } -> SceneBound.BLOBS
        sent.sumOf { (it.text ?: it.icon)?.text?.length ?: 0 } > SCENE_MAX_TEXT_CHARS -> SceneBound.TEXT
        sent.any { node -> listOfNotNull(node.path?.d, node.shape?.shape).any { it.encodeUtf8().size > SCENE_MAX_PATH_BYTES } } -> SceneBound.PATH
        sent.sumOf { it.loopKeys() } > SCENE_MAX_LOOP_KEYS -> SceneBound.LOOP_KEYS
        (sent.mapNotNull { it.tap } + listOfNotNull(tap)).any { (it.text?.encodeUtf8()?.size ?: 0) > SCENE_MAX_TAP_VALUE_BYTES } -> SceneBound.TAP
        Scene.ADAPTER.encodedSize(this) > SCENE_MAX_BYTES -> SceneBound.BYTES
        else -> null
    }
}

/** Both faces, with clips and the children of groups at any depth. */
fun Scene.allNodes(): List<SceneNode> = (nodes + back?.nodes.orEmpty()).flatMap { it.withDescendants() }

private fun SceneNode.withDescendants(): List<SceneNode> =
    listOf(this) + clip?.withDescendants().orEmpty() + group?.children.orEmpty().flatMap { it.withDescendants() }

private fun SceneNode.loopKeys(): Int = nums().sumOf { num -> num.loop?.keys?.count { it.isFinite() } ?: 0 }

private fun SceneNode.nums(): List<Num> = listOfNotNull(x, y, alpha, rotate, scale) +
    shape?.let { listOfNotNull(it.w, it.h, it.width, it.angle) + it.trim }.orEmpty() +
    line?.let { listOfNotNull(it.width, it.width2, it.floor) }.orEmpty() +
    goo?.let { listOfNotNull(it.blend, it.floor, it.wave, it.speed, it.inset) + it.blobs }.orEmpty() +
    liquid?.let { listOfNotNull(it.level, it.amp, it.length, it.speed) }.orEmpty() +
    listOfNotNull(text?.size, text?.max_w, icon?.size, icon?.max_w)
