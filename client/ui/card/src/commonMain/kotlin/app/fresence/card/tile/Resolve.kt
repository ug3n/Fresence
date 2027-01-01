package app.fresence.card.tile

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.collapsedPlaces
import app.fresence.card.geometry.fitsIn
import app.fresence.card.media.art
import app.fresence.card.media.coverOffer
import app.fresence.card.resources.Res
import app.fresence.card.sky.at
import app.fresence.model.CLIP_PREFIX
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.computerElements
import app.fresence.model.rowCount
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.batteryTileSizes
import app.fresence.model.scene.computerTileSizes
import app.fresence.model.scene.sceneFor
import fresence.content.v1.Background
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.Scene
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import okio.ByteString
import kotlin.time.Instant
import fresence.content.v1.OnMissing as NewOnMissing
import fresence.content.v1.Place as WirePlace

enum class Visibility { SHOWN, DIMMED, HIDDEN }

enum class WidgetKind { MEASURE, BATTERY, COMPUTER, MEDIA, GAME, WEATHER, CHESS, CLOCK, PHOTOS, CLIPS, IMAGE, TEXT, AIR, FLIGHT, SEASON, SCENE, UNKNOWN }

val Widget.kind: WidgetKind
    get() = when {
        measure != null -> WidgetKind.MEASURE
        battery != null -> WidgetKind.BATTERY
        computer != null -> WidgetKind.COMPUTER
        media != null -> WidgetKind.MEDIA
        game != null -> WidgetKind.GAME
        weather != null -> WidgetKind.WEATHER
        chess != null -> WidgetKind.CHESS
        clock != null -> WidgetKind.CLOCK
        photos != null -> WidgetKind.PHOTOS
        image != null -> WidgetKind.IMAGE
        text != null -> WidgetKind.TEXT
        air != null -> WidgetKind.AIR
        flight != null -> WidgetKind.FLIGHT
        season != null -> WidgetKind.SEASON
        scene != null || program != null -> WidgetKind.SCENE
        else -> WidgetKind.UNKNOWN
    }

val Widget.source: String? get() = measure?.ref?.element

val Widget.cols: Int get() = place?.cols ?: 1

val Widget.rows: Int get() = place?.rows ?: 1

fun formsFor(kind: WidgetKind): List<Form> = when (kind) {
    WidgetKind.MEASURE -> listOf(
        Form.FORM_TEXT,
        Form.FORM_NUMBER,
        Form.FORM_RING,
        Form.FORM_CHIP,
        Form.FORM_DIAL,
        Form.FORM_FIGURE,
        Form.FORM_CLOCK,
        Form.FORM_TIMER,
    )
    WidgetKind.MEDIA -> listOf(Form.FORM_PLAYER, Form.FORM_VINYL)
    WidgetKind.GAME -> listOf(Form.FORM_BANNER, Form.FORM_HERO, Form.FORM_COVER)
    WidgetKind.WEATHER -> listOf(Form.FORM_SKY, Form.FORM_TEMP, Form.FORM_MOON, Form.FORM_SUN)
    WidgetKind.CHESS -> listOf(Form.FORM_RATING)
    WidgetKind.CLOCK -> listOf(Form.FORM_CLOCK, Form.FORM_DAY, Form.FORM_FACE)
    WidgetKind.SEASON -> listOf(Form.FORM_GLOBE, Form.FORM_TANGERINE)
    else -> emptyList()
}

private val RetiredForms = mapOf(
    WidgetKind.MEDIA to mapOf(
        Form.FORM_COVER to Form.FORM_PLAYER,
        Form.FORM_POSTER to Form.FORM_PLAYER,
        Form.FORM_WAVE to Form.FORM_PLAYER,
        Form.FORM_SLEEVE to Form.FORM_VINYL,
    ),
    WidgetKind.MEASURE to mapOf(Form.FORM_BAR to Form.FORM_RING),
    WidgetKind.CHESS to mapOf(Form.FORM_BOARD to Form.FORM_RATING),
)

private val Widget.firstKnownForm: Form?
    get() {
        val offered = formsFor(kind)
        val retired = RetiredForms[kind].orEmpty()
        return forms.firstNotNullOfOrNull { form -> (retired[form] ?: form).takeIf { it in offered } }
    }

