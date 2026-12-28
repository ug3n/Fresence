@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.AccountLeaving
import app.fresence.model.MediaKind
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.AppOnlyItem
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconDisc
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SwitchItem
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.colors
import app.fresence.ui.groupPosition
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.NameInput
import app.fresence.ui.layer.SaveNameButton
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.hasLocalApi
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_latest
import app.fresence.ui.resources.about_summary
import app.fresence.ui.resources.about_title
import app.fresence.ui.resources.account_delete
import app.fresence.ui.resources.account_delete_admin
import app.fresence.ui.resources.account_delete_confirm
import app.fresence.ui.resources.account_delete_devices
import app.fresence.ui.resources.account_delete_final
import app.fresence.ui.resources.account_delete_hint
import app.fresence.ui.resources.account_delete_rooms
import app.fresence.ui.resources.account_delete_sent
import app.fresence.ui.resources.account_delete_title
import app.fresence.ui.resources.account_delete_waiting
import app.fresence.ui.resources.account_device_named
import app.fresence.ui.resources.account_hidden_count
import app.fresence.ui.resources.account_media_same
import app.fresence.ui.resources.account_media_split
import app.fresence.ui.resources.account_pair_new_confirm
import app.fresence.ui.resources.account_pair_new_leaves
import app.fresence.ui.resources.account_pair_new_rooms
import app.fresence.ui.resources.account_pair_new_title
import app.fresence.ui.resources.account_sync_refused
import app.fresence.ui.resources.account_updates
import app.fresence.ui.resources.account_updating
import app.fresence.ui.resources.agents_any
import app.fresence.ui.resources.agents_title
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.connect_shell_section
import app.fresence.ui.resources.connect_shell_summary
import app.fresence.ui.resources.device_unnamed
import app.fresence.ui.resources.friends_see_hint
import app.fresence.ui.resources.friends_see_title
import app.fresence.ui.resources.hide_nothing
import app.fresence.ui.resources.hide_title
import app.fresence.ui.resources.integrations_none
import app.fresence.ui.resources.profile_tag
import app.fresence.ui.resources.profile_title
import app.fresence.ui.resources.settings
import app.fresence.ui.resources.settings_advanced
import app.fresence.ui.resources.settings_advanced_hint
import app.fresence.ui.resources.settings_devices
import app.fresence.ui.resources.settings_failed_deleted
import app.fresence.ui.resources.settings_failed_saved
import app.fresence.ui.resources.settings_failed_updated
import app.fresence.ui.resources.settings_integrations
import app.fresence.ui.resources.settings_local_api
import app.fresence.ui.resources.settings_local_api_hint
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_name
import app.fresence.ui.resources.settings_notifications
import app.fresence.ui.resources.settings_rooms
import app.fresence.ui.resources.settings_rooms_count
import app.fresence.ui.resources.settings_shortcuts
import app.fresence.ui.resources.settings_shortcuts_hint
import app.fresence.ui.resources.settings_update_available
import app.fresence.ui.resources.settings_view
import app.fresence.ui.resources.settings_view_hint
import app.fresence.ui.resources.settings_wake_friends
import app.fresence.ui.resources.settings_wake_friends_hint
import app.fresence.ui.resources.settings_widgets
import app.fresence.ui.resources.settings_widgets_hint
import app.fresence.ui.room.Lifetime
import app.fresence.uikit.CancelButton
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.MonoFamily
import fresence.local.v1.ViewfinderShape
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ProfileCardAvatarSize: Dp = 80.dp
private val ProfileArrowSize: Dp = 56.dp
private const val ProfileTagAlpha = 0.7f
private val ProfilePageAvatarSize: Dp = 128.dp
private val PhotoBadgeSize: Dp = 36.dp
private const val FIRST_ROWS = 2
private const val ROWS_PER_FRAME = 3

private enum class SettingsRowId {
    ROOMS,
    DEVICES,
    HIDDEN,
    MEDIA,
    INTEGRATIONS,
    AGENTS,
    VIEW,
    WIDGETS,
    SHORTCUTS,
    LOCAL_API,
    UPDATE,
    WAKE_FRIENDS,
    CONNECT_SHELL,
    ADVANCED,
    ABOUT,
}

