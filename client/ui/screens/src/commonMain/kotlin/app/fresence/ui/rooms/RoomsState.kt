package app.fresence.ui.rooms

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Rect
import app.fresence.card.sticker.ExchangeFace
import app.fresence.media.LogError
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.LocalFile
import app.fresence.model.PendingWrite
import app.fresence.model.ResolvedElement
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerId
import app.fresence.model.idOr
import app.fresence.model.inviteLinkOrNull
import app.fresence.model.mutes
import app.fresence.model.withMute
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.cat.CatDirector
import app.fresence.ui.model.JoinRowItem
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomItem
import app.fresence.ui.model.StickerUi
import app.fresence.ui.model.ownElements
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.room.sticker.KeptSticker
import app.fresence.ui.room.sticker.Mechanic
import app.fresence.ui.room.sticker.NoteInFlight
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.viewmodel.REASON_NO_CAMERA
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import app.fresence.uikit.confirm.ConfirmedAct
import app.fresence.uikit.confirm.ConfirmedActions
import app.fresence.uikit.confirm.InPlace
import fresence.content.v1.Element
import fresence.content.v1.Sticker
import fresence.local.v1.QuickActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val WATCH_WAIT = 10.seconds
private val STUCK_WAIT = 2.seconds

// post: the media id in hex, the part of the element id after the prefix.
data class MediaReveal(
    val room: RoomId,
    val account: AccountId,
    val post: String,
    val serial: Int,
    val element: ResolvedElement,
    val done: (WatchMiss?) -> Unit,
)

enum class WatchMiss { NOT_IN_MODEL, UNAVAILABLE }

sealed interface RoomsEvent {
    data class Failed(val error: ClientError, val retry: (() -> Unit)? = null) : RoomsEvent
}

data class StickersOpen(val room: RoomId, val owner: AccountId, val index: Int, val cardBounds: Rect, val rowBounds: Rect)

// current: the selected room, else the first one; null with no rooms. own is the card of the account itself, null until
// the account exists. samples: no friend's card has arrived and this device joined no account. handoff: the first friend of the current room, whose
// card takes the place of the samples; it outlives samples_gone until the home has played it. renamable: the name is
// still the generated one.
data class RoomsUiState(
    val rooms: List<RoomItem>,
    val current: RoomId?,
    val own: PersonUi?,
    val working: Boolean = false,
    val events: List<RoomsEvent> = emptyList(),
    val samples: Boolean = false,
    val handoff: AccountId? = null,
    val renamable: Boolean = false,
    val roomlessReadings: Map<DeviceId, Map<ElementId, Element>> = emptyMap(),
    val joins: List<JoinRowItem> = emptyList(),
    val entry: Boolean = false,
    val tryOn: TryOnUi? = null,
    val quick: QuickActions = QuickActions(),
    val reading: Boolean = false,
)

// The part of RoomsUiState the home decides itself; the model projects the rest.
private data class OwnState(
    val working: Boolean = false,
    val events: List<RoomsEvent> = emptyList(),
    val handoff: AccountId? = null,
    val entry: Boolean = false,
)

private fun RoomsUiState.with(state: OwnState) = copy(working = state.working, events = state.events, handoff = state.handoff, entry = state.entry)

// stickersDrawn: the sticker viewer has drawn its notes. draft: the sticker being made, null when none.
data class RoomsOverlayState(
    val invite: InviteState? = null,
    val join: JoinState? = null,
    val reveal: MediaReveal? = null,
    val stickers: StickersOpen? = null,
    val stickersDrawn: Boolean = false,
    val draft: StickerDraft? = null,
    val newRoom: NewRoom? = null,
) {
    val asking: Boolean get() = invite != null || join != null || newRoom != null

    val anyOpen: Boolean get() = asking || reveal != null || stickers != null || draft != null

    fun viewingStickers(room: RoomId): AccountId? = stickers?.takeIf { it.room == room && stickersDrawn && draft?.continued == null }?.owner

    fun incomingSticker(room: RoomId): NoteInFlight? = draft?.takeIf { (it.flying || it.inPlace) && it.room == room }?.inFlight
}

