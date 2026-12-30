package app.fresence.desktop.snapshot

import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.withSceneTiles
import app.fresence.desktop.SETTINGS_VERSION
import app.fresence.desktop.withOfflineLaptop
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.IQAIR
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.accountTag
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.myElements
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.ui.room.Lifetime
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.settings.DeviceAct
import app.fresence.ui.settings.DeviceBattery
import app.fresence.ui.settings.DeviceFeed
import app.fresence.ui.settings.DevicePresence
import app.fresence.ui.settings.DeviceRow
import app.fresence.ui.settings.DeviceTarget
import app.fresence.ui.settings.DevicesUiState
import app.fresence.ui.settings.DevicesView
import app.fresence.ui.settings.HideFailure
import app.fresence.ui.settings.HideRow
import app.fresence.ui.settings.HideUiState
import app.fresence.ui.settings.HideView
import app.fresence.ui.settings.IntegrationsUiState
import app.fresence.ui.settings.IntegrationsView
import app.fresence.ui.settings.ProviderRow
import app.fresence.ui.settings.RoomsListUiState
import app.fresence.ui.settings.SettingsFailure
import app.fresence.ui.settings.SettingsRow
import app.fresence.ui.settings.SettingsUiState
import app.fresence.ui.settings.SettingsView
import app.fresence.ui.settings.ViewRow
import app.fresence.ui.settings.ViewUiState
import app.fresence.ui.settings.ViewView
import app.fresence.ui.settings.WidgetFriend
import app.fresence.ui.settings.WidgetRoom
import app.fresence.ui.settings.WidgetTargets
import app.fresence.ui.settings.homeTiles
import app.fresence.ui.settings.roomListRows
import fresence.content.v1.DeviceKind
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

private val Retry: () -> Unit = {}

private val OfflineFailure = SettingsFailure(ClientError.Offline, Retry)

val SettingsUi = SettingsUiState(
    view = SettingsView(
        name = Sample.ME_NAME,
        tag = accountTag(Sample.me).orEmpty(),
        rooms = 5,
        deviceNames = listOf("Work PC", "Pixel"),
        hidden = 1,
        photo = Lifetime.HALF_DAY,
        clip = Lifetime.DAY,
        deviceName = "Work PC",
        deviceKind = DeviceKind.DEVICE_KIND_DESKTOP,
        updateOffer = null,
        canUpdate = false,
        integrations = listOf(IQAIR),
    ),
    version = SETTINGS_VERSION,
)

val SettingsUiOffline = SettingsUi.copy(view = checkNotNull(SettingsUi.view).copy(canUpdate = true))

fun SettingsUiState.failed(row: SettingsRow) = copy(failed = mapOf(row to OfflineFailure))

val OldLaptop = checkNotNull(withOfflineLaptop(sampleModel(DEMO_START)).me).devices.last().id

private val DesktopFeed = DeviceFeed(listOf("cpu", "memory", "disk", "uptime", "media", "cmd_vpn"), allRooms = true, rooms = emptyList())
private val PhoneElements = listOf("battery", "weather", "steps", "sleep", "app", "time_zone")
private val Charge = DeviceBattery(level = 0.81f, charging = false)

private val ThisDevice = DeviceRow(Sample.desktop, "Work PC", DeviceKind.DEVICE_KIND_DESKTOP, DevicePresence.This)
private val Pixel = DeviceRow(Sample.phone, "Pixel", DeviceKind.DEVICE_KIND_PHONE, DevicePresence.Online, Charge)
private val Laptop = DeviceRow(
    OldLaptop,
    "Old laptop",
    DeviceKind.DEVICE_KIND_LAPTOP,
    DevicePresence.LastSeen(DEMO_START - 26.hours),
    Charge,
)

val DevicesUi = DevicesUiState(
    DevicesView(
        listOf(ThisDevice, Pixel),
        mapOf(Sample.desktop to DesktopFeed, Sample.phone to DeviceFeed(PhoneElements, allRooms = true, rooms = listOf("Weekend"))),
    ),
)

val DevicesUiWithLaptop = DevicesUi.copy(
    view = DevicesUi.view.copy(
        rows = DevicesUi.view.rows + Laptop,
        feeds = DevicesUi.view.feeds + (OldLaptop to DeviceFeed(PhoneElements, allRooms = false, rooms = emptyList())),
    ),
)

fun DevicesUiState.failed(device: DeviceId, act: DeviceAct) = copy(failed = mapOf(DeviceTarget(device, act) to OfflineFailure))

