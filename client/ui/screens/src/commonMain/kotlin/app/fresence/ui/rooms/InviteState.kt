package app.fresence.ui.rooms

import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.InviteSeq
import app.fresence.model.MAX_INVITE_DAYS
import app.fresence.model.MAX_INVITE_USES
import app.fresence.model.RoomAdmin
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.ui.model.Names
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

val InviteUsesPresets = listOf(1, 3, 10)

val InviteDaysPresets = listOf(1, 7, MAX_INVITE_DAYS)

private val OptionsSettle = 400.milliseconds

// link: null while the invite is being made or after it failed with error.
// customUses and customDays: the value was set by the stepper, so the "Other" segment stays selected even on a preset value.
data class InviteUiState(
    val roomName: String,
    val inviter: String?,
    val here: List<String>,
    val uses: Int = 3,
    val days: Int = 30,
    val customUses: Boolean = false,
    val customDays: Boolean = false,
    val optionsOpen: Boolean = false,
    val link: String? = null,
    val error: ClientError? = null,
)

// Shows an invite with the defaults at once and another one once changed options stop changing. The shelf gives back an
// unshared invite with the same options, so reopening the sheet or switching an option back appends no new invite.
class InviteState(private val agent: RoomAdmin, val room: RoomId, private val shelf: InviteShelf) : UiViewModel() {
    private val flow = MutableStateFlow(inviteUi(agent.model.value, room))
    val uiState: StateFlow<InviteUiState> = flow.asStateFlow()

    var ui: InviteUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    private var shown: InviteShelf.Made? = null
    private var making: Job? = null
    private var settling: Job? = null

    init {
        if (!fromShelf()) make()
    }

    fun toggleOptions() {
        ui = ui.copy(optionsOpen = !ui.optionsOpen)
    }

    fun setUses(uses: Int, custom: Boolean = false) {
        val next = uses.coerceIn(1, MAX_INVITE_USES)
        if (next == ui.uses && custom == ui.customUses) return
        val changed = next != ui.uses
        ui = ui.copy(uses = next, customUses = custom)
        if (changed) settle()
    }

    fun setDays(days: Int, custom: Boolean = false) {
        val next = days.coerceIn(1, MAX_INVITE_DAYS)
        if (next == ui.days && custom == ui.customDays) return
        val changed = next != ui.days
        ui = ui.copy(days = next, customDays = custom)
        if (changed) settle()
    }

    fun retry() = make()

    // A link that left the device may be on its way to someone, so the next friend gets a new one.
    fun passedOn() {
        shown?.let(shelf::drop)
    }

    private fun fromShelf(): Boolean {
        show(shelf.find(agent.model.value, room, ui.uses, ui.days) ?: return false)
        return true
    }

    private fun show(made: InviteShelf.Made) {
        shown = made
        ui = ui.copy(link = made.link, error = null)
    }

    private fun settle() {
        settling?.cancel()
        if (fromShelf()) return
        ui = ui.copy(link = null, error = null)
        settling = work.launch {
            delay(OptionsSettle)
            make()
        }
    }

    private fun make() {
        ui = ui.copy(link = null, error = null)
        val uses = ui.uses
        val days = ui.days
        val previous = making
        making = work.launch {
            previous?.join()
            if (ui.uses != uses || ui.days != days || fromShelf()) return@launch
            attempt { shelf.put(agent.model, room, uses, days, agent.invite(room, uses, days.days)) }
                .onSuccess { if (ui.uses == uses && ui.days == days) show(it) }
                .onFailure { if (ui.uses == uses && ui.days == days) ui = ui.copy(error = it.asClientError()) }
        }
    }
}

// Invites made on this device and not handed on, by room and options. One is given back while nobody joined by it,
// it is not revoked and at least FRESH_SHARE of its time is left.
class InviteShelf(private val clock: Clock) {
    private val links = mutableMapOf<Key, Made>()

    fun find(model: AppModel, room: RoomId, uses: Int, days: Int): Made? {
        val key = Key(room, uses, days)
        val made = links[key] ?: return null
        val invite = model.rooms.firstOrNull { it.id == room }?.invites?.firstOrNull { it.seq == made.seq }
        val fresh = invite != null && !invite.revoked && invite.uses == 0 && invite.expiresAt - clock.now() >= days.days * FRESH_SHARE
        if (!fresh) links.remove(key)
        return made.takeIf { fresh }
    }

    fun put(model: StateFlow<AppModel>, room: RoomId, uses: Int, days: Int, link: String): Made {
        val me = model.value.me?.account
        val seq = model.value.rooms.firstOrNull { it.id == room }?.invites.orEmpty().filter { it.createdBy == me }.maxOfOrNull { it.seq.value }
        return Made(seq?.let(::InviteSeq), link).also { links[Key(room, uses, days)] = it }
    }

    fun drop(made: Made) {
        links.values.remove(made)
    }

    data class Made(val seq: InviteSeq?, val link: String)

    private data class Key(val room: RoomId, val uses: Int, val days: Int)
}

private const val FRESH_SHARE = 0.9

private fun inviteUi(model: AppModel, room: RoomId): InviteUiState {
    val view = model.rooms.firstOrNull { it.id == room }
    val me = model.me
    val others = view?.members.orEmpty().filter { it.account != me?.account && !it.gone }
    val names = Names(model, room)
    return InviteUiState(
        roomName = view?.name?.value.orEmpty(),
        inviter = me?.let { cardFor(it.content, room).name.ifBlank { null } },
        here = others.mapNotNull { names[it.account] },
    )
}
