package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import app.fresence.model.AccountId
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerId
import app.fresence.model.idOr
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.sticker.Continued
import app.fresence.ui.room.sticker.KeptSticker
import app.fresence.ui.room.sticker.StickBack
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.hasDrawingRoom
import app.fresence.ui.room.sticker.paperKinds
import fresence.content.v1.Sticker
import fresence.content.v1.StickerShape
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

private val STUCK_WAIT = 2.seconds

internal fun stickBackOn(
    open: StickersOpen,
    draft: StickerDraft?,
    hold: HoldMenu,
    stickers: StickerActions,
    inPlace: Boolean = false,
    card: (AccountId) -> PersonUi?,
): StickBack? {
    if (card(open.owner)?.me != true) return null
    fun authorOf(note: StickerUi): PersonUi? = note.author?.takeIf { !note.mine }?.let(card)
    return StickBack(
        taken = draft?.continued != null,
        offered = { note -> authorOf(note).let { it != null && it.stickers.size < STICKERS_PER_ROOM } && note.sticker.hasDrawingRoom() },
        onOpen = { note, from, tilt ->
            authorOf(note)?.let { friend ->
                val name = note.by ?: friend.card.name.value
                stickers.openDraft(
                    StickerDraft(
                        open.room,
                        friend.account,
                        name,
                        card = hold.onScreen(friend.account),
                        stack = friend.stickers.size,
                        continued = Continued(name, note.sticker, from, tilt),
                        inPlace = inPlace,
                        kept = stickers.keptSticker(open.room, friend.account, over = note.sticker.id),
                    ),
                )
            }
        },
    )
}

internal fun personCardOf(room: RoomId, owner: AccountId, roomUi: RoomUiState?, samples: List<RoomCardUi>): PersonUi? {
    val cards = if (room == SamplesRoom) samples else roomUi?.cards.orEmpty()
    return cards.filterIsInstance<PersonUi>().firstOrNull { it.account == owner }
}

internal fun stickerPlaceOf(ui: RoomsUiState, samples: List<RoomCardUi>, owner: AccountId): Pair<RoomId, String?>? {
    if (ui.samples && samples.filterIsInstance<PersonUi>().any { it.account == owner }) return SamplesRoom to null
    val room = ui.rooms.firstOrNull { it.id == ui.current } ?: return null
    return room.id to room.name.ifBlank { null }
}

internal fun StickerActions.openFreshSticker(
    room: RoomId,
    friend: HoldTarget.Friend,
    roomName: String?,
    card: LayoutCoordinates?,
    inPlace: Boolean,
    shapes: List<StickerShape>,
) = openDraft(
    StickerDraft(
        room,
        friend.account,
        friend.name,
        card,
        roomName,
        friend.stickers,
        inPlace = inPlace,
        kept = keptSticker(room, friend.account),
    ).dealPaper(paperKinds(shapes)),
)

internal fun Sticker.named(): Sticker = copy(id = idOr { Random.nextBytes(STICKER_ID_BYTES).toByteString() })

// The card lists a note once it is queued, while the send returns only with the server's answer.
internal suspend fun sentOrListed(sending: Deferred<Boolean>, listed: suspend () -> Unit): Boolean = coroutineScope {
    val shown = async { listed() }
    select {
        shown.onAwait { true }
        sending.onAwait { sent ->
            if (sent) withTimeoutOrNull(STUCK_WAIT) { shown.await() }
            sent
        }
    }.also { shown.cancel() }
}

interface StickerActions {
    fun openStickers(room: RoomId, owner: AccountId, index: Int, cardBounds: Rect, rowBounds: Rect)
    fun stickerNotesDrawn()
    fun closeStickers()
    fun openDraft(draft: StickerDraft)
    fun closeSticker(closed: StickerDraft)
    fun keptSticker(room: RoomId, owner: AccountId, over: ByteString? = null): KeptSticker?
    fun stickerOrder(room: RoomId, owner: AccountId): List<ByteString>
    fun orderStickers(room: RoomId, owner: AccountId, order: List<ByteString>)
    suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Boolean
    suspend fun stickDraft(stuck: StickerDraft, sticker: Sticker): Boolean
    fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean)
    suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: String): Boolean
    fun exchangeWithoutCamera()
    suspend fun tear(room: RoomId, card: PersonUi, id: StickerId): Boolean
    fun resendSticker(write: PendingWrite)
    fun discardSticker(write: PendingWrite)
}