private val AdvancedRows = setOf(
    SettingsRowId.HIDDEN,
    SettingsRowId.INTEGRATIONS,
    SettingsRowId.AGENTS,
    SettingsRowId.VIEW,
    SettingsRowId.SHORTCUTS,
    SettingsRowId.LOCAL_API,
    SettingsRowId.UPDATE,
    SettingsRowId.WAKE_FRIENDS,
)

private enum class SettingsLevel(val title: StringResource, val rows: Set<SettingsRowId>, val platformRows: Boolean = false) {
    TOP(
        Res.string.settings,
        setOf(
            SettingsRowId.ROOMS,
            SettingsRowId.DEVICES,
            SettingsRowId.MEDIA,
            SettingsRowId.WIDGETS,
            SettingsRowId.CONNECT_SHELL,
            SettingsRowId.ADVANCED,
            SettingsRowId.ABOUT,
        ),
        platformRows = true,
    ),
    ADVANCED(Res.string.settings_advanced, AdvancedRows),
    WIDE_ADVANCED(Res.string.settings_advanced, AdvancedRows, platformRows = true),
    PROFILE(Res.string.profile_title, emptySet()),
}

private val DeviceRows = setOf(
    SettingsRowId.VIEW,
    SettingsRowId.WIDGETS,
    SettingsRowId.SHORTCUTS,
    SettingsRowId.LOCAL_API,
    SettingsRowId.UPDATE,
)

@Stable
private class RowSpread(private val order: List<SettingsRowId>, private val later: State<Int>) {
    fun shows(row: SettingsRowId): Boolean = FIRST_ROWS + later.value > order.indexOf(row)

    fun firstOf(rows: Set<SettingsRowId>): SettingsRowId? = order.firstOrNull { it in rows }
}

@Composable
private fun rememberRowSpread(order: List<SettingsRowId>): RowSpread {
    val later = rememberSpreadState((order.size - FIRST_ROWS).coerceAtLeast(0), ROWS_PER_FRAME)
    return remember(order, later) { RowSpread(order, later) }
}

@Composable
private fun SpreadRow(spread: RowSpread, row: SettingsRowId, content: @Composable () -> Unit) {
    if (spread.shows(row)) content()
}

private fun settingsRowOrder(level: SettingsLevel, missing: Set<SettingsRowId>): List<SettingsRowId> =
    SettingsRowId.entries.filter { it in level.rows && it !in missing }

private class DeviceLink(
    val row: SettingsRowId,
    val icon: String,
    val tone: IconTone,
    val title: StringResource,
    val hint: StringResource,
    val open: () -> Unit,
)

private class AccountLink(
    val row: SettingsRowId,
    val icon: String,
    val tone: IconTone,
    val title: StringResource,
    val summary: @Composable () -> String,
    val open: () -> Unit,
)

