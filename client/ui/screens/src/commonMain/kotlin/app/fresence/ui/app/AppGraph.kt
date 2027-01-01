package app.fresence.ui.app

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.fresence.card.sticker.ExchangeFace
import app.fresence.media.LogError
import app.fresence.model.Agent
import app.fresence.model.RoomId
import app.fresence.model.shell.ShellHost
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.connection.NoticeState
import app.fresence.ui.connection.ServerState
import app.fresence.ui.editor.EditorSaves
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.PackPreviewState
import app.fresence.ui.factory.AskState
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.media.ClipRecorderState
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostState
import app.fresence.ui.media.capture.CaptureCameraState
import app.fresence.ui.media.capture.CaptureShots
import app.fresence.ui.model.TileAskRequest
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.NewScanState
import app.fresence.ui.onboarding.NewShowState
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.report.SentReports
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.InviteShelf
import app.fresence.ui.rooms.JoinState
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.ask.AskPickers
import app.fresence.ui.security.SecurityState
import app.fresence.ui.settings.AgentsState
import app.fresence.ui.settings.AvatarEditState
import app.fresence.ui.settings.DevicesState
import app.fresence.ui.settings.HideState
import app.fresence.ui.settings.IntegrationKeysState
import app.fresence.ui.settings.RoomsListState
import app.fresence.ui.settings.SettingsState
import app.fresence.ui.settings.ViewState
import app.fresence.ui.settings.WidgetsState
import app.fresence.ui.status.StatusState
import app.fresence.ui.viewmodel.GraphFactory
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.confirm.ConfirmedActions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Clock

internal fun AppState.graph(clock: Clock, zone: TimeZone, confirmed: ConfirmedActions, platform: Platform) = AppGraph(
    agent, clock, zone, version, confirmed, awaitedJoin, exchanges, platform.stillCamera, platform.shellHost, EditorAskPickers(platform),
    tilesToAsk,
)

class AppGraph(
    val agent: Agent,
    val clock: Clock,
    val zone: TimeZone,
    val version: String,
    val confirmed: ConfirmedActions,
    val awaitedJoin: AwaitedJoin,
    private val exchanges: StateFlow<Map<ByteString, ExchangeFace>> = MutableStateFlow(emptyMap()),
    private val stillCamera: StillCamera? = null,
    private val shellHost: ShellHost? = null,
    private val askPickers: AskPickers? = null,
    private val tilesToAsk: Flow<TileAskRequest> = emptyFlow(),
) {
    val id = Random.nextLong()
    val widgets = factory { WidgetsState(agent, clock, agent.customTiles.canvases) }
    val view = factory { ViewState(agent, clock, agent.customTiles.canvases) }
    val hide = factory { HideState(agent) }
    val integrationKeys = factory { IntegrationKeysState(agent, confirmed) }
    val agentsPage = factory { AgentsState(agent.customTiles.tileAgentHost) }
    val devices = factory { DevicesState(agent, confirmed) }
    val settings = factory { SettingsState(agent, version, confirmed) }
    val cardPhoto = factory { AvatarEditState(agent) }
    val connection = factory { ConnectionState(agent, clock, notice = NoticeState(agent)) }
    val server = factory { ServerState(agent) }
    val status = factory { StatusState(agent, clock, zone) }
    val security = factory { SecurityState(agent) }
    val showNewDevice = factory { NewShowState(agent) }

    fun scanNewDevice(carry: LinkCarry, logWarn: LogError) = factory { NewScanState(agent, carry = carry, logWarn = logWarn) }

    fun confirmOutsideDevice(link: String) = linkSheet { AccountScanState(agent, link) }

    val outbox = factory { OutboxState(agent) }

    val captureShots = factory { CaptureShots(agent, clock) }

    fun capture(recorder: ClipRecorder) = factory { CaptureCameraState(recorder, viewfinderShapes()) }

    val roomsList = factory { RoomsListState(agent, clock) }

    fun feedback(sent: SentReports?) = factory { FeedbackState(agent, sent, version) }

    fun rooms(logWarn: LogError) = factory {
        RoomsState(
            agent,
            clock,
            confirmed = confirmed,
            awaitedJoin = awaitedJoin,
            exchanges = exchanges,
            stillCamera = stillCamera,
            logWarn = logWarn,
            askPickers = askPickers,
            tilesToAsk = tilesToAsk,
        )
    }

    fun join(link: String) = linkSheet { JoinState(agent, link) }

    fun roomPage(room: RoomId, inviteShelf: InviteShelf) = factory { RoomPageState(agent, room, clock, zone, inviteShelf, confirmed) }

    fun post(room: RoomId, sources: PhotoSources?, files: MediaFiles, logWarn: LogError) = factory { PostState(agent, room, clock, sources, files, logWarn) }

    fun clips(recorder: ClipRecorder) = factory { ClipRecorderState(recorder, viewfinderShapes()) }

    private fun viewfinderShapes() = agent.model.map { it.config.viewfinder_shape }.distinctUntilChanged()

    val editorSaves = factory { EditorSaves(agent) }
    val ask = factory { AskState(agent, agent.customTiles, agent.customCards, clock, shellHost) }

    internal fun editor(route: HomeRoute.Editor, sources: List<String>, saves: EditorSaves, files: MediaFiles, accessories: Accessories?, logWarn: LogError) =
        factory { EditorState(agent, sources, route.from.takeIf { route.onRoom }, saves, logWarn, files, clock, route.from, route.tile, accessories) }

    fun packPreview(link: String, sources: List<String>) = linkSheet { PackPreviewState(agent, link, clock, sources) }

    private inline fun <reified T : UiViewModel> linkSheet(crossinline create: () -> T): GraphFactory =
        factory { create().also { awaitedJoin.linkSheetOpened() } }

    inline fun <reified T : UiViewModel> factory(noinline create: () -> T): GraphFactory =
        GraphFactory(id, viewModelFactory { initializer { create() } }, create)
}
