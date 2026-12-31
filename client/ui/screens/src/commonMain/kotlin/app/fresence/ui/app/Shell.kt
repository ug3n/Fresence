package app.fresence.ui.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.entryProvider
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.tile.AccessState
import app.fresence.card.tile.LocalAccess
import app.fresence.card.tile.RestrictedAccessHint
import app.fresence.media.LocalLogError
import app.fresence.media.LocalLogWarn
import app.fresence.model.Agent
import app.fresence.model.ModelSource
import app.fresence.model.RoomAdmin
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.inviteLinkOrNull
import app.fresence.model.scene.TileSize
import app.fresence.ui.Packs
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionPanelLayer
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.connection.ServerDialog
import app.fresence.ui.connection.ServerState
import app.fresence.ui.editor.AgentLineSheet
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorCardPictures
import app.fresence.ui.editor.EditorSaves
import app.fresence.ui.editor.EditorSavingNotice
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.PackPreviewSheet
import app.fresence.ui.editor.PackPreviewState
import app.fresence.ui.editor.askedIn
import app.fresence.ui.editor.sets.PanelSets
import app.fresence.ui.editor.sets.SetsPage
import app.fresence.ui.editor.sets.SetsState
import app.fresence.ui.editor.widePane
import app.fresence.ui.energy.EnergyScreen
import app.fresence.ui.factory.AgentSign
import app.fresence.ui.factory.AgentSignChip
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.FactoryScreen
import app.fresence.ui.factory.FactoryState
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.feedback.ReportLayer
import app.fresence.ui.layer.OverlayLayers
import app.fresence.ui.media.PostLine
import app.fresence.ui.media.PostRequest
import app.fresence.ui.media.PostState
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.FirstAccount
import app.fresence.ui.onboarding.LeaveRoomsSheet
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.LinkDone
import app.fresence.ui.onboarding.LinkPeer
import app.fresence.ui.onboarding.NewScanScreen
import app.fresence.ui.onboarding.NewScanState
import app.fresence.ui.onboarding.NewShowScreen
import app.fresence.ui.onboarding.NewShowState
import app.fresence.ui.onboarding.OutsideLinkConfirm
import app.fresence.ui.onboarding.problemText
import app.fresence.ui.onboarding.starterSets
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.layoutClass
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.platform.shareText
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.home_default_room
import app.fresence.ui.resources.join_invalid
import app.fresence.ui.resources.join_waits_account
import app.fresence.ui.resources.joining_admitted_open
import app.fresence.ui.resources.onboarding_random_names
import app.fresence.ui.resources.room_refused_notice
import app.fresence.ui.resources.room_removed_notice
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.HomeStart
import app.fresence.ui.rooms.InviteShelf
import app.fresence.ui.rooms.JoinSheet
import app.fresence.ui.rooms.JoinState
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.RoomsWithPanel
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.activeSeason
import app.fresence.ui.season.seasonIconPass
import app.fresence.ui.security.SecurityScreen
import app.fresence.ui.security.SecurityState
import app.fresence.ui.settings.AboutPage
import app.fresence.ui.settings.AgentsPage
import app.fresence.ui.settings.AgentsState
import app.fresence.ui.settings.AppLinks
import app.fresence.ui.settings.AppPage
import app.fresence.ui.settings.AvatarEditState
import app.fresence.ui.settings.CardPhotoHost
import app.fresence.ui.settings.ConnectShellPage
import app.fresence.ui.settings.DevicesPage
import app.fresence.ui.settings.DevicesState
import app.fresence.ui.settings.FriendsSeePage
import app.fresence.ui.settings.HidePage
import app.fresence.ui.settings.HideState
import app.fresence.ui.settings.IntegrationKeysState
import app.fresence.ui.settings.IntegrationsPage
import app.fresence.ui.settings.LicensesScreen
import app.fresence.ui.settings.LifetimesPage
import app.fresence.ui.settings.ProfilePage
import app.fresence.ui.settings.ReportScreen
import app.fresence.ui.settings.ReportsScreen
import app.fresence.ui.settings.RoomsListState
import app.fresence.ui.settings.RoomsPage
import app.fresence.ui.settings.SettingsDesktop
import app.fresence.ui.settings.SettingsPage
import app.fresence.ui.settings.SettingsState
import app.fresence.ui.settings.ShortcutsScreen
import app.fresence.ui.settings.ShownAppsSheet
import app.fresence.ui.settings.ViewPage
import app.fresence.ui.settings.ViewState
import app.fresence.ui.settings.WidgetsPage
import app.fresence.ui.settings.WidgetsState
import app.fresence.ui.settings.events
import app.fresence.ui.settings.readyUpdate
import app.fresence.ui.status.StatusState
import app.fresence.ui.viewmodel.viewModelOf
import app.fresence.ui.viewmodel.viewModelOfOrNull
import app.fresence.ui.warmStrings
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.MarkScreen
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.OpenLayers
import app.fresence.uikit.PageBack
import app.fresence.uikit.StatePart
import app.fresence.uikit.attempt
import app.fresence.uikit.awaitSteadyFrames
import app.fresence.uikit.confirm.confirmed
import app.fresence.uikit.onPressAt
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.reportsUserActed
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import okio.ByteString.Companion.decodeHex
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val LocalRoutePush = compositionLocalOf<FiniteAnimationSpec<Float>> { Motion.route(PAGE_POSITION_THRESHOLD) }

