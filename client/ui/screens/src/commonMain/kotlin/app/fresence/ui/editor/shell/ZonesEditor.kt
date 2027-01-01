package app.fresence.ui.editor.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.editor.EditorBarHeight
import app.fresence.ui.editor.EditorPadding
import app.fresence.ui.editor.EditorPane
import app.fresence.ui.editor.EditorSelection
import app.fresence.ui.editor.GallerySection
import app.fresence.ui.editor.PaneBarTop
import app.fresence.ui.editor.PaneClose
import app.fresence.ui.editor.PaneFace
import app.fresence.ui.editor.PaneRows
import app.fresence.ui.editor.SheetAnchors
import app.fresence.ui.editor.SheetContent
import app.fresence.ui.editor.SheetLayout
import app.fresence.ui.editor.SheetPage
import app.fresence.ui.editor.SheetPicture
import app.fresence.ui.editor.TopSlot
import app.fresence.ui.editor.UseMainButton
import app.fresence.ui.editor.editorWidth
import app.fresence.ui.editor.rememberThumbnailQueue
import app.fresence.ui.editor.sets.panelSetCells
import app.fresence.ui.editor.sets.setRows
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.OwnTileRemoval
import app.fresence.ui.factory.TileLanding
import app.fresence.ui.factory.TileVersions
import app.fresence.ui.factory.TileWaitState
import app.fresence.ui.factory.newTile
import app.fresence.ui.factory.ownTile
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_versions
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Disclosed
import org.jetbrains.compose.resources.stringResource

private val CardTop = 72.dp
private val PanelGap = 24.dp
private val NoSheet = SheetLayout(shown = true, height = 0f, pan = 0f)
private val NoAnchors = SheetAnchors(0f, 0f, 0f, 0f)

@Composable
internal fun ZonesEditor(work: EditorWork, layoutClass: LayoutClass, panel: Dp) {
    val stage = work.stage
    val drag = work.drag
    val selection = work.selection
    val index = work.index
    val content = SheetContent(index == null, work.kind, index, index?.let(work.widgets::get))
    val live = !drag.dragging && !work.frame.previewing
    val picture = SheetPicture(work.chosenPlace, work.tileChosen, NoSheet, content, work.editing)
    val last = stage.seen.takeUnless { live } ?: picture
    SideEffect {
        stage.shift.offset = 0f
        stage.shift.peek = 0f
        stage.composed(picture, work.frame.previewing, live, docked = false, restsOn = NoAnchors.takeIf { drag.hold == null })
    }
    BackHandler(index != null || selection.cell != null || selection.pending != null) { selection.select(null) }
    BackHandler(work.galleryOpen, onBack = selection::closeGallery)
    CarryBack(work)
    val places = work.frame.places ?: remember { PanelPlaces() }
    if (places.setsAsked) {
        SideEffect {
            selection.select(null)
            places.showSets()
        }
    }
    val view = panelView(last.content.widget?.id, places.tab)
    val queue = rememberThumbnailQueue(work.arrival.packs, view)
    val editing = if (live) work.editing else last.editing.inert()
    val items = rememberPanelItems(work, last.content, editing, galleryShown = view == PanelView.Tab(PanelTab.TILES), queue, pane = true)
    val sections = items.gallery?.sections().orEmpty()
    val section = places.section.takeIf { it in sections } ?: sections.firstOrNull()
    val waits = work.frame.ask?.state?.waits
    val tiles = work.env.tiles?.card?.tiles
    waits?.let { ShowsNewTile(it, selection, places) }
    EditorRoot(work, items.samples) {
        val width = editorWidth(layoutClass)
        val sides = zoneSides(panel, maxOf(width, AskFieldMaxWidth))
        val journal = openJournal(work, places, sides.edge)
        CardMiddle(work, width, Modifier.besideJournal(journal).padding(start = sides.edge, end = sides.edge + sides.gap + panel))
        journal?.let { JournalBeside(it) }
        val list = remember(places, view, section) { places.list(view, section) }
        ZonesPanel(
            work,
            items,
            view,
            list,
            places,
            PanelSections(sections, section) { places.section = it },
            journal,
            Modifier.align(Alignment.TopEnd).besideJournal(journal).padding(end = sides.edge).width(panel),
        )
        if (waits != null) TileLanding(waits, Modifier.fillMaxSize())
    }
}

@Composable
private fun CardMiddle(work: EditorWork, width: Dp, modifier: Modifier = Modifier) =
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        work.frame.top?.let { Box(Modifier.padding(top = PaneBarTop)) { TopSlot(work.arrival.bar) { it(true) } } }
        val choosing = remember { AskChoosing() }
        val back by choosing.cardBack()
        CardColumn(work, width, Modifier.weight(1f).graphicsLayer { alpha = back }) { CardZone(work) }
        work.frame.ask?.let { AskField(it, work, choosing, Modifier.widthIn(max = AskFieldMaxWidth)) }
    }

/** A new tile is born in the ask field and lands in the own tiles, so the panel turns to them, once a tile. */
@Composable
private fun ShowsNewTile(waits: TileWaitState, selection: EditorSelection, places: PanelPlaces) {
    val wait by waits.wait.collectAsStateWithLifecycle()
    val tile = wait.newTile
    LaunchedEffect(tile, places) {
        if (tile == null || tile == waits.slots.turnedTo) return@LaunchedEffect
        waits.slots.turnedTo = tile
        selection.select(null)
        places.tab = PanelTab.TILES
        places.section = GallerySection.YOURS
        places.list(PanelView.Tab(PanelTab.TILES), GallerySection.YOURS).scrollToItem(0)
    }
}

