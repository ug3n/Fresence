package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.LocalTileActs
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.ui.PageDoor
import app.fresence.ui.RoomPanelWidth
import app.fresence.ui.cat.CatRoom
import app.fresence.ui.connection.ConnectionIcon
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ServerBell
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.model.JoinRowItem
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.RoomItem
import app.fresence.ui.onboarding.FirstAccountUi
import app.fresence.ui.onboarding.FirstWait
import app.fresence.ui.platform.CardsPadding
import app.fresence.ui.platform.HomeColumnWidth
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.homeLaneWidth
import app.fresence.ui.platform.homeLanes
import app.fresence.ui.platform.maxLanesOf
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connection_unreached
import app.fresence.ui.resources.hold_sticker_full
import app.fresence.ui.resources.home_account_creating
import app.fresence.ui.resources.home_account_later
import app.fresence.ui.resources.home_account_later_minutes
import app.fresence.ui.resources.home_default_room
import app.fresence.ui.resources.home_have_invite
import app.fresence.ui.resources.home_invite_friend
import app.fresence.ui.resources.home_open_invite
import app.fresence.ui.resources.home_paste_empty
import app.fresence.ui.resources.room_no_internet
import app.fresence.ui.room.BelowBar
import app.fresence.ui.room.ClipFabLift
import app.fresence.ui.room.EditorVisit
import app.fresence.ui.room.HeaderSlot
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldMenuOverlay
import app.fresence.ui.room.JoinRows
import app.fresence.ui.room.LocalRoomSwipe
import app.fresence.ui.room.OverCards
import app.fresence.ui.room.PagerSlot
import app.fresence.ui.room.RoomHeader
import app.fresence.ui.room.RoomMenu
import app.fresence.ui.room.RoomPager
import app.fresence.ui.room.RoomPanelHost
import app.fresence.ui.room.RoomPanelLayer
import app.fresence.ui.room.RoomScroll
import app.fresence.ui.room.RoomSwipe
import app.fresence.ui.room.SettingsAction
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.FabDip
import app.fresence.ui.room.clip.FabMargin
import app.fresence.ui.room.fadesUnderBar
import app.fresence.ui.room.rememberHoldMenu
import app.fresence.ui.room.rememberRoomSwipe
import app.fresence.ui.room.sticker.FrontActions
import app.fresence.ui.room.sticker.PhotoAnswer
import app.fresence.ui.room.sticker.RefusedActions
import app.fresence.ui.room.sticker.SavedOrder
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerTool
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.ui.room.sticker.deviceShots
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.SeasonParticles
import app.fresence.ui.season.SeasonSnow
import app.fresence.ui.splash.findSplashLanding
import app.fresence.ui.status.StatusEvent
import app.fresence.ui.status.StatusState
import app.fresence.uikit.Button
import app.fresence.uikit.DOCK_TAG
import app.fresence.uikit.FrameAction
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.StatePart
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.plainText
import app.fresence.uikit.rememberFed
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.floatingSurface
import app.fresence.uikit.theme.lightEdge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val CompactWidth = 600.dp
private val ContentWidth = 560.dp
private val RoomsWidth = 1232.dp
private val AloneActionsHeight = 124.dp
private val DockInset = 16.dp

private fun homeWidthCap(layout: LayoutClass, inRoom: Boolean, samples: Boolean): Dp = when {
    !inRoom && !samples -> ContentWidth
    layout == LayoutClass.DESKTOP -> Dp.Unspecified
    else -> RoomsWidth
}
private val PanelInset = 4.dp

@Stable
class BesidePanel(val open: Boolean = false, val lag: () -> Dp = { 0.dp })

private fun homeInset(width: Dp, layout: LayoutClass): Dp = if (layout == LayoutClass.DESKTOP) ((width - HomeColumnWidth) / 2).coerceAtLeast(0.dp) else 0.dp

private fun homeLane(layout: LayoutClass, window: Dp, cap: Dp, wide: Boolean, under: Dp?): HomeLane {
    val width = if (cap == Dp.Unspecified) window else minOf(window, cap)
    val inset = homeInset(width, layout)
    return HomeLane(layout, homeLaneWidth(width - inset * 2, layout), wide, inset, under)
}

private fun Modifier.homeWidth(cap: Dp) = wrapContentWidth().widthIn(max = cap).fillMaxSize()

@Composable
private fun Modifier.topInset() = windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Top))

private fun Modifier.behindPanel(window: Dp, layout: LayoutClass, lag: () -> Dp) =
    offset { IntOffset((homeInset(window - lag(), layout) - homeInset(window, layout)).roundToPx(), 0) }
private val NeighbourSharedAfter = 500.milliseconds
private val ScrollStateSettle = 300.milliseconds
private val RestoredScrollWait = 5.seconds
private val MainButtonHeight = 52.dp
private val DockCorner = 28.dp
private val DockOvershoot = 24.dp
private val DockShape = RoundedCornerShape(topStart = DockCorner, topEnd = DockCorner)
private val PostsPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 120.dp)

