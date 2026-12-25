package app.fresence.ui.status

import app.fresence.model.AccountContent
import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Incognito
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

const val HIDDEN_NOTE_MAX_LENGTH = 100

data class HiddenLine(val note: String?, val until: Instant?)

sealed interface StatusEvent {
    data class Failed(val error: ClientError) : StatusEvent
}

// hidden: the incognito in effect on the account, as friends see it.
data class StatusUi(val hidden: HiddenLine? = null, val working: Boolean = false, val events: List<StatusEvent> = emptyList())

// Incognito is an account-wide field of the account content, so one edit reaches every room and every device.
// Reading comes from Me.incognito, which the agent keeps in effect on its clock.
class StatusState(private val agent: AccountEditing, private val clock: Clock, private val zone: TimeZone) : UiViewModel() {
    private val state = MutableStateFlow(project(agent.model.value, StatusUi()))
    val ui: StateFlow<StatusUi> = state.asStateFlow()

    init {
        work.launch {
            agent.model.map { model -> model.me?.incognito?.line() }.distinctUntilChanged().collect {
                state.update { project(agent.model.value, it) }
            }
        }
    }

    fun hide(choice: IncognitoChoice, note: String? = state.value.hidden?.note) {
        val until = choice.until(clock.now(), zone)
        edit { it.copy(incognito = Incognito(note = note.clean(), until = until?.wire())) }
    }

    fun setNote(note: String) {
        val current = state.value.hidden ?: return
        edit { it.copy(incognito = Incognito(note = note.clean(), until = current.until?.wire())) }
    }

    fun show() {
        if (state.value.hidden != null) edit { it.copy(incognito = null) }
    }

    fun consumed(event: StatusEvent) {
        state.update { it.copy(events = it.events - event) }
    }

    private fun edit(change: (AccountContent) -> AccountContent) {
        state.update { it.copy(working = true) }
        work.launch {
            val failure = attempt { agent.editAccount(null, change) }.exceptionOrNull()
            val event = failure?.let { StatusEvent.Failed(it as? ClientError ?: ClientError.Failed(it::class.simpleName ?: "unknown")) }
            state.update { project(agent.model.value, it.copy(working = false, events = it.events + listOfNotNull(event))) }
        }
    }

    private fun project(model: AppModel, base: StatusUi): StatusUi = base.copy(hidden = model.me?.incognito?.line())
}

private fun String?.clean(): String = this?.trim()?.take(HIDDEN_NOTE_MAX_LENGTH).orEmpty()

private fun Instant.wire(): com.squareup.wire.Instant = ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong())

private fun com.squareup.wire.Instant.instant(): Instant = Instant.fromEpochSeconds(getEpochSecond(), getNano())

private fun Incognito.line() = HiddenLine(note.ifEmpty { null }, until?.instant())
