package app.fresence.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.colors
import app.fresence.ui.groupPosition
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_summary
import app.fresence.ui.resources.about_title
import app.fresence.ui.resources.account_hidden_count
import app.fresence.ui.resources.account_media_same
import app.fresence.ui.resources.account_media_split
import app.fresence.ui.resources.account_sync_refused
import app.fresence.ui.resources.connect_shell_section
import app.fresence.ui.resources.connect_shell_summary
import app.fresence.ui.resources.device_unnamed
import app.fresence.ui.resources.friends_see_hint
import app.fresence.ui.resources.friends_see_title
import app.fresence.ui.resources.hide_nothing
import app.fresence.ui.resources.link_show_account_title
import app.fresence.ui.resources.link_show_link_computer
import app.fresence.ui.resources.room_invite_friends
import app.fresence.ui.resources.settings_app
import app.fresence.ui.resources.settings_app_hint
import app.fresence.ui.resources.settings_devices
import app.fresence.ui.resources.settings_look
import app.fresence.ui.resources.settings_look_hint
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_rooms
import app.fresence.ui.resources.settings_rooms_count
import app.fresence.ui.resources.settings_widgets
import app.fresence.ui.resources.settings_widgets_hint
import app.fresence.ui.room.Lifetime
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MonoFamily
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val ProfileCardAvatarSize: Dp = 80.dp
private val ProfileArrowSize: Dp = 56.dp
private const val ProfileTagAlpha = 0.7f
private val DayOneCardHeight: Dp = 148.dp
private val DayOneDiscSize: Dp = 64.dp
private val SelectedBorder: Dp = 2.dp
private const val FIRST_ROWS = 2
private const val ROWS_PER_FRAME = 3

@Stable
private class RowSpread(private val order: List<SettingsSection>, private val later: State<Int>) {
    fun shows(row: SettingsSection): Boolean = FIRST_ROWS + later.value > order.indexOf(row)
}

@Composable
private fun rememberRowSpread(order: List<SettingsSection>): RowSpread {
    val later = rememberSpreadState((order.size - FIRST_ROWS).coerceAtLeast(0), ROWS_PER_FRAME)
    return remember(order, later) { RowSpread(order, later) }
}

@Composable
private fun SpreadRow(spread: RowSpread, row: SettingsSection, content: @Composable () -> Unit) {
    val shown by remember(spread, row) { derivedStateOf { spread.shows(row) } }
    if (shown) content()
}

internal class RootLink(
    val section: SettingsSection,
    val icon: String,
    val tone: IconTone,
    val title: StringResource,
    val summary: @Composable () -> String,
    val open: () -> Unit,
    val news: Boolean = false,
)

private class DayOneCard(
    val section: SettingsSection,
    val icon: String,
    val title: StringResource,
    val tone: IconTone,
    val disc: RoundedPolygon,
    val open: () -> Unit,
)