val Widget.shownForm: Form?
    get() = (firstKnownForm ?: defaultForm).let { if (it == Form.FORM_FACE && cols > rows) Form.FORM_CLOCK else it }

private const val TALL_CLOCK_ROWS = 3

private val Widget.defaultForm: Form?
    get() = if (kind == WidgetKind.CLOCK && rows >= TALL_CLOCK_ROWS) Form.FORM_DAY else formsFor(kind).firstOrNull()

val Widget.takesShape: Boolean
    get() = when (kind) {
        WidgetKind.MEDIA -> !(shownForm == Form.FORM_PLAYER && cols == rows && cols > 1)
        WidgetKind.AIR, WidgetKind.FLIGHT, WidgetKind.BATTERY, WidgetKind.CHESS, WidgetKind.SEASON, WidgetKind.SCENE -> false
        else -> true
    }

val Widget.shownShape: TileShape
    get() = if (kind == WidgetKind.SEASON) {
        seasonShape
    } else {
        when (val shape = shape.takeIf { takesShape } ?: TileShape.TILE_SHAPE_ROUNDED) {
            TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER ->
                if (fits(shape)) shape else TileShape.TILE_SHAPE_CIRCLE.takeIf(::fits) ?: TileShape.TILE_SHAPE_ROUNDED
            TileShape.TILE_SHAPE_HEART, TileShape.TILE_SHAPE_CIRCLE -> if (fits(shape)) shape else TileShape.TILE_SHAPE_ROUNDED
            TileShape.TILE_SHAPE_ROUNDED -> shape
            else -> TileShape.TILE_SHAPE_ROUNDED
        }
    }

fun batterySizes(count: Int): List<GridSize> = batteryTileSizes(count).map { GridSize(it.cols, it.rows) }

fun computerSizes(parts: Int): List<GridSize> = computerTileSizes(parts).map { GridSize(it.cols, it.rows) }

fun Widget.fits(size: GridSize): Boolean = when (kind) {
    WidgetKind.BATTERY -> size in batterySizes(battery?.rowCount ?: 0)
    WidgetKind.COMPUTER -> size in computerSizes(computer?.elements?.size ?: 0)
    WidgetKind.SEASON -> size == seasonSize
    WidgetKind.MEDIA -> !(shownForm == Form.FORM_PLAYER && size == GridSize(1, 1))
    else -> true
}

fun Widget.fits(shape: TileShape): Boolean =
    ((kind != WidgetKind.BATTERY && kind != WidgetKind.CHESS) || shape == TileShape.TILE_SHAPE_ROUNDED) && (shape.polygon == null || cols == rows) &&
        !(shape == TileShape.TILE_SHAPE_CLOVER && drawsRim) && (shape != TileShape.TILE_SHAPE_HEART || countsTime) &&
        (shape == TileShape.TILE_SHAPE_ROUNDED || !cornersTime && !stretchesClock)

private val Widget.cornersTime: Boolean
    get() = kind == WidgetKind.CLOCK && shownForm == Form.FORM_FACE && cols > 1

private val Widget.stretchesClock: Boolean
    get() = kind == WidgetKind.CLOCK && cols != rows

private val Widget.countsTime: Boolean
    get() = kind == WidgetKind.MEASURE && shownForm == Form.FORM_TIMER

private val Widget.drawsRim: Boolean
    get() = kind == WidgetKind.CLOCK && shownForm != Form.FORM_FACE && shownForm != Form.FORM_DAY

val Widget.showsLabel: Boolean
    get() = kind == WidgetKind.MEASURE && !drawsAppBoard

val Widget.showsIcon: Boolean
    get() = showsLabel && when (shownForm) {
        Form.FORM_DIAL, Form.FORM_FIGURE, Form.FORM_CHIP -> false
        Form.FORM_RING -> source != BATTERY_SOURCE && source != STEPS_SOURCE && source != SLEEP_SOURCE
        Form.FORM_CLOCK, Form.FORM_TIMER -> true
        Form.FORM_TEXT, null -> shownShape.polygon == null
        else -> true
    }

val Widget.labelIcon: String? get() = icon.takeIf { it.isNotEmpty() && (cols > 1 || label.isEmpty()) }

