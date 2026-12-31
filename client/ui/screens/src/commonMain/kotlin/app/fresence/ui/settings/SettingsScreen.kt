package app.fresence.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.CornerJump
import app.fresence.ui.CornerSlot
import app.fresence.ui.SettingsColumn
import app.fresence.ui.platform.HomeColumnWidth
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.settings
import app.fresence.ui.resources.settings_update_ready
import app.fresence.ui.resources.update_installer_blocked
import app.fresence.ui.resources.update_restart
import app.fresence.ui.resources.update_show_installer
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalColumnWidth
import app.fresence.uikit.LocalTopBarEnd
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.resources.action_back
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ListWidth = 400.dp
private val PaneGap = 16.dp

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

/** The pages of the settings root, in the order of its rows. */
enum class SettingsSection { Profile, FriendsSee, Media, Look, Rooms, Devices, Widgets, Shell, App, About }

internal fun newsSections(updateOffer: String?, reportNews: Boolean): Set<SettingsSection> =
    setOfNotNull(SettingsSection.App.takeIf { updateOffer != null }, SettingsSection.About.takeIf { reportNews })

/** The settings root beside [detail], which draws [page]. */
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "LongParameterList")
fun <P> SettingsDesktop(
    ui: SettingsUiState,
    events: SettingsEvents,
    platform: Platform,
    section: SettingsSection,
    page: P,
    reportNews: Boolean,
    onSelect: (SettingsSection) -> Unit,
    onInvite: () -> Unit,
    onClose: () -> Unit,
    onCard: () -> Unit,
    detail: @Composable (P) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(Modifier.widthIn(max = HomeColumnWidth).fillMaxHeight()) {
                RootBeside(ui, platform, rootActions(events, platform, section, onSelect, onInvite), reportNews, onClose)
                Crossfade(
                    page,
                    Modifier.padding(start = PaneGap).weight(1f).fillMaxHeight(),
                    MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "settings_detail",
                ) { CompositionLocalProvider(LocalColumnWidth provides HomeColumnWidth, LocalTopBarEnd provides CornerSlot) { detail(it) } }
            }
            if (ui.view != null && !ui.avatar.open) CornerJump("dashboard_customize", stringResource(Res.string.card_editor_title), onCard)
        }
    }
}

private fun rootActions(events: SettingsEvents, platform: Platform, section: SettingsSection, onSelect: (SettingsSection) -> Unit, onInvite: () -> Unit) =
    SettingsActions(
        onInvite = onInvite,
        onComputer = platform.hasHover,
        onRooms = { onSelect(SettingsSection.Rooms) },
        onDevices = { onSelect(SettingsSection.Devices) },
        onHide = { onSelect(SettingsSection.FriendsSee) },
        onMedia = { onSelect(SettingsSection.Media) },
        onView = { onSelect(SettingsSection.Look) },
        onWidgets = { onSelect(SettingsSection.Widgets) }.takeIf { platform.homeWidgets != null },
        onConnectShell = { onSelect(SettingsSection.Shell) }.takeIf { platform.shellHost != null },
        onApp = { onSelect(SettingsSection.App) },
        onAbout = { onSelect(SettingsSection.About) },
        onProfile = { onSelect(SettingsSection.Profile) },
        // Only the profile page holds the dialog this asks for.
        onRefused = {
            onSelect(SettingsSection.Profile)
            events.askPairNewAccount()
        },
        selected = section,
    )

@Composable
private fun RootBeside(ui: SettingsUiState, platform: Platform, actions: SettingsActions, reportNews: Boolean, onClose: () -> Unit) {
    Column(Modifier.width(ListWidth).fillMaxHeight()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(KitRes.string.action_back)
            Tooltip(back) { IconButton(onClose) { Symbol("arrow_back", contentDescription = back) } }
            Text(stringResource(Res.string.settings), style = MaterialTheme.typography.titleLarge)
        }
        SettingsColumn(Modifier.weight(1f)) {
            val view = ui.view
            if (view == null) {
                SettingsRootWithoutAccount(actions.withoutAccount(ui.version), actions.selected)
            } else {
                SettingsRootRows(view, ui.version, platform, actions, reportNews)
            }
        }
    }
}
