package app.fresence.ui.settings

import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.ClientError
import app.fresence.model.IntegrationsState
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UpdateDownload
import app.fresence.model.ownAvatar
import app.fresence.model.toWire
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.isDeletionCancelled
import app.fresence.ui.leaveBrokenAccount
import app.fresence.ui.model.accountTag
import app.fresence.ui.room.Lifetime
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import app.fresence.uikit.confirm.ConfirmedAct
import app.fresence.uikit.confirm.ConfirmedActions
import app.fresence.uikit.confirm.InPlace
import fresence.content.v1.DeviceKind
import fresence.content.v1.PersonSettings
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class SettingsView(
    val name: String,
    val tag: String,
    val rooms: Int,
    val deviceNames: List<String>,
    val hidden: Int,
    val photo: Lifetime,
    val clip: Lifetime,
    val deviceName: String,
    val deviceKind: DeviceKind,
    val updateOffer: String?,
    val canUpdate: Boolean,
    val avatar: Avatar? = null,
    val hasAvatar: Boolean = false,
    val wakeFriends: Boolean = true,
    val localApi: Boolean = false,
    val integrations: List<String> = emptyList(),
    val pairNewAccount: Boolean = false,
    val hasFriends: Boolean = rooms > 0,
    val inviteRoom: RoomId? = null,
    val viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
    val leaving: AccountLeaving? = null,
)

data class SettingsFailure(val error: ClientError, val retry: (() -> Unit)? = null)

enum class SettingsRow { NAME, LIFETIME, WAKE, LOCAL_API, UPDATE, DELETE, PAIR, VIEWFINDER }

data class SettingsUiState(
    val view: SettingsView?,
    val renaming: Boolean = false,
    val deleting: Boolean = false,
    val pairing: Boolean = false,
    val working: Boolean = false,
    val updating: Boolean = false,
    val download: UpdateDownload? = null,
    val updatingTo: String? = null,
    val failed: Map<SettingsRow, SettingsFailure> = emptyMap(),
    val version: String = "",
    val avatar: AvatarEditUiState = AvatarEditUiState(),
    val server: String = "",
)

private suspend fun Agent.deleteUnlessCancelled() {
    try {
        deleteAccountOnceOnline()
    } catch (e: ClientError.NotAllowed) {
        if (!e.isDeletionCancelled()) throw e
    }
}

class SettingsState(private val agent: Agent, val version: String, private val confirmed: ConfirmedActions = InPlace) : UiViewModel() {
    val avatar = own(AvatarEditState(agent))

    fun editAvatar() = avatar.start()

