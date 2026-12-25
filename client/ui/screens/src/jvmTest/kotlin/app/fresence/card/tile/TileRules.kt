@file:JvmName("TileCaseFixtures")

package app.fresence.card.tile

import app.fresence.card.geometry.GridSize
import app.fresence.casejson.sectionContent
import app.fresence.model.CLIP_PREFIX
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.protocol.WidgetType
import fresence.content.v1.Battery
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.SectionContent
import fresence.content.v1.TileShape
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.protocol.Form as ProtocolForm

internal class Edge(
    val name: String,
    val now: Instant,
    val labels: Map<String, String> = emptyMap(),
    val state: SectionContent,
    val flight: FlightView? = null,
) {
    fun element(id: String): Element? = state.elements.firstOrNull { it.id == id }

    val stale: Boolean
        get() = state.elements.any { element ->
            val observedAt = element.observed_at?.toInstant()
            val validFor = element.valid_for?.toDuration()
            observedAt != null && validFor != null && observedAt + validFor < now
        }
}

internal object TileCases {
    private val dir = File("../../../protocol/tests/cases")

    val path: String get() = dir.absolutePath

    private fun edge(json: JsonObject) = Edge(
        name = json.getValue("name").jsonPrimitive.content,
        now = Instant.parse(json.getValue("now").jsonPrimitive.content),
        labels = json["labels"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
        state = sectionContent(json.getValue("state").jsonObject),
        flight = json["flight"]?.jsonObject?.let(::flightView),
    )

    private fun flightView(json: JsonObject) = FlightView(
        phase = when (json.getValue("phase").jsonPrimitive.content) {
            "in_air" -> FlightPhase.InAir
            "landing" -> FlightPhase.Landing
            "landed" -> FlightPhase.Landed
            "lost_signal" -> FlightPhase.LostSignal
            "scheduled" -> FlightPhase.Scheduled
            else -> error("flight phase in $json")
        },
        eta = json["eta_s"]?.jsonPrimitive?.doubleOrNull?.seconds,
        lastSeen = json["last_seen"]?.jsonPrimitive?.contentOrNull?.let(Instant::parse),
        progress = (json["progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat(),
    )

    val ruleEdges: Map<WidgetKind, List<Edge>> by lazy {
        File(dir, "rules").listFiles { file -> file.extension == "json" }.orEmpty().sorted()
            .map { Json.parseToJsonElement(it.readText()).jsonObject }
            .associate { rule ->
                WidgetType.valueOf(rule.getValue("type").jsonPrimitive.content.uppercase()).toKind() to
                    rule["edges"]?.jsonArray.orEmpty().map { edge(it.jsonObject) }
            }
    }

    val edges: List<Edge> by lazy {
        Json.parseToJsonElement(File(dir, "edges.json").readText()).jsonArray.map { edge(it.jsonObject) }
    }

    fun edge(name: String): Edge = edges.firstOrNull { it.name == name } ?: error("no edge \"$name\" in edges.json")
}

internal fun WidgetType.toKind(): WidgetKind = when (this) {
    WidgetType.BATTERY -> WidgetKind.BATTERY
    WidgetType.VALUE -> WidgetKind.MEASURE
    WidgetType.MEDIA -> WidgetKind.MEDIA
    WidgetType.GAME -> WidgetKind.GAME
    WidgetType.WEATHER -> WidgetKind.WEATHER
    WidgetType.CHESS -> WidgetKind.CHESS
    WidgetType.CLOCK -> WidgetKind.CLOCK
    WidgetType.PHOTO -> WidgetKind.PHOTOS
    WidgetType.IMAGE -> WidgetKind.IMAGE
    WidgetType.AIR -> WidgetKind.AIR
    WidgetType.FLIGHT -> WidgetKind.FLIGHT
    else -> WidgetKind.UNKNOWN
}

internal fun ProtocolForm.toContent(): Form? = Form.entries.firstOrNull { it.name == "FORM_$name" }

internal val WidgetType.wire: String get() = name.lowercase()

internal val Form.wire: String get() = name.removePrefix("FORM_").lowercase()

internal val TileShape.wire: String get() = name.removePrefix("TILE_SHAPE_").lowercase()

private val SquareShapes = listOf(
    TileShape.TILE_SHAPE_ROUNDED,
    TileShape.TILE_SHAPE_CIRCLE,
    TileShape.TILE_SHAPE_COOKIE,
    TileShape.TILE_SHAPE_CLOVER,
    TileShape.TILE_SHAPE_HEART,
)

internal fun shapesFor(size: GridSize): List<TileShape> = if (size.cols == size.rows) SquareShapes else listOf(TileShape.TILE_SHAPE_ROUNDED)

internal fun Value.shape(): ValueShape = when {
    time != null -> ValueShape.TIME
    fraction != null || bytes != null -> ValueShape.FILL
    else -> ValueShape.TEXT
}

private val PreviewObservedAt = Instant.fromEpochSeconds(0)

internal fun stateView(widget: Widget, edge: Edge): WidgetView = stateView(widget, edge.state, edge.now)

internal fun stateView(widget: Widget, state: SectionContent?, now: Instant = PreviewObservedAt): WidgetView {
    if (widget.kind == WidgetKind.UNKNOWN) return WidgetView(widget, WidgetState.Unknown, null)
    val byId = state?.elements.orEmpty().associateBy { it.id }
    fun zone() = byId[TIME_ZONE_ELEMENT]
    val elements = listOfNotNull(
        when (widget.kind) {
            WidgetKind.BATTERY -> byId["battery"]?.value_?.fraction?.let {
                Element(id = "battery", battery = Battery(level = it.fill, charging = !it.label?.subtext.isNullOrEmpty()))
            }
            WidgetKind.MEASURE -> widget.source?.let { byId[it] }
            WidgetKind.GAME -> byId[GAME_ELEMENT]
            WidgetKind.WEATHER -> byId[WEATHER_ELEMENT]
            WidgetKind.MEDIA -> mediaFor(widget, byId[MEDIA_ELEMENT])
            WidgetKind.PHOTOS -> byId.values.firstOrNull { it.photo != null }
            WidgetKind.CHESS -> byId[CHESS_ELEMENT]
            WidgetKind.AIR -> byId[AIR_ELEMENT]
            else -> null
        },
        when (widget.kind) {
            WidgetKind.GAME, WidgetKind.WEATHER, WidgetKind.CLOCK -> zone()
            WidgetKind.PHOTOS -> byId.values.firstOrNull { it.clip != null }
            else -> null
        },
        widget.takeIf { it.kind == WidgetKind.CLOCK }
            ?.let { byId[WEATHER_ELEMENT]?.weather?.place?.let { place -> Element(id = WEATHER_ELEMENT, weather = Weather(place = place)) } },
    ).associateBy { it.id }
    val withBackground =
        if (widget.kind == WidgetKind.MEDIA || widget.kind == WidgetKind.PHOTOS) elements else elements + backgroundElement(widget, byId)
    val missing = when (widget.kind) {
        WidgetKind.MEASURE -> widget.source != null && elements.isEmpty()
        WidgetKind.GAME -> GAME_ELEMENT !in elements
        WidgetKind.CHESS -> CHESS_ELEMENT !in elements
        WidgetKind.MEDIA -> MEDIA_ELEMENT !in elements
        WidgetKind.CLOCK -> TIME_ZONE_ELEMENT !in elements
        WidgetKind.WEATHER -> widget.forms.firstOrNull() != Form.FORM_MOON && WEATHER_ELEMENT !in elements
        WidgetKind.AIR -> AIR_ELEMENT !in elements
        else -> false
    }
    val shownElements = withBackground.mapValues { (_, element) -> resolvedAt(element, now) }
    return WidgetView(
        widget,
        if (missing) WidgetState.Absent else WidgetState.Shown(shownElements, null, offline = false),
        null,
        shown(widget, elements).batteries,
    )
}

internal fun stateLive(widget: Widget, edge: Edge): LiveValues? = when (widget.kind) {
    WidgetKind.AIR -> edge.state.elements.firstOrNull { it.refreshed != null }?.refreshed?.let { refreshed ->
        val by = refreshed.owner_account.utf8()
        LiveValues(refreshed = mapOf(AIR_ELEMENT to RefreshedBy(by, refreshed.fetched_at?.toInstant() ?: PreviewObservedAt)))
    }
    WidgetKind.FLIGHT -> edge.flight?.let { LiveValues(flights = mapOf(FLIGHT_ELEMENT to it)) }
    else -> null
}

private fun resolvedAt(element: Element, now: Instant): ResolvedElement {
    val observedAt = element.observed_at?.toInstant() ?: PreviewObservedAt
    val validFor = element.valid_for?.toDuration()
    return resolved(element, observedAt, stale = validFor != null && observedAt + validFor < now)
}

private fun mediaFor(widget: Widget, element: Element?): Element? {
    val media = element?.media ?: return null
    if (media.kind != MediaKind.MEDIA_KIND_VIDEO || widget.shownForm != Form.FORM_VINYL) return element
    return Element(id = MEDIA_ELEMENT, media = Media(recent = media.recent)).takeIf { media.recent.isNotEmpty() }
}

private fun backgroundElement(widget: Widget, byId: Map<String, Element>): Map<String, Element> {
    val background = widget.background
    val element = when {
        background?.element?.element == MEDIA_ELEMENT -> byId[MEDIA_ELEMENT]
        background?.element?.element == GAME_ELEMENT -> byId[GAME_ELEMENT]
        background?.live == Kind.KIND_PHOTO -> byId.values.firstOrNull { it.id.startsWith(PHOTO_PREFIX) }
        background?.live == Kind.KIND_CLIP -> byId.values.firstOrNull { it.id.startsWith(CLIP_PREFIX) }
        else -> null
    } ?: return emptyMap()
    return mapOf(element.id to element)
}
