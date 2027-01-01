package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.InviteSeq
import app.fresence.model.MAX_INVITE_USES
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.RetryAction
import app.fresence.ui.RoomPanelWidth
import app.fresence.ui.RowAction
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SettingsRowGap
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.connection.ConnectionIcon
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionPanelLayer
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.groupPosition
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.NameInput
import app.fresence.ui.layer.SaveNameButton
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.rememberSpread
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.incognito_no_end
import app.fresence.ui.resources.incognito_show
import app.fresence.ui.resources.incognito_until
import app.fresence.ui.resources.invite_no_limit
import app.fresence.ui.resources.invite_people
import app.fresence.ui.resources.leave_confirm
import app.fresence.ui.resources.member_me
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.members_role_body
import app.fresence.ui.resources.members_role_title
import app.fresence.ui.resources.members_unrole_body
import app.fresence.ui.resources.members_unrole_title
import app.fresence.ui.resources.room_invite
import app.fresence.ui.resources.room_leave
import app.fresence.ui.resources.room_rename
import app.fresence.ui.resources.roompage_admin
import app.fresence.ui.resources.roompage_admin_line
import app.fresence.ui.resources.roompage_deleted
import app.fresence.ui.resources.roompage_failed_changed
import app.fresence.ui.resources.roompage_failed_denied
import app.fresence.ui.resources.roompage_failed_leave
import app.fresence.ui.resources.roompage_failed_line
import app.fresence.ui.resources.roompage_failed_offline
import app.fresence.ui.resources.roompage_failed_other
import app.fresence.ui.resources.roompage_failed_remove
import app.fresence.ui.resources.roompage_hidden
import app.fresence.ui.resources.roompage_incognito
import app.fresence.ui.resources.roompage_incognito_title
import app.fresence.ui.resources.roompage_invites
import app.fresence.ui.resources.roompage_leave_summary
import app.fresence.ui.resources.roompage_leave_title
import app.fresence.ui.resources.roompage_left_fresence
import app.fresence.ui.resources.roompage_link_by
import app.fresence.ui.resources.roompage_link_by_you
import app.fresence.ui.resources.roompage_link_used
import app.fresence.ui.resources.roompage_make_admin
import app.fresence.ui.resources.roompage_mute
import app.fresence.ui.resources.roompage_online
import app.fresence.ui.resources.roompage_remove
import app.fresence.ui.resources.roompage_remove_admin
import app.fresence.ui.resources.roompage_remove_body
import app.fresence.ui.resources.roompage_remove_confirm
import app.fresence.ui.resources.roompage_remove_title
import app.fresence.ui.resources.roompage_revoke
import app.fresence.ui.resources.roompage_revoke_body
import app.fresence.ui.resources.roompage_revoke_title
import app.fresence.ui.resources.status_seen
import app.fresence.ui.resources.sticker_not_sent
import app.fresence.ui.room.ChoiceSegments
import app.fresence.ui.viewmodel.Refusal
import app.fresence.ui.viewmodel.refusal
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Button
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Haptic
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalColumnWidth
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SectionTitle
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.failedTint
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.action_cancel
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.clockText
import app.fresence.uikit.time.leftUntilText
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val PanelCorner = 28.dp
private val InviteHeight = 56.dp
private val OfflineRing = 1.dp
private val WideWidth = 600.dp
private val SectionGap = 16.dp
private val TileGap = 8.dp
private val TileHeight = 88.dp
private val TileCorner = 24.dp
private const val TITLE_LINES = 3
private const val INVITE_PART = 1
private const val SECTIONS_PART = 1
private const val PARTS_PER_FRAME = 2

// The host shows the page while !state.ui.closed.
@Composable
fun RoomPageScreen(state: RoomPageState, platform: Platform, onBack: () -> Unit, modifier: Modifier = Modifier, connection: ConnectionState? = null) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        RoomPageContent(ui, state, platform, onBack, raised = false, connection, owner = state)
    }
}