@Composable
fun RoomsWithPanel(
    state: RoomsState,
    page: RoomPageState?,
    platform: Platform,
    onSettings: PageDoor,
    onRoomPage: (RoomId) -> Unit,
    status: StatusState,
    onEditCard: (EditorVisit) -> Unit,
    onClosePage: () -> Unit,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    postLayer: RoomPosts? = null,
    start: HomeStart? = null,
    onLink: (String) -> Unit = state::openLink,
    layout: LayoutClass = LayoutClass.PHONE,
    connection: ConnectionPanelHost? = null,
    onChangePhoto: (RoomId?) -> Unit = {},
) {
    val pageUi = page?.uiState?.collectAsStateWithLifecycle()
    val gone = pageUi?.value?.closed == true
    val closePage by rememberUpdatedState(onClosePage)
    LaunchedEffect(gone) { if (gone) closePage() }
    val panelTakes = if (page != null) RoomPanelWidth + PanelInset * 2 else 0.dp
    val panelTaken = animateDpAsState(panelTakes, Motion.panel(Dp.VisibilityThreshold), label = "home_beside_panel")
    val settling = rememberUpdatedState(panelTakes)
    val panelLag = remember { { panelTaken.value - settling.value } }
    Row(modifier.fillMaxSize()) {
        RoomsScreen(
            state, platform, onSettings, onRoomPage, status, onEditCard, onUpdate, Modifier.weight(1f),
            beside = BesidePanel(page != null, panelLag), postLayer = postLayer, start = start, onLink = onLink, layout = layout,
            connection = connection, onChangePhoto = onChangePhoto,
        )
        if (page != null) RoomPagePanel(page, platform, onBack = onClosePage, Modifier.padding(PanelInset), connection = connection?.state)
    }
}

@Composable
fun RoomsScreen(
    state: RoomsState,
    platform: Platform,
    onSettings: PageDoor,
    onRoomPage: (RoomId) -> Unit,
    status: StatusState,
    onEditCard: (EditorVisit) -> Unit,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    beside: BesidePanel = BesidePanel(),
    postLayer: RoomPosts? = null,
    start: HomeStart? = null,
    onLink: (String) -> Unit = state::openLink,
    layout: LayoutClass = LayoutClass.PHONE,
    connection: ConnectionPanelHost? = null,
    onChangePhoto: (RoomId?) -> Unit = {},
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    val sampleCards by state.sampleHome.cardsState.collectAsStateWithLifecycle()
    val overlay = state.overlayState.collectAsStateWithLifecycle()
    SideEffect { state.media.share = platform.mediaShare }
    val pages = remember(state) {
        @Composable { room: RoomId -> remember(room) { state.roomState(room) }.uiState.collectAsStateWithLifecycle() }
    }
    val haptics = rememberHaptics()
    LaunchedEffect(state, haptics) {
        snapshotFlow { state.tileActs.refusals }.drop(1).collect { haptics.play(Haptic.TILE_REFUSED) }
    }
    CompositionLocalProvider(LocalTileActs provides state.tileActs) {
        RoomsContent(
            ui, sampleCards, { overlay.value }, state, pages,
            state.media, connection, platform, onSettings, onRoomPage, status, onEditCard, onUpdate, modifier,
            beside, postLayer, start, onLink, layout, onChangePhoto,
        )
    }
}

