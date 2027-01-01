package app.fresence.ui.editor.shell

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalLoopTimes
import app.fresence.card.motion.LoopTimes
import app.fresence.card.tile.LocalShakes
import app.fresence.card.tile.Shakes
import app.fresence.ui.editor.CarryOverlay
import app.fresence.ui.editor.SampleElements
import app.fresence.ui.editor.SheetGap
import app.fresence.ui.editor.TouchSite
import app.fresence.ui.editor.fingers
import app.fresence.ui.editor.scrollAtEdges
import app.fresence.uikit.BackHandler
import app.fresence.uikit.cancelledUp
import app.fresence.uikit.onTap
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.steadyKeyboard

private val AutoScrollEdge = 72.dp
private val AutoScrollSpeed = 640.dp

@Composable
internal fun CarryAlongEdges(work: EditorWork) {
    val drag by rememberUpdatedState(work.drag)
    val stage = work.stage
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val carrying = drag.carrying
    LaunchedEffect(carrying) {
        if (!carrying) return@LaunchedEffect
        if (drag.lifting) focus.clearFocus()
        val edge = with(density) { AutoScrollEdge.toPx() }
        val speed = with(density) { AutoScrollSpeed.toPx() }
        scrollAtEdges(work.place.scroll, edge, speed, { stage.area }) { drag.pointer.value?.let { stage.coords?.windowToLocal(it)?.y } }
    }
}

@Composable
internal fun CarryBack(work: EditorWork) {
    val drag = work.drag
    val shown by rememberUpdatedState(work.shown)
    val haptics = rememberHaptics()
    BackHandler(drag.lifting || drag.dragging, onBack = { drag.back(shown, haptics) })
}

@Composable
private fun Modifier.tileKeys(work: EditorWork): Modifier {
    if (!work.env.platform.hasHover) return this
    val keyboard = remember { FocusRequester() }
    val selected = work.selection.selected
    val journalOpen = work.frame.places?.journalOf != null
    LaunchedEffect(selected, journalOpen) { if (selected != null && !journalOpen) keyboard.requestFocus() }
    return focusRequester(keyboard).onKeyEvent { event ->
        if (journalOpen) return@onKeyEvent false
        val delete = event.type == KeyEventType.KeyDown && (event.key == Key.Delete || event.key == Key.Backspace)
        val index = work.index
        val carried = work.drag.lifting || work.drag.dragging
        if (!delete || index == null || work.selection.selected == null || work.frame.previewing || carried) return@onKeyEvent false
        work.editing.remove(work.kind, index)
        true
    }.focusable()
}

@Composable
private fun Modifier.followsPointer(work: EditorWork): Modifier {
    val drag by rememberUpdatedState(work.drag)
    val shown by rememberUpdatedState(work.shown)
    val onEdit by rememberUpdatedState(work.editing.onEdit)
    val place = work.place
    val haptics = rememberHaptics()
    DisposableEffect(Unit) {
        onDispose {
            drag.follow(null)
            drag.cancel(null, shown, haptics)
        }
    }
    return onPlaced { place.root = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val carrying = drag.lifting
                val root = place.root
                event.changes.forEach {
                    if (it.pressed && root != null) drag.touches[it.id] = root.localToWindow(it.position) else drag.touches.remove(it.id)
                }
                val followed = drag.follows
                val last = drag.pointer.value
                val at = followed?.let(drag.touches::get)
                drag.follow(at)
                if (at == null && followed != null) {
                    val lifted = event.changes.any { it.id == followed && !it.cancelledUp }
                    if (lifted) drag.release(last, shown, haptics, onEdit) else drag.cancel(last, shown, haptics)
                }
                if (followed != null) event.changes.forEach { if (carrying || it.id != followed) it.consume() }
            }
        }
    }
}

/** The whole editor: the keys, the pointer a carried tile follows, and the carried tile over [content]. */
@Composable
internal fun EditorRoot(work: EditorWork, offers: SampleElements, content: @Composable BoxScope.() -> Unit) {
    val selection by rememberUpdatedState(work.selection)
    val fingers = work.place.fingers
    val jerks = LocalShakes.current.jerks
    CompositionLocalProvider(LocalShakes provides remember(jerks) { Shakes(jerks, byTouch = false) }, LocalLoopTimes provides remember { LoopTimes() }) {
        Box(Modifier.fillMaxSize().tileKeys(work).fingers(fingers, TouchSite.Editor).followsPointer(work)) {
            Box(Modifier.fillMaxSize().fingers(fingers, TouchSite.Backdrop).onTap(Unit) { selection.select(null) })
            content()
            CarryOverlay(work.drag, offers, work.shown)
        }
    }
}

@Composable
internal fun CardColumn(work: EditorWork, width: Dp, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val stage = work.stage
    val selection by rememberUpdatedState(work.selection)
    Column(
        modifier
            .widthIn(max = width)
            .fillMaxSize()
            .windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top))
            .onPlaced { stage.coords = it },
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .windowInsetsPadding(steadyKeyboard())
                .onSizeChanged { stage.area = it.height.toFloat() }
                .onTap(Unit) { selection.select(null) },
            content = content,
        )
    }
}

internal fun Modifier.gridsPlaced(place: CardPlace) =
    onPlaced { place.grids = it }.onSizeChanged { place.height = it.height.toFloat() }.padding(bottom = SheetGap)
