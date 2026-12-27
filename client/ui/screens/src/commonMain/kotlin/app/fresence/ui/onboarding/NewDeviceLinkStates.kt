package app.fresence.ui.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.media.LogError
import app.fresence.model.AccountEditing
import app.fresence.model.AccountLeaving
import app.fresence.model.ClientError
import app.fresence.model.DeviceLinking
import app.fresence.model.LinkCodeSide
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.RoomName
import app.fresence.model.SessionState
import app.fresence.ui.LinkedCardCeiling
import app.fresence.ui.cameByCode
import app.fresence.ui.canLeaveForLinking
import app.fresence.ui.isDeletionCancelled
import app.fresence.ui.leaveForLinking
import app.fresence.ui.leaveRefused
import app.fresence.ui.leavingToLink
import app.fresence.ui.linkedAccountLoaded
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface NewShowUi {
    data object Making : NewShowUi

    data class Showing(val code: String) : NewShowUi

    data object Arriving : NewShowUi

    data object Done : NewShowUi

    data class Stopped(val problem: LinkProblem) : NewShowUi
}

internal val NewShowUi.joined get() = this == NewShowUi.Arriving || this == NewShowUi.Done

class NewShowState(private val agent: DeviceLinking) : UiViewModel() {
    private val state = MutableStateFlow<NewShowUi>(NewShowUi.Making)
    val ui: StateFlow<NewShowUi> = state.asStateFlow()
    private var pairing: Job? = null

    init {
        show()
        work.launch {
            agent.model.first { it.me == null }
            agent.model.first { it.me != null }
            state.value = NewShowUi.Arriving
            withTimeoutOrNull(LinkedCardCeiling) { agent.model.first { it.linkedAccountLoaded() } }
            state.value = NewShowUi.Done
        }
    }

    fun show() {
        if (pairing == null) retry()
    }

    fun retry() {
        if (state.value.joined) return
        pairing?.cancel()
        state.value = NewShowUi.Making
        pairing = work.launch {
            agent.model.first { it.me == null && it.session !is SessionState.Gone }
            attempt { agent.newDeviceCode().collect { pair(NewShowUi.Showing(it)) } }
                .onFailure { pair(NewShowUi.Stopped(it.toLinkProblem())) }
        }
    }

    private fun pair(next: NewShowUi) {
        if (!state.value.joined) state.value = next
    }

    fun dismiss() {
        pairing?.cancel()
        pairing = null
    }
}

sealed interface NewScanUi {
    // ignored: the code already answered, the camera keeps reading it.
    data class Scanning(val ignored: String? = null, val problem: LinkProblem? = null) : NewScanUi

    data class AskLeave(val code: String, val rooms: List<RoomName>) : NewScanUi

    data class Leaving(val rooms: List<RoomName>) : NewScanUi

    data object Requesting : NewScanUi

    data class Waiting(val check: String) : NewScanUi

    data object Done : NewScanUi
}

val NewScanUi.dismissible: Boolean get() = this !is NewScanUi.Leaving

class LinkLeave(val rooms: List<RoomName>) {
    internal val end = CompletableDeferred<Unit>()
}

class LinkCarry {
    var code: String = ""
    var open: Boolean by mutableStateOf(false)
    var brought: Boolean by mutableStateOf(false)
    val arrived = MutableStateFlow<String?>(null)
    var leave: LinkLeave? = null
        private set
    private var unsaid: LinkProblem? = null

    internal fun takeUnsaid() = unsaid.also { unsaid = null }

    // Outlives the scanner that started it: a scanner opened later awaits the same end.
    internal suspend fun leaving(leave: LinkLeave, action: suspend () -> Unit) {
        this.leave = leave
        var stays = false
        try {
            attempt { action() }
                .onSuccess { leave.end.complete(Unit) }
                .onFailure {
                    stays = true
                    code = ""
                    unsaid = if (it.isDeletionCancelled()) null else it.toLinkProblem()
                    leave.end.completeExceptionally(it)
                }
        } finally {
            if (!stays) open = true
            leave.end.cancel()
            if (this.leave === leave) this.leave = null
        }
    }

    fun bring(link: String) {
        arrived.value = link
        brought = true
        open = true
    }
}

