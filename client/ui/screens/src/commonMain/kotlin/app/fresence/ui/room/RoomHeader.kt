package app.fresence.ui.room

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.model.RoomId
import app.fresence.ui.BarAction
import app.fresence.ui.HeaderEnd
import app.fresence.ui.PageDoor
import app.fresence.ui.RoomPanelWidth
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.connection.ConnectionIcon
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ServerBell
import app.fresence.ui.feedback.LocalFeedback
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.Presence
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.home_sign_in
import app.fresence.ui.resources.room_menu
import app.fresence.ui.resources.settings
import app.fresence.ui.room.clip.fill
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkMovement
import app.fresence.uikit.TextButton
import app.fresence.uikit.onPressAt
import app.fresence.uikit.rememberFed
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal val HeaderSlot = 48.dp
private val PanelTitleInset = 16.dp
private val TitleRise = 28.dp
private const val PANEL_FROM_SCALE = 0.8f
private const val PANEL_FADE = 0.5f
private const val PANEL_GONE_ALPHA = 0.05f
private const val PANEL_SCRIM = 0.5f
private val PanelPrimeAfter = 1.seconds
internal const val ROOM_PANEL_TAG = "room_panel"
private val HiddenTitle = Modifier.clearAndSetSemantics {}

private fun panelAway(roomShown: Float): Float = (2f * roomShown - 1f).coerceAtLeast(0f)

@Stable
internal class RoomPanelHost {
    var open by mutableStateOf(false)
    internal var openAtRest by mutableStateOf(false)
    internal var resting by mutableStateOf<() -> Boolean>({ true })
    internal var roomShown by mutableStateOf<(RoomId) -> Float>({ 1f })
    internal var menu by mutableStateOf<RoomMenu?>(null)
    internal var onSettings = PageDoor {}
    internal var anchor: LayoutCoordinates? = null
    internal var gear: LayoutCoordinates? = null
    internal var title: LayoutCoordinates? = null
    internal var covering by mutableStateOf(false)
    internal var overlaid by mutableStateOf(false)
    internal val titleFocus = FocusRequester()
}

@Composable
internal fun RoomHeader(
    menu: RoomMenu,
    panel: RoomPanelHost,
    onSettings: PageDoor,
    modifier: Modifier = Modifier,
    connection: ConnectionPanelHost? = null,
    onSignIn: (() -> Unit)? = null,
) {
    SideEffect {
        panel.menu = menu
        panel.onSettings = onSettings
    }
    DisposableEffect(panel) { onDispose { panel.open = false } }
    Box(
        modifier.fillMaxWidth().height(HeaderSlot).onGloballyPositioned {
            panel.anchor = it
            connection?.anchor = it
        },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = PanelTitleInset, end = HeaderEnd), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).onGloballyPositioned { panel.title = it }.graphicsLayer { alpha = if (panel.overlaid) 0f else 1f }
                    .then(if (panel.covering) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                RoomTitleDrum(menu, panel.titleFocus, onClick = { panel.open = true }, Modifier.roomDrumBounds())
            }
            if (onSignIn != null && !panel.covering) SignInButton(onSignIn)
            connection?.let {
                ConnectionIcon(it)
                ServerBell(it)
            }
            if (!panel.covering) connection?.agentSign?.invoke()
            Box(
                Modifier.onGloballyPositioned { panel.gear = it }.graphicsLayer { alpha = if (panel.overlaid) 0f else 1f }
                    .then(if (panel.covering) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                SettingsAction(onSettings)
            }
        }
    }
}

