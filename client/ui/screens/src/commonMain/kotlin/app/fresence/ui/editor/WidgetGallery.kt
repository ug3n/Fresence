package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.size
import app.fresence.card.geometry.span
import app.fresence.card.tile.RoundedTile
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.sourceName
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.ui.factory.CaptionGap
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.OfferActions
import app.fresence.ui.factory.OfferCaption
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.factory.TileSlot
import app.fresence.ui.factory.tileSlot
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_own_values
import app.fresence.ui.resources.editor_scripts
import app.fresence.ui.resources.editor_values
import app.fresence.ui.resources.example_note_text
import app.fresence.ui.resources.integrations_connect_named
import app.fresence.ui.settings.providerName
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.now
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FlightOrigin
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Element
import fresence.content.v1.Layout
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.Widget as WireWidget

private val GalleryCell = 100.dp
private val PhoneCell = 80.dp
private val RowGap = 12.dp
private val GalleryPadding = 12.dp
private val GroupInset = 10.dp
internal val PaneGroupInset = 16.dp
private val GroupGap = 8.dp
internal val GroupShape = RoundedCornerShape(24.dp)
internal const val OFFER_TILE_TAG = "offer_tile"
private const val OWN_ICON = "tune"
private const val MADE_ICON = "design_services"
private const val SCRIPTS_ICON = "terminal"
private const val LOCKED_ALPHA = 0.38f

class GallerySamples internal constructor(val note: String, internal val elements: SampleElements)

@Composable
fun rememberGallerySamples(gallery: Gallery): GallerySamples {
    val clock = LocalNow.current
    val openedAt = remember { clock.value }
    val note = stringResource(Res.string.example_note_text)
    return remember(gallery.examples, gallery.pushed, note, openedAt) {
        val elements = gallery.examples.fold(sampleElements(openedAt)) { acc, e ->
            acc.withElement(Element(id = e.previewId, value_ = e.sample(note)), openedAt)
        }
        GallerySamples(note, elements.withPushed(gallery.pushed.associate { it.name to it.value }, gallery.pushed.firstOrNull()?.device, openedAt))
    }
}

class KeyAccess(val held: Set<String>, val onConnect: () -> Unit)

/** What the gallery page shows: its offers with their samples, and the tiles the user made. */
class ShownGallery internal constructor(
    val gallery: Gallery,
    val samples: GallerySamples,
    val lift: TileLift?,
    val cardCell: Dp?,
    val yours: YourTiles?,
    internal val queue: ThumbnailQueue?,
    internal val section: GallerySection? = null,
) {
    constructor(gallery: Gallery, samples: GallerySamples) : this(gallery, samples, null, null, null, null)

    internal fun narrowed(to: GallerySection?) = ShownGallery(gallery, samples, lift, cardCell, yours, queue, to)

    internal fun sections(): List<GallerySection> = GallerySection.entries.filter {
        when (it) {
            GallerySection.YOURS -> yours != null
            GallerySection.OWN -> gallery.values.isNotEmpty() || gallery.examples.isNotEmpty()
            GallerySection.SCRIPTS -> gallery.pushed.isNotEmpty()
            else -> !gallery.groups[it.group].isNullOrEmpty()
        }
    }
}

internal enum class GallerySection(val icon: String, val label: StringResource, val group: GalleryGroup? = null) {
    YOURS(MADE_ICON, Res.string.editor_values),
    SYSTEM(GalleryGroup.SYSTEM),
    ACTIVITY(GalleryGroup.ACTIVITY),
    TIME(GalleryGroup.TIME),
    PHOTO(GalleryGroup.PHOTO),
    OWN(OWN_ICON, Res.string.editor_own_values),
    SCRIPTS(SCRIPTS_ICON, Res.string.editor_scripts),
    ;

    constructor(group: GalleryGroup) : this(group.icon, group.label, group)

    val key: String get() = group?.name ?: name.lowercase()
}

private class Offer(
    val widget: WireWidget,
    val title: String,
    val actions: OfferActions? = null,
    val connect: String? = null,
    val shape: ValueShape = ValueShape.FILL,
    val liftable: Boolean = true,
    val name: String = title,
    val slot: TileSlot? = null,
    val onPick: (TileDrop?) -> Unit,
) {
    val captioned: Boolean get() = title.isNotEmpty() || actions != null
}

