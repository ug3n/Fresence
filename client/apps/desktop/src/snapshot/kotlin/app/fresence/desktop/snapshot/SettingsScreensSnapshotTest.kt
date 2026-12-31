package app.fresence.desktop.snapshot

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.shell.SampleShell
import app.fresence.desktop.SETTINGS_VERSION
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellPlace
import app.fresence.ui.app.AppGraph
import app.fresence.ui.energy.EnergyScreen
import app.fresence.ui.factory.ASK_MENU_TAG
import app.fresence.ui.feedback.CrashOffer
import app.fresence.ui.feedback.FeedbackEntry
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.feedback.LocalFeedback
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.AppCategory
import app.fresence.ui.platform.BackgroundSharing
import app.fresence.ui.platform.Energy
import app.fresence.ui.platform.EnergyUsage
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.InstalledApps
import app.fresence.ui.platform.LogSharing
import app.fresence.ui.platform.Pinning
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.ShakeToReport
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.ui.platform.Traffic
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.settings.AboutContent
import app.fresence.ui.settings.AboutLinks
import app.fresence.ui.settings.AboutPage
import app.fresence.ui.settings.AgentsContent
import app.fresence.ui.settings.AgentsEvents
import app.fresence.ui.settings.AgentsUiState
import app.fresence.ui.settings.AppContent
import app.fresence.ui.settings.AppLinks
import app.fresence.ui.settings.AppPage
import app.fresence.ui.settings.ConnectShellPage
import app.fresence.ui.settings.DevicesPage
import app.fresence.ui.settings.DevicesState
import app.fresence.ui.settings.FoundRow
import app.fresence.ui.settings.FriendsSeeContent
import app.fresence.ui.settings.HideContent
import app.fresence.ui.settings.HideEvents
import app.fresence.ui.settings.HidePage
import app.fresence.ui.settings.HideRow
import app.fresence.ui.settings.HideState
import app.fresence.ui.settings.HideUiState
import app.fresence.ui.settings.HomeWidgetSheet
import app.fresence.ui.settings.LifetimesContent
import app.fresence.ui.settings.OutsideAgent
import app.fresence.ui.settings.ProfilePage
import app.fresence.ui.settings.RoomsContent
import app.fresence.ui.settings.RoomsListState
import app.fresence.ui.settings.RoomsPage
import app.fresence.ui.settings.SettingsDesktop
import app.fresence.ui.settings.SettingsEvents
import app.fresence.ui.settings.SettingsSection
import app.fresence.ui.settings.SettingsState
import app.fresence.ui.settings.SettingsUiState
import app.fresence.ui.settings.ShortcutsScreen
import app.fresence.ui.settings.ViewContent
import app.fresence.ui.settings.ViewEdits
import app.fresence.ui.settings.WidgetsContent
import app.fresence.ui.viewmodel.viewModelOf
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.confirm.InPlace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration.Companion.days

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val LARGE_FONT = 1.3f
private const val REQUIREMENT = "client-settings#settings-separate-account-and-device"
private val EFFORTS = listOf("low", "medium", "high", "xhigh")
private val Agents = AgentsUiState(
    listOf(
        FoundRow(TileAgentProgram("claude", "Claude Code", starts = true, picked = true), loaded = true, "Sonnet 5.6", "high", signedOut = false),
        FoundRow(TileAgentProgram("codex", "Codex", starts = true, picked = false), loaded = true, model = null, effort = null, signedOut = true),
    ),
    looked = true,
)

private const val DESKTOP_REQUIREMENT = "client-settings#desktop-settings-show-a-section-and-its-content"
private const val FULL_HD_WIDTH = 1920
private const val FULL_HD_HEIGHT = 1080
private const val LAPTOP_WIDTH = 1366
private const val LAPTOP_HEIGHT = 768

