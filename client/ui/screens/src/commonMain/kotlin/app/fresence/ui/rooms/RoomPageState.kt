package app.fresence.ui.rooms

import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.ClientError
import app.fresence.model.InviteSeq
import app.fresence.model.MemberView
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import app.fresence.model.avatarsIn
import app.fresence.model.cardFor
import app.fresence.model.mutes
import app.fresence.model.roomIncognitoInEffect
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.model.withMute
import app.fresence.model.withRoomIncognito
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.Names
import app.fresence.ui.model.presenceOf
import app.fresence.ui.status.HiddenLine
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import app.fresence.uikit.confirm.ConfirmedAct
import app.fresence.uikit.confirm.ConfirmedActions
import app.fresence.uikit.confirm.InPlace
import fresence.content.v1.Incognito
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

const val ROOM_NAME_LIMIT = 64

enum class MemberAction { MakeAdmin, RemoveAdmin, Remove, Leave }

data class MemberRow(
    val account: AccountId,
    val name: String?,
    val me: Boolean,
    val gone: Boolean,
    val presence: MemberPresence,
    val actions: List<MemberAction>,
    val avatar: Avatar? = null,
    val admin: Boolean = false,
)

data class InviteRow(val seq: InviteSeq, val maxUses: Int, val uses: Int, val expiresAt: Instant, val mine: Boolean, val createdBy: String?)

data class RoomPageView(
    val name: String,
    val members: List<MemberRow>,
    val invites: List<InviteRow>,
    val canInvite: Boolean,
    val canRename: Boolean,
    val muted: Boolean,
    val hidden: HiddenLine?,
)

data class Removal(val account: AccountId, val name: String?)

data class RoleChange(val account: AccountId, val name: String?, val admin: Boolean)

sealed interface RoomPageSource {
    data object Mute : RoomPageSource
    data object Incognito : RoomPageSource
    data class Member(val account: AccountId) : RoomPageSource
    data class Invite(val seq: InviteSeq) : RoomPageSource
    data object Leave : RoomPageSource
    data object Page : RoomPageSource
}

enum class RoomPageAction { Mute, Incognito, Role, Remove, Leave, Rename, Other }

sealed interface RoomPageEvent {
    val source: RoomPageSource

    data class Failed(
        val error: ClientError,
        val retry: (() -> Unit)? = null,
        override val source: RoomPageSource = RoomPageSource.Page,
        val action: RoomPageAction = RoomPageAction.Other,
    ) : RoomPageEvent
}

// closed: the room is gone from the model (left, removed), the host leaves the page.
data class RoomPageUiState(
    val page: RoomPageView?,
    val sheet: AccountId? = null,
    val removing: Removal? = null,
    val changingRole: RoleChange? = null,
    val revoking: InviteSeq? = null,
    val leaving: Boolean = false,
    val leaveUnderWay: Boolean = false,
    val renaming: Boolean = false,
    val renameRetry: (() -> Unit)? = null,
    val incognitoOpen: Boolean = false,
    val incognitoClosing: Boolean = false,
    val working: Boolean = false,
    val events: List<RoomPageEvent> = emptyList(),
    val invite: InviteState? = null,
) {
    val closed: Boolean get() = page == null
    val sheetMember: MemberRow? get() = page?.members?.firstOrNull { it.account == sheet }

    fun failure(source: RoomPageSource): RoomPageEvent.Failed? = events.filterIsInstance<RoomPageEvent.Failed>().lastOrNull { it.source == source }
}

interface RoomPageActions {
    fun openMember(account: AccountId)
    fun closeMember()
    fun askRole(account: AccountId, admin: Boolean)
    fun cancelRole()
    fun confirmRole()
    fun askRemove(account: AccountId)
    fun cancelRemove()
    fun confirmRemove()
    fun askRevoke(seq: InviteSeq)
    fun cancelRevoke()
    fun confirmRevoke()
    fun startRename()
    fun cancelRename()
    fun rename(name: String)
    fun askLeave()
    fun cancelLeave()
    fun leave()
    fun setMuted(muted: Boolean)
    fun openIncognito()
    fun closeIncognito()
    fun hide(choice: IncognitoChoice)
    fun show()
    fun openInvite()
    fun closeInvite()
    fun consumed(event: RoomPageEvent)
}