val Widget.hasNewerForm: Boolean get() = forms.isNotEmpty() && forms.none { it != Form.FORM_UNSPECIFIED }

val Widget.takesColor: Boolean
    get() = when (kind) {
        WidgetKind.IMAGE, WidgetKind.AIR, WidgetKind.FLIGHT, WidgetKind.SEASON, WidgetKind.SCENE -> false
        WidgetKind.WEATHER -> shownForm != Form.FORM_SKY && usedBackground == null
        else -> usedBackground == null
    }

val Widget.takesBackground: Boolean
    get() = when (kind) {
        WidgetKind.MEASURE, WidgetKind.CLOCK, WidgetKind.CHESS -> true
        WidgetKind.MEDIA -> shownForm == Form.FORM_VINYL || cols != rows
        WidgetKind.WEATHER -> shownForm != Form.FORM_SKY
        WidgetKind.PHOTOS, WidgetKind.CLIPS -> true
        else -> false
    }

val Widget.usedBackground: Background? get() = background?.takeIf { takesBackground }

enum class ValueShape { TEXT, FILL, TIME }

private val ShapeForms = mapOf(
    ValueShape.TEXT to listOf(Form.FORM_TEXT),
    ValueShape.FILL to listOf(
        Form.FORM_RING,
        Form.FORM_CHIP,
        Form.FORM_FIGURE,
        Form.FORM_DIAL,
        Form.FORM_NUMBER,
    ),
    ValueShape.TIME to listOf(Form.FORM_CLOCK, Form.FORM_TIMER),
)

val ValueShape.forms: List<Form> get() = ShapeForms.getValue(this)

const val UPTIME_SOURCE = "uptime"

private val BuiltinSymbols = mapOf(
    "cpu" to "memory",
    "memory" to "memory_alt",
    "disk" to "hard_drive",
    "battery" to "battery_full",
    "steps" to STEPS_SYMBOL,
    "sleep" to SLEEP_SYMBOL,
    "app" to "apps",
    "uptime" to "schedule",
)

fun builtinSymbol(source: String): String? = BuiltinSymbols[source]

sealed interface Backdrop {
    data class Picture(val data: String) : Backdrop
    data class Blur(val thumbhash: ByteString) : Backdrop
    data class Clip(val clip: ClipPost, val file: String?) : Backdrop
}

fun GameArt?.pictures(wide: Boolean): List<String> =
    (if (wide) listOfNotNull(this?.hero, this?.header_, this?.cover) else listOfNotNull(this?.cover, this?.header_, this?.hero)).filter(String::isNotEmpty)

data class VisibleTile(
    val view: WidgetView,
    val dimmed: Boolean,
    val index: Int,
    val id: String,
    val access: Access? = null,
    val explained: Boolean = false,
    val asksApps: Boolean = false,
) {
    val widget: Widget get() = view.widget
}

data class RefreshedBy(val name: String?, val at: Instant)

// What a member card carries beyond its elements, keyed by element id: who fetched a value for the owner, and the flight
// phases the core computes.
data class LiveValues(val refreshed: Map<String, RefreshedBy> = emptyMap(), val flights: Map<String, FlightView> = emptyMap()) {
    // A scheduled flight has no element yet and still shows; a finished one hides like an empty tile.
    fun visibility(view: WidgetView): Visibility? {
        val flight = flights[view.widget.flight?.ref?.element ?: return null] ?: return null
        return when {
            flight.phase == FlightPhase.Hidden -> Visibility.HIDDEN
            view.state == WidgetState.Absent -> Visibility.SHOWN
            else -> null
        }
    }
}

fun WidgetView.visibility(): Visibility = when (state) {
    is WidgetState.Hidden -> Visibility.HIDDEN
    WidgetState.Absent -> if (widget.on_missing == NewOnMissing.ON_MISSING_DIM) Visibility.DIMMED else Visibility.HIDDEN
    else -> Visibility.SHOWN
}

fun LiveValues.over(otherwise: (Int, WidgetView) -> Visibility = { _, view -> view.visibility() }): (Int, WidgetView) -> Visibility =
    { index, view -> visibility(view) ?: otherwise(index, view) }

// The flight and battery tiles show by themselves that a device is away.
fun WidgetState.dimsOffline(kind: WidgetKind): Boolean = this is WidgetState.Shown && offline && kind != WidgetKind.FLIGHT &&
    kind != WidgetKind.BATTERY

