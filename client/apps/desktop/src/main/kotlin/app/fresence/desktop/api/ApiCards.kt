package app.fresence.desktop.api

import app.fresence.card.geometry.GridKind
import app.fresence.card.scene.artFor
import app.fresence.card.sky.hourAt
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.dimsOffline
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.over
import app.fresence.card.tile.pictures
import app.fresence.card.tile.postId
import app.fresence.card.tile.sceneDrawing
import app.fresence.card.tile.shownKind
import app.fresence.card.tile.source
import app.fresence.card.tile.visibleTiles
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.FlightPhase
import app.fresence.model.MediaId
import app.fresence.model.ResolvedElement
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.computerElements
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.hasLook
import app.fresence.model.scene.programRef
import app.fresence.model.scene.programTile
import app.fresence.model.startsAt
import app.fresence.model.toInstant
import app.fresence.protocol.ApiItem
import app.fresence.protocol.ApiPerson
import app.fresence.protocol.ApiRoom
import app.fresence.protocol.ApiScene
import app.fresence.protocol.ApiTile
import app.fresence.protocol.ApiValue
import app.fresence.protocol.ApiValueColor
import app.fresence.protocol.ApiValueMood
import app.fresence.protocol.ApiValueView
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.rooms.roomUi
import fresence.content.v1.ChessMode
import fresence.content.v1.Element
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.decodeHex
import kotlin.time.Instant

private const val TIME_ZONE_ELEMENT = "time_zone"
private const val NANOS_PER_SECOND = 1e9

// The cards of every room as the room page draws them at now; nothing without an account. No scenes without `scenes`.
internal fun apiRooms(
    model: AppModel,
    now: Instant,
    scenes: ApiScenes? = null,
    customTiles: List<CustomTile> = emptyList(),
    pictures: PictureStore.Pass? = null,
): List<ApiRoom> {
    val names = customTiles.associate { it.id to it.name }
    return model.rooms.mapNotNull { room ->
        val page = roomUi(model, room.id, now) ?: return@mapNotNull null
        ApiRoom(
            id = room.id.bytes.hex(),
            name = room.name.value,
            people = page.cards.map { person(model, room.id, it, now, scenes, pictures).withNames(it, names) },
        )
    }
}

private fun ApiPerson.withNames(card: RoomCardUi, names: Map<String, String>): ApiPerson {
    if (card !is PersonUi || !card.me) return this
    val shown = (card.card.row + card.card.detail).associate { it.widget.id to it.widget.programTile }
    return copy(tiles = tiles.map { tile -> names[shown[tile.id]]?.let { tile.copy(name = it) } ?: tile })
}

private fun person(model: AppModel, room: RoomId, card: RoomCardUi, now: Instant, scenes: ApiScenes?, pictures: PictureStore.Pass?): ApiPerson = when (card) {
    is PersonUi -> ApiPerson(
        id = card.account.bytes.hex(),
        name = card.card.name.value,
        me = true.takeIf { card.me },
        online = card.me || card.presence == MemberPresence.Online,
        sealed = true.takeIf { card.card.sealed != null },
        note = card.card.sealed?.note?.ifEmpty { null },
        tiles = tiles(model, room, card, now, scenes, pictures),
    )
    is SealedUi -> ApiPerson(
        id = card.account.bytes.hex(),
        name = card.name.orEmpty(),
        online = model.people[card.account]?.online == true,
        sealed = true,
        note = (card.why as? SealedWhy.Hidden)?.note?.ifEmpty { null },
        tiles = emptyList(),
    )
}

private fun tiles(model: AppModel, room: RoomId, person: PersonUi, now: Instant, scenes: ApiScenes?, pictures: PictureStore.Pass?): List<ApiTile> {
    val row = visible(person, person.card.row, GridKind.ROW)
    val detail = visible(person, person.card.detail, GridKind.DETAIL)
    val drawn = pictures?.takeIf { person.card.sealed == null }?.let { pass ->
        CardPictures(pass, model, "${room.bytes.hex()}/${person.account.bytes.hex()}", person.live, row + detail, now) { tile, size ->
            pass.canvases.artFor(tile, size, room, person.account.takeUnless { person.me })
        }
    }
    return (row.map { GridKind.ROW to it } + detail.map { GridKind.DETAIL to it }).mapNotNull { (grid, tile) ->
        val api = apiTile(model, room, person, tile, now, scenes) ?: return@mapNotNull null
        val drawable = tile.view.state !is WidgetState.Unknown && tile.view.shownKind != WidgetKind.UNKNOWN
        if (drawable) api.copy(picture = drawn?.of(grid, tile)) else api
    }
}

