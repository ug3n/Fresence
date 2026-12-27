package app.fresence.ui.onboarding

import app.fresence.media.LogError
import app.fresence.model.AccountEditing
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.PendingTarget
import app.fresence.model.REASON_REGISTRATION_RATE_LIMITED
import app.fresence.model.REASON_SERVER_MOVING
import app.fresence.model.RoomView
import app.fresence.ui.connection.AccountProblem
import app.fresence.ui.gone
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

private val FIRST_WAIT = 2.seconds
private val LONGEST_WAIT = 1.minutes

private fun roomOwed(model: AppModel) = model.me != null && !model.config.linking && !model.config.first_room_made &&
    model.config.generated_name.isNotEmpty() && model.rooms.isEmpty()

private fun RoomView.onlyMine(me: AccountId) = members.all { it.account == me } && invites.isEmpty()

// The room the first launch makes: this account alone in it, under the name it was given.
private fun starterRoom(model: AppModel, name: String): RoomView? {
    val me = model.me?.account ?: return null
    return model.rooms.singleOrNull()?.takeIf { model.config.generated_name.isNotEmpty() && it.name.value == name && it.onlyMine(me) }
}

private fun untouched(model: AppModel, room: RoomView, name: String) = room.name.value == name && unused(model, room)

private fun unused(model: AppModel, room: RoomView): Boolean {
    val me = model.me ?: return false
    val posting = model.media.uploads.any { room.id in it.rooms } || model.pending.any { (it.target as? PendingTarget.Sticker)?.room == room.id }
    return room.onlyMine(me.account) && !posting && model.media.items[room.id].isNullOrEmpty() &&
        model.feed[room.id].orEmpty().all { it.content.avatar != null } && room.id.bytes.hex() !in me.content.room_cards
}

internal suspend fun AccountEditing.roomsLostByLeaving(): List<RoomView> {
    val read = model.first { it.roomsLoaded }
    return read.rooms.filterNot { it.id.bytes.hex() == read.config.first_room && unused(read, it) }
}

private fun joinedOne(model: AppModel): Boolean {
    val me = model.me?.account ?: return false
    return model.rooms.any { room ->
        !room.joining && !room.refused && room.members.any { it.account == me && !it.admin } && room.members.any { it.account != me && !it.gone }
    }
}

private fun problemOf(error: Throwable, hasAccount: Boolean): AccountProblem {
    val offline = error == ClientError.Offline || error == ClientError.NotSent
    val limit = (error as? ClientError.Limit)?.takeIf { it.reason == REASON_REGISTRATION_RATE_LIMITED }
    return when {
        offline -> AccountProblem.Offline
        hasAccount -> AccountProblem.NoRoom
        limit != null -> AccountProblem.Limited(limit.retryAfter)
        else -> AccountProblem.Failed
    }
}

// What the main button of the first home says while the account cannot be made.
sealed interface FirstWait {
    data object NoNetwork : FirstWait

    data object Unreached : FirstWait

    data class Limited(val minutes: Int?) : FirstWait
}

// name: the generated one, or what the person typed before the account exists. set: the try-on page picked before then.
// network: the device itself is online, so it is the server that did not answer; null: not known yet.
data class FirstAccountUi(
    val name: String,
    val problem: AccountProblem? = null,
    val trying: Boolean = false,
    val done: Boolean = false,
    val set: Int = 0,
    val network: Boolean? = null,
) {
    val wait: FirstWait? get() = when (problem) {
        AccountProblem.Offline -> network?.let { if (it) FirstWait.Unreached else FirstWait.NoNetwork }
        is AccountProblem.Limited -> FirstWait.Limited(problem.minutes)
        AccountProblem.Failed, AccountProblem.NoRoom, null -> null
    }.takeIf { !done }
    val offline: Boolean get() = !done && problem == AccountProblem.Offline
}