val Widget.readsHealth: Boolean get() = kind == WidgetKind.MEASURE && source in HealthSources

val Widget.requiredAccess: Access?
    get() = when {
        kind == WidgetKind.MEDIA -> Access.NOTIFICATIONS
        kind == WidgetKind.GAME -> Access.USAGE
        kind != WidgetKind.MEASURE -> null
        source == APP_SOURCE -> Access.USAGE
        source == STEPS_SOURCE -> Access.ACTIVITY
        source == SLEEP_SOURCE -> Access.HEALTH
        else -> null
    }

val Widget.gridPlace: Place get() = Place(col = place?.col ?: 0, row = place?.row ?: 0, cols = place?.cols ?: 1, rows = place?.rows ?: 1)

/** The drawing a tile of this widget's size takes from the elements it shows; null with no scene among them. */
fun Widget.sceneDrawing(elements: Collection<ResolvedElement>): Scene? =
    elements.firstNotNullOfOrNull { it.element.scene }?.sceneFor(TileSize(gridPlace.cols, gridPlace.rows))

fun Widget.withGridPlace(at: Place): Widget = copy(place = (place ?: WirePlace()).copy(col = at.col, row = at.row, cols = at.cols, rows = at.rows))

private fun Widget.tileId(index: Int): String = id.ifEmpty { "i$index" }

fun List<WidgetView>.visibleTiles(
    kind: GridKind,
    missingAccess: Set<Access> = emptySet(),
    explainsHealth: Boolean = false,
    asksApps: Boolean = false,
    visibility: (Int, WidgetView) -> Visibility = { _, view -> view.visibility() },
    lost: Map<String, VisibleTile> = emptyMap(),
): List<VisibleTile> {
    val shown = mapIndexedNotNull { index, view ->
        val w = view.widget
        if (!w.gridPlace.fitsIn(kind)) return@mapIndexedNotNull null
        lost[w.tileId(index)]?.let { return@mapIndexedNotNull it.copy(view = view.copy(state = it.view.state), index = index) }
        w.requiredAccess?.takeIf { it in missingAccess }?.let { return@mapIndexedNotNull VisibleTile(view, dimmed = false, index, w.tileId(index), it) }
        if (asksApps && w.kind == WidgetKind.MEASURE && w.source == APP_SOURCE) {
            return@mapIndexedNotNull VisibleTile(view, dimmed = false, index, w.tileId(index), asksApps = true)
        }
        when (visibility(index, view)) {
            Visibility.HIDDEN -> VisibleTile(view, dimmed = false, index, w.tileId(index), explained = true).takeIf { explainsHealth && w.readsHealth }
            Visibility.DIMMED -> VisibleTile(view, dimmed = true, index, w.tileId(index))
            Visibility.SHOWN -> VisibleTile(view, dimmed = false, index, w.tileId(index))
        }
    }
    val before = shown.map { it.widget.gridPlace }
    val packed = before.collapsedPlaces(kind, filter { it.widget.gridPlace.fitsIn(kind) }.map { it.widget.gridPlace })
    val taken = HashSet<String>()
    return shown.mapIndexed { i, tile ->
        val at = packed[i]
        val id = tile.id.takeIf { taken.add(it) } ?: "${tile.id}#${tile.index}".also { taken.add(it) }
        val tile = if (id == tile.id) tile else tile.copy(id = id)
        if (at == before[i]) tile else tile.copy(view = tile.view.copy(widget = tile.widget.copy(place = tile.widget.place?.copy(col = at.col, row = at.row))))
    }
}

internal fun WidgetView.withoutMedia(): WidgetView {
    val shown = state as? WidgetState.Shown ?: return this
    val kept = shown.elements.filterKeys { !it.startsWith(PHOTO_PREFIX) && !it.startsWith(CLIP_PREFIX) }
    return copy(state = shown.copy(elements = kept))
}

private fun WidgetView.holdsMedia(now: Instant): Boolean {
    val post = newestPost()?.takeIf { widget.kind.showsSeries } ?: return false
    return post.expiresAt?.let { it > now } == true
}