private class SettingsActions(
    val onRooms: () -> Unit = {},
    val onDevices: () -> Unit = {},
    val onHide: (() -> Unit)? = null,
    val hideIsFriendsSee: Boolean = false,
    val onMedia: (() -> Unit)? = null,
    val onIntegrations: (() -> Unit)? = null,
    val onAgents: (() -> Unit)? = null,
    val agents: AgentsUiState? = null,
    val onView: (() -> Unit)? = null,
    val onWidgets: (() -> Unit)? = null,
    val onShortcuts: (() -> Unit)? = null,
    val onConnectShell: (() -> Unit)? = null,
    val onAdvanced: (() -> Unit)? = null,
    val onAbout: (() -> Unit)? = null,
    val onProfile: (() -> Unit)? = null,
) {
    fun deviceLinks(): List<DeviceLink> = listOfNotNull(
        onView?.let { DeviceLink(SettingsRowId.VIEW, "palette", IconTone.SECONDARY, Res.string.settings_view, Res.string.settings_view_hint, it) },
        onWidgets?.let {
            DeviceLink(SettingsRowId.WIDGETS, "widgets", IconTone.PRIMARY, Res.string.settings_widgets, Res.string.settings_widgets_hint, it)
        },
        onShortcuts?.let {
            DeviceLink(SettingsRowId.SHORTCUTS, "keyboard", IconTone.SECONDARY, Res.string.settings_shortcuts, Res.string.settings_shortcuts_hint, it)
        },
    )

    fun accountLinks(view: SettingsView): List<AccountLink> = listOfNotNull(
        onIntegrations?.let { open ->
            val summary: @Composable () -> String = {
                if (view.integrations.isEmpty()) stringResource(Res.string.integrations_none) else view.integrations.joinToString { providerName(it) }
            }
            AccountLink(SettingsRowId.INTEGRATIONS, "key", IconTone.TERTIARY, Res.string.settings_integrations, summary, open)
        },
        onAgents?.let { AccountLink(SettingsRowId.AGENTS, "smart_toy", IconTone.SECONDARY, Res.string.agents_title, { agentsSummary(agents) }, it) },
    )

    fun missing(): Set<SettingsRowId> = buildSet {
        if (onHide == null) add(SettingsRowId.HIDDEN)
        if (onMedia == null) add(SettingsRowId.MEDIA)
        if (onIntegrations == null) add(SettingsRowId.INTEGRATIONS)
        if (onAgents == null) add(SettingsRowId.AGENTS)
        if (onView == null) add(SettingsRowId.VIEW)
        if (onWidgets == null) add(SettingsRowId.WIDGETS)
        if (onShortcuts == null) add(SettingsRowId.SHORTCUTS)
        if (onConnectShell == null) add(SettingsRowId.CONNECT_SHELL)
        if (onAdvanced == null) add(SettingsRowId.ADVANCED)
        if (onAbout == null) add(SettingsRowId.ABOUT)
    }
}

@Stable
class SettingsEvents(
    val startRename: () -> Unit = {},
    val cancelRename: () -> Unit = {},
    val rename: (String) -> Unit = {},
    val setLifetime: (MediaKind, Lifetime) -> Unit = { _, _ -> },
    val setWakeFriends: (Boolean) -> Unit = {},
    val setLocalApi: (Boolean) -> Unit = {},
    val askDelete: () -> Unit = {},
    val cancelDelete: () -> Unit = {},
    val confirmDelete: () -> Unit = {},
    val update: () -> Unit = {},
    val installerClosed: () -> Unit = {},
    val leave: () -> Unit = {},
    val editAvatar: () -> Unit = {},
    val avatar: AvatarEditEvents = AvatarEditEvents(),
    val pairNewAccount: () -> Unit = {},
    val askPairNewAccount: () -> Unit = {},
    val cancelPairNewAccount: () -> Unit = {},
    val setViewfinder: (ViewfinderShape) -> Unit = {},
    val cancelDeletion: () -> Unit = {},
)

internal fun SettingsState.events() = SettingsEvents(
    ::startRename, ::cancelRename, ::rename, ::setLifetime, ::setWakeFriends, ::setLocalApi, ::askDelete, ::cancelDelete, ::confirmDelete,
    ::update, ::installerClosed, ::leave, ::editAvatar, avatar.events(), ::pairNewAccount, ::askPairNewAccount, ::cancelPairNewAccount,
    ::setViewfinder, ::cancelDeletion,
)

@Composable
@Suppress("ktlint:compose:parameter-naming")
fun SettingsPage(
    state: SettingsState,
    platform: Platform,
    onBack: () -> Unit,
    onRooms: () -> Unit,
    onDevices: () -> Unit,
    modifier: Modifier = Modifier,
    onMedia: (() -> Unit)? = null,
    onAdvanced: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onWidgets: (() -> Unit)? = null,
    onConnectShell: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    reportNews: Boolean = false,
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    SettingsContent(
        ui, remember(state) { state.events() }, platform, onBack, onRooms, onDevices, modifier, onMedia, onAdvanced, onAbout, onWidgets,
        onConnectShell, onProfile, reportNews,
    )
}

