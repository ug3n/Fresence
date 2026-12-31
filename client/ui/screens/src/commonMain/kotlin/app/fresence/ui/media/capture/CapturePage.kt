package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.fresence.card.media.FilmFrames
import app.fresence.model.MediaKind
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.model.offersChoice
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_video
import app.fresence.ui.resources.posts_photo
import app.fresence.ui.room.clip.ClipEditor
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.followsSideDrag
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.VideoPalette
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.util.lerp as lerpFloat

private const val ROOMS_WITHOUT_SCROLL = 3
private val CellCorner = 14.dp
private val RoomPadding = 24.dp
private val CheckSize = 18.dp
private val CheckPlace = 26.dp
private const val UNPLAYED_SHADE = 0.45f
private val PlayheadWidth = 4.dp
private val PlayheadSides = 6.dp
private val PlayheadEnds = 5.dp

internal const val CAPTURE_CELL_TAG = "capture-cell-"

typealias ShotPlayer = @Composable (item: StripItem, watched: Boolean, modifier: Modifier) -> Unit

@Immutable
data class CapturePage(
    val rooms: List<RoomChoice> = emptyList(),
    val chosen: Any? = null,
    val player: ShotPlayer = { _, _, _ -> },
    val clips: Map<Any, ClipEditor> = emptyMap(),
)