internal const val MEDIA_WATCH_NOT_OPENED = "media_watch_not_opened"
private const val START_STEADY_FRAMES = 4
private val StartSteadyFrame = 25.milliseconds
private val StartSteadyWait = 1200.milliseconds

// The app on protocol 3.
@Composable
fun Shell(
    state: AppState,
    platform: Platform,
    actions: CoroutineScope,
    computer: Boolean,
    modifier: Modifier = Modifier,
    mediaWatches: Flow<MediaTarget> = emptyFlow(),
    roomOpens: Flow<RoomId> = emptyFlow(),
    editCards: Flow<Unit> = emptyFlow(),
    clock: Clock = Clock.System,
    links: Flow<IncomingLink> = emptyFlow(),
    postRequests: Flow<PostRequest> = emptyFlow(),
    onDemo: (() -> Unit)? = null,
    warmUp: suspend () -> Unit = ::warmStrings,
) {
    LaunchedEffect(state, mediaWatches) { mediaWatches.collect(state::watch) }
    LaunchedEffect(state, links) { links.collect(state::open) }
    FresenceTheme(platform.dynamicColors) {
        val runner = rememberRunner(actions, platform.shareText)
        SideEffect { runner.notices.logError = platform::logError }
        LaunchedEffect(state, postRequests, platform) { state.collectPosts(postRequests, platform.mediaPicker, runner) }
        val ticker = rememberTicker(clock)
        val frameMarks = remember(platform) { FrameMarks(platform::markFrameState) }
        var choosingApps by rememberSaveable { mutableStateOf(false) }
        val zone = LocalZone.current
        val graph = retain(state, clock, zone, runner) { state.graph(clock, zone, runner.confirmed, platform.stillCamera, platform.shellHost) }
        val today by remember(ticker, zone) { derivedStateOf { platform.seasonDate ?: ticker.value.toLocalDateTime(zone).date } }
        LaunchedEffect(platform.appIcons, today, state.seasonOff) {
            val icons = platform.appIcons ?: return@LaunchedEffect
            val mark = seasonIconPass(icons, today, state.seasonOff, state.agent.model.value.config.season_icon) ?: return@LaunchedEffect
            actions.launch {
                attempt { state.agent.editConfig { it.copy(season_icon = mark) } }.onFailure { platform.logWarn("season_icon_mark_failed", cause = it) }
            }
        }
        val deviceAccess = platform.deviceAccess?.remember() ?: AccessState.None
        val access = if (computer) deviceAccess else rememberAppsPrompt(deviceAccess, state.agent) { choosingApps = true }
        CompositionLocalProvider(
            LocalAccess provides access,
            LocalRunner provides runner,
            LocalPageBack provides PageBack(layers = remember { OpenLayers() }, userActed = state.awaitedJoin::end),
            LocalFrameMarks provides frameMarks,
            LocalNow provides ticker,
            LocalMinute provides rememberMinute(ticker, frameMarks),
            LocalSeason provides activeSeason(today).takeUnless { state.seasonOff },
            LocalSeenMedia provides state.seenMediaOr(platform.seenMedia),
            LocalLogError provides platform::logError,
            LocalLogWarn provides platform::logWarn,
        ) {
            val feedback = viewModelOf<FeedbackState>(graph.feedback(platform.sentReports))
            val reportsRequests = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
            val overlays = OverlayLayers(
                runner.notices,
                dialogs = { RestrictedAccessHint(access) },
                sheets = {
                    if (choosingApps) {
                        val hide = viewModelOf<HideState>(graph.hide)
                        ShownAppsSheet(hide, platform, onClose = { choosingApps = false })
                    }
                    if (state.ui is AppStage.Home) IncomingSheets(state, graph, platform, rememberLayoutClass(computer))
                    if (state.ui is AppStage.Home || state.linking) PickedServer(state, graph, platform)
                },
            )
            Surface(modifier.fillMaxSize().reportsUserActed(), color = MaterialTheme.colorScheme.surface) {
                ReportLayer(feedback, platform, onReports = { reportsRequests.tryEmit(Unit) }, overlays = overlays) {
                    MediaScreenLayout(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            state.devPage?.let { devPage ->
                                devPage()
                                return@Box
                            }
                            val swap = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                            when (val stage = state.ui) {
                                is AppStage.Home, AppStage.Linking -> Crossfade(state.linkShown, animationSpec = swap) { linking ->
                                    if (linking) {
                                        LinkThisDevice(state, platform, graph, computer)
                                    } else {
                                        HomeStage(
                                            state, platform, graph, computer, clock, roomOpens, editCards, feedback, reportsRequests, onDemo, warmUp,
                                        )
                                    }
                                }
                                is AppStage.UpdateRequired -> {
                                    MarkScreen("update_required")
                                    UpdateRequiredScreen(stage, onUpdate = state::update, downloaded = readyUpdate(platform))
                                }
                                is AppStage.SignedOut -> {
                                    MarkScreen("signed_out")
                                    SignedOutScreen(computer, stage.why, onStartOver = state::startOver)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EndedLeaveNotice(carry: LinkCarry) {
    val runner = LocalRunner.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(carry, runner, lifecycle) {
        lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) }.distinctUntilChanged().collectLatest { resumed ->
            if (!resumed) return@collectLatest
            snapshotFlow { carry.untoldWhileClosed }.filterNotNull().collectLatest { problem ->
                val text = loadString(problemText(problem))
                if (carry.untoldWhileClosed != problem) return@collectLatest
                carry.takeUntold()
                runner.tell(text, NoticeKind.ERROR, 6.seconds, mustBeRead = true)
            }
        }
    }
}

@Composable
internal fun RemovalNotices(agent: RoomAdmin, platform: Platform) {
    val notices = LocalRunner.current.notices
    LaunchedEffect(agent, notices) {
        agent.model.map { it.removedFrom.entries.firstOrNull() }.distinctUntilChanged().collect { removal ->
            val (room, name) = removal ?: return@collect
            val text = loadString(Res.string.room_removed_notice, name.value)
            notices.show(Notice(text, kind = NoticeKind.ERROR, window = 6.seconds, mustBeRead = true))
            attempt { agent.dismissRemoval(room) }.onFailure { platform.logWarn("removal_dismiss_failed", cause = it) }
        }
    }
}

@Composable
internal fun RefusalNotices(agent: RoomAdmin, platform: Platform, onScreen: Flow<Set<RoomId>>, onOpen: (RoomId) -> Unit) {
    val notices = LocalRunner.current.notices
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(agent, notices, onScreen) {
        val untold = agent.model.map { model -> model.rooms.filter { it.refused && !it.refusalSeen }.map { it.id to it.name } }
        suspend fun seen(room: RoomId) {
            attempt { agent.dismissRefusal(room) }.onFailure { platform.logWarn("refusal_dismiss_failed", cause = it) }
        }
        launch {
            combine(untold, onScreen) { pending, visible -> pending.map { it.first }.filter { it in visible } }
                .distinctUntilChanged()
                .collect { rooms -> rooms.forEach { seen(it) } }
        }
        untold
            .runningFold(null as Pair<RoomId, RoomName>?) { held, pending -> held?.takeIf { it in pending } ?: pending.firstOrNull() }
            .distinctUntilChanged()
            .collectLatest { refusal ->
                val (room, name) = refusal ?: return@collectLatest
                if (room in onScreen.first()) return@collectLatest
                val text = loadString(Res.string.room_refused_notice, name.value)
                val action = loadString(Res.string.joining_admitted_open)
                val told = notices.show(Notice(text, action, NoticeKind.ERROR, 6.seconds, mustBeRead = true))
                if (told == NoticeResult.ACTION) open(room)
                seen(room)
            }
    }
}

@Composable
private fun EarlyInviteNotice(state: AppState) {
    if (state.hasAccount) return
    val link = state.incoming as? IncomingLink.Invite ?: return
    val notices = LocalRunner.current.notices
    val whole = remember(link) { inviteLinkOrNull(link.text) != null }
    LaunchedEffect(notices, link) {
        if (whole) {
            notices.show(Notice(loadString(Res.string.join_waits_account), window = 6.seconds))
        } else {
            notices.show(Notice(loadString(Res.string.join_invalid), kind = NoticeKind.ERROR, window = 6.seconds))
            state.opened()
        }
    }
}

@Composable
private fun HomeStage(
    state: AppState,
    platform: Platform,
    graph: AppGraph,
    computer: Boolean,
    clock: Clock,
    roomOpens: Flow<RoomId>,
    editCards: Flow<Unit>,
    feedback: FeedbackState,
    reportsRequests: Flow<Unit>,
    onDemo: (() -> Unit)?,
    warmUp: suspend () -> Unit,
) {
    val start = rememberHomeStart(state, platform, graph, onDemo)
    LeaveToLink(state, platform)
    EndedLeaveNotice(state.linkCarry)
    EarlyInviteNotice(state)
    RemovalNotices(state.agent, platform)
    HomeScreen(
        state.agent,
        platform,
        graph,
        computer,
        clock,
        state.watching,
        remember(state, roomOpens) { merge(state.awaitedJoin.endedBy(roomOpens), state.roomsToShow) },
        editCards,
        feedback,
        reportsRequests,
        state.posts,
        warmUp = warmUp,
        onWatchEnd = state::watched,
        onUpdate = state::update,
        onPickServer = state::pickServer,
        start = start,
        onLink = state::pasted,
    )
}

@Composable
private fun HomeAtRest(agent: Agent, platform: Platform, awaited: AwaitedJoin, navigator: HomeNavigator, rooms: RoomsState, requested: Boolean) {
    LateRoomOpen(agent, awaited, navigator, rooms)
    platform.notificationPrompt?.let { NotificationAsk(it, agent, navigator, rooms, requested) }
}

@Composable
private fun LateRoomOpen(agent: Agent, awaited: AwaitedJoin, navigator: HomeNavigator, rooms: RoomsState) {
    val layers = LocalPageBack.current.layers
    val listed by remember(agent, awaited) { awaited.listed(agent.model) }.collectAsStateWithLifecycle(null)
    val room = listed ?: return
    // An effect starts after composition, so a sheet that has just closed itself no longer counts as open.
    LaunchedEffect(room) {
        val covered = layers?.any == true || rooms.overlayState.value.anyOpen
        if (awaited.take(room) && navigator.atBareHome && !covered) navigator.showRoom(room)
    }
}

@Composable
private fun PickedServer(state: AppState, graph: AppGraph, platform: Platform) {
    val server = viewModelOfOrNull<ServerState>(graph.server, state.serverPicking) ?: return
    ServerDialog(server, platform, onDismiss = state::serverPicked)
}

@Composable
private fun IncomingSheets(state: AppState, graph: AppGraph, platform: Platform, layout: LayoutClass) {
    if (state.hasAccount) {
        IncomingInvite(state, graph, platform)
        IncomingDevice(state, graph, platform)
    }
    IncomingPackPreview(state, graph, platform, layout)
}

@Composable
private fun rememberHomeStart(state: AppState, platform: Platform, graph: AppGraph, onDemo: (() -> Unit)?): HomeStart? {
    val names = stringArrayResource(Res.array.onboarding_random_names)
    if (names.isEmpty()) return null
    val runner = LocalRunner.current
    val roomName = stringResource(Res.string.home_default_room)
    val set = remember(platform) { starterSets(Packs, platform.builtinSources).firstOrNull() }
    val account = viewModelOf<FirstAccount>(
        graph.factory {
            val generated = state.agent.model.value.config.generated_name.ifEmpty { names.random() }
            FirstAccount(state.agent, set, generated, roomName, platform.deviceOnline, state.linkCarry, platform::logWarn)
        },
    )
    val scans = platform.qrScanner != null
    val onLinkDevice = { runner.run("link_device", { state.startLinking(scans, platform::logWarn) }) }.takeIf { state.canLinkThisDevice }
    return remember(account, onDemo, onLinkDevice != null) { HomeStart(account, onDemo, onLinkDevice) }
}

@Composable
private fun LeaveToLink(state: AppState, platform: Platform) {
    val rooms = state.leaveAsked
    if (rooms.isEmpty()) return
    val runner = LocalRunner.current
    val leave by state.linkCarry.leaves.collectAsStateWithLifecycle()
    LeaveRoomsSheet(
        rooms.map { it.value },
        leaving = state.leaveStep,
        dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP,
        onLeave = { runner.run("link_device", { state.leaveAndLink(platform::logWarn) }) },
        onCancelLeaving = state::cancelLeaving,
        onDismiss = state::keepRooms,
        pressed = leave != null,
    )
}

@Composable
private fun LinkThisDevice(state: AppState, platform: Platform, graph: AppGraph, computer: Boolean) {
    val carry = state.linkCarry
    val runner = LocalRunner.current
    val stop: () -> Unit = { runner.run("stop_linking", { state.stopLinking() }) }
    val back = { if (!state.leavingAccount) stop() }
    MarkScreen("link_device")
    val scans = remember(graph, carry.brought) { platform.qrScanner != null || carry.brought || carry.code.isNotEmpty() }
    if (scans) {
        NewScanScreen(viewModelOf<NewScanState<*>>(graph.scanNewDevice(carry, platform::logWarn)), platform, back, stop)
    } else {
        val peer = if (computer) LinkPeer.Computer else LinkPeer.Phone
        val show = viewModelOf<NewShowState>(graph.showNewDevice)
        NewShowScreen(
            show,
            computer,
            back,
            done = { LinkDone(peer, thisDevice = true, stop) },
            onServer = state::pickServer,
            leaving = state.leaveStep,
            onCancelLeaving = state::cancelLeaving,
        )
    }
}

@Composable
private fun IncomingInvite(state: AppState, graph: AppGraph, platform: Platform) {
    val link = state.incoming as? IncomingLink.Invite
    val opening = rememberSaveable(link?.text) { Random.nextLong().toString() }
    val join = viewModelOfOrNull<JoinState>(graph.join(link?.text.orEmpty()), link?.let { opening }) ?: return
    JoinSheet(join, platform, onLeave = { joined ->
        joined?.let(state::show)
        join.awaited?.let(graph.awaitedJoin::hold)
        state.opened()
    })
}

@Composable
private fun IncomingDevice(state: AppState, graph: AppGraph, platform: Platform) {
    val link = state.incoming as? IncomingLink.Device
    val scan = viewModelOfOrNull<AccountScanState>(graph.confirmOutsideDevice(link?.text.orEmpty()), link?.text) ?: return
    OutsideLinkConfirm(scan, platform, onClose = state::opened)
}

@Composable
private fun IncomingPackPreview(state: AppState, graph: AppGraph, platform: Platform, layout: LayoutClass) {
    val link = state.incoming as? IncomingLink.Pack
    val preview = viewModelOfOrNull<PackPreviewState>(graph.packPreview(link?.text.orEmpty(), platform.builtinSources), link) ?: return
    PackPreviewSheet(preview, onDismiss = state::opened, layout = layout)
    val previewUi by preview.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(previewUi.applied) { if (previewUi.applied) state.opened() }
}

@Composable
private fun HomeScreen(
    agent: Agent,
    platform: Platform,
    graph: AppGraph,
    computer: Boolean,
    clock: Clock,
    watching: MediaTarget?,
    roomOpens: Flow<RoomId>,
    editCards: Flow<Unit>,
    feedback: FeedbackState,
    reportsRequests: Flow<Unit>,
    posts: PostLine,
    onWatchEnd: () -> Unit,
    onUpdate: () -> Unit,
    onPickServer: () -> Unit,
    start: HomeStart?,
    onLink: (String, (String) -> Unit) -> Unit,
    warmUp: suspend () -> Unit,
) {
    val runner = LocalRunner.current
    val layoutClass by rememberUpdatedState(rememberLayoutClass(computer))
    val connection = viewModelOf<ConnectionState>(graph.connection)
    val connectionHost = remember(connection) { ConnectionPanelHost(connection) }
    val rooms = viewModelOf<RoomsState>(graph.rooms(platform::logWarn))
    val status = viewModelOf<StatusState>(graph.status)
    val navigator = rememberHomeNavigator(rooms, computer)
    val pages = navigator.pages
    val onHaveAccount = start?.showCodeFrom(navigator::home)
    val posting = posts.head
    val newest = posts.newest
    LaunchedEffect(posting, newest) { if (newest != null && newest.refused == null) navigator.home() }
    LaunchedEffect(navigator, reportsRequests) { reportsRequests.collect { navigator.showReports() } }
    LaunchedEffect(navigator, roomOpens) { roomOpens.collect(navigator::showRoom) }
    LaunchedEffect(navigator, editCards) { editCards.collect { navigator.showEditor(rooms.ui.current) } }
    val latestWatchEnd by rememberUpdatedState(onWatchEnd)
    LaunchedEffect(watching) {
        if (watching == null) return@LaunchedEffect
        navigator.home()
        rooms.watch(watching) { miss ->
            if (miss != null) platform.logWarn(MEDIA_WATCH_NOT_OPENED, "reason" to miss.name.lowercase())
            latestWatchEnd()
        }
    }
    val latestWarmUp by rememberUpdatedState(warmUp)
    LaunchedEffect(Unit) {
        launch { platform.homeWidgets?.warm() }
        awaitSteadyFrames(START_STEADY_FRAMES, StartSteadyFrame, StartSteadyWait)
        latestWarmUp()
    }
    val editorSaves = viewModelOf<EditorSaves>(graph.editorSaves)
    val ask = signedAsk(platform.hasHover, graph, connectionHost, layoutClass, navigator) { rooms.ui.current }
    EditorSavingNotice(editorSaves) { target ->
        editorSaves.reopen(target)
        if (navigator.editor == null) navigator.reopenEditor((target as? EditorScope.Room)?.room)
    }
    val editor = viewModelOfOrNull<EditorState>(
        graph.editor(navigator.editor ?: HomeRoute.Editor(), platform.builtinSources, editorSaves, rooms.media, platform.accessories, platform::logWarn),
        navigator.editor,
    )
    RefusalNotices(agent, platform, navigator.roomsOnScreen, navigator::showRoom)
    MarkScreen(pages.topPage.frameName())
    fun wide() = layoutClass == LayoutClass.DESKTOP

    // A section beside the list has no back arrow of its own.
    fun sectionBack(): (() -> Unit)? = if (wide()) null else pages::pop
    MarkRoom(rooms)
    val entries = entryProvider<HomeRoute> {
        page<HomeRoute.Home> {
            HomeAtRest(agent, platform, graph.awaitedJoin, navigator, rooms, requested = watching != null || posting != null)
            val panelOpening = rememberSaveable(navigator.panel == null) { Random.nextLong().toString() }
            val panel = navigator.panel?.let { hex ->
                viewModelOf<RoomPageState>(graph.roomPage(RoomId(hex.decodeHex()), rooms.inviteShelf), "$panelOpening:$hex")
            }
            val current by remember(rooms) { rooms.uiState.map { it.current }.distinctUntilChanged() }.collectAsStateWithLifecycle(rooms.ui.current)
            val post = current?.let { room -> viewModelOf<PostState>(graph.post(room, platform.photoSources, rooms.media, platform::logWarn), room) }
            val postLayer = rememberRoomPosting(graph, platform, rooms, post, posts, connectionHost, computer)
            CardPhotoHost(viewModelOf<AvatarEditState>(graph.cardPhoto), rooms) { photo ->
                RoomsWithPanel(
                    rooms,
                    panel,
                    platform,
                    onSettings = remember(pages) { pages.door(HomeRoute.Settings) },
                    onRoomPage = navigator::openRoomPage,
                    status = status,
                    onEditCard = navigator::openEditor,
                    onChangePhoto = { room -> platform.photoSources?.let { photo.replace(room, it) } },
                    onClosePage = navigator::closePanel,
                    onUpdate = onUpdate,
                    postLayer = postLayer,
                    start = start,
                    onLink = { onLink(it, rooms::openLink) },
                    layout = layoutClass,
                    connection = connectionHost,
                )
                ConnectionPanelLayer(connectionHost)
            }
        }
        page<HomeRoute.RoomPage> { route ->
            RoomPageVisit(graph, route.room, rooms.inviteShelf, platform, connection, pages::pop) { if (pages.top == route) pages.pop() }
        }
        page<HomeRoute.Editor> { editor?.let { EditorHost(it, ask, navigator, agent, platform, layoutClass) } }
        page<HomeRoute.Factory> { route -> FactoryHost(route, graph, navigator, editor, platform) }
        page<HomeRoute.Packs> { editor?.let { PacksHost(it, ask, navigator, agent, platform, layoutClass) } }
        connectionPages(graph, platform, pages) { wide() }
        page<HomeRoute.Devices> {
            val devices = viewModelOf<DevicesState>(graph.devices)
            val besideTheList = wide() && settingsPaneRun(pages.entries).indexOf(HomeRoute.Devices) <= 0
            val back: (() -> Unit)? = if (besideTheList) null else pages::pop
            DevicesPage(devices, platform, asDialog = computer || wide(), onBack = back, onHaveAccount = onHaveAccount)
        }
        page<HomeRoute.Hide> {
            val hide = viewModelOf<HideState>(graph.hide)
            if (computer || wide()) HidePage(hide, platform, onBack = sectionBack()) else FriendsSeePage(hide, platform, onBack = pages::pop)
        }
        page<HomeRoute.View> {
            val view = viewModelOf<ViewState>(graph.view)
            ViewPage(view, platform, onBack = sectionBack())
        }
        page<HomeRoute.Lifetimes> {
            val settings = viewModelOf<SettingsState>(graph.settings)
            LifetimesPage(settings, onBack = sectionBack())
        }
        page<HomeRoute.About> {
            val settings = viewModelOf<SettingsState>(graph.settings)
            AboutPage(
                settings,
                feedback,
                platform,
                onSecurity = { pages.open(HomeRoute.Security) },
                onLicenses = { pages.open(HomeRoute.Licenses) },
                onReports = { pages.open(HomeRoute.Reports) },
                onBack = sectionBack(),
            )
        }
        page<HomeRoute.Security> {
            val security = viewModelOf<SecurityState>(graph.security)
            SecurityScreen(
                security,
                onBack = pages::pop,
                onEditCard = { navigator.openEditor() },
                onDevices = { if (wide()) pages.reset(SettingsPath + HomeRoute.Devices) else pages.open(HomeRoute.Devices) },
            )
        }
        page<HomeRoute.Reports> {
            val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
            LaunchedEffect(feedback) { feedback.sync() }
            ReportsScreen(
                feedbackUi.reports,
                onOpen = { code -> pages.open(HomeRoute.Report(code)) },
                onReadAll = { codes -> runner.run("reports_read_all", { feedback.markSeen(codes) }) },
                onBack = pages::pop,
                devices = feedbackUi.devices,
            )
        }
        page<HomeRoute.Report> { route ->
            val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
            val report = feedbackUi.reports.find { it.code == route.code }
            if (report != null) {
                LaunchedEffect(report.code, report.hasNews) { if (report.hasNews) feedback.markSeen(listOf(report.code)) }
                ReportScreen(report, onBack = pages::pop, device = feedbackUi.devices[report.code])
            }
        }
        page<HomeRoute.Energy> { EnergyScreen(platform, onBack = pages::pop) }
        page<HomeRoute.Licenses> {
            LicensesScreen(platform, onBack = pages::pop)
        }
        page<HomeRoute.Widgets> {
            val widgets = platform.homeWidgets
            val targets = viewModelOf<WidgetsState>(graph.widgets)
            if (widgets != null) WidgetsPage(widgets, targets, onBack = sectionBack())
        }
        desktopPages(platform, pages) { sectionBack() }
        page<HomeRoute.Rooms> {
            val list = viewModelOf<RoomsListState>(graph.roomsList)
            RoomsPage(list, onBack = sectionBack(), onOpen = navigator::openListedRoom)
        }
        page<HomeRoute.Settings> {
            val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
            val settings = viewModelOf<SettingsState>(graph.settings)
            SettingsHome(pages, platform, settings, rooms, feedbackUi.news > 0, computer, wide()) { navigator.showEditor(rooms.ui.current) }
        }
        page<HomeRoute.Profile> {
            ProfilePage(viewModelOf<SettingsState>(graph.settings), platform, onBack = sectionBack())
        }
        page<HomeRoute.App> {
            val links = AppLinks(
                onEnergy = { pages.open(HomeRoute.Energy) },
                onServer = onPickServer,
                onIntegrations = { pages.open(HomeRoute.Integrations) },
                onAgents = { pages.open(HomeRoute.Agents) },
                onShortcuts = { pages.open(HomeRoute.Shortcuts) }.takeIf { platform.hasShortcuts },
            )
            val agents = viewModelOf<AgentsState>(graph.agentsPage)
            AppPage(viewModelOf<SettingsState>(graph.settings), platform, links, onBack = sectionBack(), agents = agents)
        }
    }
    PageHost(
        pages,
        LocalRoutePush.current,
        entries,
        color = { pageColor(it) },
        fades = { it.fadesOn(layoutClass) },
        folds = { it.inSettingsPane },
        arrangement = if (wide()) ListBesideDetail else OneByOne,
    )
}

@Composable
private fun SettingsHome(
    pages: PageStack<HomeRoute>,
    platform: Platform,
    settings: SettingsState,
    rooms: RoomsState,
    reportNews: Boolean,
    computer: Boolean,
    wide: Boolean,
    onCard: () -> Unit,
) {
    val roomName = stringResource(Res.string.home_default_room)
    val invite: () -> Unit = {
        val room = settings.uiState.value.view?.inviteRoom
        if (room != null) rooms.inviteTo(room) else rooms.inviteFriend(roomName)
        pages.reset(HomePath)
    }
    if (wide) {
        SettingsBesideList(pages, platform, settings, reportNews, invite, onCard)
    } else {
        SettingsPage(
            settings,
            platform,
            onBack = pages::pop,
            onRooms = { pages.open(HomeRoute.Rooms) },
            onDevices = { pages.open(HomeRoute.Devices) },
            onMedia = { pages.open(HomeRoute.Lifetimes) },
            onHide = { pages.open(HomeRoute.Hide) },
            onView = { pages.open(HomeRoute.View) },
            hideIsFriendsSee = !computer,
            onApp = { pages.open(HomeRoute.App) },
            onProfile = { pages.open(HomeRoute.Profile) },
            onAbout = { pages.open(HomeRoute.About) },
            onWidgets = { pages.open(HomeRoute.Widgets) }.takeIf { platform.homeWidgets != null },
            onConnectShell = { pages.open(HomeRoute.ConnectShell) }.takeIf { platform.shellHost != null },
            reportNews = reportNews,
            onInvite = invite,
        )
    }
}

@Composable
private fun SettingsBesideList(
    pages: PageStack<HomeRoute>,
    platform: Platform,
    settings: SettingsState,
    reportNews: Boolean,
    onInvite: () -> Unit,
    onCard: () -> Unit,
) {
    val pane = remember(pages) { SettingsPaneState(pages) }
    val shown = pane.shown
    BackHandler(enabled = pane.nested, onBack = pages::pop)
    val ui by settings.uiState.collectAsStateWithLifecycle()
    val events = remember(settings) { settings.events() }
    SettingsDesktop(
        ui, events, platform, pane.section, shown, reportNews,
        onSelect = pane::select, onInvite = onInvite, onClose = pane::close, onCard = onCard,
    ) { route ->
        Box(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) pane.keep() }.onPressAt { pane.keep() }) { pages.stackEntry(route) }
    }
}

@Composable
internal fun RoomPageVisit(
    graph: AppGraph,
    room: String,
    inviteShelf: InviteShelf,
    platform: Platform,
    connection: ConnectionState?,
    onBack: () -> Unit,
    onVanish: () -> Unit,
) {
    val opening = rememberSaveable(room) { Random.nextLong().toString() }
    val page = viewModelOf<RoomPageState>(graph.roomPage(RoomId(room.decodeHex()), inviteShelf), opening)
    val gone = page.uiState.collectAsStateWithLifecycle().value.closed
    val vanish by rememberUpdatedState(onVanish)
    LaunchedEffect(gone) { if (gone) vanish() }
    RoomPageScreen(page, platform, onBack, connection = connection)
}

@Composable
private fun MarkRoom(rooms: RoomsState) {
    val stateMarks = LocalFrameMarks.current
    LaunchedEffect(rooms, stateMarks) {
        rooms.uiState.map { it.current }.distinctUntilChanged().collect { stateMarks.state(StatePart.ROOM, it?.bytes?.hex()) }
    }
}

/** The ask field of a pointer device, and the header's sign of the agent's work. */
@Composable
private fun signedAsk(
    hasHover: Boolean,
    graph: AppGraph,
    header: ConnectionPanelHost,
    layout: LayoutClass,
    navigator: HomeNavigator,
    room: () -> RoomId?,
): AskState? {
    if (!hasHover) return null
    val ask = viewModelOf<AskState>(graph.ask)
    val current by rememberUpdatedState(room)
    header.agentSign = remember(ask, layout, navigator) {
        { AgentSignChip(ask.signs, ask.tiles, compact = layout != LayoutClass.DESKTOP) { navigator.showAgentWork(it, current()) } }
    }
    val inEditor = navigator.editor != null
    val onShellPage = navigator.pages.top == HomeRoute.ConnectShell
    LaunchedEffect(ask, inEditor) { if (inEditor) ask.signs.seeingCards() }
    LaunchedEffect(ask, onShellPage) { if (onShellPage) ask.signs.seeingShell() }
    return ask
}

private fun HomeNavigator.showAgentWork(sign: AgentSign, room: RoomId?) {
    if (sign == AgentSign.ConnectingShell || sign == AgentSign.ShellReady) {
        pages.reset(SettingsPath + HomeRoute.ConnectShell)
    } else {
        showEditor(room)
    }
}

@Composable
private fun EditorHost(editor: EditorState, ask: AskState?, navigator: HomeNavigator, agent: Agent, platform: Platform, layoutClass: LayoutClass) {
    val pages = navigator.pages
    val opened = navigator.opened
    val own = editor.cardTiles
    LaunchedEffect(opened, own) { combine(own.tiles.view, own.cards.cards, ::Pair).collect { (view, cards) -> opened.dropDrawn(view, cards) } }
    LaunchedEffect(opened, own) {
        own.letGo.collect {
            opened.forget(it)
            own.forgotten(it)
        }
    }
    CardEditor(
        editor,
        platform,
        onBack = pages::pop,
        onIntegrations = { pages.open(HomeRoute.Integrations) },
        onPacks = { pages.open(HomeRoute.Packs) },
        onSettings = { pages.reset(SettingsPath) },
        layoutClass = layoutClass,
        onFactory = { visit ->
            val tile = opened.factoryTile(visit, own.tiles.view.value, own.cards.cards.value, own.leaving.value + own.letGo.value)
            navigator.openFactory(tile ?: own.tiles.newCustomTile(), visit)
        },
        ask = ask,
        sets = PanelSets(remember(editor, agent) { SetsState(agent, editor) }, navigator.openSetCard(field = null)),
    )
}

@Composable
private fun PacksHost(editor: EditorState, ask: AskState?, navigator: HomeNavigator, agent: Agent, platform: Platform, layoutClass: LayoutClass) {
    val pages = navigator.pages
    val field = ask.askedIn(widePane(layoutClass))
    SetsPage(editor, agent, platform, pages.top == HomeRoute.Packs, pages::pop, navigator.openSetCard(field))
    AgentLineSheet(editor)
}

@Composable
private fun FactoryHost(route: HomeRoute.Factory, graph: AppGraph, navigator: HomeNavigator, editor: EditorState?, platform: Platform) {
    val pages = navigator.pages
    val opened = navigator.opened
    val opening = rememberSaveable(route.tile) { Random.nextLong().toString() }
    val create = graph.factory(route.tile, TileSize(route.cols, route.rows), opened.draftOn(route.tile))
    val factory = viewModelOf<FactoryState>(create, opening)
    val page by factory.page.collectAsStateWithLifecycle()
    val draft = factory.draft()
    SideEffect { opened.keep(draft) }
    val leave = { if (pages.top == route) pages.pop() }
    val runner = LocalRunner.current
    val card = editor?.cardTiles
    val keptName = stringResource(Res.string.card_kept_name)
    FactoryScreen(
        factory,
        share = platform.sharing?.let { it::share },
        hover = platform.hasHover,
        pictures = EditorCardPictures,
        correcting = route.correcting,
        onBack = pages::pop,
        onUse = { id ->
            if (pages.top == route && editor != null) {
                editor.useCard(id, keptName)
                pages.pop()
                if (pages.top == HomeRoute.Packs) pages.pop()
            }
        },
        onPlace = { tile, lines ->
            if (pages.top == route && card != null) {
                runner.runOnce("tile-place-${tile.look.tile}", { card.place(tile, lines, from = route.from) }) { leave() }
            }
        },
        onRemove = {
            runner.runOnce("tile-remove-${route.tile}", { card?.remove(route.tile) }) {
                factory.markRemoved()
                leave()
            }
        },
    )
    editor?.let { AgentLineSheet(it) }
}

@Composable
internal fun rememberAppsPrompt(access: AccessState, agent: ModelSource, open: () -> Unit): AccessState {
    val model = agent.model.collectAsStateWithLifecycle()
    val noShownApps by remember(model) { derivedStateOf { model.value.config.shown_apps.isEmpty() } }
    return remember(access, noShownApps) { if (noShownApps) access.choosingApps(open) else access }
}

private fun HomeRoute.frameName() = name.replace(Regex("(?<=.)(?=[A-Z])"), "_").lowercase()

val CARD_EDITOR_SCREEN: String = HomeRoute.Editor().frameName()

private fun EntryProviderScope<HomeRoute>.desktopPages(platform: Platform, pages: PageStack<HomeRoute>, sectionBack: () -> (() -> Unit)?) {
    page<HomeRoute.Shortcuts> {
        ShortcutsScreen(onBack = pages::pop)
    }
    page<HomeRoute.ConnectShell> {
        platform.shellHost?.let { ConnectShellPage(it, onBack = sectionBack()) }
    }
}

private fun EntryProviderScope<HomeRoute>.connectionPages(graph: AppGraph, platform: Platform, pages: PageStack<HomeRoute>, wide: () -> Boolean) {
    page<HomeRoute.Integrations> {
        val keys = viewModelOf<IntegrationKeysState>(graph.integrationKeys)
        IntegrationsPage(keys, onBack = pages::pop, locked = AppOnly.INTEGRATION_KEY in platform.appOnly, asDialog = wide())
    }
    page<HomeRoute.Agents> { AgentsPage(viewModelOf<AgentsState>(graph.agentsPage), onBack = pages::pop) }
}

private inline fun <reified R : HomeRoute> EntryProviderScope<HomeRoute>.page(noinline content: @Composable (R) -> Unit) = entry<R>(content = content)
