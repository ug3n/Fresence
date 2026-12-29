package app.fresence.client.identity

import app.fresence.client.rpc.ServerAnswers
import app.fresence.client.rpc.provesNotStored
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.derived
import app.fresence.client.runtime.pause
import app.fresence.model.AccountLeaving
import app.fresence.model.ClientError
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.REASON_DELETION_WAITING
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val FIRST_WAIT = 1.seconds
private val LONGEST_WAIT = 1.minutes

// One to two minutes of the backoff unless a reconnect cuts it, longer than a restart of the server.
private const val ROOM_TRIES = 8

private val SILENT_CHECK = 1.seconds

// A pause stands still while the device sleeps, so a longer one would end that much after the wall clock's deadline.
private val DEADLINE_CHECK = 5.seconds

// The device that showed the code waits for the Join until the code expires, and the Join is sent only after the close.
internal val TIME_TO_JOIN = 1.minutes

private val EXPIRED = ClientError.NotAllowed(REASON_DELETION_EXPIRED)

interface LeaveGuard {
    // Before every write that takes a room or the account away. Does not return once the deletion was ended.
    suspend fun pass()

    // `send` calls inDoubt once the server may have taken the room away, whatever it fails with later.
    suspend fun leavingRoom(send: suspend (inDoubt: () -> Unit) -> Unit)

    // Asked after the server failed to take the room away: true to go on without it, as after a refusal.
    suspend fun leavesBehind(room: ByteString): Boolean
}

// `running` and server time stand still while the device sleeps, `wall` can be moved: the earliest counts.
private class ScannedCode(val code: ProvisionCode, private val clock: CoreClock, private val serverClock: ServerClock) {
    private val leftAtScan = if (serverClock.sampled.value) minOf(leftByServer, PROVISION_WINDOW - TIME_TO_JOIN) else Duration.ZERO
    private val running = clock.monotonic() + leftAtScan
    private val wall = MutableStateFlow(clock.now() + leftAtScan)

    private val leftByServer: Duration get() = code.expires - TIME_TO_JOIN - serverClock.now()

    val left: Duration get() = minOf(wall.value - clock.now(), running - clock.monotonic(), leftByServer)
    val expired: Boolean get() = left <= Duration.ZERO

    fun tightenByServerTime() = wall.update { minOf(it, clock.now() + leftByServer) }
}

