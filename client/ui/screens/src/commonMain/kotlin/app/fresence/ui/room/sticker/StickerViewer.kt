package app.fresence.ui.room.sticker

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.card.resources.action_close
import app.fresence.card.tile.LocalShakes
import app.fresence.model.StickerId
import app.fresence.ui.model.StickerUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.exchange_waiting_network
import app.fresence.ui.resources.sticker_answer_from_phone
import app.fresence.ui.resources.sticker_not_sent
import app.fresence.ui.resources.sticker_send_again
import app.fresence.ui.room.clip.flying
import app.fresence.uikit.FrameAction
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.GestureTouch
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.ignoreSecondFinger
import app.fresence.uikit.motionProgress
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.SettleEnd
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import app.fresence.card.resources.Res as CardRes

private val FrontSide = 250.dp
private const val ROW_VISIBLE = 4
internal const val VEIL_ALPHA = 0.88f
internal val OnVeil = Color.White
private const val LABEL_FROM = 0.6f
private const val ROW_HANDOVER = 0.12f
private const val WRITING_FROM = 0.9f

private fun StickerPile.scrimHandlers(replay: StickerReplay): GestureHandlers {
    var grabbed: PileTouch? = null
    fun GestureTouch.speed() = velocity().let { Offset(it.x, it.y) }
    return GestureHandlers(
        onPress = { grabbed = touch(it.down) },
        onDragStart = { touch -> grabbed?.let { drag(it, touch.travel) } },
        onDrag = { touch -> grabbed?.let { drag(it, touch.travel) } },
        onEnd = { effect, touch ->
            grabbed?.let {
                val finishes = it.mode == PileMode.IDLE && it.deskAt == null && replay.finish()
                release(it, touch.speed(), cancelled = effect == GestureEffect.Cancelled || finishes)
            }
        },
    )
}

// A fading layer is drawn offscreen and cut to its bounds, and a thrown note's turn, lift and flap reach past its square.
private fun fadeRoom(note: PileNote, side: Int) = if (note.free) side / 2 else 0
const val BACK_REACH = 0.4f

private fun Modifier.sized(pile: StickerPile, note: PileNote) = layout { measurable, _ ->
    val side = pile.pose(note).size.roundToInt().coerceAtLeast(1)
    val room = fadeRoom(note, side)
    val placeable = measurable.measure(Constraints.fixed(side, side))
    layout(side + 2 * room, side + 2 * room) { placeable.place(room, room) }
}

@Composable
private fun rememberStickerPile(
    stickers: List<StickerUi>,
    initialOrder: () -> List<ByteString>,
    canTear: (StickerId) -> Boolean,
    onTear: suspend (StickerId) -> Boolean,
    actions: FrontActions,
    answer: OpenAnswer,
    limit: () -> Float,
    onMove: ((event: PileEvent, old: PileState, new: PileState) -> Unit)?,
): StickerPile {
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current.density
    val ids = stickers.map { it.sticker.id }
    val listed by rememberUpdatedState(stickers)
    val tearable by rememberUpdatedState(canTear)
    val tearing by rememberUpdatedState(onTear)
    val limited by rememberUpdatedState(limit)
    val acting by rememberUpdatedState(actions)
    val moving by rememberUpdatedState(onMove)
    val haptics by rememberUpdatedState(rememberHaptics())
    val pile = remember {
        StickerPile(
            scope,
            motion,
            density,
            ids = { listed.map { it.sticker.id } },
            canTear = { tearable(StickerId(it)) },
            onTear = { tearing(StickerId(it)) },
            haptics = { haptics },
            limit = { limited() },
            acted = { id -> listed.any { it.sticker.id == id && acting.on(it) } },
            onTap = { id -> listed.find { it.sticker.id == id }?.let { answer.open(it, acting) } },
            onMove = { event, old, new -> moving?.invoke(event, old, new) },
            initialOrder = initialOrder(),
        )
    }
    LaunchedEffect(ids) { pile.order = reconcileOrder(pile.order, ids) }
    return pile
}

class SavedOrder(val ids: List<ByteString> = emptyList(), val save: (List<ByteString>) -> Unit = {})

