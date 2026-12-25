package app.fresence.ui.editor

import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.PersonCardView
import app.fresence.ui.model.ownElements
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Clock

enum class PackProblem { InvalidLink, NotFound, Offline, UpdateNeeded, Failed }

// card: the pack's tiles resolved on this account's own devices and data, as the main card would show them. examples:
// the tiles this account has no value for, shown with generic sample values where the tile kind has some.
data class PackPreviewUiState(
    val loading: Boolean = true,
    val name: String = "",
    val card: PersonCardView? = null,
    val examples: Set<Widget> = emptySet(),
    val problem: PackProblem? = null,
    val applying: Boolean = false,
    val applied: Boolean = false,
) {
    val canUse: Boolean get() = card != null && !applied
}

// Opens a pack link and previews it on the own card. use() puts the pack's tiles on the main card, the host closes the
// preview once ui.applied is set.
class PackPreviewState(private val agent: Agent, val link: String, private val clock: Clock) : UiViewModel() {
    private var layout: Layout? = null

    private val flow = MutableStateFlow(PackPreviewUiState())
    val uiState: StateFlow<PackPreviewUiState> = flow.asStateFlow()

    var ui: PackPreviewUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        open()
    }

    fun retry() {
        if (layout != null || ui.loading) return
        ui = PackPreviewUiState()
        open()
    }

    fun use() {
        val chosen = layout ?: return
        if (ui.applying || ui.applied) return
        ui = ui.copy(applying = true, problem = null)
        work.launch {
            attempt { agent.editAccount(null) { it.withLayout(EditorScope.Main, chosen.withNewIds()) } }
                .onSuccess { ui = ui.copy(applying = false, applied = true) }
                .onFailure { ui = ui.copy(applying = false, problem = packProblem(it.asClientError())) }
        }
    }

    private fun open() {
        if (!isPackLink(link)) {
            ui = PackPreviewUiState(loading = false, problem = PackProblem.InvalidLink)
            return
        }
        work.launch {
            attempt { agent.openPack(packCodeOf(link)) }
                .onSuccess { pack ->
                    val device = agent.model.value.me?.device?.bytes ?: ByteString.EMPTY
                    val opened = pack.layout?.unbound(device)?.takeIf { it.row.isNotEmpty() || it.detail.isNotEmpty() }
                    if (opened == null) {
                        ui = PackPreviewUiState(loading = false, problem = PackProblem.InvalidLink)
                    } else {
                        layout = opened
                        val shown = previewed(opened)
                        ui = PackPreviewUiState(loading = false, name = pack.name.trim(), card = shown?.card, examples = shown?.examples.orEmpty())
                    }
                }
                .onFailure { ui = PackPreviewUiState(loading = false, problem = packProblem(it.asClientError())) }
        }
    }

    private fun previewed(shown: Layout): PreviewedCard? {
        val model = agent.model.value
        val me = model.me ?: return null
        val now = clock.now()
        val own = OwnReadings(me.content.devices, me.devices.map { it.id }.toSet<DeviceId>(), ownElements(model, null))
        return previewCard(shown, own, sampleElements(now), now)
    }
}

internal fun packProblem(error: ClientError): PackProblem = when (error) {
    is ClientError.InvalidCode -> PackProblem.InvalidLink
    is ClientError.NotFound -> PackProblem.NotFound
    ClientError.Offline, ClientError.NotSent -> PackProblem.Offline
    is ClientError.UpgradeRequired -> PackProblem.UpdateNeeded
    is ClientError.Failed, is ClientError.Gone, is ClientError.Limit, is ClientError.NotAllowed -> PackProblem.Failed
}

// A pack made on another account points its tiles at that account's devices; on this one they follow any device.
fun Layout.unbound(batteryDevice: ByteString): Layout = copy(row = row.map { it.unbound(batteryDevice) }, detail = detail.map { it.unbound(batteryDevice) })

private fun Widget.unbound(batteryDevice: ByteString): Widget = copy(
    battery = battery?.copy(devices = listOf(batteryDevice)),
    computer = computer?.copy(device = ByteString.EMPTY),
    measure = measure?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    media = media?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    game = game?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    weather = weather?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    chess = chess?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    clock = clock?.let { m -> m.copy(ref = m.ref?.copy(device = ByteString.EMPTY)) },
    scene = scene?.let { s -> s.copy(ref = s.ref?.copy(device = ByteString.EMPTY)) },
)