@Composable
fun RoomsContent(
    ui: RoomsUiState,
    sampleCards: List<RoomCardUi>,
    overlay: () -> RoomsOverlayState,
    actions: HomeActions,
    pages: @Composable (RoomId) -> State<RoomUiState?>?,
    media: MediaFiles?,
    connection: ConnectionPanelHost?,
    platform: Platform,
    onSettings: PageDoor,
    onRoomPage: (RoomId) -> Unit,
    status: StatusState,
    onEditCard: (EditorVisit) -> Unit,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    beside: BesidePanel = BesidePanel(),
    postLayer: RoomPosts? = null,
    start: HomeStart? = null,
    onLink: (String) -> Unit = actions::openLink,
    layout: LayoutClass = LayoutClass.PHONE,
    onChangePhoto: (RoomId?) -> Unit = {},
) {
    val current = ui.rooms.firstOrNull { it.id == ui.current }
    val draft by remember(overlay) { derivedStateOf { overlay().draft } }
    val liveUi = rememberUpdatedState(ui)
    val working by rememberUpdatedState(ui.working)
    val nameField = remember { NameField() }
    val samples = if (ui.samples) sampleCards else emptyList()
    val arrival = rememberHomeArrival(ui, actions, start, samples.size)
    val aloneCards = remember { OwnCardHeights() }
    DisposableEffect(actions) {
        actions.screen(true)
        onDispose { actions.screen(false) }
    }
    val hold = rememberHoldMenu(ui.quick)
    val touch = remember(actions, hold, media, overlay) { SampleTouch(actions, hold, media, overlay) }
    val swipe = rememberRoomSwipe()
    val roomPanel = remember { RoomPanelHost() }
    BoxWithConstraints(modifier.fillMaxSize().endsRenameOnTouchOutside(nameField, LocalFocusManager.current)) {
        val wide = homeLanes(maxWidth, layout) > 1
        val inviteFirst = homeMode(current, samples.isNotEmpty(), wide) as? HomeMode.InviteFirst
        swipe.fabHidden = inviteFirst != null
        val ownCard = rememberOwnCard(ui, actions, start, platform, nameField, arrival, postLayer?.own)
        val cardsHeight = with(LocalDensity.current) { aloneCards.of(current?.id).toDp() }
        val actionsFit = cardsHeight + AloneActionsHeight <= maxHeight - HeaderSlot - CardsPadding.calculateTopPadding() * 2
        val dockBottom = inviteFirst != null && (maxWidth < CompactWidth || (inviteFirst.beside && !actionsFit))
        val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        val shown = current
        val friend = rememberFirstFriend(ui.handoff, current?.id, pages)
        var freed by remember(current == null) { mutableIntStateOf(0) }
        var dockHeight by remember { mutableIntStateOf(0) }
        val under = with(LocalDensity.current) { dockHeight.toDp() }
        val dockCap = homeWidthCap(layout, current != null, samples.isNotEmpty())
        val phone = minOf(maxWidth, dockCap) < CompactWidth
        val snowing = LocalSeason.current?.particles == SeasonParticles.SNOW && current != null
        AnimatedVisibility(snowing, enter = fadeIn(effects), exit = fadeOut(effects), label = "season_snow") { SeasonSnow() }
        KeyedContent(
            HomeRooms(ui.rooms, current, ui.reading),
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Horizontal)),
            transitionSpec = {
                if (!initialState.value.reading && ownRoomArrives(initialState.value.current, targetState.value.current)) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    // Two different layouts: one leaves before the other comes, or they show through each other.
                    fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)
                }
            },
            contentAlignment = Alignment.TopCenter,
            label = "rooms_presence",
            contentKey = { (it.current == null) to it.reading },
        ) { (rooms, current, reading) ->
            val swappedOut = transition.targetState == EnterExitState.PostExit && !reading && ownRoomArrives(current, shown)
            val cap = homeWidthCap(layout, current != null, samples.isNotEmpty())
            val lane = homeLane(layout, maxWidth, cap, wide, if (phone) under else null)
            // The page of the last room that was left fades out without its invite.
            val mode = homeMode(current, samples.isNotEmpty() && shown != null, wide, friend.card, handedOff = freed > 0)
            Column(Modifier.graphicsLayer { alpha = if (swappedOut) 0f else 1f }.behindPanel(maxWidth, layout, beside.lag).homeWidth(cap)) {
                when (mode) {
                    HomeMode.NoRoom -> {
                        NoRoomBar(onSettings, connection, start?.account, start?.onShowCode, Modifier.topInset().padding(horizontal = lane.inset))
                        Box(Modifier.weight(1f)) {
                            if (!reading) ZeroRooms(ui, actions, media, platform, hold, start, samples, ownCard, onLink, arrival, touch, lane)
                        }
                    }

                    is HomeMode.InRoom -> {
                        val motion = remember(effects) { InviteMotion(effects) }
                        val fadingDock = mode is HomeMode.Handoff && dockHeight > 0
                        val inviteActions: @Composable () -> Unit = {
                            ZeroActions(platform, { actions.inviteTo(mode.room.id) }, !working, onLink, rememberJoinByLink(actions, platform.hasHover))
                        }
                        val join = rememberJoinByLink(actions, platform.hasHover)
                        val undockedInvite: @Composable () -> Unit = {
                            Folding(mode is HomeMode.InviteFirst && !dockBottom, motion) {
                                inviteActions()
                            }
                        }
                        val samplesBlock: @Composable (ExpandFollow) -> Unit = { follow ->
                            when (mode) {
                                is HomeMode.Handoff -> SamplesHandoff(sampleCards, mode.friend, follow) { left ->
                                    freed = left + if (fadingDock) dockHeight else 0
                                    actions.handoffShown()
                                }

                                is HomeMode.HandedOff -> Spacer(Modifier.height(with(LocalDensity.current) { freed.toDp() }))

                                is HomeMode.Cards, is HomeMode.InviteFirst ->
                                    AnimatedVisibility(samples.isNotEmpty() || liveUi.value.handoff != null, enter = EnterTransition.None, exit = motion.exit) {
                                        Column {
                                            undockedInvite()
                                            SamplesBlock(sampleCards, start?.onDemo, follow = follow, entry = arrival.entry, touch = touch)
                                        }
                                    }
                            }
                        }
                        val place = if (wide) {
                            samplesBeside(
                                samples,
                                start?.onDemo,
                                touch,
                                undockedInvite,
                                onCardHeight = aloneCards::report,
                                entry = arrival.entry,
                                onArrive = actions::handoffShown,
                            )
                        } else {
                            SamplesPlace.Below(actions::handoffShown.takeIf { friend.hadRow }, samplesBlock)
                        }
                        val docked = fadingDock || dockBottom
                        val bottomEdge = WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Bottom)
                        Box(Modifier.weight(1f)) {
                            Box(if (docked) Modifier.consumeWindowInsets(bottomEdge) else Modifier.windowInsetsPadding(bottomEdge)) {
                                SwitchableRooms(
                                    ui, overlay, actions, invites = actions, stickers = actions, pages, media, connection, rooms, mode.room, !beside.open, hold,
                                    swipe, roomPanel, onSettings, onRoomPage, onUpdate, postLayer != null && inviteFirst == null,
                                    platform.clipRecorder != null, platform.hasHover, ownCard = ownCard,
                                    samples = place, onSignIn = start?.onShowCode.takeIf { mode is HomeMode.InviteFirst },
                                    lane = lane,
                                    under = if (docked) under else 0.dp,
                                    restoredScroll = platform.scrollRestore?.let { it::take } ?: { null },
                                )
                            }
                            if (!phone) {
                                val at = Modifier.align(lane.dockPlace).padding(horizontal = lane.inset)
                                HomeDock(mode, dockBottom, fadingDock, { dockHeight = it }, at, lane.dockWidth) {
                                    ZeroActions(platform, { actions.inviteTo(mode.room.id) }, !working && !fadingDock, onLink, join)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (phone) {
            val mode = homeMode(current, samples.isNotEmpty(), wide, friend.card, handedOff = freed > 0)
            PhoneDock(mode, current == null || dockBottom, dockHeight, { dockHeight = it }, dockCap, ui, actions, platform, start, current?.id, onLink)
        }
        if (postLayer != null) {
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalRoomSwipe provides swipe) { postLayer.layer(this) }
            }
        }
        RoomPanelLayer(roomPanel)
        val runner = LocalRunner.current
        val noRoom = stringResource(Res.string.hold_sticker_full)
        HoldMenuOverlay(
            hold,
            status,
            onFull = { runner.tell(noRoom, NoticeKind.ERROR) },
            dims = !platform.hasHover,
            hover = platform.hasHover,
            onChangePhoto = { onChangePhoto(current?.id) },
            onRename = { hold.holder?.nameEdit?.open = true },
            onEditCard = { tile -> onEditCard(EditorVisit(current?.id, tile)) },
            onSticker = { friend ->
                stickerPlaceOf(ui, sampleCards, friend.account)?.let { (room, name) ->
                    actions.openDraft(
                        StickerDraft(
                            room, friend.account, friend.name, hold.card, name, friend.stickers, inPlace = platform.hasHover,
                            kept = actions.keptSticker(room, friend.account),
                            tool = if (platform.hasHover) StickerTool.PEN else StickerTool.TEXT,
                        ),
                    )
                }
            },
        )
        StickerLayer(overlay, sampleCards, actions, pages, hold, underThumb = !platform.hasHover, camera = platform.stillCamera)
        draft?.let { open ->
            StickerDraftLayers(open, onStick = actions::stickDraft, onClose = { actions.closeSticker(open) })
        }
    }
    status.ui.collectAsStateWithLifecycle().value.events.firstOrNull()?.let { event ->
        RoomFailure(event, (event as StatusEvent.Failed).error, null, connection?.state) { status.consumed(event) }
    }
    EntryLayers(overlay, working, platform, actions)
    ui.events.firstOrNull()?.let { event ->
        val failed = event as RoomsEvent.Failed
        RoomFailure(event, failed.error, failed.retry, connection?.state) { actions.consumed(event) }
    }
}

@Composable
private fun BoxScope.StickerLayer(
    overlay: () -> RoomsOverlayState,
    sampleCards: List<RoomCardUi>,
    stickers: StickerActions,
    pages: @Composable (RoomId) -> State<RoomUiState?>?,
    hold: HoldMenu,
    underThumb: Boolean,
    camera: StillCamera?,
) {
    overlay().stickers?.let { open ->
        val roomUi = if (open.room == SamplesRoom) null else pages(open.room)?.value
        val card = personCardOf(open.room, open.owner, roomUi, sampleCards)
        val draft = overlay().draft
        val stickBack = stickBackOn(open, draft, hold, stickers, inPlace = !underThumb) { personCardOf(open.room, it, roomUi, sampleCards) }
        key(open) {
            StickerViewer(
                stickers = card?.stickers.orEmpty(),
                start = open.index,
                rowBounds = open.rowBounds,
                canTear = { id ->
                    card?.canTear == true && (card.me || card.stickers.lastOrNull()?.sticker?.id == id.bytes) &&
                        card.stickers.none { it.notSent && it.sticker.id == id.bytes }
                },
                onTear = { id -> card != null && stickers.tear(open.room, card, id) },
                onClose = stickers::closeStickers,
                modifier = Modifier.graphicsLayer { alpha = 1f - (draft?.takeIf { it.continued != null }?.arrival?.invoke() ?: 0f).coerceIn(0f, 1f) },
                savedOrder = SavedOrder(stickers.stickerOrder(open.room, open.owner)) { stickers.orderStickers(open.room, open.owner, it) },
                onNotesMount = stickers::stickerNotesDrawn,
                underThumb = underThumb,
                actions = FrontActions(
                    stickBack,
                    viewfinder = camera != null,
                    onExchange = { stickers.exchangeInFront(open.room, open.owner, it, viewfinder = camera != null) },
                    answer = camera?.let {
                        PhotoAnswer(it, deviceShots, stickers::exchangeWithoutCamera) { id, file -> stickers.answerExchange(open.room, open.owner, id, file) }
                    },
                ) {
                    RefusedActions(onResend = { stickers.resendSticker(it) }, onDiscard = { stickers.discardSticker(it) })
                },
            )
        }
    }
}

private fun ownRoomArrives(from: RoomItem?, to: RoomItem?) = from == null && to?.alone == true

private data class HomeRooms(val rooms: List<RoomItem>, val current: RoomItem?, val reading: Boolean)

private class LeftRoom(var ui: RoomUiState? = null)

@Composable
internal fun HomeBar(onSettings: PageDoor, connection: ConnectionPanelHost?, modifier: Modifier = Modifier, title: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().height(HeaderSlot).onGloballyPositioned { connection?.anchor = it }.padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        title()
        connection?.let {
            ConnectionIcon(it)
            ServerBell(it)
        }
        connection?.tileSign?.invoke()
        SettingsAction(onSettings)
    }
}

@Composable
internal fun HomeTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MaterialTheme.typography.titleSmall, maxLines = 1)
}