@Composable
internal fun BoxScope.ShotPage(
    scene: CaptureScene,
    page: CapturePage,
    held: List<HeldShot>,
    chosen: StripItem?,
    online: Boolean,
    picture: @Composable (StripItem, Modifier) -> Unit,
) {
    val cell: @Composable (HeldShot, () -> Float, () -> DpRect, (Boolean) -> Unit) -> Unit = { shot, opened, place, seeking ->
        val sought = page.clips[shot.item.id].takeIf { scene.looking && !shot.leaving && shot.item.id == chosen?.id }
        val placed = Modifier.raised(opened).at(place).testTag("$CAPTURE_CELL_TAG${shot.item.id}")
            .seekByDrag(sought, rememberUpdatedState(FilmTrack({ scene.page.filmCell(shot.rank) }, place, seeking)))
        ShotCell(scene, shot, shot.item.id == chosen?.id, online, picture, page.clips[shot.item.id], opened, placed)
    }
    Shown({ scene.phase.page }, Modifier.matchParentSize()) {
        Box(Modifier.matchParentSize()) {
            ShotGrid(scene, held, chosen, page.clips, cell)
            when {
                !page.rooms.offersChoice -> Unit
                page.rooms.size <= ROOMS_WITHOUT_SCROLL -> RoomColumns(scene, page.rooms, chosen)
                else -> RoomRow(scene, page.rooms, chosen)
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
    clip: ClipEditor?,
    opened: () -> Float,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(CellCorner)
    val item = held.item
    val edged by shownWhen(chosen)
    val label = stringResource(if (item.kind == Kind.KIND_PHOTO) Res.string.posts_photo else Res.string.capture_video)
    val named = Modifier.semantics(mergeDescendants = true) {
        contentDescription = label
        selected = chosen
    }
    val open = scene.looking && !held.leaving
    val filmed: @Composable (StripItem, Modifier) -> Unit = { shown, placed ->
        Box(placed) {
            picture(shown, Modifier.matchParentSize())
            CellFilm(shown, clip, opened)
        }
    }
    Pressable({ scene.actions.select(item) }, modifier.fade { held.presence.value }.clip(shape).then(named), enabled = open) {
        ShotFace(item, filmed, online, { shape }, edged = { edged }, edgeColor = VideoPalette.OnCamera)
    }
}

internal val StripItem.kind: MediaKind
    get() = when (this) {
        is StripItem.Shot -> shot.kind
        is StripItem.Post -> ref.kind
    }

@Composable
private fun BoxScope.CellFilm(item: StripItem, clip: ClipEditor?, opened: () -> Float) {
    val drawn by remember { derivedStateOf { opened() > 0f } }
    val played = lastKnown(clip)
    val file = played?.take?.file ?: (item as? StripItem.Shot)?.shot?.file
    if (!drawn || file == null) return
    val faded = Modifier.matchParentSize().graphicsLayer { alpha = opened().coerceIn(0f, 1f) }
    FilmFrames(file, still = null, faded)
    if (played != null) Box(faded.playhead(played))
}

private fun Modifier.playhead(clip: ClipEditor) = drawBehind {
    val length = clip.length
    val played = if (length == null || !length.isPositive()) 0f else ((clip.scrub ?: clip.position) / length).toFloat().coerceIn(0f, 1f)
    val at = lerpFloat(PlayheadSides.toPx(), size.width - PlayheadSides.toPx(), played)
    drawRect(VideoPalette.CameraBackdrop.copy(alpha = UNPLAYED_SHADE), Offset(at, 0f), Size(size.width - at, size.height))
    val width = PlayheadWidth.toPx()
    val ends = PlayheadEnds.toPx()
    drawRoundRect(VideoPalette.OnCamera, Offset(at - width / 2, ends), Size(width, size.height - 2 * ends), CornerRadius(width / 2))
}

private class FilmTrack(val open: () -> DpRect, val cell: () -> DpRect, val seeking: (Boolean) -> Unit)

// The finger is read against where the film stands once open: the cell's own edge moves while it widens.
private fun Modifier.seekByDrag(clip: ClipEditor?, track: State<FilmTrack>): Modifier {
    if (clip == null) return this
    return followsSideDrag(
        clip,
        onStart = {
            track.value.seeking(true)
            clip.paused = null
        },
        onMove = move@{ x ->
            val length = clip.length ?: return@move
            val open = track.value.open()
            val from = (open.left + PlayheadSides).toPx()
            val to = (open.right - PlayheadSides).toPx()
            val part = ((track.value.cell().left.toPx() + x - from) / (to - from)).coerceIn(0f, 1f)
            clip.scrub = length * part.toDouble()
        },
        onEnd = {
            clip.scrub?.let { clip.position = it }
            clip.scrub = null
            track.value.seeking(false)
        },
    )
}

private fun StripItem.playsAsFilm(clips: Map<Any, ClipEditor>) = kind != Kind.KIND_PHOTO && (id in clips || (this as? StripItem.Shot)?.shot?.file != null)

private fun Modifier.raised(by: () -> Float) = layout { measurable, constraints ->
    val measured = measurable.measure(constraints)
    layout(measured.width, measured.height) { measured.place(0, 0, zIndex = by()) }
}

private fun PageGeometry.asideFor(rank: Int, film: Int?): DpOffset {
    val from = postCell(rank)
    val to = postCell(rank + besideFilm(rank, film))
    return DpOffset(to.left - from.left, to.top - from.top)
}

@Composable
private fun ShotGrid(
    scene: CaptureScene,
    held: List<HeldShot>,
    chosen: StripItem?,
    clips: Map<Any, ClipEditor>,
    cell: @Composable (HeldShot, () -> Float, () -> DpRect, (Boolean) -> Unit) -> Unit,
) {
    // A closing page falls back to the newest post, and the grid must not rearrange while it fades.
    val looked = lastKnown(chosen?.id.takeIf { scene.looking }) ?: chosen?.id
    val staying = held.filterNot { it.leaving }
    val picked = staying.firstOrNull { it.item.id == looked && it.item.playsAsFilm(clips) }?.rank
    val fits = scene.page.filmFits(staying.size)
    val film = picked.takeIf { fits }
    var seeking by remember { mutableStateOf<Any?>(null) }
    held.forEach { shot ->
        key(shot) {
            val rank by movedTo(shot.rank.toFloat())
            // A leaving post keeps its place while the others take theirs.
            val dragged = shot.rank == picked && seeking == shot.item.id && !shot.leaving
            val aside = lastKnown(scene.page.asideFor(shot.rank, film).takeUnless { shot.leaving }) ?: DpOffset.Zero
            // Straight to the new slot: along the slots a post would run to the end of its row and back.
            val asideX by movedTo(aside.x.value)
            val asideY by movedTo(aside.y.value)
            val opened = movedTo(if ((shot.rank == film || dragged) && !shot.leaving) 1f else 0f)
            val place = {
                val before = rank.toInt()
                val along = lerp(scene.page.postCell(before), scene.page.postCell(before + 1), rank - before)
                val strip = scene.page.filmCell(shot.rank)
                // Without a fit the two edges move as one: a right edge that stays must not swing.
                val wide = if (!fits) lerp(along, strip, opened.value) else along.copy(right = along.right + (strip.width - along.width) * opened.value)
                DpRect(wide.left + asideX.dp, wide.top + asideY.dp, wide.right + asideX.dp, wide.bottom + asideY.dp)
            }
            cell(shot, { opened.value }, place) { held -> seeking = shot.item.id.takeIf { held } }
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
