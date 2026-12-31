package app.fresence.ui.rooms

import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.RefreshedBy
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.Connection
import app.fresence.model.DeviceId
import app.fresence.model.MemberCard
import app.fresence.model.ModelSource
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.PersonCardView
import app.fresence.model.ResolvedElement
import app.fresence.model.RoomId
import app.fresence.model.StickerStack
import app.fresence.model.StuckSticker
import app.fresence.model.UploadId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.avatarIn
import app.fresence.model.avatarOf
import app.fresence.model.avatarsIn
import app.fresence.model.canTear
import app.fresence.model.cardFor
import app.fresence.model.resolveCard
import app.fresence.model.stickerStacks
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.Names
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.model.StickerUi
import app.fresence.ui.model.ownShown
import app.fresence.ui.model.presenceOf
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import fresence.content.v1.Sticker
import fresence.local.v1.Config
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val TICK = 1.minutes

val RoomUiState.notSentCount: Int get() = cards.sumOf { card -> (card as? PersonUi)?.stickers?.count { it.notSent } ?: 0 }

// joining: a member by the log that waits for the room keys. inviter: who invited this account here, null in a room of its own.
data class RoomUiState(
    val name: String,
    val cards: List<RoomCardUi>,
    val updateNeeded: Boolean,
    val joining: Boolean,
    val broken: Boolean = false,
    val refused: Boolean = false,
    val inviter: AccountId? = null,
    val inviterName: String? = null,
)

private fun RoomUiState.withExchanges(faces: Map<ByteString, ExchangeFace>): RoomUiState {
    if (faces.isEmpty()) return this
    return copy(
        cards = cards.map { card ->
            if (card !is PersonUi) return@map card
            card.copy(stickers = card.stickers.map { it.showing(faces[it.sticker.id]) })
        },
    )
}

// The model says which stickers are exchanges and whether they are answered, so none is drawn as a plain note while its
// photos load. The demo's sample exchange is in no model: its face stands for both.
private fun StickerUi.showing(face: ExchangeFace?): StickerUi {
    if (face == null) return this
    return copy(exchange = exchange?.copy(sender = face.sender, friend = face.friend) ?: face)
}

class RoomState(
    agent: ModelSource,
    val room: RoomId,
    private val clock: Clock,
    private val exchanges: StateFlow<Map<ByteString, ExchangeFace>> = MutableStateFlow(emptyMap()),
) : UiViewModel() {
    private val source = agent.model

    private val flow = MutableStateFlow(uiOf(source.value.about(room)))
    val uiState: StateFlow<RoomUiState?> = flow.asStateFlow()

    val ui: RoomUiState?
        get() {
            catchUp()
            return flow.value
        }

    init {
        work.launch {
            val ticks = flow {
                while (true) {
                    emit(Unit)
                    delay(TICK)
                }
            }
            flow.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { followed ->
                if (followed) combine(source.map { it.about(room) }.distinctUntilChanged(), exchanges, ticks) { seen, _, _ -> seen }.collect(::show)
            }
        }
    }

    fun catchUp() {
        if (flow.subscriptionCount.value == 0) show(source.value.about(room))
    }

    private fun show(seen: AppModel) {
        flow.value = uiOf(seen)
    }

    private fun uiOf(seen: AppModel): RoomUiState? = roomUi(seen, room, clock.now())?.withExchanges(exchanges.value)
}

// A field of the model that roomUi starts to read is added here.
internal fun AppModel.about(room: RoomId): AppModel {
    val view = rooms.firstOrNull { it.id == room }
    val here = cards[room].orEmpty()
    val accounts = buildSet {
        view?.members?.forEach { add(it.account) }
        view?.inviter?.let { add(it.account) }
        for (card in here.values) card.refreshed.values.forEach { add(it.account) }
    }
    val named = cards.filterKeys { it != room }.mapValues { (_, others) ->
        others.filterKeys { it in accounts && it !in here }.mapValues { (_, entry) -> MemberCard(entry.card, seq = 0, elements = emptyMap()) }
    }
    return AppModel.initial(Config()).copy(
        me = me?.copy(presence = emptyMap()),
        rooms = listOfNotNull(view),
        people = people.filterKeys { it in accounts },
        cards = mapOf(room to here) + named,
        feed = mapOf(room to feed[room].orEmpty()),
        roomlessReadings = if (me == null) emptyMap() else ownShown(this, room).elements,
        roomlessBehind = if (me == null) emptySet() else ownShown(this, room).behind,
        connection = connection,
        pending = pending.filter { it.kind == PendingKind.Sticker && it.state is PendingState.Failed },
    )
}

fun roomUi(model: AppModel, room: RoomId, now: Instant): RoomUiState? {
    val view = model.rooms.firstOrNull { it.id == room } ?: return null
    val me = model.me ?: return null
    val names = Names(model, room)
    val cards = model.cards[room].orEmpty()
    val stacks = model.stickerStacks(room)
    val avatars = model.avatarsIn(room)
    val mine = ownCardUi(model, room, now, names, stacks)
    val inviter = view.inviter?.account
    val others = when {
        view.refused -> emptyList()
        view.joining -> listOfNotNull(inviter?.let { waitingRow(model, room, it, names, now, joining = true) })
        else -> view.members.filter { it.account != me.account && !it.gone }.map { member ->
            val entry = cards[member.account]
            if (entry == null) {
                waitingRow(model, room, member.account, names, now)
            } else {
                otherCardUi(model, room, member.account, entry, names, stacks, avatars, now)
            }
        }
    }
    return RoomUiState(
        name = view.name.value,
        cards = listOf(mine) + others,
        updateNeeded = view.updateNeeded,
        joining = view.joining,
        broken = view.broken != null,
        refused = view.refused,
        inviter = inviter,
        inviterName = inviter?.let { names[it] },
    )
}

