package app.fresence.ui.settings

import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.AccountShowState
import app.fresence.ui.onboarding.AccountShowUi
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import app.fresence.uikit.confirm.ConfirmedAct
import app.fresence.uikit.confirm.ConfirmedActions
import app.fresence.uikit.confirm.InPlace
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Instant

private val BatteryElement = ElementId("battery")

sealed interface DevicePresence {
    data object This : DevicePresence
    data object Online : DevicePresence
    data class LastSeen(val at: Instant) : DevicePresence
    data object Unknown : DevicePresence
}

data class DeviceBattery(val level: Float, val charging: Boolean)

data class DeviceRow(
    val id: DeviceId,
    val name: String,
    val kind: DeviceKind,
    val presence: DevicePresence,
    val battery: DeviceBattery? = null,
    val number: Int? = null,
) {
    val isThis: Boolean get() = presence == DevicePresence.This
}

data class DeviceFeed(val elements: List<String>, val allRooms: Boolean, val rooms: List<String>)

data class DevicesView(val rows: List<DeviceRow>, val feeds: Map<DeviceId, DeviceFeed>)

enum class DeviceAct { RENAME, REMOVE, RECONNECT }

enum class Reconnect { RUNNING, DONE }

data class DeviceTarget(val device: DeviceId, val act: DeviceAct)

sealed interface DeviceSheet {
    val device: DeviceId

    data class Shown(override val device: DeviceId) : DeviceSheet

    data class Renaming(override val device: DeviceId) : DeviceSheet

    data class Removing(val row: DeviceRow) : DeviceSheet {
        override val device: DeviceId get() = row.id
    }
}

sealed interface LinkLayer {
    data class Show(val state: AccountShowState) : LinkLayer

    data class Scan(val state: AccountScanState) : LinkLayer
}

data class DevicesUiState(
    val view: DevicesView,
    val sheet: DeviceSheet? = null,
    val failed: Map<DeviceTarget, SettingsFailure> = emptyMap(),
    val reconnects: Map<DeviceId, Reconnect> = emptyMap(),
    val linking: LinkLayer? = null,
) {
    val alone: Boolean get() = view.rows.size == 1

    fun failure(device: DeviceId, act: DeviceAct): SettingsFailure? = failed[DeviceTarget(device, act)]

    val renaming: Boolean get() = sheet is DeviceSheet.Renaming
    val removing: Boolean get() = sheet is DeviceSheet.Removing
    val sheetRow: DeviceRow? get() = view.rows.firstOrNull { it.id == sheet?.device }
    val sheetFeed: DeviceFeed? get() = sheet?.let { view.feeds[it.device] }
}