private const val SPOTIFY = "com.spotify.music"
private const val MAPS = "com.google.android.apps.maps"
private const val STRAVA = "com.strava"

private val HideBase = HideView(
    rules = emptyList(),
    apps = listOf("Settings"),
    detectDnd = true,
    players = listOf("spotify"),
    playersOff = emptySet(),
    shownApps = emptyList(),
)

private val PhoneReadings = myElements(DEMO_START, photoInRoom = false).getValue(Sample.phone)

val HideUi = HideUiState(HideBase)

val HideUiBareCard = HideUiState(HideBase.copy(musicOnCard = false, appOnCard = false))

val HideUiEverything = HideUiState(HideBase.copy(shownApps = listOf(MAPS, STRAVA), readings = PhoneReadings.filter { it.id != "app" }))

val HideUiPayroll = HideUiState(HideBase.copy(rules = listOf("payroll")))

val HideUiSharing = HideUiState(
    HideBase.copy(
        rules = listOf("payroll"),
        playersOff = setOf(SPOTIFY),
        shownApps = listOf(MAPS, STRAVA),
        readings = PhoneReadings.filter { it.id == "battery" },
    ),
)

fun hideUiLongNames(apps: List<String>) = HideUiState(
    HideBase.copy(rules = listOf("payroll", "interview", "therapy", "a rather long hidden phrase"), shownApps = apps),
)

fun HideUiState.failed(row: HideRow) = copy(failed = mapOf(row to HideFailure(ClientError.Offline, Retry)))

private val OwnCard: PersonUi = DemoClock().let { clock ->
    checkNotNull(roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>().first { it.me }
}

val ViewUi = ViewUiState(ViewView(season = true, cat = true, own = OwnCard))

val ViewUiQuick = ViewUi.copy(view = ViewUi.view.copy(quick = QuickActions(OwnQuickAction.OWN_QUICK_ACTION_EDIT, sticker = true)))

val ViewUiQuickFailed = ViewUiQuick.copy(failure = ClientError.Offline, failedRow = ViewRow.QUICK_OWN, retry = Retry)

val ViewUiSeasonFailed = ViewUi.copy(failure = ClientError.Offline, failedRow = ViewRow.SEASON, retry = Retry)

val Widgets = WidgetTargets(
    rooms = listOf(Sample.friends to "Friends", Sample.weekend to "Weekend", Sample.office to "Office", Sample.oldCrew to "Old crew")
        .map { (id, title) -> WidgetRoom(id.bytes.hex(), title) },
    friends = listOf(
        Sample.theo to "Theo",
        Sample.maya to "Maya",
        Sample.jonas to "Jonas",
        Sample.ilya to "Ilya",
        Sample.nora to "Nora",
        Sample.anton to "Anton",
        Sample.lena to "Lena",
        Sample.pavel to "",
    ).map { (id, name) -> WidgetFriend(id.bytes.hex(), name) },
    tiles = regularModel(DEMO_START).withSceneTiles(DEMO_START).homeTiles(DEMO_START),
)

val RoomsListUi = RoomsListUiState(roomListRows(sampleModel(DEMO_START), DEMO_START))

private fun provider(connected: Boolean) = ProviderRow(IQAIR, tail = "x7Qa".takeIf { connected })

val IntegrationsNone = IntegrationsUiState(IntegrationsView(listOf(provider(connected = false))))

val IntegrationsOwn = IntegrationsUiState(IntegrationsView(listOf(provider(connected = true))))

fun IntegrationsUiState.removing() = copy(removing = IQAIR)

fun IntegrationsUiState.removeFailed() = copy(failed = mapOf(IQAIR to OfflineFailure))

private fun answered(code: String, status: FeedbackReportStatus, title: String, sent: Int) = SentReport(
    code,
    FeedbackKind.BUG,
    title,
    DEMO_START - sent.days,
    claimed = true,
    server = FeedbackReport(code, DEMO_START - sent.days, kind = "bug", status = status, title = title, updatedAt = DEMO_START - 3.hours),
)

val ReportsWithNews = listOf(
    answered("P9WD", FeedbackReportStatus.IN_PROGRESS, "Photo does not open full screen after rotating the phone", sent = 2),
    answered("K7QX", FeedbackReportStatus.DONE, "A card has not updated for 20 minutes", sent = 18),
    answered("M4TR", FeedbackReportStatus.PLANNED, "Show how much is left until the end of the track", sent = 27),
    answered("H3ZC", FeedbackReportStatus.WONT_DO, "A darker theme for the home screen widget", sent = 200),
)
