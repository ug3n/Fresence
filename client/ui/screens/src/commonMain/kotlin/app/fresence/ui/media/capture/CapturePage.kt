package app.fresence.ui.media.capture

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.fresence.model.MediaKind
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_video
import app.fresence.ui.resources.posts_photo
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.stringResource

private const val ROOMS_WITHOUT_SCROLL = 3
private val ChosenEdge = 4.dp
private val CellCorner = 14.dp
private val RoomPadding = 24.dp
private val CheckSize = 18.dp
private val CheckPlace = 26.dp

typealias ShotPlayer = @Composable (item: StripItem, watched: Boolean, modifier: Modifier) -> Unit

@Immutable
data class CapturePage(val rooms: List<RoomChoice> = emptyList(), val chosen: Any? = null, val player: ShotPlayer = { _, _, _ -> })

@Composable
internal fun BoxScope.ShotPage(
    scene: CaptureScene,
    page: CapturePage,
    held: List<HeldShot>,
    chosen: StripItem?,
    online: Boolean,
    picture: @Composable (StripItem, Modifier) -> Unit,
) {
    val cell: @Composable (HeldShot, () -> DpRect) -> Unit = { shot, place ->
        ShotCell(scene, shot, shot.item.id == chosen?.id, online, picture, Modifier.at(place))
    }
    Shown({ scene.phase.page }, Modifier.matchParentSize()) {
        Box(Modifier.matchParentSize()) {
            if (page.rooms.size > 1) {
                ShotStrip(scene, held, cell)
                if (page.rooms.size <= ROOMS_WITHOUT_SCROLL) RoomColumns(scene, page.rooms, chosen) else RoomRow(scene, page.rooms, chosen)
            } else {
                ShotGrid(scene, held, cell)
            }
        }
    }
}

@Composable
private fun ShotCell(
    scene: CaptureScene,
    held: HeldShot,
    chosen: Boolean,
    online: Boolean,
    picture: @Composable (StripItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(CellCorner)
    val item = held.item
    val edge by shownWhen(chosen)
    val label = stringResource(if (item.kind == Kind.KIND_PHOTO) Res.string.posts_photo else Res.string.capture_video)
    val named = Modifier.semantics(mergeDescendants = true) {
        contentDescription = label
        selected = chosen
    }
    val open = scene.looking && !held.leaving
    Pressable({ scene.actions.select(item) }, modifier.fade { held.presence.value }.clip(shape).then(named), enabled = open) {
        ShotFace(item, picture, online, { shape })
        Shown({ edge }, Modifier.matchParentSize()) { Box(Modifier.matchParentSize().border(ChosenEdge, scene.ink.solid, shape)) }
    }
}

internal val StripItem.kind: MediaKind
    get() = when (this) {
        is StripItem.Shot -> shot.kind
        is StripItem.Post -> ref.kind
    }

@Composable
private fun ShotCells(held: List<HeldShot>, area: DpRect, cellAt: (Int) -> DpRect, cell: @Composable (HeldShot, () -> DpRect) -> Unit) {
    held.forEach { shot ->
        key(shot) {
            val rank by movedTo(shot.rank.toFloat())
            cell(shot) {
                val before = rank.toInt()
                val place = lerp(cellAt(before), cellAt(before + 1), rank - before)
                DpRect(place.left - area.left, place.top - area.top, place.right - area.left, place.bottom - area.top)
            }
        }
    }
}

@Composable
private fun ShotStrip(scene: CaptureScene, held: List<HeldShot>, cell: @Composable (HeldShot, () -> DpRect) -> Unit) {
    val area = scene.page.posts
    val last = scene.page.postCell((held.size - 1).coerceAtLeast(0))
    Tile(area, { scene.ink.tile }) {
        Box(Modifier.fillMaxSize().horizontalScrollWithWheel(rememberScrollState())) {
            val inset = scene.page.postCell(0).left - area.left
            Box(Modifier.size(last.right - area.left + inset, area.height)) { ShotCells(held, area, scene.page::postCell, cell) }
        }
    }
}

@Composable
private fun ShotGrid(scene: CaptureScene, held: List<HeldShot>, cell: @Composable (HeldShot, () -> DpRect) -> Unit) {
    val area = scene.page.posts
    val last = scene.page.postCell((held.size - 1).coerceAtLeast(0))
    Tile(area, { scene.ink.tile }) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val inset = scene.page.postCell(0).top - area.top
            Box(Modifier.size(area.width, last.bottom - area.top + inset)) { ShotCells(held, area, scene.page::postCell, cell) }
        }
    }
}

@Composable
private fun RoomColumns(scene: CaptureScene, rooms: List<RoomChoice>, chosen: StripItem?) {
    rooms.forEachIndexed { index, room ->
        val box = scene.page.room(index)
        val joined = chosen != null && room.id in chosen.rooms
        val on by shownWhen(joined)
        val named = Modifier.semantics { selected = joined }
        Tile(box, { lerp(scene.ink.tile, scene.ink.solid, on) }, named, corner = box.height / 2, onClick = scene.toggle(room, chosen)) {
            RoomName(room.name, on, scene.ink, Modifier.padding(horizontal = 12.dp))
        }
    }
}

private fun CaptureScene.toggle(room: RoomChoice, chosen: StripItem?): (() -> Unit)? =
    if (looking) ({ if (chosen != null && room.ready) actions.toggleRoom(chosen, room.id) }) else null

@Composable
private fun RoomRow(scene: CaptureScene, rooms: List<RoomChoice>, chosen: StripItem?) {
    Row(
        Modifier.at(scene.page.roomRow).clip(CircleShape).horizontalScrollWithWheel(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Gap),
    ) {
        rooms.forEach { room ->
            val joined = chosen != null && room.id in chosen.rooms
            val on by shownWhen(joined)
            val plate = Modifier.fillMaxHeight().clip(CircleShape).drawBehind { drawRect(lerp(scene.ink.tile, scene.ink.solid, on)) }
            val toggle = scene.toggle(room, chosen)
            Pressable({ toggle?.invoke() }, plate.semantics { selected = joined }, enabled = toggle != null) {
                RoomName(room.name, on, scene.ink, Modifier.align(Alignment.Center).padding(horizontal = RoomPadding))
            }
        }
    }
}

@Composable
private fun RoomName(name: String, on: Float, ink: CaptureInk, modifier: Modifier = Modifier) {
    val tint: Color = lerp(ink.ink, ink.onSolid, on)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (on > 0f) {
            Box(Modifier.width(CheckPlace * on).clipToBounds().fade { on }, contentAlignment = Alignment.CenterStart) {
                Symbol("check", size = CheckSize, tint = tint)
            }
        }
        Text(name, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
