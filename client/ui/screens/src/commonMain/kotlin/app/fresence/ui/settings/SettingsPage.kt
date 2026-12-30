@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.settings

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.colors
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.NameInput
import app.fresence.ui.layer.SaveNameButton
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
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
import app.fresence.ui.resources.account_pair_new_confirm
import app.fresence.ui.resources.account_pair_new_leaves
import app.fresence.ui.resources.account_pair_new_rooms
import app.fresence.ui.resources.account_pair_new_title
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.profile_tag
import app.fresence.ui.resources.profile_title
import app.fresence.ui.resources.settings
import app.fresence.ui.resources.settings_failed_deleted
import app.fresence.ui.resources.settings_failed_saved
import app.fresence.ui.resources.settings_name
import app.fresence.ui.room.Lifetime
import app.fresence.uikit.CancelButton
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.swapInPlace
import fresence.local.v1.ViewfinderShape
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ProfilePageAvatarSize: Dp = 128.dp
private val PhotoBadgeSize: Dp = 36.dp
private enum class SettingsLevel(val title: StringResource) {
    TOP(Res.string.settings),
    PROFILE(Res.string.profile_title),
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
    onApp: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onWidgets: (() -> Unit)? = null,
    onConnectShell: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    reportNews: Boolean = false,
    onHide: (() -> Unit)? = null,
    onView: (() -> Unit)? = null,
    hideIsFriendsSee: Boolean = false,
    onInvite: () -> Unit = {},
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    SettingsContent(
        ui, remember(state) { state.events() }, platform, onBack, onRooms, onDevices, modifier, onMedia, onApp, onAbout, onWidgets,
        onConnectShell, onProfile, reportNews, onHide, onView, hideIsFriendsSee, onInvite,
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
    onApp: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onWidgets: (() -> Unit)? = null,
    onConnectShell: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    reportNews: Boolean = false,
    onHide: (() -> Unit)? = null,
    onView: (() -> Unit)? = null,
    hideIsFriendsSee: Boolean = false,
    onInvite: () -> Unit = {},
) {
    val actions = SettingsActions(
        onInvite,
        platform.hasHover,
        onRooms,
        onDevices,
        onHide = onHide,
        hideIsFriendsSee = hideIsFriendsSee,
        onMedia = onMedia,
        onView = onView,
        onWidgets = onWidgets,
        onConnectShell = onConnectShell,
        onApp = onApp,
        onAbout = onAbout,
        onProfile = onProfile,
        onRefused = events.askPairNewAccount,
    )
    if (hideIsFriendsSee) LaunchedEffect(platform) { platform.installedApps?.list() }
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
) {
    val view = ui.view
    if (view == null) {
        NoAccountPage(level.title, ui.version, actions, onBack, modifier)
        return
    }
    val profile = level == SettingsLevel.PROFILE
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val name = remember { NameField() }
    Box(modifier.endsRenameOnTouchOutside(name, LocalFocusManager.current)) {
        val page = remember { MutableTransitionState(!ui.avatar.open) }
        page.targetState = !ui.avatar.open
        if (profile) AvatarEditContent(ui.avatar, events.avatar, platform, view.name, view.avatar?.bytes, view.hasAvatar, keep = !page.isIdle)
        AnimatedVisibility(page, enter = fadeIn(effects), exit = fadeOut(effects)) {
            Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(level.title)) } }) { padding ->
                SettingsColumn(Modifier.padding(padding)) {
                    if (profile) {
                        ProfileRows(view, ui, events, name, AppOnly.ACCOUNT_DELETE in platform.appOnly)
                    } else {
                        SettingsRootRows(view, ui.version, platform, actions, reportNews)
                    }
                }
            }
        }
    }
    if (profile && ui.deleting) DeleteDialog(events)
    if (ui.pairing) PairNewAccountDialog(events)
    SettingsNotices(events)
}

internal val Platform.loginRowsInApp: Boolean get() = hasShortcuts

@Composable
private fun NoAccountPage(title: StringResource, version: String, actions: SettingsActions, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val links = actions.withoutAccount(version)
    if (links.isEmpty()) return
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) { SettingsRootWithoutAccount(links, selected = null) }
    }
}

@Composable
internal fun SettingsNotices(events: SettingsEvents) = LeaveEffect(events.leave)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProfileAvatar(view: SettingsView, size: Dp, badge: Dp = 0.dp, onClick: (() -> Unit)? = null) {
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
        KeyedContent(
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