private fun visible(person: PersonUi, views: List<WidgetView>, grid: GridKind) = views.visibleTiles(grid, visibility = person.live.over())

internal class OwnTile(val room: RoomId, val tile: String, val scene: ApiScene?, val drawnElsewhere: Boolean)

internal fun ownTile(model: AppModel, now: Instant, room: String, id: String, scenes: ApiScenes): OwnTile? {
    if (id.isEmpty()) return null
    val me = model.me ?: return null
    val found = model.rooms.firstOrNull { it.id.bytes.hex() == room } ?: return null
    val person = roomUi(model, found.id, now)?.cards?.filterIsInstance<PersonUi>()?.firstOrNull { it.me } ?: return null
    val widget = (person.card.row + person.card.detail).firstOrNull { it.widget.id == id }?.widget ?: return null
    val tile = widget.programTile ?: return null
    val device = widget.programRef?.device ?: return null
    val shown = (visible(person, person.card.row, GridKind.ROW) + visible(person, person.card.detail, GridKind.DETAIL))
        .firstOrNull { it.view.widget.id == id }
    return OwnTile(
        room = found.id,
        tile = tile,
        scene = shown?.let { scenes.drawn(it.view, own = true) }?.scene,
        drawnElsewhere = device.size > 0 && device != me.device.bytes,
    )
}

private fun ApiScenes.look(view: WidgetView): EncodedScene? = view.look?.let { of(it, own = false) }

private fun ApiScenes.lookOrBuiltin(room: RoomId, view: WidgetView, kind: WidgetKind, now: Instant): EncodedScene? =
    look(view) ?: builtin(room, view, kind, now)

private fun ApiScenes.drawn(view: WidgetView, own: Boolean): EncodedScene? {
    if (view.widget.hasLook) return look(view)
    val elements = (view.state as? WidgetState.Shown)?.elements?.values ?: return null
    return view.widget.sceneDrawing(elements)?.let { of(it, own) }
}

private fun apiTile(model: AppModel, room: RoomId, person: PersonUi, tile: VisibleTile, now: Instant, scenes: ApiScenes?): ApiTile? {
    val view = tile.view
    val widget = view.widget
    val state = view.state
    val kind = view.shownKind
    val place = widget.gridPlace
    val saved = ApiTile(type = "unknown", id = widget.id.ifEmpty { null }, cols = place.cols, rows = place.rows, label = widget.label.ifEmpty { null })
    if (state is WidgetState.Unknown || kind == WidgetKind.UNKNOWN) return widget.fallback?.let { saved }
    val elements = (state as? WidgetState.Shown)?.elements.orEmpty()
    val offline = state.dimsOffline(kind)
    val base = saved.copy(type = kind.apiType, stale = true.takeIf { tile.dimmed || offline })
    return when (kind) {
        WidgetKind.MEASURE -> base.withMeasure(widget, elements)
        WidgetKind.BATTERY -> base.copy(items = batteryItems(person, view), scene = scenes?.lookOrBuiltin(room, view, kind, now)?.json)
        WidgetKind.COMPUTER -> base.copy(items = computerItems(person, widget, elements, offline))
        WidgetKind.FLIGHT -> base.withFlight(widget, person.live)
        WidgetKind.SCENE -> base.copy(scene = scenes?.drawn(view, own = person.me)?.json)
        WidgetKind.CLOCK -> base.copy(utcOffsetS = elements[TIME_ZONE_ELEMENT]?.element?.time_zone?.utc_offset_s)
        WidgetKind.TEXT -> base.copy(text = widget.text?.text, subtext = widget.text?.subtext?.ifEmpty { null })
        WidgetKind.PHOTOS, WidgetKind.CLIPS -> base.copy(items = elements.values.map { post(model, it) })
        else -> base.withSource(kind, elements.values.map { it.element }, now).copy(scene = scenes?.builtin(room, view, kind, now)?.json)
    }
}