class TileLift(
    val start: (widget: WireWidget, shape: ValueShape, from: FlightOrigin, at: Offset, by: PointerId, commit: (TileDrop) -> Unit) -> Unit,
    val held: (slot: String) -> Boolean = { false },
    val onCard: (slot: String) -> Boolean? = { null },
)

private const val REFILL_FROM_SCALE = 0.8f

@Stable
internal class OfferRefill {
    private val grown = Animatable(0f)

    var dropped by mutableStateOf(false)
        private set

    fun shown(lifted: Boolean): Float = if (lifted || dropped) grown.value else 1f

    fun drop() {
        dropped = true
    }

    suspend fun follow(lifted: Boolean, onCard: () -> Boolean?) {
        when {
            lifted -> {
                dropped = false
                snapshotFlow(onCard).filterNotNull().distinctUntilChanged().collectLatest { on ->
                    grown.animateTo(if (on) 1f else 0f, if (on) Motion.tileArrive else Motion.swapOut)
                }
            }
            dropped -> {
                grown.animateTo(1f, Motion.tileArrive)
                dropped = false
            }
            else -> grown.snapTo(0f)
        }
    }
}

private fun Modifier.refilled(refill: OfferRefill, lifted: Boolean) = graphicsLayer {
    val shown = refill.shown(lifted)
    alpha = shown.coerceIn(0f, 1f)
    scaleX = lerp(REFILL_FROM_SCALE, 1f, shown)
    scaleY = scaleX
}

@Composable
private fun Modifier.lifting(offer: Offer, slot: String, onDrop: () -> Unit, lift: TileLift?, desktop: Boolean): Modifier {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latest by rememberUpdatedState(offer)
    val dropped by rememberUpdatedState(onDrop)
    val slotNow by rememberUpdatedState(slot)
    val carried by remember(lift) { derivedStateOf { lift?.held(slotNow) == true } }
    if (lift == null || offer.connect != null || !offer.liftable) return this
    fun start(at: Offset, by: PointerId) {
        val c = coords[0] ?: return
        lift.start(latest.widget.copy(id = slotNow), latest.shape, {
            c.takeIf { it.isAttached }?.laidInWindow()
        }, c.localToWindow(at), by) { drop ->
            latest.onPick(drop)
            dropped()
        }
    }
    return onPlaced { coords[0] = it }.gestureOwner(
        key = lift to carried,
        mouseSlop = true,
        liftOnHold = { !desktop },
        handlers = GestureHandlers(onDragStart = { start(it.position, it.pointer) }),
    )
}

private fun GalleryEntry.looks(): List<GalleryEntry> {
    val others = if (kind == WidgetKind.BATTERY) {
        preferredSizes(kind, null).filter { offers(kind, null, null, it) }.map { TileVariant(null, it, source) }
    } else {
        formsOffered(kind, source, builtinShape(source)).mapNotNull { form ->
            if (form == variant.form) return@mapNotNull variant
            preferredSizes(kind, form, source).filter { offers(kind, form, source, it) }.minByOrNull { it.cols * it.rows }
                ?.let { TileVariant(form, it, source) }
        }
    }
    return (listOf(variant) + others.filter { it.form != variant.form || it.size != variant.size }).map { copy(variant = it) }
}

private fun WireWidget.sized(variant: TileVariant) =
    copy(forms = listOfNotNull(variant.form), place = WirePlace(col = 0, row = 0, cols = variant.size.cols, rows = variant.size.rows))
        .withComputerParts(variant.size.cols)