@Composable
fun RoomPagePanel(state: RoomPageState, platform: Platform, onBack: () -> Unit, modifier: Modifier = Modifier, connection: ConnectionState? = null) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    Surface(modifier.width(RoomPanelWidth).fillMaxHeight(), shape = RoundedCornerShape(PanelCorner), color = MaterialTheme.colorScheme.surfaceContainer) {
        RoomPageContent(ui, state, platform, onBack, raised = true, connection, owner = state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
fun RoomPageContent(
    ui: RoomPageUiState,
    actions: RoomPageActions,
    platform: Platform,
    onBack: () -> Unit,
    raised: Boolean,
    connection: ConnectionState?,
    owner: Any,
    modifier: Modifier = Modifier,
) {
    val page = ui.page ?: return
    val host = remember(connection) { connection?.let { ConnectionPanelHost(it) } }
    DisposableEffect(owner, connection) { onDispose { connection?.release(owner) } }
    val rows = if (raised) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Unspecified
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val parts = remember(owner) { INVITE_PART + page.members.size + SECTIONS_PART }
    val spread = rememberSpread(parts, perFrame = PARTS_PER_FRAME)
    val sections = spread >= parts
    val shown = if (sections) page.members.size else (spread - INVITE_PART).coerceIn(0, page.members.size)
    var incognitoAnchor by remember { mutableStateOf<IntRect?>(null) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val leave = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val name = remember(owner) { NameField() }
    BoxWithConstraints(modifier.fillMaxSize().endsRenameOnTouchOutside(name, LocalFocusManager.current)) {
        val flows = raised || maxWidth >= WideWidth
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val bar = if (raised) TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent) else TopAppBarDefaults.topAppBarColors()
            Box(Modifier.fillMaxWidth().onGloballyPositioned { host?.anchor = it }) {
                FresenceTopBar(onBack, colors = bar, actions = { host?.let { ConnectionIcon(it) } }) {
                    androidx.compose.animation.AnimatedVisibility(scrolled, enter = fadeIn(effects), exit = fadeOut(leave)) {
                        Text(page.name, Modifier.testTag(ROOM_PAGE_BAR_TITLE_TAG), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            LazyColumn(
                Modifier.weight(1f, fill = !flows).then(if (flows) Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)) else Modifier)
                    .widthIn(max = LocalColumnWidth.current).fillMaxWidth(),
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                item(key = "title") { Title(page, ui, name, actions) }
                if (spread >= INVITE_PART) {
                    item(key = "tiles") {
                        Tiles(
                            page,
                            rows,
                            ui.failure(RoomPageSource.Mute),
                            ui.failure(RoomPageSource.Incognito),
                            onMute = actions::setMuted,
                            onIncognito = {
                                incognitoAnchor = it
                                actions.openIncognito()
                            },
                            modifier = Modifier.padding(top = SectionGap),
                        )
                    }
                }
                memberItems(page.members.take(shown), page.members.size, revealed = sections, rows, {
                    ui.failure(RoomPageSource.Member(it))
                }, onOpen = actions::openMember)
                if (sections) endItems(page, ui, rows, actions)
            }
            if (spread >= INVITE_PART) {
                AnimatedVisibility(
                    page.canInvite,
                    enter = fadeIn(effects) + expandVertically(Motion.panel(IntSize.VisibilityThreshold)),
                    exit = fadeOut(leave) + shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)),
                ) {
                    Button(
                        onClick = actions::openInvite,
                        modifier = Modifier.navigationBarsPadding().padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 12.dp,
                        ).widthIn(max = LocalColumnWidth.current).fillMaxWidth().height(InviteHeight)
                            .testTag(ROOM_PAGE_INVITE_TAG),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Symbol("person_add", size = 24.dp)
                        Spacer(Modifier.size(12.dp))
                        Text(stringResource(Res.string.room_invite), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        host?.let { ConnectionPanelLayer(it) }
    }
    ui.sheetMember?.let { MemberSheet(it, actions) }
    if (ui.incognitoOpen) IncognitoSheet(page, actions, ui.incognitoClosing, platform, incognitoAnchor)
    ui.changingRole?.let { RoleDialog(it, actions) }
    ui.removing?.let { RemoveDialog(it, page.name, actions) }
    if (ui.revoking != null) RevokeDialog(actions)
    if (ui.leaving) LeaveDialog(page.name, actions)
    ui.invite?.let { InviteLinkSheet(it, platform, onDismiss = actions::closeInvite) }
    ui.failure(RoomPageSource.Page)?.let { failed ->
        RoomFailure(failed, failed.error, failed.retry, connection, owner = owner) { actions.consumed(failed) }
    }
}

@Composable
private fun Title(page: RoomPageView, ui: RoomPageUiState, name: NameField, actions: RoomPageActions) {
    val shown = name.shown(page.name, ui.renameRetry ?: ui.failure(RoomPageSource.Page))
    val style = MaterialTheme.typography.headlineLarge
    Column(Modifier.padding(start = 4.dp, top = 12.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ui.renaming) {
                NameInput(name, shown, style, actions::rename, actions::cancelRename, Modifier.weight(1f), ROOM_NAME_LIMIT, TITLE_LINES)
            } else {
                Text(shown, Modifier.weight(1f), style = style, maxLines = TITLE_LINES, overflow = TextOverflow.Ellipsis)
            }
            when {
                ui.renaming && ui.renameRetry != null && !name.focused -> RowAction("close", stringResource(KitRes.string.action_cancel), actions::cancelRename)
                ui.renaming -> SaveNameButton()
                page.canRename -> RowAction("edit", stringResource(Res.string.room_rename), actions::startRename)
            }
        }
        if (ui.renaming) ui.renameRetry?.let { RenameOffline(it) }
    }
}

@Composable
private fun RenameOffline(retry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            roomErrorText(ClientError.Offline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        RetryAction(retry)
    }
}

@Composable
private fun Tiles(
    page: RoomPageView,
    rows: Color,
    muteFailure: RoomPageEvent.Failed?,
    incognitoFailure: RoomPageEvent.Failed?,
    onMute: (Boolean) -> Unit,
    onIncognito: (IntRect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val incognitoTile = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hidden = page.hidden
    val until = hidden?.until
    val line = when {
        hidden == null -> null
        until != null -> stringResource(Res.string.incognito_until, clockText(until))
        else -> stringResource(Res.string.incognito_no_end)
    }
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(TileGap)) {
        val mute = Modifier.weight(1f).semantics {
            role = Role.Switch
            toggleableState = ToggleableState(page.muted)
        }
        val muteIcon = if (page.muted) "notifications_off" else "notifications"
        Tile(
            muteIcon,
            stringResource(Res.string.roompage_mute),
            muteFailure?.line(),
            page.muted && muteFailure == null,
            rows,
            mute,
            failure = muteFailure,
        ) {
            haptics.play(if (page.muted) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
            muteFailure?.retry?.invoke() ?: onMute(!page.muted)
        }
        val hideIcon = if (hidden != null) "visibility_off" else "visibility"
        val placed = Modifier.weight(1f).onGloballyPositioned { incognitoTile[0] = it }
        Tile(
            hideIcon,
            stringResource(Res.string.roompage_incognito),
            incognitoFailure?.line() ?: line,
            hidden != null && incognitoFailure == null,
            rows,
            placed,
            failure = incognitoFailure,
        ) {
            incognitoFailure?.retry?.invoke() ?: onIncognito(incognitoTile[0]?.takeIf { it.isAttached }?.boundsInWindow()?.roundToIntRect())
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-not-used-at-root", "ktlint:compose:modifier-without-default-check", "ktlint:compose:lambda-param-event-trailing")
private fun Tile(
    icon: String,
    label: String,
    line: String?,
    on: Boolean,
    rows: Color,
    modifier: Modifier,
    failure: RoomPageEvent.Failed? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val failed = failure != null
    val ink = if (on && !failed) colors.onPrimaryContainer else colors.onSurface
    val off = rows.takeOrElse { colors.surfaceContainer }
    val target = when {
        failed -> colors.failedTint(off)
        on -> colors.primaryContainer
        else -> off
    }
    val fill by animateColorAsState(target, MaterialTheme.motionScheme.defaultEffectsSpec())
    PressSurface(onClick, shape = RoundedCornerShape(TileCorner), color = fill, modifier = modifier.fillMaxHeight().heightIn(min = TileHeight)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Symbol(icon, size = 24.dp, tint = if (on || failed) ink else colors.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                if (failure?.retry != null) {
                    Text(stringResource(KitRes.string.action_retry), style = MaterialTheme.typography.labelLarge, color = colors.error)
                }
            }
            Column {
                Text(label, style = MaterialTheme.typography.titleMedium, color = ink)
                Text(line ?: " ", style = MaterialTheme.typography.bodySmall, color = ink)
            }
        }
    }
}

@Composable
private fun IncognitoSheet(page: RoomPageView, actions: RoomPageActions, closing: Boolean, platform: Platform, anchor: IntRect?) {
    val desktop = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    val padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = if (desktop) 0.dp else 24.dp)
    FresenceSheet(onDismiss = actions::closeIncognito, padding = padding, closing = closing, dialog = desktop, anchor = anchor) {
        Text(stringResource(Res.string.roompage_incognito_title, page.name), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
        val raised = MaterialTheme.colorScheme.surfaceContainerHigh
        val heldAtOpen = remember { page.hidden != null }
        if (heldAtOpen) {
            val show = stringResource(Res.string.incognito_show)
            SettingsItem(GroupPosition.SINGLE, "visibility", IconTone.PRIMARY, show, null, onClick = actions::show, container = raised)
        }
        ChoiceSegments(enabled = true, onPick = actions::hide, background = raised)
    }
}

private fun LazyItemScope.slide(): Modifier =
    Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = null)

private fun LazyListScope.endItems(page: RoomPageView, ui: RoomPageUiState, rows: Color, actions: RoomPageActions) {
    item(key = "invites") {
        Disclosed(page.invites.takeIf { it.isNotEmpty() }, slide(), gap = SectionGap) { SectionTitle(stringResource(Res.string.roompage_invites)) }
    }
    inviteItems(page.invites, rows, ui.working, { ui.failure(RoomPageSource.Invite(it)) }, onRevoke = actions::askRevoke)
    leaveItem(page, ui, rows, actions::askLeave)
}

private fun LazyListScope.leaveItem(page: RoomPageView, ui: RoomPageUiState, rows: Color, onLeave: () -> Unit) {
    if (page.members.none { MemberAction.Leave in it.actions }) return
    item(key = "leave") {
        val colors = MaterialTheme.colorScheme
        val failure = ui.failure(RoomPageSource.Leave)
        val container by animateColorAsState(
            rows.takeOrElse { colors.surfaceContainer }.let { if (failure != null) colors.failedTint(it) else it },
            MaterialTheme.motionScheme.defaultEffectsSpec(),
        )
        Box(slide().padding(top = SectionGap)) {
            SettingsItem(
                GroupPosition.SINGLE,
                "logout",
                IconTone.ERROR,
                stringResource(Res.string.room_leave),
                failure?.line(),
                onClick = onLeave,
                busy = ui.leaveUnderWay,
                container = container,
                titleColor = colors.error,
                summaryColor = if (failure != null) colors.onSurface else Color.Unspecified,
                trailing = { failure?.retry?.let { RetryAction(it) } },
            )
        }
    }
}

private fun LazyListScope.memberItems(
    shown: List<MemberRow>,
    count: Int,
    revealed: Boolean,
    rows: Color,
    failureOf: (AccountId) -> RoomPageEvent.Failed?,
    onOpen: (AccountId) -> Unit,
) {
    itemsIndexed(shown, key = { _, member -> member.account.bytes.hex() }) { i, member ->
        val fadeIn = if (revealed) MaterialTheme.motionScheme.defaultEffectsSpec<Float>() else null
        val place = Modifier.animateItem(
            fadeInSpec = fadeIn,
            placementSpec = Motion.panel(IntOffset.VisibilityThreshold),
            fadeOutSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        )
        val failure = failureOf(member.account)
        val container by animateColorAsState(
            rows.takeOrElse { MaterialTheme.colorScheme.surfaceContainer }.let { if (failure != null) MaterialTheme.colorScheme.failedTint(it) else it },
            MaterialTheme.motionScheme.defaultEffectsSpec(),
        )
        Box(place.padding(top = if (i == 0) SectionGap else SettingsRowGap).onSecondaryClick { onOpen(member.account) }.testTag("member_row")) {
            SettingsItem(
                groupPosition(i, count),
                leading = { MemberAvatar(member) },
                title = memberName(member),
                summary = failure?.line() ?: memberLine(member),
                onClick = { onOpen(member.account) },
                container = container,
                summaryColor = if (failure != null) MaterialTheme.colorScheme.onSurface else Color.Unspecified,
                trailing = { failure?.retry?.let { RetryAction(it) } },
            )
        }
    }
}

@Suppress("ktlint:standard:max-line-length")
private fun LazyListScope.inviteItems(
    invites: List<InviteRow>,
    rows: Color,
    working: Boolean,
    failureOf: (InviteSeq) -> RoomPageEvent.Failed?,
    onRevoke: (InviteSeq) -> Unit,
) {
    itemsIndexed(invites, key = { _, invite -> "invite-${invite.seq.value}" }) { i, invite ->
        val place = Modifier.animateItem(
            fadeInSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
            placementSpec = Motion.panel(IntOffset.VisibilityThreshold),
            fadeOutSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        )
        val people = if (invite.maxUses >= MAX_INVITE_USES) {
            stringResource(Res.string.invite_no_limit)
        } else {
            pluralStringResource(Res.plurals.invite_people, invite.maxUses, invite.maxUses)
        }
        val left = leftUntilText(invite.expiresAt)
        val failure = failureOf(invite.seq)
        val container by animateColorAsState(
            rows.takeOrElse { MaterialTheme.colorScheme.surfaceContainer }.let { if (failure != null) MaterialTheme.colorScheme.failedTint(it) else it },
            MaterialTheme.motionScheme.defaultEffectsSpec(),
        )
        Box(place.padding(top = SettingsRowGap)) {
            SettingsItem(
                groupPosition(i, invites.size),
                "link",
                IconTone.NEUTRAL,
                if (invite.uses > 0) pluralStringResource(Res.plurals.roompage_link_used, invite.uses, people, invite.uses) else people,
                failure?.line() ?: when {
                    invite.mine -> stringResource(Res.string.roompage_link_by_you, left)
                    invite.createdBy != null -> stringResource(Res.string.roompage_link_by, invite.createdBy, left)
                    else -> left
                },
                container = container,
                summaryColor = if (failure != null) MaterialTheme.colorScheme.onSurface else Color.Unspecified,
            ) {
                val revoke = stringResource(Res.string.roompage_revoke)
                Tooltip(revoke) {
                    IconButton(onClick = { onRevoke(invite.seq) }, enabled = !working, shapes = IconButtonDefaults.shapes()) {
                        Symbol("link_off", contentDescription = revoke)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberSheet(member: MemberRow, actions: RoomPageActions) {
    FresenceSheet(onDismiss = actions::closeMember, padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            MemberAvatar(member, size = 64.dp)
            Column {
                Text(memberName(member), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                memberLine(member)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (member.actions.isNotEmpty()) {
            val raised = MaterialTheme.colorScheme.surfaceContainerHigh
            val danger = MaterialTheme.colorScheme.error
            SettingsGroup {
                member.actions.forEachIndexed { i, action ->
                    val position = groupPosition(i, member.actions.size)
                    when (action) {
                        MemberAction.MakeAdmin -> SettingsItem(
                            position,
                            "add_moderator",
                            IconTone.PRIMARY,
                            stringResource(Res.string.roompage_make_admin),
                            null,
                            onClick = { actions.askRole(member.account, admin = true) },
                            container = raised,
                        )
                        MemberAction.RemoveAdmin -> SettingsItem(
                            position,
                            "remove_moderator",
                            IconTone.NEUTRAL,
                            stringResource(Res.string.roompage_remove_admin),
                            null,
                            onClick = { actions.askRole(member.account, admin = false) },
                            container = raised,
                        )
                        MemberAction.Remove -> SettingsItem(
                            position,
                            "person_remove",
                            IconTone.ERROR,
                            stringResource(Res.string.roompage_remove),
                            null,
                            onClick = { actions.askRemove(member.account) },
                            container = raised,
                            titleColor = danger,
                        )
                        MemberAction.Leave -> SettingsItem(
                            position,
                            "logout",
                            IconTone.ERROR,
                            stringResource(Res.string.room_leave),
                            stringResource(Res.string.roompage_leave_summary),
                            onClick = actions::askLeave,
                            container = raised,
                            titleColor = danger,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleDialog(change: RoleChange, actions: RoomPageActions) {
    val name = change.name ?: stringResource(Res.string.member_unnamed)
    ConfirmDialog(
        title = stringResource(if (change.admin) Res.string.members_role_title else Res.string.members_unrole_title, name),
        body = stringResource(if (change.admin) Res.string.members_role_body else Res.string.members_unrole_body),
        confirm = stringResource(if (change.admin) Res.string.roompage_make_admin else Res.string.roompage_remove_admin),
        onConfirm = actions::confirmRole,
        onDismiss = actions::cancelRole,
        destructive = !change.admin,
    )
}

@Composable
private fun RemoveDialog(removal: Removal, room: String, actions: RoomPageActions) {
    val name = removal.name ?: stringResource(Res.string.member_unnamed)
    ConfirmDialog(
        title = stringResource(Res.string.roompage_remove_title, name, room),
        confirm = stringResource(Res.string.roompage_remove_confirm),
        onConfirm = actions::confirmRemove,
        onDismiss = actions::cancelRemove,
    ) {
        Text(stringResource(Res.string.roompage_remove_body, name))
    }
}

@Composable
private fun RevokeDialog(actions: RoomPageActions) {
    ConfirmDialog(
        title = stringResource(Res.string.roompage_revoke_title),
        body = stringResource(Res.string.roompage_revoke_body),
        confirm = stringResource(Res.string.roompage_revoke),
        onConfirm = actions::confirmRevoke,
        onDismiss = actions::cancelRevoke,
    )
}

@Composable
private fun LeaveDialog(room: String, actions: RoomPageActions) {
    ConfirmDialog(
        title = stringResource(Res.string.roompage_leave_title, room),
        body = stringResource(Res.string.roompage_leave_summary),
        confirm = stringResource(Res.string.leave_confirm),
        onConfirm = actions::leave,
        onDismiss = actions::cancelLeave,
    )
}

internal const val ROOM_PAGE_BAR_TITLE_TAG = "room_page_bar_title"
internal const val ROOM_PAGE_INVITE_TAG = "room_page_invite"

@Composable
internal fun MemberAvatar(member: MemberRow, size: Dp = 40.dp) {
    if (member.gone) {
        Surface(Modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Box(contentAlignment = Alignment.Center) { Symbol("person_off", size = size * 0.5f, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        return
    }
    val presence = if (member.me) Presence.Online else member.presence.toPresence()
    val image = rememberAvatarImage(member.avatar?.bytes)
    if (presence is Presence.Offline) {
        Box(Modifier.background(MaterialTheme.colorScheme.outlineVariant, CircleShape).padding(OfflineRing)) {
            Avatar(member.name, presence, size - OfflineRing * 2, image = image)
        }
    } else {
        Avatar(member.name, presence, size, image = image)
    }
}

@Composable
private fun memberName(member: MemberRow): String = when {
    member.gone -> stringResource(Res.string.roompage_deleted)
    else -> member.name ?: stringResource(Res.string.member_unnamed)
}

@Composable
private fun memberLine(member: MemberRow): String? {
    if (member.gone) return stringResource(Res.string.roompage_left_fresence)
    val presence = when {
        member.me -> stringResource(Res.string.member_me)
        else -> when (val p = member.presence) {
            MemberPresence.Online -> stringResource(Res.string.roompage_online)
            MemberPresence.Hidden -> stringResource(Res.string.roompage_hidden)
            is MemberPresence.LastSeen -> stringResource(Res.string.status_seen, agoText(p.at))
            MemberPresence.Unknown -> null
        }
    }
    if (!member.admin) return presence
    return presence?.let { stringResource(Res.string.roompage_admin_line, it) } ?: stringResource(Res.string.roompage_admin)
}

@Composable
internal fun FailureNotice(key: Any, error: ClientError, retry: (() -> Unit)?, consumed: () -> Unit) {
    val runner = LocalRunner.current
    val text = roomErrorText(error)
    val action = stringResource(KitRes.string.action_retry)
    val currentRetry by rememberUpdatedState(retry)
    val currentConsumed by rememberUpdatedState(consumed)
    LaunchedEffect(key) {
        currentConsumed()
        val again = currentRetry
        if (again == null) runner.tell(text, NoticeKind.ERROR) else runner.offer(text, action, NoticeKind.ERROR, onAction = again)
    }
}

@Composable
internal fun NotSentNotice(count: Int) {
    val runner = LocalRunner.current
    val text = stringResource(Res.string.sticker_not_sent)
    LaunchedEffect(count) { if (count > 0) runner.tell(text, NoticeKind.ERROR) }
}

@Composable
private fun RoomPageEvent.Failed.line(): String {
    val reason = stringResource(error.shortReason())
    val label = action.label() ?: return reason
    return stringResource(Res.string.roompage_failed_line, stringResource(label), reason)
}

private fun RoomPageAction.label() = when (this) {
    RoomPageAction.Mute, RoomPageAction.Incognito, RoomPageAction.Role -> Res.string.roompage_failed_changed
    RoomPageAction.Remove -> Res.string.roompage_failed_remove
    RoomPageAction.Leave -> Res.string.roompage_failed_leave
    RoomPageAction.Rename, RoomPageAction.Other -> null
}

private fun ClientError.shortReason() = when (refusal()) {
    Refusal.Offline -> Res.string.roompage_failed_offline
    Refusal.Unlinked, Refusal.Denied -> Res.string.roompage_failed_denied
    Refusal.RoomGone, Refusal.TooLarge, Refusal.StickerGone, Refusal.ServerTooOld, Refusal.NoCamera, Refusal.PostsFull, Refusal.Other ->
        Res.string.roompage_failed_other
}

@Composable
internal fun RoomFailure(key: Any, error: ClientError, retry: (() -> Unit)?, connection: ConnectionState?, owner: Any? = null, consumed: () -> Unit) {
    if (connection == null) {
        FailureNotice(key, error, retry, consumed)
        return
    }
    val currentRetry by rememberUpdatedState(retry)
    val currentConsumed by rememberUpdatedState(consumed)
    LaunchedEffect(key) {
        currentConsumed()
        connection.report(error, currentRetry, owner)
    }
}

private fun Modifier.onSecondaryClick(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            val press = awaitPointerEvent()
            if (press.type == PointerEventType.Press && press.buttons.isSecondaryPressed) action()
        }
    }
}
