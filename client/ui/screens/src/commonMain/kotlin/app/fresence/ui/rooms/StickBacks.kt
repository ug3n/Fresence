package app.fresence.ui.rooms

import app.fresence.model.AccountId
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.sticker.Continued
import app.fresence.ui.room.sticker.StickBack
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.hasDrawingRoom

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