@Composable
fun BoxScope.StickerViewer(
    stickers: List<StickerUi>,
    start: Int,
    rowBounds: Rect,
    canTear: (StickerId) -> Boolean,
    onTear: suspend (StickerId) -> Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    savedOrder: SavedOrder = SavedOrder(),
    onNotesMount: () -> Unit = {},
    backReach: Float = BACK_REACH,
    underThumb: Boolean = true,
    onMove: ((event: PileEvent, old: PileState, new: PileState) -> Unit)? = null,
    actions: FrontActions = FrontActions(),
) {
    val answer = remember { OpenAnswer() }
    val listed = answer.beneath(stickers)
    val ids = listed.map { it.sticker.id }
    val entry = remember { reconcileOrder(savedOrder.ids, ids) }
    val saveOrder by rememberUpdatedState(savedOrder.save)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = MaterialTheme.motionScheme
    val progress = remember { Settle(0f, scope, pileArrive(PILE_PROGRESS_REST)).apply { settle(1f, ahead = Settle.FIRST_STEP_NANOS) } }
    val back = remember(backReach) {
        LayerBack.scrub(value = { progress.value }, velocity = { progress.velocity }, take = { progress.stop() }, pose = { 1f - backReach * it })
    }
    val pile = rememberStickerPile(
        listed,
        initialOrder = { entry.filter { it != ids.getOrNull(start) } + listOfNotNull(ids.getOrNull(start)) },
        canTear,
        onTear,
        actions,
        answer,
        limit = { if (back.active) back.value else 1f },
        onMove,
    )
    val everSeen = remember { HashMap<ByteString, IndexedValue<StickerUi>>() }
    val seen = remember(listed) { everSeen.apply { listed.withIndex().forEach { put(it.value.sticker.id, it) } } }
    val shown = pile.shown
    val open = pile.state.interactive
    val pose = { if (back.active) back.value else progress.value }
    MarkFrames(FrameAction.STICKER_PILE, remember(progress) { progress.motionProgress() }) { progress.running || pile.isBusy() }
    PileToys(pile, leaving = back.active, covered = actions.stickBack?.taken == true || answer.asked != null)
    val front = shown.lastOrNull()?.let { seen.getValue(it).value }
    val replay = rememberStickerReplay(listed.getOrNull(start), front, arrived = { progress.value >= WRITING_FROM })
    val close by rememberUpdatedState(onClose)
    val closing = pile.state as? PileState.Closing
    LaunchedEffect(closing != null) { if (closing != null) pile.close() }
    LaunchedEffect(closing?.attempt) {
        if (closing == null) return@LaunchedEffect
        val end = if (progress.running && progress.target == 0f) progress.await() else progress.settleTo(0f)
        if (end.arrived) {
            snapshotFlow { pile.flying.isEmpty() }.first { it }
            pile.send(PileEvent.FadeArrived)
            close()
        } else if (end != SettleEnd.Gone) {
            pile.send(PileEvent.FadeInterrupted)
        }
    }
    LaunchedEffect(shown.isEmpty(), pile.state.settled) {
        if (shown.isEmpty() && pile.state.settled) pile.send(PileEvent.Dismissed)
    }
    LayerBackHandler(
        back,
        open = open,
        travel = { 1f },
        action = FrameAction.STICKER_PILE,
        onCommit = { value, speed ->
            progress.follow(value)
            progress.settle(0f, speed)
            pile.take(value)
            pile.send(PileEvent.Dismissed)
        },
        onCancel = { value, speed ->
            progress.follow(value)
            progress.settle(if (pile.state.interactive) 1f else 0f, speed)
            pile.take(value)
            if (pile.state.interactive) scope.launch { pile.reopen() }
        },
    )
    var notesMounted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        notesMounted = true
    }
    val notesDrawn by rememberUpdatedState(onNotesMount)
    LaunchedEffect(notesMounted) { if (notesMounted) notesDrawn() }
    LaunchedEffect(pile.order, notesMounted) { if (notesMounted) saveOrder(pile.order) }
    LaunchedEffect(notesMounted) { if (notesMounted) pile.open() }
    LaunchedEffect(shown, pile.grid, pile.state.tears.sequencing) { if (notesMounted && !pile.state.tears.sequencing) pile.regroup() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val scrim = MaterialTheme.colorScheme.scrim
    val closeLabel = stringResource(CardRes.string.action_close)
    Box(
        modifier.matchParentSize().onGloballyPositioned { origin = it.positionInRoot() }
            .onSizeChanged { pile.grid = PileGrid(it.width.toFloat(), it.height.toFloat(), density.density, underThumb) }
            .ignoreSecondFinger(),
    ) {
        val row = rowBounds.translate(-origin).let { Rect(it.right - with(density) { rowWidth(shown.size).toPx() }, it.top, it.right, it.bottom) }
        val noteSide = with(density) { NoteSize.toPx() }
        Box(
            Modifier.matchParentSize().drawBehind {
                val veil = VEIL_ALPHA * pose().coerceIn(0f, 1f)
                if (notesMounted) {
                    drawRect(scrim, alpha = veil)
                } else {
                    clipRect(row.left, row.top, row.right, row.bottom, ClipOp.Difference) { drawRect(scrim, alpha = veil) }
                }
            }.semantics {
                contentDescription = closeLabel
                onClick {
                    pile.send(PileEvent.Dismissed)
                    true
                }
            }.gestureOwner(pile, remember(pile, replay) { pile.scrimHandlers(replay) }, requireUnconsumed = false),
        )
        if (notesMounted) {
            val drawn = shown + pile.flying.filter { it !in shown }
            drawn.forEachIndexed { at, id ->
                val (original, sticker) = seen.getValue(id)
                val depth = shown.lastIndex - at
                val top = depth == 0
                key(id) {
                    val note = remember { pile.note(id, stickerTilt(original), sticker.sticker.shape, sticker.mechanic) }
                    val entered = entry.indexOf(id)
                    val rowDepth = if (open && entered >= 0) entry.lastIndex - entered else depth.coerceAtLeast(0)
                    val rowStep = with(density) { (NoteStep * rowDepth.coerceAtMost(2) + EdgeShift * (rowDepth - 2).coerceIn(0, 2)).toPx() }
                    SideEffect {
                        note.row = Pose(row.topLeft + Offset(rowStep + noteSide / 2f, noteSide / 2f), noteSide, stickerTilt(original))
                    }
                    val rowAlpha = if (rowDepth <= ROW_VISIBLE) 1f else 0f
                    Box(
                        Modifier.zIndex(pile.layer(note, at, top).toFloat())
                            .offset {
                                val p = pile.pose(note)
                                val side = p.size.roundToInt().coerceAtLeast(1)
                                val room = fadeRoom(note, side)
                                IntOffset((p.centre.x - side / 2f).roundToInt() - room, (p.centre.y - side / 2f).roundToInt() - room)
                            }
                            .graphicsLayer {
                                val grown = pile.progress(note).coerceIn(0f, 1f)
                                alpha = when {
                                    top && actions.stickBack?.taken == true -> 0f
                                    note.free -> note.alpha.value
                                    else -> rowAlpha + (pile.alphaOf(note) - rowAlpha) * grown
                                }
                                squash(note)
                            }
                            .sized(pile, note)
                            .testTag(if (top) "pile-top" else "pile-note-$original")
                            .noteTap(pile, note, sticker, answer, actions),
                    ) {
                        StickerNote(
                            sticker,
                            { pile.pose(note).rotation },
                            growth = { 1f },
                            modifier = Modifier.matchParentSize(),
                            peel = if (pile.tearable(id) || note.free) note::peel else null,
                            big = BigNote(FrontSide, { if (note.free) 0f else 1f - pile.progress(note) / ROW_HANDOVER }, { replay.drawn(id) }),
                            folded = { pile.folded(note) },
                            lift = { note.lift.value },
                        )
                    }
                }
            }
            FrontWords(pile, front, { origin }, pose, actions, Modifier.zIndex(shown.size + 1f))
            ExchangeAnswerLayer(answer, actions.answer, pile, stickers)
        }
    }
}