@Suppress("ktlint:standard:max-line-length")
fun LazyListScope.widgetGallery(
    desktop: Boolean,
    inPane: Boolean,
    layout: Layout,
    shown: ShownGallery,
    onPick: (kind: WidgetKind, source: String?, label: String?, variant: TileVariant, at: TileDrop?) -> Unit,
    onPickPushed: (PushedEntry, at: TileDrop?) -> Unit,
    onCreate: (name: String, icon: String, example: OwnExample, variant: TileVariant, at: TileDrop?) -> Unit,
    onDeleteValue: (id: String) -> Unit,
    keys: KeyAccess? = null,
) {
    val gallery = shown.gallery

    @Composable
    fun GalleryEntry.offer(title: String, label: String? = null, actions: OfferActions? = null): Offer? {
        val lacking = lockedBy(keys?.held)
        return Offer(
            newTile(kind, source, builtinShape(source), label)?.sized(variant) ?: return null,
            title,
            actions,
            lacking,
            builtinShape(source),
        ) { at -> if (lacking != null) keys?.onConnect?.invoke() else onPick(kind, source, label, variant, at) }
    }

    @Composable
    fun OwnExample.offer(): Offer? {
        val label = stringResource(name)
        val tile = newTile(WidgetKind.MEASURE, previewId, label = label)?.copy(icon = icon) ?: return null
        val widget = if (kind == ValueKind.DATE) tile.copy(label = "", measure = exampleDate(now(), LocalZone.current)) else tile
        return Offer(widget.sized(variant), stringResource(kind.label), shape = shape) {
            onCreate(label, icon, this, variant, it)
        }
    }

    @Composable
    fun PushedEntry.offer(): Offer? {
        val tile = newTile(entry.kind, entry.source, shape, name, device)?.sized(entry.variant) ?: return null
        return Offer(tile, title = "", name = name, shape = shape) { onPickPushed(this, it) }
    }

    fun List<GalleryEntry>.arranged(): List<GalleryEntry> =
        if (inPane) zip(withFullRows(map { it.kind to it.variant })) { entry, variant -> entry.copy(variant = variant) } else this

    fun List<PushedEntry>.arrangedScripts() = zip(map { it.entry }.arranged()) { script, entry -> script.copy(entry = entry) }

    @Composable
    fun Group(title: String, icon: String, offers: List<Offer>, lead: List<LeadCell> = emptyList()) =
        OfferGrid(title.takeIf { shown.section == null }, icon, offers, shown.samples, shown.lift, desktop, inPane, shown.cardCell, lead, shown.queue)

    shown.yours?.let { yours ->
        section(shown, GallerySection.YOURS) {
            Group(stringResource(Res.string.editor_values), MADE_ICON, yours.offers(), yours.lead())
        }
    }
    GalleryGroup.entries.forEach { group ->
        section(shown, GallerySection.entries.first { it.group == group }) {
            val looks = remember(gallery, inPane) { gallery.groups[group].orEmpty().flatMap { it.looks() }.arranged() }
            val entries = looks.mapIndexedNotNull { i, look ->
                val title = look.source?.let { s -> sourceName(s) } ?: stringResource(look.kind.galleryLabel)
                val another = i > 0 && looks[i - 1].let { it.kind == look.kind && it.source == look.source }
                val caption = look.variant.form?.takeIf { another }?.let { stringResource(it.label) } ?: title
                look.offer(caption, label = title.takeIf { look.kind.fallbackIcon != null })
            }
            Group(stringResource(group.label), group.icon, entries)
        }
    }
    section(shown, GallerySection.OWN) {
        val arranged = remember(gallery, inPane) {
            (gallery.values.map { it.entry } + gallery.examples.map { GalleryEntry(WidgetKind.MEASURE, null, it.variant) }).arranged()
        }
        val values = gallery.values.zip(arranged).mapNotNull { (value, entry) ->
            val name = layout.valueName(value.id)
            entry.offer(name ?: sourceName(value.id), label = name, actions = OfferActions({ onDeleteValue(value.id) }))
        }
        val examples = gallery.examples.zip(arranged.drop(gallery.values.size)) { example, entry -> example.copy(variant = entry.variant) }
        Group(stringResource(Res.string.editor_own_values), OWN_ICON, values + examples.mapNotNull { it.offer() })
    }
    section(shown, GallerySection.SCRIPTS) {
        val scripts = remember(gallery, inPane) { gallery.pushed.arrangedScripts() }.mapNotNull { it.offer() }
        Group(stringResource(Res.string.editor_scripts), SCRIPTS_ICON, scripts)
    }
}

private fun LazyListScope.section(shown: ShownGallery, of: GallerySection, content: @Composable () -> Unit) {
    if (shown.section == null || shown.section == of) item(of.key) { content() }
}

private fun MadeTile.variant() = TileVariant(null, GridSize(look.size.cols, look.size.rows), TILE_PREFIX + look.tile)