private fun appIcon(color: Color): ImageBitmap = ImageBitmap(APP_ICON_PX, APP_ICON_PX).also { bitmap ->
    Canvas(bitmap).drawRoundRect(0f, 0f, APP_ICON_PX.toFloat(), APP_ICON_PX.toFloat(), APP_ICON_CORNER, APP_ICON_CORNER, Paint().apply { this.color = color })
}

private const val APP_ICON_PX = 96
private const val APP_ICON_CORNER = 28f

private val SharingApps = listOf(
    InstalledApp("com.spotify.music", "Spotify", appIcon(Color(0xFF1DB954)), AppCategory.AUDIO),
    InstalledApp("com.google.android.apps.youtube.music", "YouTube Music", appIcon(Color(0xFFE53935)), AppCategory.AUDIO),
    InstalledApp("com.google.android.apps.maps", "Maps", appIcon(Color(0xFF34A853)), AppCategory.MAPS),
    InstalledApp("com.strava", "Strava", appIcon(Color(0xFFFC4C02))),
    InstalledApp("com.android.chrome", "Chrome", appIcon(Color(0xFF4285F4))),
)

private object SnapshotWidgets : HomeWidgets {
    @Composable
    override fun title(widget: HomeWidget) = widget.name.lowercase().replaceFirstChar { it.uppercase() }

    @Composable
    override fun description(widget: HomeWidget) = "Home screen widget"

    @Composable
    override fun Preview(widget: HomeWidget, modifier: Modifier) =
        Image(pictures.getValue(widget), contentDescription = null, modifier, contentScale = ContentScale.Fit)

    private val pictures = HomeWidget.entries.associateWith { widget ->
        val name = "/widget_preview_${widget.name.lowercase()}.webp"
        checkNotNull(javaClass.getResourceAsStream(name)) { "no $name" }.use { it.readAllBytes().decodeToImageBitmap() }
    }

    override suspend fun pin(widget: HomeWidget, target: String?) = Pinning.REQUESTED
}

private val KnownShell = DesktopShell(
    "Illogical Impulse",
    "P3DROVFX",
    listOf(
        ShellPlace(mapOf("en" to "Right-click the desktop, Edit layout, Widgets. Fresence is near the end"), null),
        ShellPlace(mapOf("en" to "Open Fresence and drag a tile onto the desktop"), null),
    ),
)

private class AboutPlatform(reports: Boolean) : Platform by SnapshotPlatform() {
    override val feedback: FeedbackChannel? = if (reports) {
        object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport) = "SNAP"
        }
    } else {
        null
    }
    override val logSharing: LogSharing? = null
    override val sentReports: SentReports? = if (reports) MemorySentReports() else null
    override val shakeToReport: ShakeToReport? = if (reports) {
        object : ShakeToReport {
            override val enabled = MutableStateFlow(true)
            override val trigger = ShakeTrigger.Cursor

            override fun set(enabled: Boolean) = Unit
        }
    } else {
        null
    }
}

