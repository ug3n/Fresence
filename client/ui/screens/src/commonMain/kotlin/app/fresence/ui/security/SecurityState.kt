package app.fresence.ui.security

import app.fresence.model.AppModel
import app.fresence.model.ModelSource
import app.fresence.model.SessionState
import app.fresence.ui.viewmodel.UiViewModel
import fresence.content.v1.Element
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Instant

private const val SHOWN_VALUES = 3
private const val PERCENT = 100

data class SecurityCard(
    val deviceId: String,
    val accountName: String?,
    val deviceName: String?,
    val game: String?,
    val media: String?,
    val values: List<Pair<String, String>>,
    val online: Boolean,
    val seenAt: Instant?,
)

class SecurityState(agent: ModelSource) : UiViewModel() {
    private val state = MutableStateFlow(project(agent.model.value))
    val card: StateFlow<SecurityCard?> = state.asStateFlow()

    init {
        work.launch { agent.model.map(::project).distinctUntilChanged().collect { state.value = it } }
    }
}

private fun project(model: AppModel): SecurityCard? {
    val me = model.me ?: return null
    val own = me.devices.firstOrNull { it.id == me.device }
    val elements = model.cards.values.firstNotNullOfOrNull { it[me.account]?.elements?.get(me.device) }.orEmpty().values
    val person = model.people[me.account]
    return SecurityCard(
        deviceId = me.device.bytes.hex(),
        accountName = me.content.main_card?.name?.takeIf { it.isNotEmpty() },
        deviceName = own?.name?.value?.takeIf { it.isNotEmpty() },
        game = elements.firstNotNullOfOrNull { it.game?.name?.takeIf(String::isNotEmpty) },
        media = elements.firstNotNullOfOrNull { it.media }?.let { listOf(it.artist, it.title).filter(String::isNotEmpty).joinToString(" - ") },
        values = elements.mapNotNull { element -> element.shown()?.let { element.id to it } }.take(SHOWN_VALUES),
        online = model.session == SessionState.Online,
        seenAt = person?.lastSeen,
    )
}

private fun Element.shown(): String? {
    val value = value_ ?: return null
    return value.text?.text?.takeIf(String::isNotEmpty) ?: value.fraction?.let { "${(it.fill * PERCENT).roundToInt()}%" }
}