// Makes the account of a device that has none, with a generated name kept in the config across launches, the picked
// starter set and a room of its own, and retries until they exist. A failed card edit or room after the account was made
// is retried without making the account or a second room. Nothing is made while the device shows a code to join an
// account, and a device that joined one that way is done as it is. `first_room_made` is written once, when a room exists.
// The room it made goes away when the person is in a friend's room and has not used their own: judged once, when the join is through.
class FirstAccount(
    private val agent: Agent,
    val set: StarterSet?,
    val generated: String,
    private val roomName: String,
    private val online: Flow<Boolean>,
    private val carry: LinkCarry,
    private val logWarn: LogError,
) : UiViewModel() {
    private val state = MutableStateFlow(FirstAccountUi(nameIn(agent.model.value), done = agent.model.value.me != null))
    val ui: StateFlow<FirstAccountUi> = state.asStateFlow()

    private val kicks = Channel<Unit>(Channel.CONFLATED)

    private var made = false
    private var written: Int? = null

    init {
        work.launch { agent.model.map(::nameIn).distinctUntilChanged().collect { name -> state.update { it.copy(name = name) } } }
        if (!state.value.done || roomOwed(agent.model.value)) work.launch { make() }
        work.launch {
            agent.model.first { it.me != null && it.rooms.isNotEmpty() && !it.config.first_room_made }
            val starter = starterRoom(agent.model.value, roomName)?.id?.bytes?.hex().orEmpty()
            attempt { agent.editConfig { it.copy(first_room_made = true, first_room = starter) } }
        }
        work.launch { dropStarterRoom() }
    }

    private suspend fun dropStarterRoom() {
        while (true) {
            val model = agent.model.first { it.config.first_room.isNotEmpty() && joinedOne(it) }
            val starter = model.rooms.firstOrNull { it.id.bytes.hex() == model.config.first_room }
            if (starter == null || !untouched(model, starter, roomName) || attempt { agent.leave(starter.id) }.isSuccess) break
            delay(LONGEST_WAIT)
        }
        attempt { agent.editConfig { it.copy(first_room = "") } }
    }

    private fun nameIn(model: AppModel) = model.config.chosen_name.ifEmpty { generated }

    fun rename(name: String) {
        val typed = name.trim()
        if (typed.isNotEmpty()) work.launch { attempt { agent.rename(typed) } }
    }

    fun tryOn(page: Int) {
        if (!state.value.done) state.update { it.copy(set = page) }
    }

    fun retry() {
        if (state.value.problem != null && !state.value.trying) kicks.trySend(Unit)
    }

    private suspend fun writeSet(starter: StarterSet): Int {
        val page = state.value.set
        val device = agent.model.first { it.me != null }.me!!.device
        val layout = if (page == 0) starter.layout(device) else tryOnLayouts(starter, device)[page]
        agent.editAccount(null) { content -> content.copy(main_card = content.main_card?.copy(layout = layout)) }
        return page
    }

    // A set can be picked while a call that carries the older one is still in flight.
    private suspend fun catchUp() {
        while (true) {
            val page = written
            if (set == null || page == null || page == state.value.set) return
            written = writeSet(set)
        }
    }

    private suspend fun makeRoom() {
        agent.createRoom(roomName)
        agent.model.first { it.me == null || it.rooms.isNotEmpty() }
    }

    private suspend fun leftToLink(): Boolean {
        while (true) {
            agent.model.first { !it.config.linking || it.gone || it.me != null && it.roomsLoaded }
            carry.settled()
            val model = agent.model.value
            if (!model.config.linking) return false
            if (model.gone) return true
            val refused = carry.leaving(agent, LinkLeave(code = carry.code), logWarn).exceptionOrNull() ?: return true
            if (agent.model.value.config.linking) throw refused
        }
    }

    private suspend fun awaitsMaking(): Boolean {
        carry.settled()
        val model = agent.model.first { !it.config.linking || it.me != null || it.gone }
        val left = model.gone && model.config.linking
        return !left && (model.me == null || made || roomOwed(model))
    }

    private suspend fun make() {
        var wait = FIRST_WAIT
        while (awaitsMaking()) {
            state.update { it.copy(trying = true) }
            val outcome = attempt {
                if (!made && agent.model.value.me == null) {
                    agent.editConfig { it.copy(generated_name = generated, first_room_made = false) }
                    agent.createAccount(nameIn(agent.model.value))
                    made = true
                }
                if (!leftToLink()) {
                    if (made && set != null) written = writeSet(set)
                    catchUp()
                    if (agent.model.value.rooms.isEmpty()) makeRoom()
                    catchUp()
                }
            }
            val error = outcome.exceptionOrNull() ?: break
            if (error is ClientError.Failed && error.reason == REASON_SERVER_MOVING) {
                state.update { it.copy(trying = false) }
                pause { delay(wait) }
                continue
            }
            val problem = problemOf(error, hasAccount = made || agent.model.value.me != null)
            val serverWait = (error as? ClientError.Limit)?.retryAfter
            state.update { it.copy(problem = problem, trying = false) }
            pause {
                when (problem) {
                    AccountProblem.Offline -> awaitNetwork(wait)
                    is AccountProblem.Limited -> countDown(problem.retryAfter ?: wait)
                    AccountProblem.Failed, AccountProblem.NoRoom -> delay(serverWait ?: wait)
                }
            }
            wait = (wait * 2).coerceAtMost(LONGEST_WAIT)
        }
        state.update { it.copy(problem = null, trying = false, done = true) }
    }

    private suspend fun countDown(wait: Duration) {
        var left = wait
        while (left > Duration.ZERO) {
            val next = (left - 1.nanoseconds).inWholeMinutes.minutes
            delay(left - next)
            left = next
            if (left > Duration.ZERO) state.update { it.copy(problem = AccountProblem.Limited(left)) }
        }
    }

    // A network that comes back ends the backoff, so nobody has to ask for the retry.
    private suspend fun awaitNetwork(backoff: Duration) {
        withTimeoutOrNull(backoff + LONGEST_WAIT) {
            merge(
                online.onEach { reached -> state.update { it.copy(network = reached) } }.dropWhile { it },
                flow {
                    delay(backoff)
                    emitAll(online)
                },
            ).first { it }
        }
    }

    private suspend fun pause(wait: suspend () -> Unit) = coroutineScope {
        val hadNone = agent.model.value.me == null
        val waiting = async { wait() }
        val joined = async { agent.model.first { hadNone && it.me != null } }
        select {
            kicks.onReceive {}
            waiting.onAwait {}
            joined.onAwait {}
        }
        waiting.cancel()
        joined.cancel()
    }
}