@Composable
private fun CardZone(work: EditorWork) = Column(
    Modifier.fillMaxHeight().verticalScroll(work.place.scroll, enabled = !work.drag.dragging).gridsPlaced(work.place),
) {
    val frame = work.frame
    Spacer(Modifier.height(CardTop - PaneBarTop - EditorBarHeight))
    frame.header?.let { Box(Modifier.padding(horizontal = EditorPadding)) { it() } }
    AskedGrids(work) {
        Disclosed(frame.onUseMain.takeIf { offersMainCard(frame) }, Modifier.align(Alignment.CenterHorizontally), gap = BelowGridsGap) {
            UseMainButton(it)
        }
    }
}

private class ZoneSides(val edge: Dp, val gap: Dp)

@Composable
private fun zoneSides(panel: Dp, middle: Dp): ZoneSides {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val free = (window - panel - middle).coerceAtLeast(0.dp)
    val gap = minOf(free, PanelGap)
    return ZoneSides((free - gap) / 2, gap)
}

private class PanelSections(val all: List<GallerySection>, val chosen: GallerySection?, val choose: (GallerySection) -> Unit)

@Composable
private fun ZonesPanel(
    work: EditorWork,
    items: EditorPanelItems,
    view: PanelView,
    list: LazyListState,
    places: PanelPlaces,
    sections: PanelSections,
    journal: OpenJournal?,
    modifier: Modifier = Modifier,
) {
    val sets = work.frame.sets
    val onSets = view == PanelView.Tab(PanelTab.SETS)
    val standing = standsIn(work.frame.ask)
    val freeing = standing && onSets && work.frame.ask?.cardsFull == true
    val cells = sets?.takeIf { onSets }?.let { panelSetCells(it, work.env.platform.builtinSources, freeing) }.orEmpty()
    val selection = work.selection
    val tiles = view == PanelView.Tab(PanelTab.TILES)
    val versions = shownVersions(work, view)
    val head = paneHead(view, items, versions, selection)
    val shownList = if (versions == null) list else remember(view) { LazyListState() }
    var placed by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val gallery = placed.takeIf { tiles }
    SideEffect { work.stage.galleryPane = gallery }
    val face = journal?.faceInPanel() ?: PaneFace(
        head.title,
        view to (versions != null),
        shownList,
        head.close,
        PaneRows { if (onSets) setRows(cells) else tileRows(view, items, versions, sections.chosen) },
        head = { if (tiles) SectionSwitch(sections.all, sections.chosen, sections.choose) },
        foot = { if (view is PanelView.Tile && versions == null) TileRemoval(work) },
    )
    EditorPane(
        face,
        modifier.onPlaced { placed = it },
        work.frame.undo.pill,
        work.frame.undo.take,
        tabs = { PanelTabs(places.tab, sets != null) { places.tab = it } },
        live = !standing || freeing,
    )
}

private fun LazyListScope.tileRows(view: PanelView, items: EditorPanelItems, versions: ShownVersions?, section: GallerySection?) {
    if (view is PanelView.Tile) versionsOr(versions) { with(items) { tile() } } else with(items) { gallery(section) }
}

internal fun LazyListScope.versionsOr(versions: ShownVersions?, onFirstRow: (Int) -> Unit = {}, shown: LazyListScope.() -> Unit) {
    if (versions != null) item { TileVersions(versions.own, versions.tile, onFirstRow = onFirstRow) } else shown()
}

@Composable
internal fun TileRemoval(work: EditorWork) {
    val widget = work.index?.let(work.widgets::get) ?: return
    work.env.tiles?.takeIf { it.field != null }?.let { OwnTileRemoval(it, widget) }
}

internal class ShownVersions(val own: EditorTiles, val tile: String, val close: () -> Unit)

internal class PaneHead(val title: String?, val close: (() -> Unit)?)

@Composable
internal fun paneHead(view: PanelView, items: EditorPanelItems, versions: ShownVersions?, selection: EditorSelection): PaneHead {
    if (view !is PanelView.Tile) return PaneHead(null, null)
    if (versions != null) return PaneHead(stringResource(Res.string.tile_versions), versions.close)
    return PaneHead(items.title) { selection.select(null) }
}

@Composable
internal fun sheetPage(work: EditorWork, content: SheetContent, items: EditorPanelItems, room: Dp): SheetPage {
    val widget = content.widget.takeUnless { content.gallery }
    val view = panelView(widget?.id, PanelTab.TILES)
    val versions = shownVersions(work, view)
    val selection by rememberUpdatedState(work.selection)
    val head = paneHead(view, items, versions, selection)
    val close = head.close ?: { selection.select(null) }
    val pinned: (@Composable () -> Unit)? = head.title.takeIf { versions != null }?.let { title -> { PageHead(title, close) } }
    val firstRow = remember(versions?.tile) { mutableStateOf<Int?>(null) }
    val rows: LazyListScope.() -> Unit = {
        versionsOr(versions, { firstRow.value = it }) {
            with(items) { sheet(room) }
            if (widget?.ownTile != null && work.env.tiles?.field != null) item { TileRemoval(work) }
        }
    }
    return SheetPage(head.title ?: items.title, close, rows, pinned, versions?.let { { firstRow.value } })
}

@Composable
private fun PageHead(title: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        PaneClose(close)
    }
}

@Composable
internal fun shownVersions(work: EditorWork, view: PanelView): ShownVersions? {
    val own = work.env.tiles ?: return null
    val field = own.field ?: return null
    val chosen = (view as? PanelView.Tile)?.id
    SideEffect { if (field.versionsOf != null && field.versionsOf != chosen) field.versionsOf = null }
    val open = chosen != null && field.versionsOf == chosen
    val close = { field.versionsOf = null }
    BackHandler(open, onBack = close)
    val tile = work.index?.let { work.widgets[it].ownTile }
    return if (open && tile != null) ShownVersions(own, tile, close) else null
}