@Composable
@Suppress("ktlint:compose:modifier-reused-check", "ktlint:compose:parameter-naming")
fun SettingsContent(
    ui: SettingsUiState,
    events: SettingsEvents,
    platform: Platform,
    onBack: () -> Unit,
    onRooms: () -> Unit,
    onDevices: () -> Unit,
    modifier: Modifier = Modifier,
    onMedia: (() -> Unit)? = null,
    onAdvanced: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onWidgets: (() -> Unit)? = null,
    onConnectShell: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    reportNews: Boolean = false,
) {
    val actions = SettingsActions(
        onRooms,
        onDevices,
        onMedia = onMedia,
        onWidgets = onWidgets,
        onConnectShell = onConnectShell,
        onAdvanced = onAdvanced,
        onAbout = onAbout,
        onProfile = onProfile,
    )
    SettingsLevelPage(SettingsLevel.TOP, ui, events, platform, onBack, actions, modifier, reportNews)
}

@Composable
fun ProfilePage(state: SettingsState, platform: Platform, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ProfileContent(ui, remember(state) { state.events() }, platform, onBack, modifier)
}

@Composable
fun ProfileContent(ui: SettingsUiState, events: SettingsEvents, platform: Platform, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    SettingsLevelPage(SettingsLevel.PROFILE, ui, events, platform, onBack, SettingsActions(), modifier, reportNews = false)
}

@Composable
fun AdvancedPage(
    state: SettingsState,
    platform: Platform,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onHide: (() -> Unit)? = null,
    onIntegrations: (() -> Unit)? = null,
    onView: (() -> Unit)? = null,
    onShortcuts: (() -> Unit)? = null,
    hideIsFriendsSee: Boolean = false,
    foldedView: ViewState? = null,
    agents: AgentsState? = null,
    onAgents: (() -> Unit)? = null,
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    val found = agents?.uiState?.collectAsStateWithLifecycle()?.value
    AdvancedContent(
        ui, remember(state) { state.events() }, platform, onBack, modifier, onHide, onIntegrations, onView, onShortcuts,
        hideIsFriendsSee,
        folded = foldedView?.let { view -> { ViewFolded(view, platform) } },
        agents = found,
        onAgents = onAgents?.takeIf { found != null },
    )
}

@Composable
fun AdvancedContent(
    ui: SettingsUiState,
    events: SettingsEvents,
    platform: Platform,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onHide: (() -> Unit)? = null,
    onIntegrations: (() -> Unit)? = null,
    onView: (() -> Unit)? = null,
    onShortcuts: (() -> Unit)? = null,
    hideIsFriendsSee: Boolean = false,
    folded: (@Composable () -> Unit)? = null,
    agents: AgentsUiState? = null,
    onAgents: (() -> Unit)? = null,
) {
    val actions = SettingsActions(
        onHide = onHide,
        hideIsFriendsSee = hideIsFriendsSee,
        onIntegrations = onIntegrations,
        onAgents = onAgents,
        agents = agents,
        onView = onView,
        onShortcuts = onShortcuts,
    )
    if (hideIsFriendsSee) LaunchedEffect(platform) { platform.installedApps?.list() }
    val level = if (folded == null) SettingsLevel.ADVANCED else SettingsLevel.WIDE_ADVANCED
    SettingsLevelPage(level, ui, events, platform, onBack, actions, modifier, reportNews = false, folded = folded)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-reused-check", "ktlint:compose:modifier-without-default-check")
private fun SettingsLevelPage(
    level: SettingsLevel,
    ui: SettingsUiState,
    events: SettingsEvents,
    platform: Platform,
    onBack: (() -> Unit)?,
    actions: SettingsActions,
    modifier: Modifier,
    reportNews: Boolean,
    folded: (@Composable () -> Unit)? = null,
) {
    val view = ui.view
    if (view == null) {
        actions.onAbout?.let { NoAccountPage(level.title, ui.version, it, onBack, modifier) }
        return
    }
    val top = level == SettingsLevel.TOP
    val profile = level == SettingsLevel.PROFILE
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val name = remember { NameField() }
    Box(modifier.endsRenameOnTouchOutside(name, LocalFocusManager.current)) {
        val page = remember { MutableTransitionState(!ui.avatar.open) }
        page.targetState = !ui.avatar.open
        if (profile) AvatarEditContent(ui.avatar, events.avatar, platform, view.name, view.avatar?.bytes, view.hasAvatar, keep = !page.isIdle)
        AnimatedVisibility(page, enter = fadeIn(effects), exit = fadeOut(effects)) {
            Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(level.title)) } }) { padding ->
                val missing = actions.missing() + listOfNotNull(
                    SettingsRowId.LOCAL_API.takeIf { !platform.hasLocalApi },
                )
                val order = remember(level, missing) { settingsRowOrder(level, missing) }
                val spread = rememberRowSpread(order)
                SettingsColumn(Modifier.padding(padding)) {
                    if (profile) {
                        ProfileRows(view, ui, events, name, AppOnly.ACCOUNT_DELETE in platform.appOnly)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            actions.onProfile?.let { ProfileCard(view, it) }
                            if (view.pairNewAccount) SyncRefusedStrip(events.askPairNewAccount)
                        }
                        AccountGroup(level, view, spread, actions)
                        val deviceRows = level.rows.filter { it in DeviceRows }.toSet()
                        SpreadRow(spread, spread.firstOf(deviceRows) ?: SettingsRowId.ADVANCED) {
                            DeviceGroup(level, view, ui, events, spread, platform, actions)
                        }
                        if (top) {
                            EntryRows(ui.version, spread, actions, view, reportNews)
                        } else {
                            SpreadRow(spread, SettingsRowId.WAKE_FRIENDS) { WakeFriendsGroup(view, ui, events) }
                        }
                        folded?.invoke()
                    }
                }
            }
        }
    }
    if (profile && ui.deleting) DeleteDialog(events)
    if (ui.pairing) PairNewAccountDialog(events)
    SettingsNotices(events)
}