class DevicesState(private val agent: Agent, private val confirmed: ConfirmedActions = InPlace) : UiViewModel() {
    private val flow = MutableStateFlow(DevicesUiState(project(agent.model.value)))
    val uiState: StateFlow<DevicesUiState> = flow.asStateFlow()
    var ui: DevicesUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    val linking: LinkLayer? get() = ui.linking

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { view ->
                ui = ui.copy(view = view, sheet = ui.sheet?.takeIf { sheet -> view.rows.any { it.id == sheet.device } })
            }
        }
    }

    fun open(device: DeviceId) {
        if (ui.view.rows.any { it.id == device }) ui = ui.copy(sheet = DeviceSheet.Shown(device))
    }

    fun closeSheet() {
        val seen = ui.sheet?.device
        ui = ui.copy(
            sheet = null,
            failed = ui.failed.filterKeys { it.act == DeviceAct.REMOVE || it.device != seen },
            reconnects = ui.reconnects.filter { (device, step) -> step == Reconnect.RUNNING || device != seen },
        )
    }

    fun startRename() {
        ui.sheet?.let { ui = ui.copy(sheet = DeviceSheet.Renaming(it.device)) }
    }

    fun cancelRename() {
        val renaming = ui.sheet as? DeviceSheet.Renaming ?: return
        ui = ui.copy(sheet = DeviceSheet.Shown(renaming.device))
    }

    fun rename(name: String) {
        val device = ui.sheet?.device ?: return
        val trimmed = name.trim().take(NAME_MAX_LENGTH)
        cancelRename()
        if (trimmed.isEmpty() || trimmed == ui.sheetRow?.name) return
        act(device, DeviceAct.RENAME) {
            agent.editAccount(null) { content ->
                content.copy(devices = content.devices.map { if (it.device_id == device.bytes) it.copy(name = trimmed) else it })
            }
        }
    }

    fun askRemove() {
        val row = ui.sheetRow ?: return
        if (!row.isThis) ui = ui.copy(sheet = DeviceSheet.Removing(row))
    }

    fun cancelRemove() {
        val removing = ui.sheet as? DeviceSheet.Removing ?: return
        ui = ui.copy(sheet = DeviceSheet.Shown(removing.device))
    }

    fun remove() {
        val row = ui.sheetRow ?: return
        if (row.isThis || !ui.removing) return
        ui = ui.copy(sheet = null)
        act(row.id, DeviceAct.REMOVE) { confirmed.finish(ConfirmedAct.UnlinkDevice, "${row.id}") { agent.revokeDevice(row.id) } }
    }

    fun reconnect() {
        val row = ui.sheetRow ?: return
        if (!row.isThis) reconnect(row.id)
    }

    private fun reconnect(device: DeviceId) {
        if (ui.reconnects[device] == Reconnect.RUNNING) return
        ui = ui.copy(reconnects = ui.reconnects + (device to Reconnect.RUNNING))
        act(device, DeviceAct.RECONNECT, retry = { reconnect(device) }) {
            val answer = attempt { agent.reconnectDevice(device) }
            ui = ui.copy(reconnects = if (answer.isSuccess) ui.reconnects + (device to Reconnect.DONE) else ui.reconnects - device)
            answer.getOrThrow()
        }
    }

    fun startLinking(camera: Boolean) {
        if (linking == null) ui = ui.copy(linking = if (camera) scanning() else showing())
    }

    fun linkTheOtherWay() {
        val current = linking ?: return
        end(current)
        ui = ui.copy(
            linking = when (current) {
                is LinkLayer.Show -> scanning()
                is LinkLayer.Scan -> showing()
            },
        )
    }

    fun leaveShownCode() {
        val shown = linking as? LinkLayer.Show ?: return
        if (shown.state.ui.value == AccountShowUi.Done) stopLinking() else linkTheOtherWay()
    }

    fun stopLinking() {
        linking?.let(::end)
        ui = ui.copy(linking = null)
    }

    private fun showing() = LinkLayer.Show(own(AccountShowState(agent)))

    private fun scanning() = LinkLayer.Scan(own(AccountScanState(agent)))

    private fun end(link: LinkLayer) {
        when (link) {
            is LinkLayer.Show -> {
                link.state.dismiss()
                link.state.close()
            }
            is LinkLayer.Scan -> link.state.close()
        }
    }

    fun leave() {
        ui = ui.copy(failed = emptyMap(), reconnects = ui.reconnects.filterValues { it == Reconnect.RUNNING })
    }

    private fun act(device: DeviceId, act: DeviceAct, retry: (() -> Unit)? = null, action: suspend () -> Unit) {
        val target = DeviceTarget(device, act)
        ui = ui.copy(failed = ui.failed - target)
        work.launch {
            val thrown = attempt(action).exceptionOrNull()
            val failure = thrown?.asClientError()?.let { SettingsFailure(it, retryOn(thrown, retry ?: { act(device, act, action = action) })) }
            ui = ui.copy(failed = failure?.let { ui.failed + (target to it) } ?: ui.failed)
        }
    }

    private fun project(model: AppModel): DevicesView {
        val me = model.me ?: return DevicesView(emptyList(), emptyMap())
        val batteries = batteries(model)
        val ordered = me.devices.filter { it.id == me.device } + me.devices.filter { it.id != me.device }
        val numbers = numbersOfRepeatedNames(me.devices)
        val rows = ordered.map { device ->
            val told = me.presence[device.id]
            val presence = when {
                device.id == me.device -> DevicePresence.This
                told?.online == true -> DevicePresence.Online
                else -> told?.lastSeen?.let(DevicePresence::LastSeen) ?: DevicePresence.Unknown
            }
            DeviceRow(device.id, device.name.value, device.kind, presence, batteries[device.id], numbers[device.id])
        }
        val roomNames = model.rooms.associate { it.id to it.name.value }
        return DevicesView(rows, rows.associate { it.id to feedOf(model, it.id, roomNames) })
    }

    private fun batteries(model: AppModel): Map<DeviceId, DeviceBattery> {
        val me = model.me ?: return emptyMap()
        return model.cards.values.mapNotNull { it[me.account] }
            .flatMap { card -> card.elements.mapNotNull { (device, elements) -> elements[BatteryElement]?.let { device to it } } }
            .groupBy({ it.first }, { it.second })
            .mapNotNull { (device, elements) ->
                elements.maxBy { it.observed_at?.getEpochSecond() ?: 0 }.battery?.let { device to DeviceBattery(it.level, it.charging) }
            }
            .toMap()
    }

    private fun feedOf(model: AppModel, device: DeviceId, roomNames: Map<RoomId, String>): DeviceFeed {
        val me = model.me ?: return DeviceFeed(emptyList(), false, emptyList())
        val elements = model.cards.values.mapNotNull { it[me.account]?.elements?.get(device) }
            .flatMap { it.keys.map { id -> id.value } }
            .filterNot { it.startsWith("photo:") || it.startsWith("clip:") }
            .distinct()
        val content = me.content
        val main = content.main_card?.layout.widgets().any { it.feeds(device.bytes) }
        val rooms = content.room_cards.mapNotNull { (hex, card) ->
            val room = roomNames.keys.firstOrNull { it.bytes.hex() == hex } ?: return@mapNotNull null
            roomNames[room].takeIf { card.layout.widgets().any { w -> w.feeds(device.bytes) } }
        }
        return DeviceFeed(elements, main, rooms)
    }
}

private fun numbersOfRepeatedNames(devices: List<DeviceView>): Map<DeviceId, Int> {
    val names = devices.mapTo(HashSet()) { it.name.value }
    return devices.groupBy { it.name.value }.flatMap { (name, namesakes) ->
        val free = generateSequence(2) { it + 1 }.filter { "$name $it" !in names }.iterator()
        namesakes.drop(1).map { it.id to free.next() }
    }.toMap()
}

private fun Layout?.widgets(): List<Widget> = this?.let { it.row + it.detail }.orEmpty()

private fun Widget.feeds(device: ByteString): Boolean {
    val bound = listOfNotNull(
        computer?.device,
        measure?.ref?.device,
        media?.ref?.device,
        game?.ref?.device,
        weather?.ref?.device,
        chess?.ref?.device,
        clock?.ref?.device,
        background?.element?.device,
    )
    return device in bound || device in battery?.devices.orEmpty()
}
