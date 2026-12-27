package app.fresence.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import app.fresence.ui.energy.EnergyScreen
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_title
import app.fresence.ui.resources.profile_title
import app.fresence.ui.resources.settings
import app.fresence.ui.resources.settings_advanced
import app.fresence.ui.resources.settings_devices
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_rooms
import app.fresence.ui.resources.settings_update_ready
import app.fresence.ui.resources.update_installer_blocked
import app.fresence.ui.resources.update_restart
import app.fresence.ui.resources.update_show_installer
import app.fresence.ui.security.SecurityScreen
import app.fresence.ui.security.SecurityState
import app.fresence.ui.settings.RoomsListState
import app.fresence.ui.viewmodel.GraphFactory
import app.fresence.ui.viewmodel.viewModelOf
import app.fresence.uikit.BackHandler
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.ScreenColumnWidth
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.resources.action_back
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ListWidth = 280.dp
private val GroupGap = 24.dp
private val SectionRowHeight = 48.dp

class ReadyUpdate(val blocked: Boolean, val summary: String, val action: String, val onClick: () -> Unit)

@Composable
fun readyUpdate(platform: Platform): ReadyUpdate? {
    val staged = platform.selfUpdate?.staged
    val version = staged?.ready?.collectAsStateWithLifecycle()?.value
    val blocked = staged?.installerBlocked?.collectAsStateWithLifecycle()?.value == true
    return when {
        version == null -> null
        blocked -> ReadyUpdate(
            blocked = true,
            stringResource(Res.string.update_installer_blocked, version),
            stringResource(Res.string.update_show_installer),
            staged::showInstaller,
        )
        else -> ReadyUpdate(
            blocked = false,
            stringResource(Res.string.settings_update_ready, version),
            stringResource(Res.string.update_restart),
            staged::restart,
        )
    }
}

enum class SettingsSection(val icon: String, val title: StringResource) {
    Profile("person", Res.string.profile_title),
    Rooms("group", Res.string.settings_rooms),
    Devices("devices", Res.string.settings_devices),
    Media("photo_library", Res.string.settings_media),
    Advanced("tune", Res.string.settings_advanced),
    About("info", Res.string.about_title),
}

internal fun newsSections(updateOffer: String?, reportNews: Boolean): Set<SettingsSection> =
    setOfNotNull(SettingsSection.Advanced.takeIf { updateOffer != null }, SettingsSection.About.takeIf { reportNews })

enum class SettingsSubpage { Hidden, Integrations, Shortcuts, Security, Energy, Licenses, Reports, Report, Room }

@Serializable
data class SettingsOpen(val page: SettingsSubpage, val arg: String = "") : NavKey

@Stable
class SettingsPane(section: SettingsSection = SettingsSection.Profile, opened: List<SettingsOpen> = emptyList()) {
    var section by mutableStateOf(section)
        private set

    var visit by mutableIntStateOf(0)
        private set

    val stack = NavBackStack<SettingsOpen>().apply { addAll(opened) }

    val shown: SettingsOpen? get() = stack.lastOrNull()

    fun select(next: SettingsSection) {
        if (next != section) visit++
        section = next
        stack.clear()
    }

    fun open(page: SettingsSubpage, arg: String = "") {
        stack.add(SettingsOpen(page, arg))
    }

    fun back() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    fun show(next: SettingsSection, vararg pages: SettingsSubpage) {
        if (next != section) visit++
        section = next
        stack.clear()
        stack.addAll(pages.map { SettingsOpen(it) })
    }

    companion object {
        val Saver = listSaver<SettingsPane, String>(
            save = { pane -> listOf(pane.section.name) + pane.stack.map { "${it.page.name}:${it.arg}" } },
            restore = { saved ->
                SettingsPane(
                    SettingsSection.valueOf(saved.first()),
                    saved.drop(1).map { SettingsOpen(SettingsSubpage.valueOf(it.substringBefore(':')), it.substringAfter(':')) },
                )
            },
        )
    }
}

@Composable
fun rememberSettingsPane(): SettingsPane = rememberSaveable(saver = SettingsPane.Saver) { SettingsPane() }

typealias RoomPageSlot = @Composable (room: String, onBack: () -> Unit, onVanish: () -> Unit) -> Unit

