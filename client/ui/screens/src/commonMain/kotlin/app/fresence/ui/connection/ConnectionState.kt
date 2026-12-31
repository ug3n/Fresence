package app.fresence.ui.connection

import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.PendingWrites
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.wire
import app.fresence.ui.model.Names
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val TroubleGrace = 3.seconds

enum class Trouble { CONNECTING, NO_NETWORK, SERVER_DOWN, UNREACHED }

fun troubleOf(connection: Connection): Trouble? = when (connection) {
    Connection.Connected -> null
    Connection.Connecting -> Trouble.CONNECTING
    Connection.NoNetwork -> Trouble.NO_NETWORK
    is Connection.ServerDown -> Trouble.SERVER_DOWN
}

private val FinalOnceSent = setOf(
    PendingKind.Sticker,
    PendingKind.StickerRemoval,
    PendingKind.Account,
    PendingKind.Avatar,
)

private val CancelledOnlyWhenRefused = setOf(PendingKind.Account, PendingKind.StickerRemoval)
private val KeptWhenRefused = setOf(
    PendingKind.Sticker,
    PendingKind.StickerRemoval,
    PendingKind.Account,
)

internal val OWN_STORAGE_REASON = ErrorReason.ERROR_REASON_MEDIA_QUOTA.wire

internal val unreadable = setOf("media_unreadable", "photo_unreadable", "clip_unreadable")
private val unfixable = unreadable + setOf(
    ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE.wire,
    ErrorReason.ERROR_REASON_MEDIA_KIND_INVALID.wire,
    ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire,
    ErrorReason.ERROR_REASON_MEDIA_ROOMS_INVALID.wire,
    ErrorReason.ERROR_REASON_MEDIA_ANSWER_INVALID.wire,
    "too_large",
)

internal val ClientError.roomGone: Boolean get() = this is ClientError.NotFound && reason == REASON_ROOM_NOT_FOUND

val ClientError.retryable: Boolean
    get() = when (this) {
        is ClientError.Failed -> reason !in unfixable
        is ClientError.Limit -> reason !in unfixable
        else -> !roomGone
    }

data class PendingRow(val write: PendingWrite) {
    val error: ClientError? get() = (write.state as? PendingState.Failed)?.error
    val failed: Boolean get() = error != null
    val storageFull: Boolean get() = (write.state as? PendingState.Held)?.error?.reason == OWN_STORAGE_REASON
    val key: String get() = "${write.kind}-${write.target}"
    private val actionable: Boolean get() = write.target !is PendingTarget.Media
    private val refused: Boolean get() = failed && error !is ClientError.UpgradeRequired && error !is ClientError.Gone
    val canRetry: Boolean
        get() = actionable && (
            write.state is PendingState.Held ||
                failed && write.kind != PendingKind.Join && error?.roomGone != true &&
                (write.kind in KeptWhenRefused || error?.retryable == true)
            )
    val canCancel: Boolean
        get() = actionable && !(write.kind in FinalOnceSent && write.state is PendingState.Sending) &&
            (refused || write.kind !in CancelledOnlyWhenRefused)
}

private val Posts = setOf(PendingKind.Photo, PendingKind.Clip)

// A post that needs nobody: the post button shows it, the connection panel and its icon do not.
private fun PendingWrite.goesByItself(online: Boolean): Boolean = kind in Posts && (state is PendingState.Sending || online && state == PendingState.Waiting)

private const val MS_IN_MINUTE = 60_000L

sealed interface AccountProblem {
    data object Offline : AccountProblem

    sealed interface Refused : AccountProblem

    data class Limited(val retryAfter: Duration?) : Refused {
        val minutes: Int? get() = retryAfter?.takeIf { it.isPositive() }?.let { ((it.inWholeMilliseconds + MS_IN_MINUTE - 1) / MS_IN_MINUTE).toInt() }
    }

    data object Failed : Refused

    data object NoRoom : Refused
}

class RoomProblem(val error: ClientError, val retry: (() -> Unit)?, internal val owner: Any?, internal val syncedAt: Instant?)

// The server lied and it stays so: nothing here is retried or cleared.
sealed interface ServerWarning {
    data class Diverged(val room: RoomId, val name: String) : ServerWarning
    data object OwnFork : ServerWarning
    data class MemberFork(val account: AccountId, val name: String?) : ServerWarning
}

fun serverWarnings(model: AppModel): List<ServerWarning> {
    val me = model.me?.account
    val forks = model.rooms.flatMap { room ->
        val names = Names(model, room.id)
        room.members.filter { it.forked && !it.gone }.map { member ->
            if (member.account == me) ServerWarning.OwnFork else ServerWarning.MemberFork(member.account, names[member.account])
        }
    }
    val diverged = model.rooms.filter { it.diverged != null }.map { ServerWarning.Diverged(it.id, it.name.value) }
    return diverged + forks.distinctBy { (it as? ServerWarning.MemberFork)?.account }
}