class RoomPageState(
    private val agent: Agent,
    val room: RoomId,
    private val clock: Clock,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val inviteShelf: InviteShelf = InviteShelf(clock),
    private val confirmed: ConfirmedActions = InPlace,
) : UiViewModel(),
    RoomPageActions {
    private val flow = MutableStateFlow(RoomPageUiState(project(agent.model.value)))
    val uiState: StateFlow<RoomPageUiState> = flow.asStateFlow()

    private var leaveAskedOn: RoomPageSource = RoomPageSource.Leave

    var ui: RoomPageUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    var invite: InviteState?
        get() = ui.invite
        private set(value) {
            ui = ui.copy(invite = value)
        }

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { page ->
                ui = ui.copy(page = page, sheet = ui.sheet.takeIf { page != null })
            }
        }
    }

    override fun openMember(account: AccountId) {
        if (ui.page?.members?.any { it.account == account } == true) ui = ui.copy(sheet = account)
    }

    override fun closeMember() {
        ui = ui.copy(sheet = null)
    }

    override fun askRole(account: AccountId, admin: Boolean) {
        val member = ui.page?.members?.firstOrNull { it.account == account } ?: return
        ui = ui.copy(sheet = null, changingRole = RoleChange(account, member.name, admin))
    }

    override fun cancelRole() {
        ui = ui.copy(changingRole = null)
    }

    override fun confirmRole() {
        val change = ui.changingRole ?: return
        ui = ui.copy(changingRole = null)
        act(RoomPageSource.Member(change.account), RoomPageAction.Role) {
            confirmed.finish(ConfirmedAct.ChangeRole, "$room-${change.account}") { agent.setAdmin(room, change.account, change.admin) }
        }
    }

    override fun askRemove(account: AccountId) {
        val member = ui.page?.members?.firstOrNull { it.account == account } ?: return
        ui = ui.copy(sheet = null, removing = Removal(account, member.name))
    }

    override fun cancelRemove() {
        ui = ui.copy(removing = null)
    }

    override fun confirmRemove() {
        val removal = ui.removing ?: return
        ui = ui.copy(removing = null)
        act(RoomPageSource.Member(removal.account), RoomPageAction.Remove) {
            confirmed.finish(ConfirmedAct.RemoveMember, "$room-${removal.account}") { agent.kick(room, removal.account) }
        }
    }

    override fun askRevoke(seq: InviteSeq) {
        if (ui.page?.invites?.any { it.seq == seq } == true) ui = ui.copy(revoking = seq)
    }

    override fun cancelRevoke() {
        ui = ui.copy(revoking = null)
    }

    override fun confirmRevoke() {
        val seq = ui.revoking ?: return
        ui = ui.copy(revoking = null)
        revoke(seq)
    }

    fun revoke(seq: InviteSeq) = act(RoomPageSource.Invite(seq), RoomPageAction.Remove) {
        confirmed.finish(ConfirmedAct.RevokeInvite, "$room-$seq") { agent.revokeInvite(room, seq) }
    }

    override fun startRename() {
        ui = ui.copy(renaming = true)
    }

    override fun cancelRename() {
        ui = ui.copy(renaming = false, renameRetry = null)
    }

    override fun rename(name: String) {
        val trimmed = name.trim().take(ROOM_NAME_LIMIT)
        if (trimmed.isEmpty() || trimmed == ui.page?.name) {
            ui = ui.copy(renaming = false, renameRetry = null)
        } else {
            act(RoomPageSource.Page, RoomPageAction.Rename) { agent.setRoomName(room, trimmed) }
        }
    }

    override fun askLeave() {
        leaveAskedOn = ui.sheet?.let(RoomPageSource::Member) ?: RoomPageSource.Leave
        ui = ui.copy(sheet = null, leaving = true)
    }

    override fun cancelLeave() {
        ui = ui.copy(leaving = false)
    }

    override fun leave() {
        ui = ui.copy(leaving = false)
        if (ui.working) return
        ui = ui.copy(events = ui.events.filterNot { it is RoomPageEvent.Failed && it.action == RoomPageAction.Leave })
        act(leaveAskedOn, RoomPageAction.Leave) {
            ui = ui.copy(leaveUnderWay = true)
            try {
                confirmed.finish(ConfirmedAct.LeaveRoom, "$room") { agent.leave(room) }
            } finally {
                ui = ui.copy(leaveUnderWay = false)
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        act(RoomPageSource.Mute, RoomPageAction.Mute) { agent.editConfig { it.withMute(room, muted) } }
    }

    override fun openIncognito() {
        ui = ui.copy(incognitoOpen = true)
    }

    override fun closeIncognito() {
        ui = ui.copy(incognitoOpen = false, incognitoClosing = false)
    }

    override fun hide(choice: IncognitoChoice) {
        val now = clock.now()
        val record = Incognito(until = choice.until(now, zone)?.toWire())
        ui = ui.copy(incognitoClosing = true)
        act(RoomPageSource.Incognito, RoomPageAction.Incognito) { agent.editAccount(null) { it.withRoomIncognito(room, record, now) } }
    }

    override fun show() {
        val now = clock.now()
        ui = ui.copy(incognitoClosing = true)
        act(RoomPageSource.Incognito, RoomPageAction.Incognito) { agent.editAccount(null) { it.withRoomIncognito(room, null, now) } }
    }

    override fun openInvite() {
        if (ui.page?.canInvite == true && invite == null) invite = own(InviteState(agent, room, inviteShelf))
    }

    override fun closeInvite() {
        invite?.close()
        invite = null
    }

    override fun consumed(event: RoomPageEvent) {
        ui = ui.copy(events = ui.events - event)
    }

    private fun project(model: AppModel): RoomPageView? = roomPageView(model, room, clock.now())

    private fun act(source: RoomPageSource, what: RoomPageAction, action: suspend () -> Unit) {
        val renames = what == RoomPageAction.Rename
        ui = ui.copy(sheet = null, working = true, renameRetry = ui.renameRetry.takeUnless { renames }, events = ui.events.filterNot { it.source == source })
        work.launch {
            val thrown = attempt(action).exceptionOrNull()
            val error = thrown?.asClientError()
            val again = retryOn(thrown) { act(source, what, action) }
            val inField = renames && again != null && ui.renaming
            val failure = error?.takeUnless { inField }?.let { RoomPageEvent.Failed(it, retry = again, source = source.shownOn(ui.page), action = what) }
            ui = ui.copy(
                working = false,
                renaming = if (renames) inField else ui.renaming,
                renameRetry = if (renames) again.takeIf { inField } else ui.renameRetry,
                events = ui.events.filterNot { it.source == failure?.source } + listOfNotNull(failure),
            )
        }
    }
}

private fun RoomPageSource.shownOn(page: RoomPageView?): RoomPageSource {
    val onScreen = when (this) {
        is RoomPageSource.Member -> page?.members?.any { it.account == account } == true
        is RoomPageSource.Invite -> page?.invites?.any { it.seq == seq } == true
        RoomPageSource.Mute, RoomPageSource.Incognito, RoomPageSource.Leave, RoomPageSource.Page -> true
    }
    return if (onScreen) this else RoomPageSource.Page
}

internal fun RoomView.canInvite() = mayInvite && !joining && !updateNeeded

fun roomPageView(model: AppModel, room: RoomId, now: Instant): RoomPageView? {
    val view = model.rooms.firstOrNull { it.id == room } ?: return null
    val me = model.me ?: return null
    val mine = view.members.firstOrNull { it.account == me.account } ?: MemberView(me.account, gone = false).takeIf { view.joining } ?: return null
    val names = Names(model, room)
    val avatars = model.avatarsIn(room)
    val ordered = listOf(mine) + view.members.filter { it.account != me.account && !it.gone } + view.members.filter { it.gone }
    val rows = ordered.map { member ->
        MemberRow(
            account = member.account,
            name = if (member === mine) cardFor(me.content, room).name.ifBlank { null } else names[member.account],
            me = member === mine,
            gone = member.gone,
            presence = if (member === mine) MemberPresence.Online else presenceOf(model, room, member.account, now),
            actions = actionsOn(member, mine),
            avatar = avatars[member.account],
            admin = member.admin && !member.gone,
        )
    }
    return RoomPageView(
        name = view.name.value,
        members = rows,
        invites = invitesOf(view, me.account, names, now),
        canInvite = view.canInvite(),
        canRename = mine.admin && !view.joining,
        muted = model.config.mutes(room),
        hidden = roomIncognitoInEffect(me.content, room, now)?.let { HiddenLine(it.note.ifEmpty { null }, it.until?.toInstant()) },
    )
}

private fun actionsOn(member: MemberView, mine: MemberView): List<MemberAction> = when {
    member === mine -> listOf(MemberAction.Leave)
    mine.admin && member.gone -> listOf(MemberAction.Remove)
    mine.admin -> listOf(if (member.admin) MemberAction.RemoveAdmin else MemberAction.MakeAdmin, MemberAction.Remove)
    else -> emptyList()
}

private fun invitesOf(view: RoomView, me: AccountId, names: Names, now: Instant): List<InviteRow> =
    view.invites.filter { !it.revoked && it.uses < it.maxUses && it.expiresAt > now }.sortedBy { it.seq.value }.map {
        InviteRow(it.seq, it.maxUses, it.uses, it.expiresAt, mine = it.createdBy == me, createdBy = names[it.createdBy])
    }