internal class SettingsActions(
    val onInvite: () -> Unit = {},
    val onComputer: Boolean = false,
    val onRooms: () -> Unit = {},
    val onDevices: () -> Unit = {},
    val onHide: (() -> Unit)? = null,
    val hideIsFriendsSee: Boolean = false,
    val onMedia: (() -> Unit)? = null,
    val onView: (() -> Unit)? = null,
    val onWidgets: (() -> Unit)? = null,
    val onConnectShell: (() -> Unit)? = null,
    val onApp: (() -> Unit)? = null,
    val onAbout: (() -> Unit)? = null,
    val onProfile: (() -> Unit)? = null,
    val onRefused: () -> Unit = {},
    /** The row whose page stands beside the list; null where the rows are alone on the screen. */
    val selected: SettingsSection? = null,
) {
    fun missing(): Set<SettingsSection> = buildSet {
        add(SettingsSection.Profile)
        if (onHide == null) add(SettingsSection.FriendsSee)
        if (onMedia == null) add(SettingsSection.Media)
        if (onView == null) add(SettingsSection.Look)
        if (onWidgets == null) add(SettingsSection.Widgets)
        if (onConnectShell == null) add(SettingsSection.Shell)
        if (onApp == null) add(SettingsSection.App)
        if (onAbout == null) add(SettingsSection.About)
    }

    fun seeAndLook(view: SettingsView): List<RootLink> = listOfNotNull(
        onHide?.let { open ->
            val summary: @Composable () -> String = {
                when {
                    hideIsFriendsSee -> stringResource(Res.string.friends_see_hint)
                    view.hidden == 0 -> stringResource(Res.string.hide_nothing)
                    else -> pluralStringResource(Res.plurals.account_hidden_count, view.hidden, view.hidden)
                }
            }
            RootLink(SettingsSection.FriendsSee, "visibility", IconTone.TERTIARY, Res.string.friends_see_title, summary, open)
        },
        onMedia?.let {
            val summary: @Composable () -> String = { lifetimesSummary(view.photo, view.clip) }
            RootLink(SettingsSection.Media, "timer", IconTone.SECONDARY, Res.string.settings_media, summary, it)
        },
        onView?.let {
            RootLink(SettingsSection.Look, "palette", IconTone.SECONDARY, Res.string.settings_look, { stringResource(Res.string.settings_look_hint) }, it)
        },
    )

    fun roomsAndDevices(view: SettingsView): List<RootLink> {
        val rooms = RootLink(
            SettingsSection.Rooms,
            "group",
            IconTone.SECONDARY,
            Res.string.settings_rooms,
            { pluralStringResource(Res.plurals.settings_rooms_count, view.rooms, view.rooms) },
            onRooms,
        )
        val devicesSummary: @Composable () -> String = {
            val unnamed = stringResource(Res.string.device_unnamed)
            "${view.deviceNames.size} · " + view.deviceNames.joinToString(", ") { it.ifBlank { unnamed } }
        }
        val devices = RootLink(SettingsSection.Devices, "devices", IconTone.PRIMARY, Res.string.settings_devices, devicesSummary, onDevices)
        return listOfNotNull(rooms.takeIf { view.hasFriends || view.rooms > 1 }, devices.takeIf { view.deviceNames.size > 1 })
    }

    fun rest(version: String, news: Set<SettingsSection>): List<RootLink> = listOfNotNull(
        onWidgets?.let {
            val summary: @Composable () -> String = { stringResource(Res.string.settings_widgets_hint) }
            RootLink(SettingsSection.Widgets, "widgets", IconTone.PRIMARY, Res.string.settings_widgets, summary, it)
        },
        onConnectShell?.let {
            val summary: @Composable () -> String = { stringResource(Res.string.connect_shell_summary) }
            RootLink(SettingsSection.Shell, "widgets", IconTone.PRIMARY, Res.string.connect_shell_section, summary, it)
        },
        onApp?.let {
            val summary: @Composable () -> String = { stringResource(Res.string.settings_app_hint) }
            RootLink(SettingsSection.App, "tune", IconTone.SECONDARY, Res.string.settings_app, summary, it, SettingsSection.App in news)
        },
        onAbout?.let {
            val summary: @Composable () -> String = { stringResource(Res.string.about_summary, version) }
            RootLink(SettingsSection.About, "info", IconTone.NEUTRAL, Res.string.about_title, summary, it, SettingsSection.About in news)
        },
    )
}

/** The rows of the settings root: the whole page of a phone, the left column of a wide window. */
@Composable
internal fun ColumnScope.SettingsRootRows(view: SettingsView, version: String, platform: Platform, actions: SettingsActions, reportNews: Boolean) {
    val missing = actions.missing()
    val spread = rememberRowSpread(remember(missing) { SettingsSection.entries.filter { it !in missing } })
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        actions.onProfile?.let { ProfileCard(view, actions.selected == SettingsSection.Profile, it) }
        if (view.pairNewAccount) SyncRefusedStrip(actions.onRefused)
    }
    DayOneCards(view, actions)
    LinkGroup(actions.seeAndLook(view), spread, actions.selected)
    LinkGroup(actions.roomsAndDevices(view), spread, actions.selected)
    if (!platform.loginRowsInApp) platform.DeviceSettings("")
    LinkGroup(actions.rest(version, newsSections(view.updateOffer, reportNews)), spread, actions.selected)
}

/** What is left of the root while there is no account. */
@Composable
internal fun SettingsRootWithoutAccount(links: List<RootLink>, selected: SettingsSection?) {
    val order = remember(links.size) { links.map { it.section } }
    LinkGroup(links, rememberRowSpread(order), selected)
}