private fun ApiTile.withMeasure(widget: Widget, elements: Map<String, ResolvedElement>): ApiTile {
    val source = widget.source?.ifEmpty { null }
    val date = widget.measure?.takeIf { source == null }?.startsAt(TimeZone.currentSystemDefault())
    return copy(source = source, time = date).withReading(source?.let { elements[it]?.element })
}

private fun ApiTile.withFlight(widget: Widget, live: LiveValues): ApiTile = copy(
    callsign = widget.flight?.callsign?.ifEmpty { null },
    phase = (widget.flight?.ref?.element?.let { live.flights[it]?.phase } ?: FlightPhase.Scheduled).apiName,
)

// The body of the kind's own element: a tile may also hold the one behind its background.
private fun ApiTile.withSource(kind: WidgetKind, elements: List<Element>, now: Instant): ApiTile = when (kind) {
    WidgetKind.MEDIA -> elements.firstNotNullOfOrNull { it.media }?.let { withMedia(it) }
    WidgetKind.GAME -> elements.firstNotNullOfOrNull { it.game }?.let { game ->
        copy(name = game.name, artUrl = game.art.pictures(wide = false).firstOrNull(), since = game.started_at?.toInstant())
    }
    WidgetKind.WEATHER -> elements.firstNotNullOfOrNull { it.weather }?.let { withWeather(it, now) }
    WidgetKind.AIR -> copy(usAqi = elements.firstNotNullOfOrNull { it.air }?.us_aqi?.toLong())
    WidgetKind.CHESS -> elements.firstNotNullOfOrNull { it.chess }?.let { chess ->
        copy(user = chess.user, mode = chess.mode.apiName, rating = chess.rating.toLong())
    }
    else -> null
} ?: this

private fun batteryItems(person: PersonUi, view: WidgetView): List<ApiItem> = view.batteries.map { row ->
    val battery = row.element?.element?.run { battery ?: accessory?.battery }
    ApiItem(
        type = "value",
        device = row.device.name?.value ?: deviceName(person, row.device.device).takeIf { row.accessory == null },
        source = "battery",
        stale = true.takeIf { row.offline },
        fill = battery?.level?.exact(),
        charging = battery?.charging,
    )
}

private fun computerItems(person: PersonUi, widget: Widget, elements: Map<String, ResolvedElement>, offline: Boolean): List<ApiItem> {
    val name = widget.computer?.device?.let { deviceName(person, DeviceId(it)) }
    return widget.computer?.elements.orEmpty().filter { it in computerElements }.map { id ->
        val reading = ApiTile(type = "value", source = id).withReading(elements[id]?.element)
        ApiItem(
            type = "value",
            device = name,
            source = id,
            stale = true.takeIf { offline },
            fill = reading.fill,
            parts = reading.parts,
            usedBytes = reading.usedBytes,
            totalBytes = reading.totalBytes,
        )
    }
}

private fun ApiTile.withMedia(media: Media): ApiTile = copy(
    kind = media.kind.apiName,
    playing = media.playing,
    title = media.title.ifEmpty { null },
    artist = media.artist.ifEmpty { null },
    album = media.album.ifEmpty { null },
    artUrl = media.art_url.ifEmpty { null },
    url = media.url.ifEmpty { null },
    lengthS = media.length?.let { it.getSeconds() + it.getNano() / NANOS_PER_SECOND },
    positionS = media.position?.let { it.getSeconds() + it.getNano() / NANOS_PER_SECOND },
    positionAt = media.position_at?.toInstant(),
)

internal val WidgetKind.apiType: String
    get() = if (this == WidgetKind.MEASURE) "value" else name.lowercase()

internal val FlightPhase.apiName: String
    get() = name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "_").lowercase()