@Composable
private fun EntryRows(version: String, spread: RowSpread, actions: SettingsActions, view: SettingsView, reportNews: Boolean) {
    val shell = actions.onConnectShell
    val advanced = actions.onAdvanced
    val about = actions.onAbout
    val count = listOfNotNull(shell, advanced, about).size
    if (count == 0) return
    val news = newsSections(view.updateOffer, reportNews)
    SettingsGroup {
        var index = 0
        if (shell != null) {
            val position = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.CONNECT_SHELL) {
                SettingsItem(
                    position,
                    "widgets",
                    IconTone.PRIMARY,
                    stringResource(Res.string.connect_shell_section),
                    stringResource(Res.string.connect_shell_summary),
                    onClick = shell,
                    navigates = true,
                )
            }
        }
        if (advanced != null) {
            val position = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.ADVANCED) {
                SettingsItem(
                    position,
                    "tune",
                    IconTone.SECONDARY,
                    stringResource(Res.string.settings_advanced),
                    stringResource(Res.string.settings_advanced_hint),
                    onClick = advanced,
                    navigates = true,
                    trailing = { if (SettingsSection.Advanced in news) NewsDot() },
                )
            }
        }
        if (about != null) {
            val position = groupPosition(index, count)
            SpreadRow(spread, SettingsRowId.ABOUT) {
                AboutRow(position, version, about) { if (SettingsSection.About in news) NewsDot() }
            }
        }
    }
}

@Composable
private fun AboutRow(position: GroupPosition, version: String, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    SettingsItem(
        position,
        "info",
        IconTone.NEUTRAL,
        stringResource(Res.string.about_title),
        stringResource(Res.string.about_summary, version),
        onClick = onClick,
        navigates = true,
        trailing = { trailing() },
    )
}

@Composable
private fun NoAccountPage(title: StringResource, version: String, onAbout: () -> Unit, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            SettingsGroup { AboutRow(GroupPosition.SINGLE, version, onAbout) }
        }
    }
}

@Composable
internal fun SettingsNotices(events: SettingsEvents) = LeaveEffect(events.leave)

