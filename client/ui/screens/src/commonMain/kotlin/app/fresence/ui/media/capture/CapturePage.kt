package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.fresence.model.MediaKind
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_share
import app.fresence.ui.resources.capture_video
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.photo_source_camera
import app.fresence.ui.resources.posts_photo
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.action_retry as kitRetry

private const val ROOMS_WITHOUT_SCROLL = 4
private val ChosenEdge = 4.dp
private val CellCorner = 14.dp
private val RoomsCorner = 26.dp
private val RoomRowGap = 5.dp
private val RoomPadding = 24.dp

@Immutable
data class CapturePage(val rooms: List<RoomChoice> = emptyList(), val chosen: Any? = null)

@Composable
internal fun ShotPage(
    page: CapturePage,
    shots: CaptureShotsUi,
    geometry: CaptureGeometry,
    ink: CaptureInk,
    actions: CaptureActions,
    picture: @Composable (StripItem, Modifier) -> Unit,
) {
    val chosen = shots.items.firstOrNull { it.id == page.chosen } ?: shots.items.firstOrNull()
    if (chosen != null) Tile(geometry.frame, ink.tile) { ShotFace(chosen, shots.online, picture) }
    val cell: @Composable (StripItem, Dp, Dp) -> Unit = { item, width, height ->
        key(item.id) { ShotCell(item, item.id == chosen?.id, shots.online, ink, actions, picture, Modifier.size(width, height)) }
    }
    if (page.rooms.size > 1) {
        ShotStrip(shots.items, geometry, ink, cell)
        if (page.rooms.size <= ROOMS_WITHOUT_SCROLL) {
            RoomGrid(page.rooms, chosen, geometry, ink, actions)
        } else {
            RoomRows(page.rooms, chosen, geometry.roomsArea, ink, actions)
        }
    } else {
        ShotGrid(shots.items, geometry, ink, cell)
    }
    PageButtons(chosen, geometry, ink, actions)
}

@Composable
private fun BoxScope.ShotFace(item: StripItem, online: Boolean, picture: @Composable (StripItem, Modifier) -> Unit) {
    picture(item, Modifier.fillMaxSize())
    if (item is StripItem.Shot) ShotTrouble(item.shot, online)
}

@Composable
private fun ShotCell(
    item: StripItem,
    chosen: Boolean,
    online: Boolean,
    ink: CaptureInk,
    actions: CaptureActions,
    picture: @Composable (StripItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(CellCorner)
    val label = stringResource(if (item.kind == Kind.KIND_PHOTO) Res.string.posts_photo else Res.string.capture_video)
    val named = Modifier.semantics(mergeDescendants = true) {
        contentDescription = label
        selected = chosen
    }
    Pressable({ actions.select(item) }, modifier.clip(shape).then(named)) {
        ShotFace(item, online, picture)
        if (chosen) Box(Modifier.matchParentSize().border(ChosenEdge, ink.solid, shape))
    }
}

private val StripItem.kind: MediaKind
    get() = when (this) {
        is StripItem.Shot -> shot.kind
        is StripItem.Post -> ref.kind
    }

@Composable
private fun ShotStrip(items: List<StripItem>, geometry: CaptureGeometry, ink: CaptureInk, cell: @Composable (StripItem, Dp, Dp) -> Unit) {
    val first = geometry.stripCell(0)
    Tile(geometry.strip, ink.tile) {
        Row(
            Modifier.fillMaxSize().horizontalScrollWithWheel(rememberScrollState()).padding(first.left - geometry.strip.left),
            horizontalArrangement = Arrangement.spacedBy(geometry.stripCell(1).left - first.right),
        ) {
            items.forEach { cell(it, first.width, first.height) }
        }
    }
}

@Composable
private fun ShotGrid(items: List<StripItem>, geometry: CaptureGeometry, ink: CaptureInk, cell: @Composable (StripItem, Dp, Dp) -> Unit) {
    val area = DpRect(geometry.strip.left, geometry.strip.top, geometry.strip.right, geometry.roomsArea.bottom)
    val first = geometry.gridCell(0)
    val across = geometry.gridCell(1).left - first.right
    val down = geometry.gridCell(GRID_COLUMNS).top - first.bottom
    Tile(area, ink.tile) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(first.left - area.left),
            verticalArrangement = Arrangement.spacedBy(down),
        ) {
            items.chunked(GRID_COLUMNS).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(across)) {
                    row.forEach { cell(it, first.width, first.height) }
                }
            }
        }
    }
}

@Composable
private fun RoomGrid(rooms: List<RoomChoice>, chosen: StripItem?, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    rooms.forEachIndexed { index, room ->
        val box = geometry.roomPill(index)
        val joined = chosen != null && room.id in chosen.rooms
        Tile(
            box,
            if (joined) ink.solid else ink.tile,
            Modifier.semantics { selected = joined },
            corner = box.height / 2,
            onClick = { if (chosen != null && room.ready) actions.toggleRoom(chosen, room.id) },
        ) {
            RoomName(room.name, joined, ink, Modifier.padding(horizontal = 12.dp))
        }
    }
}

@Composable
private fun RoomRows(rooms: List<RoomChoice>, chosen: StripItem?, area: DpRect, ink: CaptureInk, actions: CaptureActions) {
    val height = (area.height - RoomRowGap) / 2
    Column(
        Modifier.at(area).clip(RoundedCornerShape(RoomsCorner)).horizontalScrollWithWheel(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(RoomRowGap),
    ) {
        rooms.chunked((rooms.size + 1) / 2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { room ->
                    val joined = chosen != null && room.id in chosen.rooms
                    Pressable(
                        { if (chosen != null && room.ready) actions.toggleRoom(chosen, room.id) },
                        Modifier.height(height).clip(CircleShape).background(if (joined) ink.solid else ink.tile).semantics { selected = joined },
                    ) {
                        RoomName(room.name, joined, ink, Modifier.align(Alignment.Center).padding(horizontal = RoomPadding))
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomName(name: String, joined: Boolean, ink: CaptureInk, modifier: Modifier = Modifier) {
    val tint = if (joined) ink.onSolid else ink.ink
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (joined) Symbol("check", size = 18.dp, tint = tint)
        Text(name, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PageButtons(chosen: StripItem?, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    val danger = MaterialTheme.colorScheme.error
    val failed = (chosen as? StripItem.Shot)?.shot?.takeIf { it.phase is ShotPhase.Failed }
    val dimmed = Modifier.dimmedWhen(chosen == null)
    Tile(geometry.left, ink.tile, onClick = { chosen?.let(actions.delete) }) {
        Box(dimmed) { Face("delete", stringResource(Res.string.clip_delete), danger) }
    }
    Tile(geometry.shutter, ink.fill, corner = ShutterCorner, onClick = actions.camera) {
        Face("photo_camera", stringResource(Res.string.photo_source_camera), ink.ink)
    }
    Tile(geometry.right, ink.tile, onClick = { if (failed != null) actions.retry(failed.key) else chosen?.let(actions.share) }) {
        Box(dimmed) {
            if (failed != null) {
                Face("refresh", stringResource(KitRes.string.kitRetry), ink.ink)
            } else {
                Face("share", stringResource(Res.string.action_share), ink.ink)
            }
        }
    }
}