@Composable
internal fun RoomPanelLayer(panel: RoomPanelHost) {
    val shown = rememberSettle(0f, Motion.page(Motion.RestFraction))
    val fade = remember { Animatable(1f) }
    val fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val room = remember { mutableStateOf<RoomId?>(null) }
    val away = remember(panel) { { room.value?.let { panelAway(panel.roomShown(it)) } ?: 1f } }
    LaunchedEffect(panel.open) {
        panel.openAtRest = false
        if (panel.open) {
            launch { fade.animateTo(1f, fadeSpec) }
            if (shown.settleTo(1f).arrived) panel.openAtRest = true
            return@LaunchedEffect
        }
        shown.stop()
        fade.animateTo(0f, fadeSpec) { if (value * away() <= PANEL_GONE_ALPHA && shown.value > 0f) shown.follow(0f) }
        fade.snapTo(1f)
    }
    MarkMovement(FrameAction.ROOM_PANEL) { if (panel.open) 1f else 0f }
    BackHandler(panel.open) { panel.open = false }
    val touched = remember { mutableStateOf(false) }
    val mounted by remember {
        derivedStateOf { panel.open || touched.value || (shown.running || shown.value > 0f) && fade.value * away() > PANEL_GONE_ALPHA }
    }
    var primed by remember { mutableStateOf<RoomMenu?>(null) }
    LaunchedEffect(panel) {
        snapshotFlow { panel.menu.takeIf { !mounted && panel.resting() } }.collectLatest { menu ->
            if (menu == null || menu.sameAs(primed)) return@collectLatest
            delay(PanelPrimeAfter)
            withFrameNanos {}
            primed = menu
        }
    }
    SideEffect { panel.covering = mounted && panel.gear?.isAttached == true }
    if (!mounted && primed == null) return
    val leaving = remember { arrayOfNulls<RoomMenu>(1) }
    if (panel.open) leaving[0] = panel.menu?.let { latest -> primed?.takeIf { it.sameAs(latest) } ?: latest }
    SideEffect { room.value = leaving[0]?.current }
    val menu = (if (mounted) leaving[0] else primed) ?: panel.menu ?: return
    val focus = rememberFocusOnShow(panel.open)
    val focusInside = remember { BooleanArray(2) }
    LaunchedEffect(panel.open) { if (!panel.open && focusInside.any { it }) panel.titleFocus.requestFocus() }
    val pane = stringResource(Res.string.room_menu)
    val scrim = MaterialTheme.colorScheme.scrim
    Box(Modifier.fillMaxSize()) {
        if (mounted) {
            Box(
                Modifier.matchParentSize().drawBehind {
                    drawRect(scrim, alpha = PANEL_SCRIM * (shown.value / PANEL_FADE).coerceIn(0f, 1f) * fade.value * away())
                },
            )
        }
        if (panel.open) {
            Box(
                Modifier.matchParentSize().pointerInput(panel) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false).consume()
                        panel.open = false
                    }
                },
            )
        }
        val held = remember(touched) {
            Modifier.pointerInput(touched) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touched.value = true
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        touched.value = false
                    }
                }
            }
        }
        val cap = with(LocalDensity.current) { RoomPanelWidth.roundToPx() }
        val placed = remember(panel, shown, fade, away, pane, held, cap) {
            Modifier.layout { measurable, constraints ->
                val anchor = panel.anchor?.takeIf { it.isAttached }
                val width = minOf(anchor?.size?.width ?: constraints.maxWidth, cap)
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0))
                if (!mounted) return@layout layout(0, 0) {}
                layout(placeable.width, placeable.height) {
                    val at = anchor?.let { coordinates?.localPositionOf(it, Offset.Zero) } ?: Offset.Zero
                    placeable.place(at.x.roundToInt(), at.y.roundToInt())
                }
            }.graphicsLayer {
                val p = shown.value
                alpha = (p / PANEL_FADE).coerceIn(0f, 1f) * fade.value * away()
                scaleX = lerp(PANEL_FROM_SCALE, 1f, p)
                scaleY = scaleX
                transformOrigin = TransformOrigin(0f, 0f)
            }.then(held).semantics { paneTitle = pane }.focusRequester(focus).onFocusChanged { focusInside[0] = it.hasFocus }.testTag(ROOM_PANEL_TAG)
        }
        Box(if (mounted) Modifier else Modifier.clearAndSetSemantics {}) {
            RoomPanel(menu, onClose = { panel.open = false }, placed)
        }
        if (panel.covering || touched.value) {
            DisposableEffect(panel) { onDispose { panel.overlaid = false } }
            Box(
                Modifier.layout { measurable, constraints ->
                    val title = panel.title?.takeIf { it.isAttached }
                    val width = minOf(title?.size?.width ?: constraints.maxWidth, (RoomPanelWidth - PanelTitleInset * 2).roundToPx())
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width, minHeight = 0))
                    layout(placeable.width, placeable.height) {
                        val at = title?.let { coordinates?.localPositionOf(it, Offset.Zero) } ?: Offset.Zero
                        placeable.place(at.x.roundToInt(), at.y.roundToInt())
                    }
                },
            ) {
                RoomTitle(
                    menu.title,
                    expanded = panel.open,
                    onClick = { panel.open = !panel.open },
                    held.onFocusChanged { focusInside[1] = it.hasFocus }.testTag("room_title"),
                    broken = menu.titleBroken,
                )
            }
            Box(
                Modifier.onGloballyPositioned { panel.overlaid = true }.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(placeable.width, placeable.height) {
                        val at = panel.gear?.takeIf { it.isAttached }?.let { coordinates?.localPositionOf(it, Offset.Zero) } ?: Offset.Zero
                        placeable.place(at.x.roundToInt(), at.y.roundToInt())
                    }
                },
            ) {
                SettingsAction {
                    panel.open = false
                    panel.onSettings()
                }
            }
        }
    }
}