@Composable
private fun AccountGroup(level: SettingsLevel, view: SettingsView, spread: RowSpread, actions: SettingsActions) {
    val top = level == SettingsLevel.TOP
    val onHide = actions.onHide
    val onMedia = actions.onMedia
    val links = actions.accountLinks(view)
    val roomsShown = view.rooms > 0
    val count = (if (top) 1 + (if (roomsShown) 1 else 0) else 0) + listOfNotNull(onHide, onMedia).size + links.size
    if (count == 0) return
    var index = 0
    SettingsGroup {
        if (top) {
            val roomsPosition = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.ROOMS) {
                SettingsItem(
                    roomsPosition,
                    "group",
                    IconTone.SECONDARY,
                    stringResource(Res.string.settings_rooms),
                    pluralStringResource(Res.plurals.settings_rooms_count, view.rooms, view.rooms),
                    onClick = actions.onRooms,
                    navigates = true,
                )
            }
            val devicesPosition = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.DEVICES) {
                val unnamed = stringResource(Res.string.device_unnamed)
                SettingsItem(
                    devicesPosition,
                    "devices",
                    IconTone.PRIMARY,
                    stringResource(Res.string.settings_devices),
                    "${view.deviceNames.size} · " + view.deviceNames.joinToString(", ") { it.ifBlank { unnamed } },
                    onClick = actions.onDevices,
                    navigates = true,
                )
            }
        }
        if (onHide != null) {
            val position = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.HIDDEN) {
                SettingsItem(
                    position,
                    if (actions.hideIsFriendsSee) "visibility" else "block",
                    IconTone.TERTIARY,
                    stringResource(if (actions.hideIsFriendsSee) Res.string.friends_see_title else Res.string.hide_title),
                    when {
                        actions.hideIsFriendsSee -> stringResource(Res.string.friends_see_hint)
                        view.hidden == 0 -> stringResource(Res.string.hide_nothing)
                        else -> pluralStringResource(Res.plurals.account_hidden_count, view.hidden, view.hidden)
                    },
                    onClick = onHide,
                    navigates = true,
                )
            }
        }
        if (onMedia != null) {
            val position = groupPosition(index++, count)
            SpreadRow(spread, SettingsRowId.MEDIA) {
                SettingsItem(
                    position,
                    "timer",
                    IconTone.SECONDARY,
                    stringResource(Res.string.settings_media),
                    lifetimesSummary(view.photo, view.clip),
                    onClick = onMedia,
                    navigates = true,
                )
            }
        }
        links.forEach { link ->
            val position = groupPosition(index++, count)
            SpreadRow(spread, link.row) {
                SettingsItem(position, link.icon, link.tone, stringResource(link.title), link.summary(), onClick = link.open, navigates = true)
            }
        }
    }
}