@OptIn(ExperimentalTestApi::class)
class SettingsScreensSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()
    private val reporting = AboutPlatform(reports = true)
    private val silent = AboutPlatform(reports = false)

    @Test
    @Snapshot(REQUIREMENT)
    fun hidePage() = phone(HideUiPayroll) { HideContent(it, HideEvents(), platform, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun hidePageWordsExplained() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { HideUiPayroll }, act = {
        onNodeWithContentDescription("How words work").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("tind").performScrollTo()
        waitForIdle()
    }, check = TextsLaidOut) { HideContent(it, HideEvents(), platform, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeePage() = friendsSee(dark = true, HideUiSharing)

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeePageNothingChosen() = friendsSee(dark = false, HideUi, apps = SharingApps.drop(2))

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeePageBareCard() = friendsSee(dark = true, HideUiBareCard)

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeePageEveryReadingLight() = friendsSee(dark = false, HideUiEverything, detectsDnd = true, backgroundSharing = true)

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeePageLongNames() = friendsSee(
        dark = true,
        hideUiLongNames(SharingApps.map(InstalledApp::id)),
        apps = SharingApps.map { InstalledApp(it.id, "${it.label} Premium Companion Edition", it.icon) },
    )

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeeMusicRowFailed() = friendsSee(dark = true, HideUi.failed(HideRow.MUSIC))

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeeAppsRowFailedLight() = friendsSee(dark = false, HideUi.failed(HideRow.APPS))

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeeDndRowFailed() = friendsSee(dark = true, HideUi.failed(HideRow.DND), detectsDnd = true)

    @Test
    @Snapshot(REQUIREMENT)
    fun viewPageHolidayLookFailed() = phone(ViewUiSeasonFailed) { ViewContent(it, platform, ViewEdits({}, {}), onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun viewPageHolidayLookFailedLargeFont() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        fontScale = LARGE_FONT,
        make = { ViewUiSeasonFailed },
        check = TextsLaidOut,
    ) { ViewContent(it, platform, ViewEdits({}, {}), onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeeBackgroundSharingRow() = friendsSee(dark = true, HideUiSharing, detectsDnd = true, backgroundSharing = true)

    @Test
    @Snapshot(REQUIREMENT)
    fun friendsSeeBackgroundSharingRowOffLight() = friendsSee(dark = false, HideUiSharing, detectsDnd = true, backgroundSharing = false)

    private fun friendsSee(
        dark: Boolean,
        ui: HideUiState,
        apps: List<InstalledApp> = SharingApps,
        detectsDnd: Boolean = false,
        backgroundSharing: Boolean? = null,
    ) {
        val base = SnapshotPlatform()
        val sharing = object : Platform by base {
            override val detectsDnd = detectsDnd
            override val backgroundSharing = backgroundSharing?.let { on ->
                object : BackgroundSharing {
                    override val enabled = MutableStateFlow(on)

                    override fun set(enabled: Boolean) = Unit
                }
            }
            override val installedApps = object : InstalledApps {
                override suspend fun list() = apps
            }
        }
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark, make = { ui }, check = TextsLaidOut) {
            FriendsSeeContent(it, HideEvents(), sharing, onBack = {})
        }
    }

    @Test
    @Snapshot("client-settings#rooms-lists-the-account-s-rooms/rooms-list")
    fun roomsPage() = phone(RoomsListUi) { RoomsContent(it, onBack = {}, onOpen = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun appPage() = phone(SettingsUi) {
        AppContent(it, SettingsEvents(), platform, AppLinks(onEnergy = {}, onIntegrations = {}), onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun viewPage() = phone(ViewUi) { ViewContent(it, platform, ViewEdits({}, {}), onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun viewPageQuickActionsOnLight() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = false, make = { ViewUiQuick }, check = TextsLaidOut) {
        ViewContent(it, platform, ViewEdits({}, {}), onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun viewPageQuickActionFailed() = phone(ViewUiQuickFailed) { ViewContent(it, platform, ViewEdits({}, {}), onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun lifetimesPage() = phone(SettingsUi) { LifetimesContent(it, SettingsEvents(), onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun aboutPage() = phone(SettingsUi) { about(it, ReportsWithNews, reporting) }

    @Test
    @Snapshot(REQUIREMENT)
    fun aboutPageAfterACrash() = phone(SettingsUi) {
        CompositionLocalProvider(LocalFeedback provides FeedbackEntry(CrashOffer(true) {})) { about(it, ReportsWithNews, reporting) }
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun aboutPageUpdating() = phone(SettingsUiOffline.copy(updatingTo = "0.31.0")) { about(it, ReportsWithNews, reporting) }

    @Test
    @Snapshot(REQUIREMENT)
    fun aboutPageWithoutReporting() = phone(SettingsUi) { about(it, emptyList(), silent) }

    @Test
    @Snapshot(REQUIREMENT)
    fun energyPage() = phone(SettingsUi) {
        val traffic = Traffic(receivedBytes = 2_400_000, sentBytes = 840_000, sinceBoot = 1.days)
        EnergyScreen(measured(EnergyUsage(batteryUnrestricted = true, traffic)), onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun energyPageRestrictedWithoutTraffic() = phone(SettingsUi) {
        EnergyScreen(measured(EnergyUsage(batteryUnrestricted = false, traffic = null, vendorAutostart = true)), onBack = {})
    }

    private fun measured(usage: EnergyUsage) = object : Platform by reporting {
        override val energy = object : Energy {
            override fun usage() = usage

            override fun requestUnrestrictedBattery() = Unit

            override fun openVendorAutostart() = Unit

            override fun openBatteryUsage() = Unit
        }
    }

    @Composable
    private fun about(ui: SettingsUiState, reports: List<SentReport>, platform: Platform) =
        AboutContent(ui, SettingsEvents(), reports, platform, AboutLinks({}, {}, {}), onBack = {})

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetsPage() = phone(Widgets) { WidgetsContent(SnapshotWidgets, it, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetFriendSheet() = phone(Widgets) {
        HomeWidgetSheet(SnapshotWidgets, HomeWidget.FRIEND, it, onDismiss = {}, onPinned = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetTileSheet() = phone(Widgets) {
        HomeWidgetSheet(SnapshotWidgets, HomeWidget.TILE, it, onDismiss = {}, onPinned = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetTileSheetWithoutTiles() = phone(Widgets.copy(tiles = emptyList())) {
        HomeWidgetSheet(SnapshotWidgets, HomeWidget.TILE, it, onDismiss = {}, onPinned = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun shortcutsPage() = phone(Unit) { ShortcutsScreen(onBack = {}) }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopDevices() = desktop(FULL_HD_WIDTH, FULL_HD_HEIGHT, SettingsSection.Devices) { host ->
        DevicesPage(viewModelOf<DevicesState>(host.graph.devices), reporting, asDialog = true, onBack = null)
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/short-section")
    fun desktopApp() = desktop(FULL_HD_WIDTH, FULL_HD_HEIGHT, SettingsSection.App) { host ->
        AppPage(host.settings, reporting, AppLinks(onEnergy = {}, onIntegrations = {}, onShortcuts = {}.takeIf { reporting.hasShortcuts }), onBack = null)
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopAppWithAgents() = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.App, russian = true) {
        AppContent(SettingsUi, SettingsEvents(), reporting, AppLinks(onEnergy = {}, onIntegrations = {}, onAgents = {}), onBack = null, agents = Agents)
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopAgents() = desktopAgents(Agents)

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopAgentsCopied() = desktopAgents(Agents.copy(outside = OutsideAgent.Offered(copied = true)))

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopAgentsConnected() = desktopAgents(Agents.copy(outside = OutsideAgent.Here("Cursor")))

    private fun desktopAgents(ui: AgentsUiState) = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.App, russian = true) {
        AgentsContent(ui, AgentsEvents(), onBack = {})
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopRooms() = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.Rooms) { host ->
        RoomsPage(viewModelOf<RoomsListState>(host.graph.roomsList), onBack = null, onOpen = {})
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopProfile() = desktop(FULL_HD_WIDTH, FULL_HD_HEIGHT, SettingsSection.Profile) { host ->
        ProfilePage(host.settings, reporting, onBack = null)
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/nested-page")
    fun desktopFriendsSee() = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.FriendsSee) { host ->
        HidePage(viewModelOf<HideState>(host.graph.hide), reporting, onBack = {})
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopAbout() = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.About) { host ->
        AboutPage(host.settings, host.feedback, reporting, onSecurity = {}, onLicenses = {}, onReports = {}, onBack = null)
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/nested-page")
    fun desktopRoomInRooms() = desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.Rooms) { host ->
        RoomPageScreen(host.room, reporting, {})
    }

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopWidgetsKnownShell() = desktopWidgets(ShellLink.Ready(KnownShell, folder = true))

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopWidgetsUnknownShell() = desktopWidgets(ShellLink.Ready(null, folder = true))

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopWidgetsConnecting() = desktopWidgets(ShellLink.Connecting(KnownShell, "Codex", DemoClock().now()))

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopWidgetsFailed() = desktopWidgets(ShellLink.Ready(KnownShell, folder = true, ShellFailure.NOT_RESTORED))

    @Test
    @Snapshot("$DESKTOP_REQUIREMENT/open-a-section")
    fun desktopWidgetsConnected() = desktopWidgets(ShellLink.Connected(KnownShell, opensList = true, byHand = false))

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetsOfAShellInANarrowWindow() = phone(shell(ShellLink.Ready(null, folder = false))) { ConnectShellPage(it, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun whoConnectsTheWidgets() {
        val shell = shellWithAgents()
        val choose: DesktopComposeUiTest.() -> Unit = {
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)).performScrollTo().performClick()
            waitForIdle()
        }
        val menu: DesktopComposeUiTest.() -> Unit = { assertTextsLaidOut(scope = hasTestTag(ASK_MENU_TAG)) }
        desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.Shell, act = choose, check = menu) {
            ConnectShellPage(shell, onBack = null)
        }
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun widgetsReadyToConnect() {
        val shell = shellWithAgents()
        desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.Shell) { ConnectShellPage(shell, onBack = null) }
    }

    private fun shellWithAgents() = SampleShell(
        ShellLink.Ready(KnownShell, folder = true),
        listOf(
            TileAgentProgram("codex", "Codex", starts = true, picked = true),
            TileAgentProgram("claude", "Claude Code", starts = true, picked = false),
            TileAgentProgram("opencode", "OpenCode", starts = false, picked = false),
        ),
        offered = mapOf(
            "codex" to TileAgentModels(
                listOf("GPT-5.5", "GPT-5.5 mini").map { TileAgentModel(it, it, EFFORTS) },
                model = "GPT-5.5",
                effort = "high",
            ),
        ),
    )

    private fun shell(link: ShellLink) = SampleShell(link, listOf(TileAgentProgram("codex", "Codex", starts = true, picked = true)))

    private fun desktopWidgets(link: ShellLink) = shell(link).let { shell ->
        desktop(LAPTOP_WIDTH, LAPTOP_HEIGHT, SettingsSection.Shell) { ConnectShellPage(shell, onBack = null) }
    }

    private class DesktopHost(val graph: AppGraph, val settings: SettingsState, val feedback: FeedbackState, val room: RoomPageState) : AutoCloseable {
        override fun close() {
            settings.close()
            room.close()
        }
    }

    private fun desktop(
        width: Int,
        height: Int,
        section: SettingsSection,
        russian: Boolean = false,
        act: DesktopComposeUiTest.() -> Unit = {},
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
        page: @Composable (DesktopHost) -> Unit,
    ) = rule.screen(
        width,
        height,
        dark = true,
        act = { act() },
        make = { _ ->
            if (russian) Locale.setDefault(Locale.forLanguageTag("ru-RU"))
            val agent = SampleAgent(DemoClock())
            val settings = SettingsState(agent, SETTINGS_VERSION)
            val graph = AppGraph(agent, DemoClock(), TimeZone.UTC, SETTINGS_VERSION, InPlace, AwaitedJoin())
            val feedback = FeedbackState(agent, reporting.sentReports, settings.version)
            DesktopHost(graph, settings, feedback, RoomPageState(agent, Sample.friends, DemoClock()))
        },
        check = check,
    ) { host ->
        val ui by host.settings.uiState.collectAsState()
        SettingsDesktop(ui, SettingsEvents(), reporting, section, host, reportNews = false, onSelect = {
        }, onInvite = {}, onClose = {}, onCard = {}) { page(it) }
    }

    private fun <T> phone(state: T, content: @Composable (T) -> Unit) =
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { state }, check = TextsLaidOut, content = content)
}