private fun waitingRow(model: AppModel, room: RoomId, account: AccountId, names: Names, now: Instant, joining: Boolean = false): SealedUi {
    val online = model.connection == Connection.Connected && presenceOf(model, room, account, now) == MemberPresence.Online
    return SealedUi(account, names[account], SealedWhy.KeyMissing(online, joining))
}

internal fun ownCardUi(
    model: AppModel,
    room: RoomId,
    now: Instant,
    names: Names = Names(model, room),
    stacks: Map<AccountId, StickerStack> = model.stickerStacks(room),
): PersonUi {
    val me = checkNotNull(model.me)
    val shown = ownShown(model, room)
    val own = cardFor(me.content, room)
    val card = resolveCard(own, me.devices.map { it.id }.toSet(), shown.elements, now, avatar = avatarOf(me.content.avatarIn(room)), behind = shown.behind)
    val presence = if (card.sealed != null) MemberPresence.Hidden else MemberPresence.Online
    val stickers = stickersOf(model, me.account, names, stacks)
    return PersonUi(
        me.account,
        me = true,
        card = card,
        presence = presence,
        devices = me.devices,
        stickers = stickers,
        canTear = stacks[me.account]?.canTear(me.account, me.account) == true,
        live = model.cards[room]?.get(me.account)?.liveValues(names) ?: LiveValues(),
        room = room,
    )
}

private fun MemberCard.liveValues(names: Names): LiveValues = LiveValues(
    refreshed = refreshed.entries.associate { (id, from) -> id.value to RefreshedBy(names[from.account], from.at) },
    flights = flights.mapKeys { it.key.value },
)

// The stack as the room sees it, plus the viewer's own notes still waiting for a place.
private fun stickersOf(model: AppModel, account: AccountId, names: Names, stacks: Map<AccountId, StickerStack>): List<StickerUi> {
    val stack = stacks[account] ?: return emptyList()
    val me = model.me?.account
    val waiting = stack.waiting.filter { it.author == me }
    val stuck = notSentStickers(model)
    val owner = names[account].takeIf { account != me }
    return stack.shown.map { it.ui(names, it.pending, stuck, me, owner) } + waiting.map { it.ui(names, pending = true, stuck, me, owner) }
}

internal fun notSentStickers(model: AppModel): Map<ByteString, PendingWrite> = model.pending.mapNotNull { row ->
    val target = row.target as? PendingTarget.Sticker
    target?.id?.takeIf { row.kind == PendingKind.Sticker && row.state is PendingState.Failed }?.let { it.bytes to row }
}.toMap()

// A refused exchange stays queued until cancelled, and no screen shows its row.
internal suspend fun reportRefusedExchanges(agent: Agent, report: (Throwable) -> Unit) {
    val told = mutableSetOf<UploadId>()
    agent.model.map { it.pending }.distinctUntilChanged().collect { pending ->
        pending.forEach { row ->
            val upload = (row.target as? PendingTarget.Upload)?.id
            val refused = row.state as? PendingState.Failed
            if (row.kind == PendingKind.Sticker && upload != null && refused != null && told.add(upload)) {
                report(refused.error)
                attempt { agent.cancelPending(row) }.onFailure(report)
            }
        }
    }
}

private fun StuckSticker.ui(names: Names, pending: Boolean, stuck: Map<ByteString, PendingWrite>, me: AccountId?, owner: String?) = StickerUi(
    sticker,
    names[author],
    pending,
    at,
    stuck[sticker.id],
    mine = author == me,
    author = author,
    owner = owner,
    exchange = exchange?.let {
        val waiting = owner == null && it.answer?.pending == true
        ExchangeFace(mine = author == me, asked = owner == null, answered = it.answer != null, waiting = waiting)
    },
)

private fun otherCardUi(
    model: AppModel,
    room: RoomId,
    account: AccountId,
    entry: MemberCard,
    names: Names,
    stacks: Map<AccountId, StickerStack>,
    avatars: Map<AccountId, Avatar>,
    now: Instant,
): RoomCardUi {
    if (entry.sealed) return waitingRow(model, room, account, names, now)
    val active: Set<DeviceId> = model.people[account]?.devices.orEmpty().mapTo(HashSet()) { it.id }
    val card = resolveCard(entry.card, active, entry.elements, now, avatar = avatars[account], behind = entry.behind)
    card.sealed?.let { return SealedUi(account, card.name.value.ifBlank { null }, SealedWhy.Hidden(it.note)) }
    val devices = model.people[account]?.devices.orEmpty()
    val stickers = stickersOf(model, account, names, stacks)
    val presence = presenceOf(model, room, account, now)
    return PersonUi(
        account,
        me = false,
        card = if (presence == MemberPresence.Online) card else card.withoutPlayback(),
        presence = presence,
        devices = devices,
        stickers = stickers,
        canTear = model.me?.let { stacks[account]?.canTear(it.account, account) } == true,
        live = entry.liveValues(names),
        room = room,
    )
}

private fun PersonCardView.withoutPlayback(): PersonCardView = copy(row = row.map { it.withoutPlayback() }, detail = detail.map { it.withoutPlayback() })

private fun WidgetView.withoutPlayback(): WidgetView {
    val shown = state as? WidgetState.Shown ?: return this
    return copy(state = shown.copy(elements = shown.elements.mapValues { (_, found) -> found.withoutPlayback() }))
}

private fun ResolvedElement.withoutPlayback(): ResolvedElement {
    val media = element.media ?: return this
    return copy(element = element.copy(media = media.copy(playing = false, position = null, position_at = null)), ownerAway = true)
}