@Composable
private fun agentsSummary(agents: AgentsUiState?): String = when {
    agents == null -> " "
    agents.found.isNotEmpty() -> agents.found.joinToString { it.agent.name }
    agents.looked -> stringResource(Res.string.agents_any)
    else -> " "
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileAvatar(view: SettingsView, size: Dp, badge: Dp = 0.dp, onClick: (() -> Unit)? = null) {
    val label = stringResource(Res.string.avatar_title)
    val shape = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.semantics(mergeDescendants = true) { contentDescription = label }) {
        Box(Modifier.size(size).clip(shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
            Avatar(view.name, Presence.Unknown, size, image = rememberAvatarImage(view.avatar?.bytes))
        }
        if (badge > 0.dp) PhotoBadge(Modifier.align(Alignment.BottomEnd), badge)
    }
}

@Composable
private fun ProfileCard(view: SettingsView, onProfile: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressSurface(onClick = onProfile, shape = RoundedCornerShape(48.dp), color = colors.primaryContainer, modifier = Modifier.fillMaxWidth()) {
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
private fun SyncRefusedStrip(onClick: () -> Unit) {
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
private fun NameRow(name: String, ui: SettingsUiState, events: SettingsEvents, field: NameField) {
    val failure = ui.failed[SettingsRow.NAME]
    val shown = field.shown(name, failure)
    val renaming = ui.renaming
    SettingsItem(
        GroupPosition.FIRST,
        { IconDisc("person", IconTone.PRIMARY.colors()) },
        stringResource(Res.string.settings_name),
        failure.reasonOr(shown, Res.string.settings_failed_saved),
        onClick = events.startRename.takeUnless { renaming },
        failed = failure != null && !renaming,
        retry = failure?.retry,
        editor = if (renaming) {
            { NameInput(field, shown, MaterialTheme.typography.bodyMedium, events.rename, events.cancelRename, Modifier.fillMaxWidth(), NAME_MAX_LENGTH) }
        } else {
            null
        },
        trailing = {
            if (renaming) SaveNameButton(Modifier.offset(x = 12.dp)) else Symbol("edit", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    )
}

@Composable
private fun ProfileRows(view: SettingsView, ui: SettingsUiState, events: SettingsEvents, name: NameField, deleteLocked: Boolean) {
    val runner = LocalRunner.current
    val tag = "#${view.tag}"
    val copied = rememberAnswer<Unit> { CopiedHold }
    val copyLabel = stringResource(if (copied.value != null) KitRes.string.action_copied else KitRes.string.action_copy)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val failed = ui.failed
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        ProfileAvatar(view, ProfilePageAvatarSize, PhotoBadgeSize, events.editAvatar)
    }
    if (view.pairNewAccount) SyncRefusedStrip(events.askPairNewAccount)
    SettingsGroup {
        NameRow(view.name, ui, events, name)
        SettingsItem(
            GroupPosition.LAST,
            "tag",
            IconTone.SECONDARY,
            stringResource(Res.string.profile_tag),
            tag,
            onClick = { runner.copy(tag) { copied.show(Unit) } },
            trailing = { CopySymbol(copied.value != null, tint = muted, contentDescription = copyLabel) },
        )
    }
    SettingsGroup {
        if (deleteLocked) {
            AppOnlyItem(GroupPosition.SINGLE, "delete", stringResource(Res.string.account_delete))
            return@SettingsGroup
        }
        AnimatedContent(
            view.leaving,
            transitionSpec = { swapInPlace() },
            contentAlignment = Alignment.TopCenter,
            label = "delete_account_row",
            contentKey = { step -> step?.let { it == AccountLeaving.WAITING } },
        ) { step ->
            if (step == null) DeleteRow(failed[SettingsRow.DELETE], events.askDelete) else DeletionRow(step, events.cancelDeletion)
        }
    }
}

@Composable
private fun DeleteRow(failure: SettingsFailure?, onDelete: () -> Unit) = SettingsItem(
    GroupPosition.SINGLE,
    "delete",
    IconTone.ERROR,
    stringResource(Res.string.account_delete),
    failure.reasonOr(stringResource(Res.string.account_delete_hint), Res.string.settings_failed_deleted),
    onClick = onDelete,
    titleColor = MaterialTheme.colorScheme.error,
    failed = failure != null,
    retry = failure?.retry,
)

@Composable
private fun DeletionRow(step: AccountLeaving, onCancel: () -> Unit) {
    val waiting = step == AccountLeaving.WAITING
    SettingsItem(
        GroupPosition.SINGLE,
        "delete",
        IconTone.ERROR,
        stringResource(Res.string.account_delete),
        stringResource(if (waiting) Res.string.account_delete_waiting else Res.string.account_delete_sent),
        titleColor = MaterialTheme.colorScheme.error,
        trailing = { if (waiting) CancelButton(onCancel) else LoadingIndicator(Modifier.size(40.dp)) },
    )
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun PhotoBadge(modifier: Modifier, size: Dp = PhotoBadgeSize) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.size(size).background(colors.surface, CircleShape).padding(3.dp).background(colors.primaryContainer, CircleShape), Alignment.Center) {
        Symbol("photo_camera", size = size / 2, tint = colors.onPrimaryContainer)
    }
}

@Composable
private fun updateSummary(updating: Boolean, offer: String?, version: String): String = when {
    updating -> stringResource(Res.string.account_updating)
    offer != null -> stringResource(Res.string.settings_update_available, offer)
    else -> stringResource(Res.string.about_latest, version)
}

@Composable
private fun DeviceGroup(
    level: SettingsLevel,
    view: SettingsView,
    ui: SettingsUiState,
    events: SettingsEvents,
    spread: RowSpread,
    platform: Platform,
    actions: SettingsActions,
) {
    val top = level == SettingsLevel.TOP
    val links = actions.deviceLinks()
    val unnamed = stringResource(Res.string.device_unnamed)
    val updating = ui.updating
    val title = stringResource(Res.string.account_device_named, view.deviceName.ifBlank { unnamed })
    val updateRow = !top && view.canUpdate
    val apiRow = SettingsRowId.LOCAL_API in level.rows && platform.hasLocalApi
    val count = links.size + listOf(apiRow, updateRow).count { it }
    if (count > 0) {
        SettingsGroup(title) {
            var index = 0
            links.forEach { link ->
                val position = groupPosition(index++, count)
                SpreadRow(spread, link.row) {
                    SettingsItem(position, link.icon, link.tone, stringResource(link.title), stringResource(link.hint), onClick = link.open, navigates = true)
                }
            }
            if (apiRow) {
                val position = groupPosition(index++, count)
                SpreadRow(spread, SettingsRowId.LOCAL_API) {
                    SwitchItem(
                        position,
                        "terminal",
                        IconTone.SECONDARY,
                        stringResource(Res.string.settings_local_api),
                        ui.failed[SettingsRow.LOCAL_API].reasonOr(stringResource(Res.string.settings_local_api_hint), Res.string.settings_failed_saved),
                        checked = view.localApi,
                        onCheckedChange = events.setLocalApi,
                        failed = SettingsRow.LOCAL_API in ui.failed,
                        retry = ui.failed[SettingsRow.LOCAL_API]?.retry,
                    )
                }
            }
            val reveal = rememberDisclosure()
            val updatePosition = groupPosition(index, count)
            if (!top) {
                SpreadRow(spread, SettingsRowId.UPDATE) {
                    AnimatedVisibility(view.canUpdate, enter = reveal.enter, exit = reveal.exit) {
                        val offer = view.updateOffer
                        SettingsItem(
                            updatePosition,
                            "system_update",
                            IconTone.PRIMARY,
                            stringResource(Res.string.account_updates),
                            ui.failed[SettingsRow.UPDATE].reasonOr(updateSummary(updating, offer, ui.version), Res.string.settings_failed_updated),
                            onClick = events.update.takeIf { offer != null },
                            busy = updating,
                            failed = SettingsRow.UPDATE in ui.failed,
                            retry = ui.failed[SettingsRow.UPDATE]?.retry,
                        )
                    }
                }
            }
        }
    }
    if (level.platformRows) platform.DeviceSettings(if (count == 0) title else "")
}

@Composable
private fun WakeFriendsGroup(view: SettingsView, ui: SettingsUiState, events: SettingsEvents) {
    SettingsGroup(stringResource(Res.string.settings_notifications)) {
        SwitchItem(
            GroupPosition.SINGLE,
            "notifications_active",
            IconTone.PRIMARY,
            stringResource(Res.string.settings_wake_friends),
            ui.failed[SettingsRow.WAKE].reasonOr(stringResource(Res.string.settings_wake_friends_hint), Res.string.settings_failed_saved),
            checked = view.wakeFriends,
            onCheckedChange = events.setWakeFriends,
            failed = SettingsRow.WAKE in ui.failed,
            retry = ui.failed[SettingsRow.WAKE]?.retry,
        )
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

@Composable
internal fun DeleteDialog(events: SettingsEvents) {
    ConfirmDialog(
        title = stringResource(Res.string.account_delete_title),
        confirm = stringResource(Res.string.account_delete_confirm),
        onConfirm = events.confirmDelete,
        onDismiss = events.cancelDelete,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DeleteLine("group_remove", stringResource(Res.string.account_delete_rooms))
            DeleteLine("admin_panel_settings", stringResource(Res.string.account_delete_admin))
            DeleteLine("devices_off", stringResource(Res.string.account_delete_devices))
            DeleteLine("block", stringResource(Res.string.account_delete_final))
        }
    }
}

@Composable
private fun PairNewAccountDialog(events: SettingsEvents) {
    ConfirmDialog(
        title = stringResource(Res.string.account_pair_new_title),
        confirm = stringResource(Res.string.account_pair_new_confirm),
        onConfirm = events.pairNewAccount,
        onDismiss = events.cancelPairNewAccount,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DeleteLine("devices_off", stringResource(Res.string.account_pair_new_leaves))
            DeleteLine("group_remove", stringResource(Res.string.account_pair_new_rooms))
        }
    }
}

@Composable
private fun DeleteLine(icon: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