@Composable
private fun SwitchedRoomPage(
    handoff: AccountId?,
    overlay: () -> RoomsOverlayState,
    actions: RoomsActions,
    stickers: StickerActions,
    pages: @Composable (RoomId) -> State<RoomUiState?>?,
    media: MediaFiles?,
    item: RoomItem,
    page: PagerSlot,
    hold: HoldMenu,
    fabDip: FabDip?,
    onUpdate: () -> Unit,
    ownCard: OwnCard,
    samples: SamplesPlace,
    layout: LayoutClass,
    inset: Dp,
    under: Dp,
    bar: Dp,
    restoredScroll: (RoomId) -> Int?,
) {
    val scroll = rememberScrollState()
    MarkFrames(FrameAction.SCROLL) { scroll.isScrollInProgress }
    val marks = LocalFrameMarks.current
    LaunchedEffect(scroll, marks) {
        snapshotFlow { scroll.value }.collectLatest { value ->
            delay(ScrollStateSettle)
            marks.state(StatePart.SCROLL, value.toString())
        }
    }
    val takeScroll by rememberUpdatedState(restoredScroll)
    LaunchedEffect(item.id) {
        val target = takeScroll(item.id) ?: return@LaunchedEffect
        withTimeoutOrNull(RestoredScrollWait) { snapshotFlow { scroll.maxValue }.first { it >= target } }
        scroll.scrollTo(target)
    }
    val left = remember(item.id) { LeftRoom() }
    val roomUi = pages(item.id)?.value
    val cards = roomUi?.also { left.ui = it } ?: left.ui ?: return
    if (page.shown) NotSentNotice(cards.notSentCount)
    val viewingStickers by remember(item.id, overlay) { derivedStateOf { overlay().viewingStickers(item.id) } }
    val reveal by remember(item.id, overlay) { derivedStateOf { overlay().reveal?.takeIf { it.room == item.id } } }
    val incoming by remember(item.id, overlay) { derivedStateOf { overlay().incomingSticker(item.id) } }
    RoomScroll(page, scroll) {
        RoomCards(
            cards,
            onUpdate = onUpdate,
            onLeave = { actions.leave(item.id) },
            Modifier.fillMaxSize(),
            contentPadding = BelowBar(bar, (if (fabDip != null) PostsPadding else CardsPadding).above(under).sides(inset)),
            fabDip = fabDip,
            layout = layout,
            scroll = scroll,
            mounted = page.mountedCards(cards.cards.size, scroll),
            cardsEnter = { page.shown },
            hold = hold,
            reveal = reveal,
            onReveal = actions::revealed,
            media = media,
            incomingSticker = incoming,
            onOpenSticker = { card, index, bounds, row -> stickers.openStickers(item.id, card.account, index, bounds, row) },
            viewingStickers = viewingStickers,
            stickerOrder = { owner -> stickers.stickerOrder(item.id, owner) },
            own = ownCard,
            samples = samples,
            handoff = handoff,
        )
    }
}