internal fun SettingsActions.withoutAccount(version: String): List<RootLink> =
    rest(version, emptySet()).filter { it.section == SettingsSection.App || it.section == SettingsSection.About }

@Composable
private fun LinkGroup(links: List<RootLink>, spread: RowSpread, selected: SettingsSection?) {
    if (links.isEmpty()) return
    SettingsGroup {
        links.forEachIndexed { i, link ->
            val position = groupPosition(i, links.size)
            SpreadRow(spread, link.section) {
                SettingsItem(
                    position,
                    link.icon,
                    link.tone,
                    stringResource(link.title),
                    link.summary(),
                    onClick = link.open,
                    navigates = true,
                    selected = selected?.let { it == link.section },
                    trailing = { if (link.news) NewsDot() },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DayOneCards(view: SettingsView, actions: SettingsActions) {
    val invite = DayOneCard(
        SettingsSection.Rooms,
        "person_add",
        Res.string.room_invite_friends,
        IconTone.TERTIARY,
        MaterialShapes.Cookie9Sided,
        actions.onInvite,
    )
    val link = DayOneCard(
        SettingsSection.Devices,
        if (actions.onComputer) "smartphone" else "computer",
        if (actions.onComputer) Res.string.link_show_account_title else Res.string.link_show_link_computer,
        IconTone.SECONDARY,
        MaterialShapes.Sunny,
        actions.onDevices,
    )
    val cards = listOfNotNull(invite.takeIf { !view.hasFriends }, link.takeIf { view.deviceNames.size <= 1 })
    if (cards.isEmpty()) return
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { card ->
            val (fill, ink) = card.tone.colors()
            val on = actions.selected == card.section
            PressSurface(
                card.open,
                RoundedCornerShape(32.dp),
                fill,
                Modifier.weight(1f).fillMaxHeight(),
                border = selectedBorder(on),
            ) {
                Column(
                    Modifier.semantics { if (actions.selected != null) selected = on }.heightIn(min = DayOneCardHeight).padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(shape = card.disc.toShape(), color = ink, contentColor = fill) {
                        Box(Modifier.size(DayOneDiscSize), contentAlignment = Alignment.Center) { Symbol(card.icon, size = DayOneDiscSize / 2) }
                    }
                    Text(stringResource(card.title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun selectedBorder(on: Boolean): BorderStroke? = if (on) BorderStroke(SelectedBorder, MaterialTheme.colorScheme.primary) else null

@Composable
private fun ProfileCard(view: SettingsView, selected: Boolean, onProfile: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressSurface(
        onClick = onProfile,
        shape = RoundedCornerShape(48.dp),
        color = colors.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
        border = selectedBorder(selected),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            MaterialTheme(colorScheme = remember(colors) { colors.copy(secondaryContainer = colors.primary, onSecondaryContainer = colors.onPrimary) }) {
                ProfileAvatar(view, ProfileCardAvatarSize)
            }
            Column(Modifier.weight(1f)) {
                Text(view.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onPrimaryContainer)
                Text(
                    "#${view.tag}",
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = MonoFamily,
                    color = colors.onPrimaryContainer.copy(alpha = ProfileTagAlpha),
                )
            }
            Surface(shape = CircleShape, color = colors.primary, modifier = Modifier.size(ProfileArrowSize)) {
                Box(contentAlignment = Alignment.Center) { Symbol("arrow_forward", tint = colors.onPrimary) }
            }
        }
    }
}

@Composable
internal fun SyncRefusedStrip(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressSurface(
        onClick = onClick,
        shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 28.dp, bottomEnd = 28.dp),
        color = colors.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol("sync_problem", size = 22.dp, tint = colors.onErrorContainer)
            Text(
                stringResource(Res.string.account_sync_refused),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            Symbol("chevron_right", tint = colors.onErrorContainer)
        }
    }
}

@Composable
private fun lifetimesSummary(photo: Lifetime, clip: Lifetime): String {
    val photoText = stringResource(photo.label)
    return if (photo == clip) {
        stringResource(Res.string.account_media_same, photoText.lowercase())
    } else {
        stringResource(Res.string.account_media_split, photoText.lowercase(), stringResource(clip.label).lowercase())
    }
}
