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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_title
import app.fresence.ui.resources.connect_shell_section
import app.fresence.ui.resources.friends_see_title
import app.fresence.ui.resources.profile_title
import app.fresence.ui.resources.settings
import app.fresence.ui.resources.settings_app
import app.fresence.ui.resources.settings_devices
import app.fresence.ui.resources.settings_look
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_rooms
import app.fresence.ui.resources.settings_update_ready
import app.fresence.ui.resources.update_installer_blocked
import app.fresence.ui.resources.update_restart
import app.fresence.ui.resources.update_show_installer
import app.fresence.uikit.IconButton
import app.fresence.uikit.ScreenColumnWidth
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.resources.action_back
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
    FriendsSee("visibility", Res.string.friends_see_title),
    Media("photo_library", Res.string.settings_media),
    Look("palette", Res.string.settings_look),
    Rooms("group", Res.string.settings_rooms),
    Devices("devices", Res.string.settings_devices),
    Shell("widgets", Res.string.connect_shell_section),
    App("tune", Res.string.settings_app),
    About("info", Res.string.about_title),
}

internal fun sectionsOn(platform: Platform): List<SettingsSection> =
    SettingsSection.entries.filter { it != SettingsSection.Shell || platform.shellHost != null }

internal fun newsSections(updateOffer: String?, reportNews: Boolean): Set<SettingsSection> =
    setOfNotNull(SettingsSection.App.takeIf { updateOffer != null }, SettingsSection.About.takeIf { reportNews })

/** The section list beside [detail], which draws [page]. */
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "LongParameterList")
fun <P> SettingsDesktop(
    sections: List<SettingsSection>,
    section: SettingsSection?,
    page: P,
    news: Set<SettingsSection>,
    onSelect: (SettingsSection) -> Unit,
    onClose: () -> Unit,
    detail: @Composable (P) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(Modifier.widthIn(max = ListWidth + GroupGap + ScreenColumnWidth).fillMaxHeight()) {
                SectionList(sections, section, news, onSelect, onClose)
                Crossfade(
                    page,
                    Modifier.padding(start = GroupGap).weight(1f).fillMaxHeight(),
                    MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "settings_detail",
                ) { detail(it) }
            }
        }
    }
}

@Composable
private fun SectionList(
    sections: List<SettingsSection>,
    section: SettingsSection?,
    news: Set<SettingsSection>,
    onSelect: (SettingsSection) -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(ListWidth).fillMaxHeight().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(KitRes.string.action_back)
            Tooltip(back) { IconButton(onClose) { Symbol("arrow_back", contentDescription = back) } }
            Text(stringResource(Res.string.settings), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            sections.forEach { item ->
                val on = item == section
                Row(
                    Modifier.fillMaxWidth().heightIn(min = SectionRowHeight).clip(CircleShape)
                        .background(if (on) colors.secondaryContainer else Color.Transparent)
                        .selectable(on, role = Role.Tab) { onSelect(item) }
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