data class ConnectionUi(
    val trouble: Trouble? = null,
    val offlineSince: Instant? = null,
    val syncedAt: Instant? = null,
    val rows: List<PendingRow> = emptyList(),
    val busy: Boolean = false,
    val problem: RoomProblem? = null,
    val failures: Map<String, ClientError> = emptyMap(),
    val warnings: List<ServerWarning> = emptyList(),
    val account: AccountProblem.Refused? = null,
    val accountTrying: Boolean = false,
    val signedIn: Boolean = false,
) {
    val failed: Boolean get() = rows.any { it.failed || it.storageFull }
    val flagged: Boolean get() = trouble != null || failed || busy || problem != null || account != null || warnings.isNotEmpty()
    val idle: Boolean get() = trouble == null && rows.isEmpty()

    fun dataAge(now: Instant): Duration? = syncedAt?.let { (now - it).coerceAtLeast(Duration.ZERO) }
}

private data class Parts(
    val shown: Trouble? = null,
    val lingering: Boolean = false,
    val problem: RoomProblem? = null,
    val failures: Map<String, ClientError> = emptyMap(),
    val account: AccountProblem? = null,
    val accountTrying: Boolean = false,
    val projected: ConnectionUi,
) {
    fun ui(): ConnectionUi {
        val owed = account.takeUnless { projected.signedIn && it != AccountProblem.NoRoom }
        // A request that failed before the core tracks a connection: there is no account yet.
        val unreached = owed == AccountProblem.Offline && (shown == null || shown == Trouble.CONNECTING)
        val trouble = if (unreached) Trouble.UNREACHED else shown
        return projected.copy(
            trouble = trouble,
            rows = projected.rows.filterNot { it.write.goesByItself(online = trouble == null) },
            busy = lingering,
            offlineSince = projected.offlineSince.takeIf { shown == Trouble.SERVER_DOWN },
            problem = problem,
            failures = failures.filterKeys { key -> projected.rows.any { it.key == key } },
            account = owed as? AccountProblem.Refused,
            accountTrying = accountTrying,
        )
    }
}

class ConnectionState(private val agent: PendingWrites, private val clock: Clock, private val grace: Duration = TroubleGrace, notice: NoticeState? = null) :
    UiViewModel() {
    val notice: NoticeState? = notice?.let(::own)
    private var parts = Parts(projected = project(agent.model.value))
    private val state = MutableStateFlow(parts.ui())
    val ui: StateFlow<ConnectionUi> = state.asStateFlow()
    private var accountRetry: () -> Unit = {}

    init {
        work.launch { agent.model.map(::project).distinctUntilChanged().collect { next -> change { it.copy(projected = next) } } }
        work.launch {
            agent.model.map { it.syncedAt }.distinctUntilChanged().collect { synced ->
                change {
                    val stale = it.problem?.let { problem -> problem.error == ClientError.Offline && problem.syncedAt != synced } == true
                    if (stale) it.copy(problem = null) else it
                }
            }
        }
        work.launch {
            agent.model.map { troubleOf(it.connection) }.distinctUntilChanged().collectLatest { trouble ->
                if (trouble != null && parts.shown == null) delay(grace)
                change { it.copy(shown = trouble) }
            }
        }
        work.launch {
            agent.model.map { model -> model.pending.filterNot { it.goesByItself(online = true) } }
                .map { owed -> owed.isNotEmpty() to owed.any { it.state is PendingState.Failed } }
                .distinctUntilChanged()
                .collectLatest { (any, failed) ->
                    if (any && !failed && !parts.lingering) delay(grace)
                    change { it.copy(lingering = any) }
                }
        }
    }

    fun dataAge(now: Instant = clock.now()): Duration? = state.value.dataAge(now)

    fun retry(row: PendingRow) = act(row.key) { agent.retryPending(row.write) }

    fun cancel(row: PendingRow) = act(row.key) { agent.cancelPending(row.write) }

    fun report(error: ClientError, retry: (() -> Unit)? = null, owner: Any? = null) {
        change { it.copy(problem = RoomProblem(error, retry, owner, agent.model.value.syncedAt)) }
    }

    fun retryProblem() {
        val current = parts.problem ?: return
        change { it.copy(problem = null) }
        current.retry?.invoke()
    }

    fun acknowledgeProblem() {
        if (parts.problem?.retry == null) change { it.copy(problem = null) }
    }

    fun release(owner: Any) {
        if (parts.problem?.owner === owner) change { it.copy(problem = null) }
    }

    fun account(problem: AccountProblem?, trying: Boolean = false, retry: () -> Unit = {}) {
        accountRetry = retry
        change { it.copy(account = problem, accountTrying = trying) }
    }

    fun retryAccount() = accountRetry()

    private fun change(edit: (Parts) -> Parts) {
        parts = edit(parts)
        state.value = parts.ui()
    }

    private fun act(key: String, action: suspend () -> Unit) {
        change { it.copy(failures = it.failures - key) }
        work.launch { attempt(action).onFailure { error -> change { it.copy(failures = it.failures + (key to error.asClientError())) } } }
    }

    private fun project(model: AppModel) = ConnectionUi(
        offlineSince = (model.connection as? Connection.ServerDown)?.since,
        syncedAt = model.syncedAt,
        rows = model.pending.map(::PendingRow),
        warnings = serverWarnings(model),
        signedIn = model.me != null,
    )
}