interface SettingsGraph {
    val roomsList: GraphFactory
    val devices: GraphFactory
    val view: GraphFactory
    val hide: GraphFactory
    val integrationKeys: GraphFactory
    val security: GraphFactory
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "LongParameterList")
fun SettingsDesktop(
    pane: SettingsPane,
    graph: SettingsGraph,
    platform: Platform,
    scope: CoroutineScope,
    settings: SettingsState,
    feedback: FeedbackState,
    onClose: () -> Unit,
    roomPage: RoomPageSlot,
    onEditCard: () -> Unit,
    onServer: (() -> Unit)? = null,
    onConnectShell: (() -> Unit)? = null,
    onHaveAccount: (() -> Unit)? = null,
) {
    val sections = rememberSaveableStateHolder()
    BackHandler(enabled = pane.stack.isNotEmpty(), onBack = pane::back)
    val news = newsSections(
        settings.uiState.collectAsStateWithLifecycle().value.view?.updateOffer,
        feedback.ui.collectAsStateWithLifecycle().value.news > 0,
    )
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(Modifier.widthIn(max = ListWidth + GroupGap + ScreenColumnWidth).fillMaxHeight()) {
                SectionList(pane, news, onClose)
                Crossfade(
                    Triple(pane.section, pane.visit, pane.shown),
                    Modifier.padding(start = GroupGap).weight(1f).fillMaxHeight(),
                    MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "settings_detail",
                ) { (section, visit, open) ->
                    if (open == null) {
                        sections.SaveableStateProvider("${section.name}:$visit") {
                            SectionPage(section, pane, graph, platform, settings, feedback, onServer, onConnectShell, onHaveAccount)
                        }
                    } else {
                        SubPage(open, pane, graph, platform, scope, feedback, onEditCard, roomPage)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionList(pane: SettingsPane, news: Set<SettingsSection>, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(ListWidth).fillMaxHeight().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(KitRes.string.action_back)
            Tooltip(back) { IconButton(onClose) { Symbol("arrow_back", contentDescription = back) } }
            Text(stringResource(Res.string.settings), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsSection.entries.forEach { item ->
                val on = item == pane.section
                Row(
                    Modifier.fillMaxWidth().heightIn(min = SectionRowHeight).clip(CircleShape)
                        .background(if (on) colors.secondaryContainer else Color.Transparent)
                        .selectable(on, role = Role.Tab) { pane.select(item) }
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(item.icon, size = 22.dp, tint = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant)
                    Text(
                        stringResource(item.title),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (on) colors.onSecondaryContainer else colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item in news) NewsDot()
                }
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun SectionPage(
    section: SettingsSection,
    pane: SettingsPane,
    graph: SettingsGraph,
    platform: Platform,
    settings: SettingsState,
    feedback: FeedbackState,
    onServer: (() -> Unit)?,
    onConnectShell: (() -> Unit)?,
    onHaveAccount: (() -> Unit)?,
) {
    when (section) {
        SettingsSection.Profile -> ProfilePage(settings, platform, onBack = null)
        SettingsSection.Rooms -> RoomsPage(
            viewModelOf<RoomsListState>(graph.roomsList),
            onBack = null,
            onOpen = { pane.open(SettingsSubpage.Room, it.bytes.hex()) },
        )
        SettingsSection.Devices ->
            DevicesPage(viewModelOf<DevicesState>(graph.devices), platform, asDialog = true, onBack = null, onHaveAccount = onHaveAccount)
        SettingsSection.Media -> LifetimesPage(settings, onBack = null)
        SettingsSection.Advanced -> AdvancedPage(
            settings,
            platform,
            onBack = null,
            onHide = { pane.open(SettingsSubpage.Hidden) },
            onIntegrations = { pane.open(SettingsSubpage.Integrations) },
            onShortcuts = { pane.open(SettingsSubpage.Shortcuts) }.takeIf { platform.hasShortcuts },
            onConnectShell = onConnectShell,
            foldedView = viewModelOf<ViewState>(graph.view),
        )
        SettingsSection.About -> AboutPage(
            settings,
            feedback,
            platform,
            onSecurity = { pane.open(SettingsSubpage.Security) },
            onEnergy = { pane.open(SettingsSubpage.Energy) },
            onLicenses = { pane.open(SettingsSubpage.Licenses) },
            onReports = { pane.open(SettingsSubpage.Reports) },
            onBack = null,
            onServer = onServer,
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun SubPage(
    open: SettingsOpen,
    pane: SettingsPane,
    graph: SettingsGraph,
    platform: Platform,
    scope: CoroutineScope,
    feedback: FeedbackState,
    onEditCard: () -> Unit,
    roomPage: RoomPageSlot,
) {
    val runner = LocalRunner.current
    when (open.page) {
        SettingsSubpage.Hidden -> HidePage(viewModelOf<HideState>(graph.hide), platform, onBack = pane::back)
        SettingsSubpage.Integrations -> IntegrationsPage(
            viewModelOf<IntegrationKeysState>(graph.integrationKeys),
            onBack = pane::back,
            locked = AppOnly.INTEGRATION_KEY in platform.appOnly,
            asDialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP,
        )
        SettingsSubpage.Shortcuts -> ShortcutsScreen(onBack = pane::back)
        SettingsSubpage.Security -> SecurityScreen(
            viewModelOf<SecurityState>(graph.security),
            onBack = pane::back,
            onEditCard = onEditCard,
            onDevices = { pane.select(SettingsSection.Devices) },
        )
        SettingsSubpage.Energy -> EnergyScreen(platform, onBack = pane::back)
        SettingsSubpage.Licenses -> LicensesScreen(platform, onBack = pane::back)
        SettingsSubpage.Reports -> {
            val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
            LaunchedEffect(feedback) { feedback.sync() }
            ReportsScreen(
                feedbackUi.reports,
                onOpen = { code -> pane.open(SettingsSubpage.Report, code) },
                onReadAll = { codes -> runner.run("reports_read_all", { feedback.markSeen(codes) }) },
                onBack = pane::back,
                devices = feedbackUi.devices,
            )
        }
        SettingsSubpage.Report -> {
            val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
            feedbackUi.reports.find { it.code == open.arg }?.let { report ->
                LaunchedEffect(report.code, report.hasNews) { if (report.hasNews) feedback.markSeen(listOf(report.code)) }
                ReportScreen(report, onBack = pane::back, device = feedbackUi.devices[report.code])
            }
        }
        SettingsSubpage.Room -> roomPage(open.arg, pane::back) { if (pane.shown == open) pane.back() }
    }
}