@Composable
private fun PileToys(pile: StickerPile, leaving: Boolean, covered: Boolean) {
    MarkFrames(FrameAction.STICKER_POKE) { pile.poking }
    MarkFrames(FrameAction.STICKER_DESK) { pile.deskBusy }
    LaunchedEffect(leaving) { if (leaving) pile.leaveDesk() }
    val shakes = LocalShakes.current
    LaunchedEffect(shakes, pile, covered) { if (!covered) shakes.jerks.collect { pile.shake(it) } }
}

@Composable
private fun FrontWords(pile: StickerPile, front: StickerUi?, origin: () -> Offset, pose: () -> Float, actions: FrontActions, modifier: Modifier = Modifier) {
    // The photos of an exchange may arrive while it lies open, and only a look at both of them counts for its sender.
    LaunchedEffect(front?.sticker?.id, front?.exchange) {
        if (front?.exchange != null) actions.onExchange(StickerId(front.sticker.id))
    }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    fun at(y: () -> Float) = modifier.fillMaxWidth().offset { IntOffset(0, y().roundToInt()) }
        .graphicsLayer { alpha = ((pose() - LABEL_FROM) / (1f - LABEL_FROM)).coerceIn(0f, 1f) * pile.labelShare() }
    val notSent = if (front?.refused != null) stringResource(Res.string.sticker_not_sent) else null
    Crossfade(listOfNotNull(front?.let { stickerAuthor(it) }, notSent).joinToString(" · "), at { pile.grid.nameY }, spec) { name ->
        Text(
            name,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            OnVeil,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
    }
    Crossfade(front?.takeIf { !pile.state.scattered && actions.on(it) }, at { pile.grid.actionsY }, spec) { note ->
        Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
            if (note?.refused != null) {
                actions.refused(note.refused)
            } else if (note?.exchange?.waiting == true) {
                FrontLine(Res.string.exchange_waiting_network)
            } else if (note != null && actions.answersFromPhone(note)) {
                FrontLine(Res.string.sticker_answer_from_phone)
            } else if (note != null && actions.answersHere(note)) {
                YourPhotoOpensBothLine()
            } else if (note != null) {
                DrawOnButton {
                    val shown = pile.target(note.sticker.id).first
                    actions.stickBack?.onOpen?.invoke(note, Rect(origin() + shown.centre, shown.size / 2f), shown.rotation)
                }
            }
        }
    }
}

@Composable
internal fun RefusedActions(onResend: () -> Unit, onDiscard: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onResend, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.sticker_send_again)) }
        FilledTonalButton(onClick = onDiscard, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.clip_delete)) }
    }
}