// The step to SENT, the cancel and the deadline all replace the same attempt in `current`, so only one of them happens.
internal class AccountDeletion(
    private val env: CoreEnv,
    private val reconnect: Reconnect,
    private val serverClock: ServerClock,
    private val serverAnswers: suspend () -> Boolean,
    private val refuseSpent: suspend (ProvisionCode) -> Unit,
    private val delete: suspend (LeaveGuard) -> Unit,
) {
    private class Attempt(val step: AccountLeaving, val work: Deferred<Unit>, val scanned: ScannedCode?) {
        fun at(next: AccountLeaving) = if (next == step) this else Attempt(next, work, scanned)
    }

    private class Ended(val error: ClientError) : CancellationException(error.toString())

    private val current = MutableStateFlow<Attempt?>(null)

    val step: StateFlow<AccountLeaving?> = env.derived(current) { current.value?.step }

    suspend fun run(code: ProvisionCode? = null) {
        val scanned = code?.let { ScannedCode(it, env.clock, serverClock) }
        if (scanned?.expired == true) throw EXPIRED
        val mine = env.scope.async(env.dispatchers.default, CoroutineStart.LAZY) { finish(currentCoroutineContext().job, scanned) }
        val running = checkNotNull(current.updateAndGet { it ?: Attempt(AccountLeaving.CHECKING, mine, scanned) }).work
        val joined = running !== mine
        if (joined) mine.cancel() else mine.start()
        if (joined && scanned != null) throw ClientError.NotAllowed(REASON_DELETION_WAITING)
        try {
            running.await()
        } catch (e: Ended) {
            currentCoroutineContext().ensureActive()
            throw e.error
        }
    }

    fun cancel(): Boolean = end(ClientError.NotAllowed(REASON_DELETION_CANCELLED)) { true }

    private fun end(error: ClientError, which: (Attempt) -> Boolean): Boolean {
        fun ends(attempt: Attempt) = attempt.step != AccountLeaving.SENT && which(attempt)
        val ended = current.getAndUpdate { attempt -> attempt?.takeUnless(::ends) }?.takeIf(::ends) ?: return false
        ended.work.cancel(Ended(error))
        return true
    }

    private suspend fun finish(work: Job, scanned: ScannedCode?) {
        try {
            coroutineScope {
                val silence = launch {
                    env.pace.pause(SILENT_CHECK)
                    waitUnlessSent(work)
                }
                val expiry = launch(start = CoroutineStart.UNDISPATCHED) { if (scanned != null) endExpired(scanned, work) }
                sendOnceAnswered(work, scanned)
                expiry.cancel()
                silence.cancel()
            }
        } catch (e: ClientError) {
            env.log.info("account_deletion_failed", cause = e)
            throw e
        } finally {
            current.update { attempt -> attempt?.takeIf { it.work !== work } }
        }
    }

    private suspend fun endExpired(scanned: ScannedCode, work: Job) {
        while (true) {
            while (!scanned.expired) env.pace.pause(minOf(scanned.left, DEADLINE_CHECK).coerceAtLeast(Duration.ZERO))
            current.first { it != null && it.work === work && it.step != AccountLeaving.SENT }
            end(EXPIRED) { it.work === work }
        }
    }

    private suspend fun sendOnceAnswered(work: Job, scanned: ScannedCode?) {
        val backoff = Backoff(FIRST_WAIT, LONGEST_WAIT)
        val guard = Guard(work, scanned)
        while (true) {
            if (!guard.roomLeft) awaitServer(work)
            val since = reconnect.count.value
            try {
                return delete(guard)
            } catch (e: ClientError.Offline) {
                env.log.info("account_deletion_waits", cause = e)
            }
            if (!guard.roomLeft) step(work) { AccountLeaving.WAITING }
            reconnect.backOff(backoff, since)
        }
    }

    private suspend fun awaitServer(work: Job) {
        val backoff = Backoff(FIRST_WAIT, LONGEST_WAIT)
        while (true) {
            val since = reconnect.count.value
            if (serverAnswers()) return
            waitUnlessSent(work)
            reconnect.backOff(backoff, since)
        }
    }

    private fun waitUnlessSent(work: Job) = step(work) { if (it == AccountLeaving.SENT) it else AccountLeaving.WAITING }

    // False once the attempt was ended: whoever ended it cancels `work` right after, with the reason.
    private fun step(work: Job, next: (AccountLeaving) -> AccountLeaving): Boolean {
        var expired = false
        val now = current.updateAndGet { attempt ->
            val own = attempt?.takeIf { it.work === work }
            val following = own?.at(next(own.step))
            expired = following != null && following !== own && own.scanned?.expired == true
            if (expired) null else following ?: attempt
        }
        if (expired) work.cancel(Ended(EXPIRED))
        return now?.work === work
    }

    private inner class Guard(private val work: Job, private val scanned: ScannedCode?) : LeaveGuard {
        var roomLeft = false
            private set
        private val failures = HashMap<ByteString, Int>()

        // Every write before this one was refused or never left, so a cancel and the deadline count again meanwhile.
        override suspend fun pass() {
            if (roomLeft) return
            if (!step(work) { if (it == AccountLeaving.SENT) AccountLeaving.WAITING else it }) awaitCancellation()
            if (scanned != null) {
                refuseSpentOrEnd(scanned.code)
                scanned.tightenByServerTime()
            }
            if (!step(work) { AccountLeaving.SENT }) awaitCancellation()
        }

        override suspend fun leavingRoom(send: suspend (inDoubt: () -> Unit) -> Unit) {
            try {
                send { roomLeft = true }
                roomLeft = true
            } catch (e: ClientError) {
                if (!e.provesNotStored()) roomLeft = true
                throw e
            }
        }

        override suspend fun leavesBehind(room: ByteString): Boolean {
            if (!serverAnswers()) return false
            val failed = failures.getOrDefault(room, 0) + 1
            failures[room] = failed
            return failed >= ROOM_TRIES
        }

        private suspend fun refuseSpentOrEnd(code: ProvisionCode) {
            try {
                refuseSpent(code)
            } catch (e: ClientError) {
                if (e == ClientError.Offline || e == ClientError.NotSent) {
                    // The check of the code failed, not the room it was made for.
                    currentCoroutineContext()[ServerAnswers]?.note(false)
                    throw ClientError.Offline
                }
                end(e) { it.work === work }
                awaitCancellation()
            }
        }
    }
}