private fun YourTiles.offers(): List<Offer> = made.mapNotNull { one ->
    val tile = newTile(WidgetKind.SCENE, TILE_PREFIX + one.look.tile)?.sized(one.variant()) ?: return@mapNotNull null
    val actions =
        OfferActions(onRemove = { own.card.askToRemove(one.look.tile, one.name) }, onOpen = { own.open(one.look.tile) }.takeIf { own is EditorTiles.OnPage })
    val slot = slots?.let { TileSlot(it, one.look.tile, drawn = MadeTileSize in one.drawings) }
    Offer(tile, one.name, actions, liftable = one.ref != null, slot = slot) { at ->
        if (at == null) onAdd(one) else onPlace(one, at)
    }
}

@Composable
private fun OfferGrid(
    title: String?,
    icon: String,
    offers: List<Offer>,
    samples: GallerySamples,
    lift: TileLift?,
    desktop: Boolean,
    inPane: Boolean,
    cardCell: Dp?,
    lead: List<LeadCell> = emptyList(),
    queue: ThumbnailQueue? = null,
) {
    if (offers.isEmpty() && lead.isEmpty()) return
    val sizes = lead.map { GridSize(2, 2) } + offers.map { it.widget.gridPlace.size }
    val line = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() } + CaptionGap
    val caption = if (lead.isNotEmpty() || offers.any { it.captioned }) line else 0.dp
    val around = if (inPane) {
        Modifier.padding(horizontal = PaneGroupInset, vertical = GroupGap)
    } else {
        Modifier.padding(horizontal = GalleryPadding, vertical = GroupGap / 2)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().then(around), contentAlignment = Alignment.TopCenter) {
        val inner = if (inPane) maxWidth else maxWidth - GroupInset * 2
        val columns = if (inPane) GRID_COLUMNS else maxOf(GRID_COLUMNS, ((inner + TileGap) / (GalleryCell + TileGap)).toInt())
        val cell = (inner - TileGap * (columns - 1)) / columns
        val places = remember(sizes, columns) { pack(sizes, columns) }
        val track = cell + caption + RowGap
        val plate = if (inPane) {
            Modifier
        } else {
            Modifier.clip(GroupShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = GroupInset, end = GroupInset, top = 12.dp, bottom = GroupInset)
        }
        Column(plate.width(span(columns, cell))) {
            title?.let { GroupTitle(it, icon) }
            Box(Modifier.fillMaxWidth().height(track * places.maxOf { it.row + it.rows } - RowGap)) {
                lead.zip(places).forEach { (one, place) ->
                    key(one.key) {
                        val room = DpSize(span(place.cols, cell), track * place.rows - RowGap - caption)
                        one.draw(
                            room,
                            cornerAt(min(room.width, room.height), span(MadeTileSize.cols, cardCell ?: PhoneCell)),
                            Modifier.movingTo(DpOffset((cell + TileGap) * place.col, track * place.row)),
                        )
                    }
                }
                offers.zip(places.takeLast(offers.size)).forEach { (offer, place) ->
                    key(offer.widget.kind, offer.widget.scene?.ref?.element, offer.widget.forms, offer.widget.gridPlace.size, offer.name) {
                        OfferCell(
                            offer,
                            samples,
                            DpSize(span(place.cols, cell), track * place.rows - RowGap - caption),
                            cardCell ?: PhoneCell,
                            Modifier.movingTo(DpOffset((cell + TileGap) * place.col, track * place.row)),
                            lift,
                            desktop,
                            queue,
                        )
                    }
                }
            }
        }
    }
}

/** A cell that other cells push out of its place glides to the next one. */
@Composable
private fun Modifier.movingTo(place: DpOffset): Modifier {
    val at by animateValueAsState(place, DpOffset.VectorConverter, Motion.disclose(DpOffset.VisibilityThreshold))
    return offset { IntOffset(at.x.roundToPx(), at.y.roundToPx()) }
}

