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
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_DELETION_WAITING
import app.fresence.model.RoomName
import app.fresence.model.SessionState
import app.fresence.ui.LinkedCardCeiling
import app.fresence.ui.cameByCode
import app.fresence.ui.canLeaveForLinking
import app.fresence.ui.gone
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
            agent.model.first { it.me?.cameByCode() == true }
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

// code: empty while this device shows its own.
class LinkLeave(val rooms: List<RoomName> = emptyList(), val code: String = "") {
    internal val end = CompletableDeferred<Unit>()
}

// The one owner of a leave to link, whoever asked for it; `config.linking` is its shadow on disk for the next agent.
// arrived: a code from outside the scanner, held until it is settled.
class LinkCarry {
    var code: String = ""
        internal set
    var open: Boolean by mutableStateOf(false)
    var brought: Boolean by mutableStateOf(false)
    val arrived = MutableStateFlow<String?>(null)
    internal val leaves = MutableStateFlow<LinkLeave?>(null)
    val leave: LinkLeave? get() = leaves.value
    private var untold: LinkProblem? by mutableStateOf(null)
    internal val untoldWhileClosed: LinkProblem? get() = untold.takeIf { !open }

    internal fun takeUntold() = untold.also { untold = null }

    internal suspend fun leaving(agent: AccountEditing, leave: LinkLeave, logWarn: LogError): Result<Unit> {
        if (this.leave != null) {
            val refused = ClientError.NotAllowed(REASON_DELETION_WAITING)
            untold = refused.toLinkProblem()
            leave.end.completeExceptionally(refused)
            return Result.failure(refused)
        }
        untold = null
        leaves.value = leave
        code = leave.code
        var end = Result.failure<Unit>(ClientError.NotAllowed(REASON_DELETION_CANCELLED))
        try {
            end = withContext(NonCancellable) { attempt { agent.leaveForLinking(leave.code, logWarn) } }
            end.onFailure { if (it !is ClientError) logWarn("link_leave_failed", emptyArray(), it) }
        } finally {
            if (agent.model.value.gone) end = Result.success(Unit)
            end.onSuccess { left(agent.model.value.gone) }.onFailure(::stayed)
            leaves.value = null
            end.fold(leave.end::complete, leave.end::completeExceptionally)
        }
        return end
    }

    private fun left(gone: Boolean) {
        open = true
        if (gone && arrived.value != null) {
            arrived.value = null
            brought = code.isNotEmpty()
        }
    }

    private fun stayed(error: Throwable) {
        if (code.isEmpty() && arrived.value == null) open = false
        untold = if (error.isDeletionCancelled()) null else error.toLinkProblem()
        code = ""
    }

    // False: the account is gone for the older code. A leave that has not started yet cannot be cancelled, so each change tries again.
    internal suspend fun givesWay(agent: AccountEditing, older: LinkLeave): Boolean = coroutineScope {
        val cancelling = launch { agent.model.collect { if (leave === older) agent.cancelAccountDeletion() } }
        val stayed = attempt { older.end.await() }.isFailure
        cancelling.cancel()
        stayed
    }

    internal suspend fun settled() {
        while (true) {
            val running = leave
            when {
                running != null -> running.end.join()
                arrived.value != null -> arrived.first { it == null }
                else -> return
            }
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
    private val state = MutableStateFlow<NewScanUi>(NewScanUi.Scanning(problem = carry.takeUntold()))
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
            leave != null && (model.me != null || leave.code.isNotEmpty()) -> follow(leave.code, leave)
            else -> paste(carry.code.ifEmpty { link })
        }
        work.launch {
            carry.arrived.collectLatest { text ->
                if (text == null) return@collectLatest
                settle(text.trim())
                carry.arrived.compareAndSet(text, null)
            }
        }
    }

    private suspend fun settle(code: String) {
        combine(state, carry.leaves) { now, leave -> now != NewScanUi.Requesting || leave != null }.first { it }
        val older = carry.leave
        if (older != null) {
            if (code == older.code || refusalOf(code) != null || !carry.givesWay(agent, older)) return
            joining?.cancel()
            carry.takeUntold()
            state.value = NewScanUi.Scanning()
        }
        val asked = state.value as? NewScanUi.AskLeave
        if (asked != null && asked.code != code && refusalOf(code) == null) state.value = NewScanUi.Scanning()
        paste(code)
        asking?.join()
    }

    private fun refusalOf(code: String): LinkProblem? {
        val side = try {
            agent.linkCodeSide(code)
        } catch (e: ClientError.InvalidCode) {
            return e.toLinkProblem()
        }
        return LinkProblem.CodeFromNewDevice.takeIf { side == LinkCodeSide.NewDevice }
            ?: LinkProblem.CodeForNewDevice.takeUnless { agent.model.value.canLeaveForLinking() }
    }

    fun scanned(text: String) {
        val current = state.value as? NewScanUi.Scanning ?: return
        if (text.trim() != current.ignored) paste(text)
    }

    fun paste(text: String) {
        val code = text.trim()
        if (code.isEmpty() || state.value !is NewScanUi.Scanning) return
        if (carry.leave != null) {
            carry.arrived.value = code
            return
        }
        asking?.cancel()
        val refusal = refusalOf(code)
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
    }

    fun dismiss() {
        if (!state.value.dismissible || carry.leave != null) return
        asking?.cancel()
        joining?.cancel()
        joining = null
        carry.arrived.value = null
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
        val leave = LinkLeave(lost, code)
        follow(code, leave)
        work.launch(start = CoroutineStart.UNDISPATCHED) { carry.leaving(agent, leave, logWarn) }
    }

    private fun follow(code: String, leave: LinkLeave) {
        state.value = if (agent.model.value.me != null) NewScanUi.Leaving(leave.rooms) else NewScanUi.Requesting
        joining = work.launch {
            val left = attempt {
                leave.end.await()
                request(code)
            }
            ensureActive()
            val refusedJoin = left.getOrNull()
            state.value = when {
                left.isFailure -> NewScanUi.Scanning(code, if (carry.open) carry.takeUntold() else null)
                refusedJoin != null -> NewScanUi.Scanning(code, refusedJoin)
                else -> {
                    withTimeoutOrNull(LinkedCardCeiling) { agent.model.first { it.linkedAccountLoaded() } }
                    NewScanUi.Done
                }
            }
            if (carry.leave == null) carry.code = ""
        }
    }

    private suspend fun request(code: String): LinkProblem? {
        while (true) {
            // An agent that left its account stays Gone: the next one joins with the carried code.
            agent.model.first { it.me == null && !it.gone }
            state.value = NewScanUi.Requesting
            val joined = attempt { agent.joinByCode(code).collect { state.value = NewScanUi.Waiting(it) } }
            val refused = joined.exceptionOrNull()?.toLinkProblem() ?: return null
            val madeMeanwhile = refused == LinkProblem.OwnCode && agent.model.value.config.linking
            if (!madeMeanwhile) return refused
            leaveOfTheFirstLaunch().end.await()
        }
    }

    private suspend fun leaveOfTheFirstLaunch(): LinkLeave {
        val leave = combine(carry.leaves, agent.model) { leave, model -> leave to model.config.linking }
            .first { (leave, linking) -> leave != null || !linking }.first ?: throw ClientError.NotAllowed(REASON_DELETION_CANCELLED)
        state.value = NewScanUi.Leaving(leave.rooms)
        return leave
    }
}