@Composable
private fun SwitchableRooms(
    ui: RoomsUiState,
    overlay: () -> RoomsOverlayState,
    actions: RoomsActions,
    invites: InviteActions,
    stickers: StickerActions,
    pages: @Composable (RoomId) -> State<RoomUiState?>?,
    media: MediaFiles?,
    connection: ConnectionPanelHost?,
    rooms: List<RoomItem>,
    current: RoomItem,
    bar: Boolean,
    hold: HoldMenu,
    swipe: RoomSwipe,
    roomPanel: RoomPanelHost,
    onSettings: PageDoor,
    onRoomPage: (RoomId) -> Unit,
    onUpdate: () -> Unit,
    fabClearance: Boolean,
    clipFab: Boolean,
    readsCopied: Boolean,
    onSignIn: (() -> Unit)?,
    ownCard: OwnCard,
    samples: SamplesPlace,
    lane: HomeLane,
    under: Dp,
    restoredScroll: (RoomId) -> Int?,
) {
    val keys = remember(rooms) { rooms.map { it.id.bytes.hex() } }
    val byKey = remember(rooms) { rooms.associateBy { it.id.bytes.hex() } }
    val selected = current.id.bytes.hex()
    val morphFab = fabClearance && clipFab
    swipe.want(selected)
    val roomShown = remember(swipe) { { room: RoomId -> if (swipe.rooms.isEmpty()) 1f else swipe.titleShown(room.bytes.hex()) } }
    SideEffect {
        swipe.primed = { roomPanel.openAtRest }
        roomPanel.resting = { swipe.settled }
        roomPanel.roomShown = roomShown
    }
    val byKeyNow = rememberUpdatedState(byKey)
    val currentNow = rememberUpdatedState(current)
    val shown = rememberFed(swipe) { swipe.visible?.let(byKeyNow.value::get) ?: currentNow.value }
    val shownNow = rememberUpdatedState(shown)
    val selectedNow = rememberUpdatedState(selected)
    val statusBar = WindowInsets.safeDrawingWithoutKeyboard.asPaddingValues().calculateTopPadding()
    val barHeight = statusBar + if (bar) HeaderSlot else 0.dp
    MarkFrames(FrameAction.ROOM_SWITCH, swipe.progress) { swipe.travelling }
    RoomSwipe(
        keys,
        { selectedNow.value },
        onSelect = { key -> byKey[key]?.let { actions.select(it.id) } },
        hint = { key -> Text(byKey[key]?.name.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1) },
        hintBottom = if (morphFab) FabMargin + ClipFabLift else 0.dp,
        hintFab = ClipFabSize.takeIf { morphFab },
        swipe = swipe,
    ) {
        CatRoom(actions.cat, selected, { swipe.switching || hold.open || roomPanel.open || overlay().asking }, { swipe.scrolling }, barHeight) {
            Box(Modifier.fillMaxSize()) {
                if (bar) {
                    VisibleRoomHeader(
                        ui.joins, actions, invites, connection, byKey, { shownNow.value }, swipe, roomPanel, onSettings, onRoomPage, readsCopied, onSignIn,
                        OverCards.padding(top = statusBar).padding(horizontal = lane.inset),
                    )
                }
                Box(Modifier.fillMaxSize().fadesUnderBar(swipe, barHeight).consumeWindowInsets(PaddingValues(top = statusBar))) {
                    RoomPager(keys, { selectedNow.value }, bar = barHeight) { key, page ->
                        val room = byKey.getValue(key)
                        val here = room.id == ui.current
                        SwitchedRoomPage(
                            ui.handoff.takeIf { here }, overlay, actions, stickers, pages, media, room, page,
                            hold, swipe.fabDip.takeIf { fabClearance }, onUpdate, ownCard, samples.onPage(room.id),
                            lane.layout, lane.inset, under, barHeight, restoredScroll,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VisibleRoomHeader(
    joins: List<JoinRowItem>,
    actions: RoomsActions,
    invites: InviteActions,
    connection: ConnectionPanelHost?,
    byKey: Map<String, RoomItem>,
    shown: () -> RoomItem,
    swipe: RoomSwipe,
    roomPanel: RoomPanelHost,
    onSettings: PageDoor,
    onRoomPage: (RoomId) -> Unit,
    readsCopied: Boolean,
    onSignIn: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val room = shown()
    val onJoinRoom = rememberJoinByLink(invites, readsCopied)
    val rooms = remember(byKey) { byKey.values.toList() }
    val menu = remember(rooms, room.id, room.canInvite, joins, actions, invites, swipe, onRoomPage, onJoinRoom) {
        RoomMenu(
            rooms,
            room.id,
            onSelect = { id -> if (!swipe.pick(id.bytes.hex())) actions.select(id) },
            onInvite = { invites.inviteTo(room.id) }.takeIf { room.canInvite },
            onMembers = { onRoomPage(room.id) },
            joins = joins,
            onCancelJoin = invites::cancelJoin,
            onMute = actions::setMuted,
            onNewRoom = invites::openNewRoom,
            onJoinRoom = onJoinRoom,
        )
    }
    RoomHeader(menu, roomPanel, onSettings, modifier, connection, onSignIn)
}

@Composable
private fun ZeroRooms(
    ui: RoomsUiState,
    actions: HomeActions,
    media: MediaFiles?,
    platform: Platform,
    hold: HoldMenu,
    start: HomeStart?,
    samples: List<RoomCardUi>,
    ownCard: OwnCard,
    onLink: (String) -> Unit,
    arrival: HomeArrival,
    touch: SampleTouch,
    lane: HomeLane,
) {
    val firstUi = start?.account?.ui?.collectAsStateWithLifecycle()?.value
    val real = ui.own?.takeIf { firstUi == null || firstUi.done }
    val preview = start?.takeIf { firstUi?.done == false }?.let { previewCard(firstUi!!, it.account.set, ui.roomlessReadings, platform) }
    val own = real ?: preview
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val entry = arrival.entry
    val cards = remember(own) { RoomUiState("", listOfNotNull(own), updateNeeded = false, joining = false) }
    val ownCards: @Composable (Modifier, SamplesPlace, Dp) -> Unit = { modifier, place, under ->
        RoomCards(
            cards,
            onUpdate = {},
            onLeave = {},
            modifier,
            contentPadding = PaddingValues(start = lane.inset, top = CardsPadding.calculateTopPadding(), end = lane.inset, bottom = under),
            hold = hold.takeIf { real != null },
            media = media.takeIf { real != null },
            own = ownCard,
            samples = place,
            layout = lane.layout,
            maxLanes = if (place is SamplesPlace.Beside) maxLanesOf(lane.layout) else 1,
        )
    }
    val roomName = stringResource(Res.string.home_default_room)
    val onInvite = { if (real != null) actions.inviteFriend(roomName) }
    val actionsRow: @Composable () -> Unit = {
        NoticeAnchor {
            ZeroActions(platform, onInvite, enabled = !ui.working && real != null, onLink, rememberJoinByLink(actions, platform.hasHover), firstUi)
        }
    }
    val joins: @Composable () -> Unit = { Joins(ui, actions) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (lane.wide && samples.isNotEmpty()) {
            val motion = remember(effects) { InviteMotion(effects) }
            var cardsHeight by remember { mutableIntStateOf(0) }
            val actionsFit = with(LocalDensity.current) { cardsHeight.toDp() } + AloneActionsHeight <= maxHeight
            val beside = samplesBeside(
                samples,
                start?.onDemo,
                touch,
                entry = entry,
                under = {
                    joins()
                    Folding(actionsFit, motion) { actionsRow() }
                },
                onCardHeight = { _, height -> cardsHeight = height },
            )
            val landing = Modifier.findSplashLanding { entry.landing = it }
            CardsUnderDock(!actionsFit, lane.dockPlace, { modifier, under -> ownCards(modifier, beside, under) }, landing) { measured ->
                Folding(!actionsFit, motion) {
                    val dock = Modifier.padding(start = lane.inset).offset(x = -DockInset).then(lane.dockWidth).dockSurface()
                    Box(dock.then(measured).padding(start = 16.dp, top = 8.dp, end = 16.dp)) { actionsRow() }
                }
            }
        } else if (lane.under == null) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Bottom))) {
                ownCards(
                    Modifier.weight(1f, fill = false),
                    samplesBelow(samples, start?.onDemo, entry, touch, actionsRow),
                    0.dp,
                )
                joins()
            }
        } else {
            val bottomEdge = WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Bottom)
            ownCards(Modifier.fillMaxSize().consumeWindowInsets(bottomEdge), samplesBelow(samples, start?.onDemo, entry, touch), lane.under)
        }
    }
}

// As in the room, the cards scroll under the dock, padded by its height.
@Composable
private fun CardsUnderDock(
    docked: Boolean,
    place: Alignment,
    cards: @Composable (Modifier, Dp) -> Unit,
    modifier: Modifier = Modifier,
    dock: @Composable (measured: Modifier) -> Unit,
) {
    var height by remember { mutableIntStateOf(0) }
    val under = with(LocalDensity.current) { height.toDp() }
    val bottomEdge = WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Bottom)
    Box(Modifier.fillMaxSize().then(modifier)) {
        val insets = if (docked) Modifier.consumeWindowInsets(bottomEdge) else Modifier.windowInsetsPadding(bottomEdge)
        cards(Modifier.fillMaxSize().then(insets), if (docked) under else 0.dp)
        Box(Modifier.align(place)) { dock(Modifier.onSizeChanged { height = it.height }) }
    }
}

// `under` is the height of the phone dock the home draws over its cards, null where the dock is inside them.
private class HomeLane(val layout: LayoutClass, width: Dp, val wide: Boolean, val inset: Dp, val under: Dp?) {
    val dockWidth: Modifier = if (wide) Modifier.width(width + DockInset * 2) else Modifier.fillMaxWidth()
    val dockPlace: Alignment = if (wide) Alignment.BottomStart else Alignment.BottomCenter
}

private fun samplesBelow(samples: List<RoomCardUi>, onDemo: (() -> Unit)?, entry: LaunchEntry, touch: SampleTouch, head: @Composable () -> Unit = {}) =
    SamplesPlace.Below { follow ->
        head()
        if (samples.isNotEmpty()) SamplesBlock(samples, onDemo, follow = follow, entry = entry, touch = touch)
        Spacer(Modifier.height(8.dp))
    }

@Composable
private fun Folding(shown: Boolean, motion: InviteMotion, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, enter = motion.enter, exit = motion.exit) { content() }

private class InviteMotion(effects: FiniteAnimationSpec<Float>) {
    val enter = fadeIn(effects) + expandVertically(Motion.page(IntSize.VisibilityThreshold), expandFrom = Alignment.Top)
    val exit = fadeOut(effects) + shrinkVertically(Motion.page(IntSize.VisibilityThreshold), shrinkTowards = Alignment.Top)
}

@Composable
private fun Modifier.dockSurface(): Modifier {
    val fill = MaterialTheme.colorScheme.floatingSurface
    val edge = MaterialTheme.colorScheme.lightEdge()
    return testTag(DOCK_TAG).drawBehind {
        val plate = DockShape.createOutline(Size(size.width, size.height + DockOvershoot.toPx()), layoutDirection, this)
        drawOutline(plate, fill)
        edge?.let { drawOutline(plate, it.brush, style = Stroke(it.width.toPx())) }
    }
}

private fun PaddingValues.above(under: Dp) = if (under == 0.dp) {
    this
} else {
    object : PaddingValues by this {
        override fun calculateBottomPadding() = this@above.calculateBottomPadding() + under
    }
}

private fun PaddingValues.sides(extra: Dp) = if (extra == 0.dp) {
    this
} else {
    PaddingValues(
        start = calculateStartPadding(LayoutDirection.Ltr) + extra,
        top = calculateTopPadding(),
        end = calculateEndPadding(LayoutDirection.Ltr) + extra,
        bottom = calculateBottomPadding(),
    )
}

internal fun Modifier.bleed(edge: Dp) = layout { measurable, constraints ->
    val px = edge.roundToPx()
    val wide = measurable.measure(constraints.copy(minWidth = constraints.minWidth + 2 * px, maxWidth = constraints.maxWidth + 2 * px))
    layout(wide.width - 2 * px, wide.height) { wide.place(-px, 0) }
}

@Composable
private fun Joins(ui: RoomsUiState, actions: HomeActions) {
    Box(Modifier.animateContentSize(Motion.page(IntSize.VisibilityThreshold))) {
        if (ui.joins.isNotEmpty()) JoinRows(ui.joins, actions::cancelJoin, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun HomeDock(
    mode: HomeMode?,
    docked: Boolean,
    fading: Boolean,
    onHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
    widthModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (mode is HomeMode.HandedOff) return
    val report by rememberUpdatedState(onHeight)
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val motion = remember(effects) { InviteMotion(effects) }
    val alpha by animateFloatAsState(if (fading) 0f else 1f, effects, label = "dock_fade")
    // The dock folds within a room. Coming from or going to the home without rooms it only fades, in step with the homes.
    val presence = updateTransition((mode != null && (docked || fading)) to mode?.let { it is HomeMode.NoRoom }, label = "dock_presence")
    val swapped = presence.segment.initialState.second != presence.segment.targetState.second
    Box(modifier.windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Horizontal))) {
        presence.AnimatedVisibility(
            visible = { it.first },
            enter = if (swapped) fadeIn(Motion.swapIn) else motion.enter,
            exit = if (swapped) fadeOut(Motion.swapOut) else motion.exit,
        ) {
            val plate = widthModifier.graphicsLayer { this.alpha = alpha }.dockSurface().onSizeChanged { report(it.height) }
            // A dock that folded away has no height to fade out or to leave behind after a handoff.
            DisposableEffect(Unit) { onDispose { report(0) } }
            Box(plate.padding(start = 16.dp, top = 8.dp, end = 16.dp)) { content() }
        }
    }
}

// One phone dock for the home without rooms and for the first room, so what it shows changes in place.
@Composable
private fun BoxScope.PhoneDock(
    mode: HomeMode,
    docked: Boolean,
    height: Int,
    onHeight: (Int) -> Unit,
    cap: Dp,
    ui: RoomsUiState,
    actions: HomeActions,
    platform: Platform,
    start: HomeStart?,
    room: RoomId?,
    onLink: (String) -> Unit,
) {
    val fading = mode is HomeMode.Handoff && height > 0
    val at = Modifier.align(Alignment.BottomCenter).widthIn(max = cap)
    HomeDock(mode.takeUnless { ui.reading }, docked, fading, onHeight, at, Modifier.fillMaxWidth()) {
        val first = start?.account?.ui?.collectAsStateWithLifecycle()?.value
        val real = ui.own != null && first?.done != false
        val roomName = stringResource(Res.string.home_default_room)
        Column {
            if (room == null) Joins(ui, actions)
            NoticeAnchor {
                ZeroActions(
                    platform,
                    onInvite = {
                        if (room != null) {
                            actions.inviteTo(room)
                        } else if (real) {
                            actions.inviteFriend(roomName)
                        }
                    },
                    enabled = !ui.working && !fading && (room != null || real),
                    onLink,
                    rememberJoinByLink(actions, platform.hasHover),
                    first.takeIf { room == null },
                )
            }
        }
    }
}

private sealed interface MainAction {
    data object Invite : MainAction

    data object Creating : MainAction

    data object OpenInvite : MainAction

    data class Wait(val wait: FirstWait) : MainAction
}

@Composable
private fun waitText(wait: FirstWait): String = when (wait) {
    FirstWait.NoNetwork -> stringResource(Res.string.room_no_internet)
    FirstWait.Unreached -> stringResource(Res.string.connection_unreached)
    is FirstWait.Limited -> wait.minutes?.let { pluralStringResource(Res.plurals.home_account_later_minutes, it, it) }
        ?: stringResource(Res.string.home_account_later)
}

@Composable
private fun MainLabel(action: MainAction) {
    val text = when (action) {
        MainAction.Invite -> stringResource(Res.string.home_invite_friend)
        MainAction.OpenInvite -> stringResource(Res.string.home_open_invite)
        MainAction.Creating -> stringResource(Res.string.home_account_creating)
        is MainAction.Wait -> waitText(action.wait)
    }
    val symbol = when (action) {
        MainAction.Invite -> "person_add"
        MainAction.OpenInvite -> "confirmation_number"
        MainAction.Creating -> null
        is MainAction.Wait -> if (action.wait is FirstWait.Limited) null else "wifi_off"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (action == MainAction.Creating) {
            LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
            Spacer(Modifier.size(12.dp))
        }
        if (symbol != null) {
            Symbol(symbol, size = 24.dp)
            Spacer(Modifier.size(12.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ZeroActions(
    platform: Platform,
    onInvite: () -> Unit,
    enabled: Boolean,
    onLink: (String) -> Unit,
    onJoin: () -> Unit,
    first: FirstAccountUi? = null,
) {
    val copiedLinks = remember(platform) { platform.copiedLink ?: flowOf(false) }
    val linkCopied by copiedLinks.collectAsStateWithLifecycle(false)
    val paste = rememberPasteInvite(onLink)
    val wait = first?.wait
    val main = when {
        wait != null -> MainAction.Wait(wait)
        linkCopied -> MainAction.OpenInvite
        first?.done == false -> MainAction.Creating
        else -> MainAction.Invite
    }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val ready = main == MainAction.OpenInvite || enabled && main == MainAction.Invite
        MainButton(main, ready, onClick = { if (main == MainAction.OpenInvite) paste() else onInvite() })
        SideButton(invites = main == MainAction.OpenInvite, enabled, onInvite, onJoin)
    }
}

private data class MainFace(val action: MainAction, val ready: Boolean)

@Composable
private fun MainButton(main: MainAction, ready: Boolean, onClick: () -> Unit) {
    val colors = ButtonDefaults.buttonColors()
    val fill = animateColorAsState(
        if (ready) colors.containerColor else colors.disabledContainerColor,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "main_fill",
    )
    val touches = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = ready,
        interactionSource = touches,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
        colors = colors.copy(containerColor = Color.Transparent, disabledContainerColor = Color.Transparent),
        contentPadding = PaddingValues(),
    ) {
        // The fill animates in the draw phase. It covers the button's indication, so that is drawn again above it.
        Box(
            Modifier.weight(1f).heightIn(min = MainButtonHeight)
                .drawBehind { drawRect(fill.value) }
                .indication(touches, LocalIndication.current)
                .padding(ButtonDefaults.ContentPadding),
            contentAlignment = Alignment.Center,
        ) {
            KeyedContent(
                MainFace(main, ready),
                transitionSpec = { (fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)).using(null) },
                contentAlignment = Alignment.Center,
                contentKey = { (action, _) -> (action as? MainAction.Wait)?.wait?.let { it::class } ?: action::class },
                label = "main_action",
            ) { face ->
                val ink = if (face.ready) colors.contentColor else colors.disabledContentColor
                CompositionLocalProvider(LocalContentColor provides ink) { MainLabel(face.action) }
            }
        }
    }
}

@Composable
private fun SideButton(invites: Boolean, canInvite: Boolean, onInvite: () -> Unit, onJoin: () -> Unit) {
    TextButton(
        onClick = if (invites) onInvite else onJoin,
        enabled = !invites || canInvite,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shapes = ButtonDefaults.shapes(),
    ) {
        AnimatedContent(invites, transitionSpec = { entrySwap() }, contentAlignment = Alignment.Center, label = "side_action") { invite ->
            if (invite) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Symbol("person_add", size = ButtonDefaults.IconSize)
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(Res.string.home_invite_friend))
                }
            } else {
                Text(stringResource(Res.string.home_have_invite))
            }
        }
    }
}

@Composable
private fun rememberJoinByLink(invites: InviteActions, readsCopied: Boolean): () -> Unit {
    val runner = LocalRunner.current
    val clipboard = LocalClipboard.current
    return remember(invites, readsCopied, runner, clipboard) {
        { runner.run("copied_invite", { if (readsCopied) clipboard.plainText() else null }) { invites.openJoinByLink(it) } }
    }
}

@Composable
internal fun rememberPasteInvite(onLink: (String) -> Unit): () -> Unit {
    val runner = LocalRunner.current
    val clipboard = LocalClipboard.current
    val latest by rememberUpdatedState(onLink)
    return remember(runner, clipboard) {
        {
            runner.run("paste_invite", { clipboard.getClipEntry()?.plainText()?.trim().orEmpty() }) { link ->
                if (link.isEmpty()) runner.tell(loadString(Res.string.home_paste_empty), NoticeKind.ERROR) else latest(link)
            }
        }
    }
}