@Composable
private fun ConnectPill(provider: String, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol("lock", size = 14.dp, tint = MaterialTheme.colorScheme.onSurface)
        Text(
            stringResource(Res.string.integrations_connect_named, provider),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun GroupTitle(title: String, icon: String) {
    Row(Modifier.padding(start = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, size = 18.dp, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun OfferCell(
    offer: Offer,
    samples: GallerySamples,
    tile: DpSize,
    cardCell: Dp,
    modifier: Modifier,
    lift: TileLift?,
    desktop: Boolean,
    queue: ThumbnailQueue?,
) {
    val now = now()
    val view = remember(offer.widget, samples, now) { samples.elements.thumbnail(offer.widget, now) }
    val turn = remember(queue) { queue?.turn() }
    val drawn by remember(queue) { derivedStateOf { queue == null || turn == null || queue.reached(turn) } }
    val arrives = remember { !drawn }
    val touches = remember { MutableInteractionSource() }
    var slot by remember { mutableStateOf(newTileId()) }
    val lifted = lift?.held(slot) == true
    val refill = remember { OfferRefill() }
    LaunchedEffect(lifted, refill.dropped) { refill.follow(lifted) { lift?.onCard(slot) } }
    val retake = {
        refill.drop()
        slot = newTileId()
    }
    val cursor = if (desktop) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier
    Column(modifier.then(cursor).clickable(touches, indication = null) { offer.onPick(null) }) {
        Box(Modifier.lifting(offer, slot, retake, lift, desktop), contentAlignment = Alignment.Center) {
            val offered = if (offer.connect == null) 1f else LOCKED_ALPHA
            val corner = cornerAt(thumbnailSize(view, tile, cardCell).width, naturalSize(view, cardCell).width)
            val landed = Modifier.testTag("$OFFER_TILE_TAG:${offer.name}")
                .tileSlot(offer.slot, corner) { TileThumbnail(view, tile, RoundedTile, cell = cardCell) }
            Box(landed.refilled(refill, lifted).fadedAlpha(offered)) {
                if (drawn) {
                    Box(Modifier.fadesIn(arrives)) {
                        TileThumbnail(view, tile, RoundedTile, touches = touches.takeUnless { desktop }, cell = cardCell)
                    }
                } else {
                    Spacer(Modifier.size(thumbnailSize(view, tile, cardCell)))
                }
            }
            offer.connect?.let { ConnectPill(providerName(it), Modifier.padding(horizontal = 4.dp)) }
        }
        if (offer.captioned) OfferCaption(offer.title, tile.width, offer.actions)
    }
}

/** A thumbnail is drawn at its size on the card and scaled down or up, its corners with it. */
private fun cornerAt(shown: Dp, natural: Dp) = RoundedTileRadius * (shown / natural)

internal fun SampleElements.thumbnail(widget: WireWidget, now: Instant): WidgetView {
    val view = editorTileView(widget, this, now)
    val bare = when (widget.kind) {
        WidgetKind.PHOTOS -> (view.state as? WidgetState.Shown)?.elements.isNullOrEmpty()
        WidgetKind.IMAGE -> widget.image?.url.isNullOrEmpty()
        else -> view.state == WidgetState.Absent
    }
    return if (bare) previewTile(widget.withSamplePicture(), this, now) else view
}

private fun naturalSize(view: WidgetView, cell: Dp): DpSize {
    val place = view.widget.place ?: WirePlace()
    return DpSize(span(place.cols, cell), span(place.rows, cell))
}

private fun thumbnailSize(view: WidgetView, box: DpSize, cell: Dp): DpSize =
    naturalSize(view, cell).let { it * minOf(box.width / it.width, box.height / it.height) }

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun TileThumbnail(
    view: WidgetView,
    box: DpSize,
    outline: Shape,
    sampleBackdrop: Boolean = false,
    touches: MutableInteractionSource? = null,
    cell: Dp = PhoneCell,
) {
    Box(Modifier.size(thumbnailSize(view, box, cell))) {
        WidgetTile(
            view,
            photoFile = null,
            clipFile = null,
            dimmed = false,
            Modifier.scaledToFill(naturalSize(view, cell)).clip(outline)
                .then(if (touches != null) Modifier.indication(touches, LocalIndication.current) else Modifier),
            sampleBackdrop = sampleBackdrop,
        )
    }
}

private fun Modifier.scaledToFill(natural: DpSize) = layout { measurable, constraints ->
    val placeable = measurable.measure(Constraints.fixed(natural.width.roundToPx(), natural.height.roundToPx()))
    layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = constraints.maxWidth / placeable.width.toFloat()
            scaleY = constraints.maxHeight / placeable.height.toFloat()
        }
    }
}