interface RoomsActions {
    val cat: CatDirector? get() = null

    fun select(room: RoomId)
    fun leave(room: RoomId)
    fun setMuted(room: RoomId, muted: Boolean)
    fun rename(name: String)
    fun tryOn(page: Int)
    fun consumed(event: RoomsEvent)
    fun entryShown()
    fun handoffShown()
    fun screen(on: Boolean)

    // A home with no room shows no room while the own name is open: the first room would move the card and drop the field.
    fun naming(open: Boolean)
    fun revealed(shown: MediaReveal, miss: WatchMiss? = null)
}

interface HomeActions :
    RoomsActions,
    InviteActions,
    StickerActions

class RoomsState(
    private val agent: Agent,
    private val clock: Clock,
    samplesElapsed: Duration = Duration.ZERO,
    private val confirmed: ConfirmedActions = InPlace,
    private val awaitedJoin: AwaitedJoin,
    private val exchanges: StateFlow<Map<ByteString, ExchangeFace>> = MutableStateFlow(emptyMap()),
    private val stillCamera: StillCamera? = null,
    logWarn: LogError = { _, _, _ -> },
) : UiViewModel(),
    HomeActions {
    private val selected = MutableStateFlow<RoomId?>(null)
    private val noRoomHeld = MutableStateFlow(false)
    private val roomStates = mutableMapOf<RoomId, RoomState>()

    val sampleHome = SampleHome(clock, samplesElapsed, gone = agent.model.value.config.samples_gone)

    val media = MediaFiles(agent, work, local = sampleHome)

    val inviteShelf = InviteShelf(clock)

    override val cat = CatDirector(agent, clock)

    private val tryOnChoice = TryOnChoice(agent)
    internal val tileActs = OwnTileActs(agent.customTiles, work, logWarn)

    private val firstHandoff = agent.model.value.takeIf { !it.config.samples_gone && it.hasFriendCard() }?.firstFriend(null)

    private var ownState = OwnState(handoff = firstHandoff, entry = !agent.model.value.config.launch_shown)

    // A new account is read again, and the home of the first launch stays up through that.
    private var roomsRead = false

    private val flow = MutableStateFlow(project(agent.model.value, selected.value).with(ownState))
    val uiState: StateFlow<RoomsUiState> = flow.asStateFlow()

    val ui: RoomsUiState get() = flow.value

    fun hasOwnCardIn(room: RoomId?): Boolean = room != null && agent.model.value.me?.content?.room_cards?.containsKey(room.bytes.hex()) == true

    private fun keep(change: OwnState.() -> OwnState) {
        ownState = ownState.change()
        flow.value = ui.with(ownState)
    }

    private val overlayFlow = MutableStateFlow(RoomsOverlayState())
    val overlayState: StateFlow<RoomsOverlayState> = overlayFlow.asStateFlow()

    val invite: InviteState? get() = overlayFlow.value.invite
    val join: JoinState? get() = overlayFlow.value.join
    val reveal: MediaReveal? get() = overlayFlow.value.reveal
    val stickers: StickersOpen? get() = overlayFlow.value.stickers
    val stickersDrawn: Boolean get() = overlayFlow.value.stickersDrawn
    val draft: StickerDraft? get() = overlayFlow.value.draft

    private fun overlay(change: RoomsOverlayState.() -> RoomsOverlayState) = overlayFlow.update(change)

    private val stickerOrders = mutableStateMapOf<Pair<RoomId, AccountId>, List<ByteString>>()

    private data class DraftKey(val room: RoomId, val owner: AccountId, val over: ByteString?)

    private val keptStickers = mutableMapOf<DraftKey, KeptSticker>()

    override fun keptSticker(room: RoomId, owner: AccountId, over: ByteString?): KeptSticker? = keptStickers[DraftKey(room, owner, over)]

    override fun openDraft(draft: StickerDraft) = draft.filmedBy(stillCamera.takeUnless { isSample(draft.room) }).let { overlay { copy(draft = it) } }

    override fun closeSticker(closed: StickerDraft) {
        val key = DraftKey(closed.room, closed.owner, closed.continued?.sticker?.id)
        closed.kept?.let { keptStickers[key] = it } ?: keptStickers.remove(key)
        if (draft === closed) overlay { copy(draft = null) }
    }

    // The person can open another draft while this one still waits, and a refusal must keep its drawing.
    override suspend fun stickDraft(stuck: StickerDraft, sticker: Sticker): Boolean {
        val sent = when (stuck.mechanic) {
            Mechanic.PLAIN -> stick(stuck.room, stuck.owner, sticker)
            Mechanic.EXCHANGE -> askExchange(stuck, sticker)
        }
        val replaced = draft !== stuck
        if (replaced && !sent) stuck.keep()
        if (sent && !replaced && stuck.continued != null) closeStickers()
        if (replaced || sent) closeSticker(stuck)
        return sent
    }

    private suspend fun askExchange(stuck: StickerDraft, question: Sticker): Boolean {
        val shot = stuck.ask.shot ?: return false
        if (isSample(stuck.room)) return false
        // The flying paper shows the own photo, so it hands over only to a note that can draw it.
        val named = question.named()
        return placed(stuck.room, stuck.owner, named.id, shows = { it.exchange?.sender != null }) {
            agent.askExchange(stuck.room, stuck.owner, named, LocalFile(shot.file))
            work.launch { stuck.ask.discard(shot) }
        }
    }

    override fun stickerOrder(room: RoomId, owner: AccountId): List<ByteString> = stickerOrders[room to owner].orEmpty()

    override fun orderStickers(room: RoomId, owner: AccountId, order: List<ByteString>) {
        stickerOrders[room to owner] = order
    }

    private var watching: Job? = null
    private var asked = 0
    private val shown = MutableStateFlow(false)

    init {
        work.launch {
            combine(agent.model, selected, tryOnChoice.input, noRoomHeld, ::project).distinctUntilChanged().collect { flow.value = it.with(ownState) }
        }
        work.launch {
            combine(agent.model, selected, shown, ::friendsOnScreen).distinctUntilChanged().collect(agent::cardsOnScreen)
        }
        work.launch { selectTheReplacementOfAGoneRoom() }
        work.launch { awaitedJoin.linkSheets.drop(1).collect { closeEntries() } }
        work.launch {
            val arrived = agent.model.first { !it.config.samples_gone && it.hasFriendCard() }
            val friend = arrived.firstFriend(selected.value)
            if (friend == null) handoffShown() else keep { copy(handoff = friend) }
            attempt { agent.editConfig { it.copy(samples_gone = true) } }
        }
        work.launch { sampleHome.live(flow.map { it.samples }) }
        work.launch { tryOnChoice.load() }
        work.launch { tileActs.follow() }
        work.launch { tryOnChoice.save { fail(it) } }
        work.launch { reportRefusedExchanges(agent) { fail(it) } }
    }

    // A model with no account lists no rooms without anybody having left them.
    private suspend fun selectTheReplacementOfAGoneRoom() {
        var before = agent.model.value
        agent.model.filter { it.me != null }.collect { now ->
            val pick = selected.value
            val current = before.currentRoom(pick)?.id
            before = now
            if (current != null && (pick == null || pick == current) && now.rooms.none { it.id == current }) {
                selected.value = now.currentRoom(null)?.id
            }
        }
    }

    override fun tryOn(page: Int) = tryOnChoice.pick(page)

    private fun isSample(room: RoomId): Boolean = room == SamplesRoom

    fun personCard(room: RoomId, owner: AccountId): PersonUi? = personCardOf(room, owner, if (isSample(room)) null else roomState(room).ui, sampleHome.cards)

    fun viewingStickers(room: RoomId): AccountId? = overlayFlow.value.viewingStickers(room)

    fun incomingSticker(room: RoomId): NoteInFlight? = overlayFlow.value.incomingSticker(room)

    fun stickerPlace(owner: AccountId): Pair<RoomId, String?>? = stickerPlaceOf(ui, sampleHome.cards, owner)

    val entry: Boolean get() = ui.entry

    override fun entryShown() {
        keep { copy(entry = false) }
        work.launch { attempt { agent.editConfig { it.copy(launch_shown = true) } } }
    }

    override fun handoffShown() {
        keep { copy(handoff = null) }
        sampleHome.forgetStickers()
        media.returnLent()
    }

    override fun setMuted(room: RoomId, muted: Boolean) {
        work.launch {
            attempt { agent.editConfig { it.withMute(room, muted) } }.onFailure { fail(it) { setMuted(room, muted) } }
        }
    }

    override fun rename(name: String) {
        val typed = name.trim().take(NAME_MAX_LENGTH)
        if (typed.isEmpty()) return
        work.launch {
            attempt { agent.rename(typed) }.onFailure { fail(it) }
        }
    }

    // Only while the rooms screen is composed do the cards of the current room count as seen.
    override fun screen(on: Boolean) {
        shown.value = on
    }

    override fun naming(open: Boolean) {
        noRoomHeld.value = open && flow.value.current == null
    }

    override fun select(room: RoomId) {
        selected.value = room
    }

    fun watch(target: MediaTarget, done: (WatchMiss?) -> Unit) {
        watching?.cancel()
        overlay { copy(reveal = null) }
        val post = target.media.bytes.hex()
        watching = work.launch {
            val element = withTimeoutOrNull(WATCH_WAIT) {
                agent.model.mapNotNull { it.postElement(target.room, target.owner, post) }.first()
            } ?: return@launch done(WatchMiss.NOT_IN_MODEL)
            selected.value = target.room
            overlay { copy(reveal = MediaReveal(target.room, target.owner, post, ++asked, element, done)) }
        }
    }

    override fun revealed(shown: MediaReveal, miss: WatchMiss?) {
        if (reveal?.serial != shown.serial) return
        overlay { copy(reveal = null) }
        shown.done(miss)
    }

    fun roomState(room: RoomId): RoomState = roomStates.getOrPut(room) { own(RoomState(agent, room, clock, exchanges)) }.also(RoomState::catchUp)

    override fun leave(room: RoomId) {
        work.launch {
            attempt { confirmed.finish(ConfirmedAct.LeaveRoom, "$room") { agent.leave(room) } }.onFailure { fail(it) }
        }
    }

    override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Boolean {
        if (isSample(room)) return sampleHome.stick(owner, sticker, by = ui.own?.card?.name?.value)
        val named = sticker.named()
        return placed(room, owner, named.id) { agent.stick(room, owner, named) }
    }

    private fun Sticker.named(): Sticker = copy(id = idOr { Random.nextBytes(STICKER_ID_BYTES).toByteString() })

    // The card lists a note once it is queued, while the send returns only with the server's answer.
    private suspend fun placed(room: RoomId, owner: AccountId, id: ByteString, shows: (StickerUi) -> Boolean = { true }, send: suspend () -> Unit): Boolean =
        coroutineScope {
            val listed = async {
                roomState(room).uiState.first { ui ->
                    personCardOf(room, owner, ui, sampleHome.cards)?.stickers.orEmpty().any { it.sticker.id == id && shows(it) }
                }
            }
            val sending = work.async { attempt { send() }.onFailure { fail(it) }.isSuccess }
            select {
                listed.onAwait { true }
                sending.onAwait { sent ->
                    if (sent) withTimeoutOrNull(STUCK_WAIT) { listed.await() }
                    sent
                }
            }.also { listed.cancel() }
        }

    override fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean) {
        if (!isSample(room)) agent.exchangeInFront(room, owner, id, viewfinder)
    }

    override suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: String): Boolean {
        if (isSample(room)) return false
        return work.async { attempt { agent.answerExchange(room, owner, id, LocalFile(file)) }.onFailure { fail(it) }.isSuccess }.await()
    }

    override fun exchangeWithoutCamera() = fail(ClientError.Failed(REASON_NO_CAMERA))

    override suspend fun tear(room: RoomId, card: PersonUi, id: StickerId): Boolean {
        if (isSample(room)) return sampleHome.tear(card.account, id)
        return work.async {
            attempt { if (card.me) agent.peel(room, id) else agent.tear(room, card.account, id) }.onFailure { fail(it) }.isSuccess
        }.await()
    }

    override fun resendSticker(write: PendingWrite) {
        work.launch { attempt { agent.retryPending(write) }.onFailure { fail(it) } }
    }

    override fun discardSticker(write: PendingWrite) {
        work.launch { attempt { agent.cancelPending(write) }.onFailure { fail(it) } }
    }

    override fun openStickers(room: RoomId, owner: AccountId, index: Int, cardBounds: Rect, rowBounds: Rect) {
        overlay { copy(stickers = StickersOpen(room, owner, index, cardBounds, rowBounds), stickersDrawn = false) }
    }

    override fun stickerNotesDrawn() {
        overlay { copy(stickersDrawn = true) }
    }

    override fun closeStickers() {
        overlay { copy(stickers = null, stickersDrawn = false) }
    }

    override fun inviteFriend(roomName: String) {
        makeRoom(roomName) { fail(it) { inviteFriend(roomName) } }
    }

    override fun openNewRoom() = overlay { copy(newRoom = NewRoom()) }

    override fun openJoinByLink(copied: String?) {
        join?.close()
        val asking = own(JoinState(agent))
        copied?.takeIf(::leadsToANewRoom)?.let(asking::enter)
        overlay { copy(join = asking) }
    }

    private fun leadsToANewRoom(text: String): Boolean {
        val invite = inviteLinkOrNull(text) ?: return false
        return agent.model.value.rooms.none { it.id.bytes == invite.group_id }
    }

    private fun closeEntries() {
        val asking = join?.takeIf { it.ui.asksLink }
        asking?.close()
        overlay { copy(newRoom = null, join = join?.takeUnless { it === asking }) }
    }

    override fun createRoom(name: String) {
        val typed = name.trim().take(ROOM_NAME_LIMIT)
        if (typed.isEmpty() || ui.working) return
        overlay { copy(newRoom = newRoom?.copy(failure = null)) }
        makeRoom(typed) {
            if (overlayFlow.value.newRoom == null) fail(it) else overlay { copy(newRoom = newRoom?.copy(failure = it.asClientError())) }
        }
    }

    override fun closeNewRoom() {
        if (!ui.working) overlay { copy(newRoom = null) }
    }

    private fun makeRoom(name: String, failed: (Throwable) -> Unit) {
        if (ui.working) return
        keep { copy(working = true) }
        val linkSheetsWhenAsked = awaitedJoin.linkSheets.value
        work.launch {
            val made = attempt { agent.createRoom(name) }
            keep { copy(working = false) }
            made
                .onSuccess { room ->
                    selected.value = room
                    if (awaitedJoin.linkSheets.value == linkSheetsWhenAsked) {
                        overlay { copy(newRoom = null, invite = own(InviteState(agent, room, inviteShelf))) }
                    }
                }
                .onFailure(failed)
        }
    }

    override fun inviteTo(room: RoomId) {
        invite?.close()
        overlay { copy(invite = own(InviteState(agent, room, inviteShelf))) }
    }

    override fun openLink(text: String) {
        val link = text.trim()
        if (link.isEmpty()) return
        join?.close()
        overlay { copy(join = own(JoinState(agent, link))) }
    }

    override fun cancelJoin(row: JoinRowItem) {
        work.launch { attempt { agent.cancelPending(row.write) }.onFailure { fail(it) } }
    }

    override fun closeInvite() {
        invite?.close()
        overlay { copy(invite = null) }
    }

    override fun closeJoin() {
        join?.ui?.joined?.let { selected.value = it }
        val awaited = join?.awaited
        join?.close()
        overlay { copy(join = null) }
        awaited?.let(awaitedJoin::hold)
    }

    override fun consumed(event: RoomsEvent) {
        keep { copy(events = events - event) }
    }

    private fun fail(error: Throwable, retry: (() -> Unit)? = null) {
        keep { copy(events = events + RoomsEvent.Failed(error.asClientError(), retryOn(error, retry))) }
    }

    private fun AppModel.postElement(room: RoomId, owner: AccountId, post: String): ResolvedElement? {
        val elements = if (owner == me?.account) ownElements(this, room) else cards[room]?.get(owner)?.elements.orEmpty()
        return elements.firstNotNullOfOrNull { (device, byId) ->
            byId.values.firstOrNull { it.id.substringAfter(':') == post }?.let { ResolvedElement(device, it, clock.now(), stale = false) }
        }
    }

    private fun friendsOnScreen(model: AppModel, pick: RoomId?, on: Boolean): Set<CardKey> {
        val room = model.currentRoom(pick)
        if (!on || room == null || room.joining) return emptySet()
        val me = model.me?.account
        val cards = model.cards[room.id].orEmpty()
        return room.members
            .filter { it.account != me && !it.gone && cards[it.account]?.sealed == false }
            .mapTo(HashSet()) { CardKey(room.id, it.account) }
    }

    private fun project(model: AppModel, pick: RoomId?, tried: TryOnInput = TryOnInput(), held: Boolean = false): RoomsUiState {
        val now: Instant = clock.now()
        val me = model.me?.account
        val rooms = model.rooms.map { room ->
            val alone = !room.joining && room.members.none { it.account != me && !it.gone }
            RoomItem(room.id, room.name.value, room.joining, room.updateNeeded, room.canInvite(), alone, model.config.mutes(room.id), room.broken != null)
        }
        val current = model.currentRoom(pick)?.id?.takeUnless { held }
        val own = model.me?.takeIf { it.content.main_card != null }?.let { ownCardUi(model, current ?: RoomId(okio.ByteString.EMPTY), now) }
        val samples = !model.config.samples_gone && !model.hasFriendCard()
        val name = own?.card?.name?.value
        val aloneRoom = (rooms.firstOrNull { it.id == current && it.alone } ?: rooms.firstOrNull { it.alone })?.id
        val tryOnRoom = if (rooms.isEmpty()) RoomId(okio.ByteString.EMPTY) else aloneRoom
        roomsRead = roomsRead || model.roomsLoaded
        return RoomsUiState(
            rooms,
            current,
            own,
            samples = samples,
            renamable = name != null && name == model.config.generated_name,
            roomlessReadings = model.roomlessReadings,
            joins = joinRows(model),
            tryOn = tryOnRoom?.takeIf { samples }?.let { tryOnUi(model, it, tried, now) },
            quick = model.config.quick_actions ?: QuickActions(),
            reading = rooms.isEmpty() && !roomsRead,
        )
    }
}

private fun AppModel.currentRoom(pick: RoomId?): RoomView? {
    val mine = me?.account
    return rooms.firstOrNull { it.id == pick }
        ?: rooms.firstOrNull { !it.joining && it.members.any { member -> member.account != mine && !member.gone } }
        ?: rooms.firstOrNull { it.joining && !it.refused }
        ?: rooms.firstOrNull { it.joining }
        ?: rooms.firstOrNull()
}

private fun AppModel.hasFriendCard(): Boolean {
    val mine = me?.account
    return cards.values.any { byAccount -> byAccount.any { (account, card) -> account != mine && !card.sealed } }
}

// The samples hand their place over only in an own room: a joined one never showed them.
private fun AppModel.firstFriend(pick: RoomId?): AccountId? {
    val mine = me?.account
    val room = currentRoom(pick)?.takeIf { it.inviter == null } ?: return null
    return cards[room.id]?.entries?.firstOrNull { (account, card) -> account != mine && !card.sealed }?.key
}