class NewScanState<A>(private val agent: A, link: String = "", private val carry: LinkCarry = LinkCarry(), private val logWarn: LogError) :
    UiViewModel() where A : DeviceLinking, A : AccountEditing {
    private val state = MutableStateFlow<NewScanUi>(NewScanUi.Scanning(problem = carry.takeUnsaid()))
    val ui: StateFlow<NewScanUi> = state.asStateFlow()
    val leaving: StateFlow<AccountLeaving?> =
        agent.model.map { it.leavingToLink() }.stateIn(work, SharingStarted.Eagerly, agent.model.value.leavingToLink())
    private var asking: Job? = null
    private var joining: Job? = null

    init {
        val model = agent.model.value
        val leave = carry.leave
        when {
            model.config.linking && model.me?.cameByCode() == true -> arrive()
            leave != null && model.me != null -> follow(carry.code, leave)
            else -> paste(carry.code.ifEmpty { link })
        }
        work.launch {
            carry.arrived.filterNotNull().collect {
                carry.arrived.value = null
                paste(it)
            }
        }
    }

    fun scanned(text: String) {
        val current = state.value as? NewScanUi.Scanning ?: return
        if (text.trim() != current.ignored) paste(text)
    }

    fun paste(text: String) {
        val code = text.trim()
        if (code.isEmpty() || state.value !is NewScanUi.Scanning) return
        asking?.cancel()
        val side = try {
            agent.linkCodeSide(code)
        } catch (e: ClientError.InvalidCode) {
            state.value = NewScanUi.Scanning(code, e.toLinkProblem())
            return
        }
        val model = agent.model.value
        val refusal = LinkProblem.CodeFromNewDevice.takeIf { side == LinkCodeSide.NewDevice }
            ?: LinkProblem.CodeForNewDevice.takeUnless { model.canLeaveForLinking() }
        if (refusal != null) {
            if (refusal == LinkProblem.CodeForNewDevice) logWarn.leaveRefused(REASON_ACCOUNT_SHARED)
            state.value = NewScanUi.Scanning(code, refusal)
            return
        }
        state.value = NewScanUi.Scanning(ignored = code)
        asking = work.launch(start = CoroutineStart.UNDISPATCHED) {
            val lost = agent.roomsLostByLeaving().map { it.name }
            if (lost.isEmpty()) join(code, lost) else state.value = NewScanUi.AskLeave(code, lost)
        }
    }

    fun leave() {
        val current = state.value as? NewScanUi.AskLeave ?: return
        join(current.code, current.rooms)
    }

    fun cancelLeave() {
        val current = state.value as? NewScanUi.AskLeave ?: return
        state.value = NewScanUi.Scanning(ignored = current.code)
    }

    fun cancelLeaving() {
        agent.cancelAccountDeletion()
        val firstLaunchLeaves = state.value == NewScanUi.Requesting
        if (firstLaunchLeaves && agent.model.value.leavingToLink() != AccountLeaving.SENT) dismiss()
    }

    fun dismiss() {
        if (!state.value.dismissible) return
        asking?.cancel()
        joining?.cancel()
        joining = null
        carry.code = ""
        if (state.value != NewScanUi.Done) state.value = NewScanUi.Scanning()
    }

    private fun arrive() {
        state.value = NewScanUi.Requesting
        joining = work.launch {
            withTimeoutOrNull(LinkedCardCeiling) { agent.model.first { it.linkedAccountLoaded() } }
            state.value = NewScanUi.Done
        }
    }

    private fun join(code: String, lost: List<RoomName>) {
        carry.code = code
        val leave = LinkLeave(lost)
        follow(code, leave)
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { carry.leaving(leave) { agent.leaveForLinking(code, logWarn) } }
        }
    }

    private fun follow(code: String, leave: LinkLeave) {
        state.value = if (agent.model.value.me != null) NewScanUi.Leaving(leave.rooms) else NewScanUi.Requesting
        joining = work.launch {
            attempt {
                leave.end.await()
                // An agent that left its account stays Gone: the next one joins with the carried code.
                agent.model.first { it.me == null && it.session !is SessionState.Gone }
                state.value = NewScanUi.Requesting
                agent.joinByCode(code).collect { state.value = NewScanUi.Waiting(it) }
                withTimeoutOrNull(LinkedCardCeiling) { agent.model.first { it.linkedAccountLoaded() } }
            }
                .onSuccess { state.value = NewScanUi.Done }
                .onFailure {
                    ensureActive()
                    carry.takeUnsaid()
                    state.value = NewScanUi.Scanning(code, if (it.isDeletionCancelled()) null else it.toLinkProblem())
                }
            carry.code = ""
        }
    }
}