@Composable
private fun RoomTitleDrum(menu: RoomMenu, focus: FocusRequester, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val swipe = LocalRoomSwipe.current
    val rooms = swipe?.rooms.orEmpty()
    if (swipe == null || rooms.isEmpty()) {
        RoomTitle(menu.title, expanded = false, onClick = onClick, modifier.testTag("room_title").focusRequester(focus), broken = menu.titleBroken)
        return
    }
    val names = remember(menu.rooms) { menu.rooms.map { it.id.bytes.hex() to it } }
    val rise = with(LocalDensity.current) { TitleRise.toPx() }
    Box(modifier) {
        for ((room, item) in names) {
            if (room !in rooms) continue
            key(room) {
                val current = rememberFed(swipe, room) { swipe.visible == room }
                val placed = remember(swipe, rise, names) {
                    Modifier.graphicsLayer {
                        val held =
                            swipe.dissolve.value > 0f && swipe.ends.map { end -> names.firstOrNull { it.first == end }?.second?.name }.distinct().size == 1
                        translationY = ((if (held) swipe.pageShift(room) else swipe.pageOffset(room)) ?: 1f) * rise
                        alpha = if (held) swipe.heldTitle(room) else swipe.titleShown(room)
                    }
                }
                RoomTitle(
                    item.name,
                    expanded = false,
                    onClick = onClick,
                    placed.then(if (current) Modifier.testTag("room_title").focusRequester(focus) else HiddenTitle),
                    broken = item.broken,
                )
            }
        }
    }
}

@Composable
internal fun HeaderAvatar(person: PersonUi, size: Dp, modifier: Modifier = Modifier, fill: Color? = null) {
    val colors = MaterialTheme.colorScheme
    val tinted = remember(colors, fill) { colors.copy(surfaceContainer = fill ?: colors.secondaryContainer, outline = colors.onSecondaryContainer) }
    MaterialTheme(colorScheme = tinted) {
        Box(modifier.requiredSize(size)) {
            Avatar(person.card.name.value, Presence.Offline(null), size, image = rememberAvatarImage(person.card.avatar?.bytes))
        }
    }
}

@Composable
internal fun SettingsAction(door: PageDoor) {
    val latest by rememberUpdatedState(door)
    val press = remember { { _: Offset -> latest.touched() } }
    Box(Modifier.onPressAt(press)) {
        BarAction("settings", stringResource(Res.string.settings)) { latest() }
        if (LocalFeedback.current.crash.pending) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = CrashDotInset, end = CrashDotInset).size(CrashDotSize)
                    .background(MaterialTheme.colorScheme.error, CircleShape).testTag(CRASH_DOT_TAG),
            )
        }
    }
}

internal const val CRASH_DOT_TAG = "settings_crash_dot"
private val CrashDotSize = 10.dp
private val CrashDotInset = 8.dp

@Composable
internal fun SignInButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) {
        Text(stringResource(Res.string.home_sign_in), maxLines = 1)
    }
}