    private val flow = MutableStateFlow(SettingsUiState(project(agent.model.value, agent.integrations.value), version = version))
    val uiState: StateFlow<SettingsUiState> = flow.asStateFlow()
    var ui: SettingsUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        work.launch {
            combine(agent.model, agent.integrations, ::project).distinctUntilChanged().collect { ui = ui.copy(view = it) }
        }
        work.launch { agent.model.map { it.server.removePrefix("https://") }.distinctUntilChanged().collect { ui = ui.copy(server = it) } }
        work.launch { avatar.uiState.collect { ui = ui.copy(avatar = it) } }
        agent.updater?.let { updater ->
            work.launch { updater.download.collect { ui = ui.copy(download = it) } }
            if (updater.running) update()
        }
    }

    fun startRename() {
        if (ui.view != null) ui = ui.copy(renaming = true)
    }

    fun cancelRename() {
        ui = ui.copy(renaming = false)
    }

    fun rename(name: String) {
        val trimmed = name.trim().take(NAME_MAX_LENGTH)
        ui = ui.copy(renaming = false)
        if (trimmed.isEmpty() || trimmed == ui.view?.name) return
        act(SettingsRow.NAME) {
            agent.rename(trimmed)
        }
    }

    fun setLifetime(kind: MediaKind, lifetime: Lifetime) {
        val ttl = lifetime.duration.toWire()
        act(SettingsRow.LIFETIME) {
            agent.editAccount(null) { content ->
                val settings = content.settings ?: PersonSettings()
                content.copy(settings = if (kind == MediaKind.KIND_PHOTO) settings.copy(photo_ttl = ttl) else settings.copy(clip_ttl = ttl))
            }
        }
    }

    fun setWakeFriends(on: Boolean) {
        if (on == ui.view?.wakeFriends) return
        act(SettingsRow.WAKE) { agent.editConfig { it.copy(wake_friends_off = !on) } }
    }

    fun setViewfinder(shape: ViewfinderShape) {
        if (shape == ui.view?.viewfinder) return
        act(SettingsRow.VIEWFINDER) { agent.editConfig { it.copy(viewfinder_shape = shape) } }
    }

    fun setLocalApi(on: Boolean) {
        if (on == ui.view?.localApi) return
        act(SettingsRow.LOCAL_API) { agent.editConfig { it.copy(local_api = on) } }
    }

    fun askDelete() {
        val view = ui.view ?: return
        if (view.leaving == null) ui = ui.copy(deleting = true)
    }

    fun cancelDelete() {
        ui = ui.copy(deleting = false)
    }

    fun confirmDelete() {
        if (!ui.deleting) return
        ui = ui.copy(deleting = false)
        act(SettingsRow.DELETE) { confirmed.finish(ConfirmedAct.DeleteAccount) { agent.deleteUnlessCancelled() } }
    }

    fun cancelDeletion() {
        agent.cancelAccountDeletion()
    }

    fun askPairNewAccount() {
        if (ui.view?.pairNewAccount == true) ui = ui.copy(pairing = true)
    }

    fun cancelPairNewAccount() {
        ui = ui.copy(pairing = false)
    }

    fun pairNewAccount() {
        if (!ui.pairing || ui.view?.pairNewAccount != true) return
        ui = ui.copy(pairing = false)
        act(SettingsRow.PAIR) { confirmed.finish(ConfirmedAct.PairNewAccount) { agent.leaveBrokenAccount() } }
    }

    fun update() {
        val updater = agent.updater ?: return
        if (ui.updating) return
        ui = ui.copy(updating = true, updatingTo = null, failed = ui.failed - SettingsRow.UPDATE)
        work.launch {
            val result = attempt { updater.update() }
            ui = result.fold(
                { ui.copy(updating = false, updatingTo = it.takeIf { target -> target != version }) },
                { ui.copy(updating = false, failed = ui.failed + (SettingsRow.UPDATE to SettingsFailure(it.asClientError(), ::update))) },
            )
        }
    }

    fun installerClosed() {
        if (ui.updatingTo != null) ui = ui.copy(updatingTo = null)
    }

    fun leave() {
        if (ui.failed.isNotEmpty()) ui = ui.copy(failed = emptyMap())
    }

    private fun project(model: AppModel, keys: IntegrationsState): SettingsView? {
        val me = model.me ?: return null
        val own = me.devices.firstOrNull { it.id == me.device }
        val devices = listOfNotNull(own) + me.devices.filter { it.id != me.device }
        val settings = me.content.settings
        val hide = me.content.hide
        return SettingsView(
            name = me.content.main_card?.name.orEmpty(),
            tag = accountTag(me.account).orEmpty(),
            rooms = model.rooms.size,
            hasFriends = model.rooms.any { room -> room.members.any { it.account != me.account && !it.gone } },
            inviteRoom = model.rooms.firstOrNull { it.mayInvite && !it.joining }?.id,
            deviceNames = devices.map { it.name.value },
            hidden = hide?.let { it.rules.size + it.apps.size } ?: 0,
            photo = lifetimeOf(settings, MediaKind.KIND_PHOTO),
            clip = lifetimeOf(settings, MediaKind.KIND_CLIP),
            deviceName = own?.name?.value.orEmpty(),
            deviceKind = own?.kind ?: DeviceKind.DEVICE_KIND_UNSPECIFIED,
            updateOffer = model.catalog.updateOffer,
            canUpdate = agent.updater != null,
            avatar = me.avatar,
            hasAvatar = me.content.ownAvatar().size > 0,
            wakeFriends = !model.config.wake_friends_off,
            localApi = model.config.local_api,
            integrations = IntegrationProviders.map { it.id }.filter(keys::holds),
            pairNewAccount = me.syncBroken?.pairNewAccount == true,
            viewfinder = model.config.viewfinder_shape,
            leaving = model.accountLeaving,
        )
    }

    private fun act(row: SettingsRow, action: suspend () -> Unit) {
        ui = ui.copy(working = true, failed = ui.failed - row)
        work.launch {
            val thrown = attempt(action).exceptionOrNull()
            val failure = thrown?.asClientError()?.let { SettingsFailure(it, retryOn(thrown) { act(row, action) }) }
            ui = ui.copy(working = false, failed = failure?.let { ui.failed + (row to it) } ?: ui.failed)
        }
    }
}