internal val MediaKind.apiName: String?
    get() = when (this) {
        MediaKind.MEDIA_KIND_MUSIC -> "music"
        MediaKind.MEDIA_KIND_VIDEO -> "video"
        MediaKind.MEDIA_KIND_UNSPECIFIED -> null
    }

internal val WeatherCondition.apiName: String
    get() = name.removePrefix("WEATHER_CONDITION_").lowercase()

internal val ChessMode.apiName: String
    get() = name.removePrefix("CHESS_MODE_").lowercase()

private fun deviceName(person: PersonUi, device: DeviceId): String? = person.devices.firstOrNull { it.id == device }?.name?.value?.ifEmpty { null }

internal fun Float.exact(): Double = toString().toDouble()

private fun ApiTile.withReading(element: Element?): ApiTile = when {
    element == null -> this
    element.battery != null -> copy(fill = element.battery?.level?.exact(), charging = element.battery?.charging)
    element.load != null -> copy(fill = element.load?.fraction?.exact(), parts = element.load?.per_core?.takeIf { it.isNotEmpty() }?.map { it.exact() })
    element.storage != null -> element.storage!!.let { disk ->
        copy(
            usedBytes = disk.used_bytes,
            totalBytes = disk.total_bytes,
            fill = disk.total_bytes.takeIf { it > 0 }?.let { disk.used_bytes.toDouble() / it },
        )
    }
    element.uptime != null -> copy(since = element.uptime?.since?.toInstant())
    element.steps != null -> copy(count = element.steps?.count?.toLong(), goal = element.steps?.goal?.takeIf { it > 0 }?.toLong())
    element.sleep != null -> copy(durationS = element.sleep?.duration?.getSeconds())
    element.app != null -> copy(text = element.app?.name?.ifEmpty { null })
    element.time_zone != null -> copy(utcOffsetS = element.time_zone?.utc_offset_s)
    element.dnd != null -> copy(time = element.dnd?.until?.toInstant())
    else -> element.value_?.let(::withValue) ?: this
}

private fun ApiTile.withValue(value: Value): ApiTile = value.toApi().let {
    copy(
        text = it.text,
        subtext = it.subtext,
        fill = it.fill,
        parts = it.parts,
        usedBytes = it.usedBytes,
        totalBytes = it.totalBytes,
        time = it.time,
        since = it.since,
    )
}

internal fun Value.toApi(): ApiValue {
    val bytes = bytes
    val time = time
    val fraction = fraction ?: bytes?.fraction
    val label = text ?: fraction?.label
    return ApiValue(
        text = label?.text?.ifEmpty { null },
        subtext = label?.subtext?.ifEmpty { null },
        fill = fraction?.fill?.exact(),
        parts = fraction?.parts?.takeIf { it.isNotEmpty() }?.map { it.exact() },
        usedBytes = bytes?.used_bytes,
        totalBytes = bytes?.total_bytes,
        time = time?.time?.toInstant(),
        since = time?.since?.toInstant(),
        view = ApiValueView.entries.firstOrNull { view.name == "VALUE_VIEW_${it.name}" },
        color = ApiValueColor.entries.firstOrNull { color.name == "VALUE_COLOR_${it.name}" },
        mood = ApiValueMood.entries.firstOrNull { mood.name == "VALUE_MOOD_${it.name}" },
        count = count.takeIf { max > 0 },
        max = max.takeIf { it > 0 },
    )
}

private fun ApiTile.withWeather(weather: Weather, now: Instant): ApiTile {
    val hour = weather.hourAt(now)
    return copy(
        place = weather.place.ifEmpty { null },
        tempC = hour?.temp_c?.exact(),
        condition = hour?.condition?.apiName,
    )
}

private fun post(model: AppModel, post: ResolvedElement): ApiItem {
    val photo = post.element.photo
    val clip = post.element.clip
    return ApiItem(
        path = model.media.files[MediaId(post.postId.decodeHex())],
        postedAt = (photo?.posted_at ?: clip?.posted_at)?.toInstant(),
        expiresAt = (photo?.expires_at ?: clip?.expires_at)?.toInstant(),
    )
}