internal fun WidgetView.playsMedia(): Boolean {
    if (widget.kind != WidgetKind.MEDIA) return false
    val reading = liveElement { it.media } ?: return false
    return !reading.stale && reading.element.media?.playing == true
}

internal fun WidgetView.showsNumber(): Boolean {
    val id = widget.computer?.elements?.firstOrNull { it in computerElements } ?: widget.source
    val number = (state as? WidgetState.Shown)?.elements?.get(id ?: return false) ?: return false
    return !number.stale && number.element.reading()?.fill != null
}

private fun WidgetView.liveElement(read: (Element) -> Any?): ResolvedElement? =
    (state as? WidgetState.Shown)?.elements?.values?.firstOrNull { read(it.element) != null }

internal fun WidgetView.backdrop(photoFile: String?, clipFile: String?, now: Instant): Backdrop? =
    (backdropOffer(photoFile, clipFile, photoUnavailable = false, now).look as? BackdropLook.Ready)?.backdrop

internal fun WidgetView.backdropOffer(photoFile: String?, clipFile: String?, photoUnavailable: Boolean, now: Instant): BackdropOffer {
    val background = widget.usedBackground?.takeUnless { holdsMedia(now) } ?: return BackdropOffer.Gone
    val url = background.url
    val elements = (state as? WidgetState.Shown)?.elements.orEmpty()
    return when {
        url != null -> BackdropOffer(NamedThing(url), BackdropLook.Ready(Backdrop.Picture(url)))
        widget.kind.showsSeries -> BackdropOffer.Gone
        background.live == Kind.KIND_PHOTO -> liveElement { it.photo }?.takeIf { (it.expiresAt ?: now) > now }?.photoOffer(photoFile, photoUnavailable)
        background.live == Kind.KIND_CLIP -> liveElement { it.clip }?.takeIf { (it.expiresAt ?: now) > now }?.clipOffer(clipFile)
        background.element?.element == MEDIA_ELEMENT -> elements[MEDIA_ELEMENT]?.element?.media?.coverOffer()
        background.element?.element == GAME_ELEMENT -> elements[GAME_ELEMENT]?.element?.game?.artOffer()
        else -> null
    } ?: BackdropOffer.Gone
}

private fun ResolvedElement.photoOffer(file: String?, unavailable: Boolean): BackdropOffer {
    val blur = element.photo?.thumbhash?.takeIf { clipPreview(it) != null }
    val look = when {
        file != null -> BackdropLook.Ready(Backdrop.Picture(file))
        blur != null -> BackdropLook.Ready(Backdrop.Blur(blur), rank = 1)
        unavailable -> BackdropLook.Gone
        else -> BackdropLook.Waiting
    }
    return BackdropOffer(NamedThing(postId), look)
}

private fun ResolvedElement.clipOffer(file: String?): BackdropOffer? =
    element.clip?.let { BackdropOffer(NamedThing(postId), BackdropLook.Ready(Backdrop.Clip(ClipPost(postId, it), file))) }

private fun Game.artOffer(): BackdropOffer? {
    val pictures = listOf(art?.hero, art?.header_, art?.cover)
    val rank = pictures.indexOfFirst { !it.isNullOrEmpty() }
    val named = id.ifEmpty { name }
    return when {
        rank >= 0 -> BackdropOffer(NamedThing(named), BackdropLook.Ready(Backdrop.Picture(pictures[rank].orEmpty()), rank))
        named.isEmpty() -> null
        else -> BackdropOffer(NamedThing(named), BackdropLook.Waiting)
    }
}

internal fun Widget.sampleOffer(): BackdropOffer = sampleBackdrop()?.let { BackdropOffer(NamedThing("sample"), BackdropLook.Ready(it)) } ?: BackdropOffer.Gone

internal fun Widget.sampleBackdrop(): Backdrop? {
    val background = usedBackground ?: return null
    val uri = when {
        background.live == Kind.KIND_PHOTO -> Res.getUri("drawable/demo_photo_cover.png")
        background.live == Kind.KIND_CLIP -> Res.getUri("drawable/demo_video_cover.png")
        background.element?.element == MEDIA_ELEMENT -> Res.getUri("drawable/demo_music_cover.png")
        background.element?.element == GAME_ELEMENT -> Res.getUri("drawable/demo_game_header.png")
        else -> return null
    }
    return Backdrop.Picture(uri)
}
