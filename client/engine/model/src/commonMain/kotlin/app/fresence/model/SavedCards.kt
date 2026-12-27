package app.fresence.model

import app.fresence.model.scene.TILE_PREFIX
import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.protocol.SAVED_CARD_MAX_BYTES
import app.fresence.protocol.SAVED_CARD_NAME_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_TILES_MAX
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import kotlin.time.Instant

val Layout.customTiles: Set<String>
    get() = (row + detail).mapNotNull { it.scene?.ref?.element }.filter { it.startsWith(TILE_PREFIX) }.map { it.removePrefix(TILE_PREFIX) }.toSet()

private fun Layout.unnamed() = Layout(row = row.map { it.copy(id = "") }, detail = detail.map { it.copy(id = "") })

/** The same tiles in the same places; the ids of the places differ in every copy of a layout. */
fun Layout.looksLike(other: Layout): Boolean = unnamed() == other.unnamed()

/** The id of the saved card that shows what `layout` shows. */
fun AccountContent.savedAs(layout: Layout): String? = saved_cards.entries.firstOrNull { it.value.layout?.looksLike(layout) == true }?.key

/** What a card on show is saved as when it is in no saved card yet. */
data class KeptCard(val id: String, val name: String)

/** The account's tiles before a saved card came on show, for [takingBack]. */
class ReplacedTiles internal constructor(internal val before: Map<String, TileProgram>, internal val brought: Set<String>)

fun AccountContent.replacedBy(card: String) = ReplacedTiles(tiles, saved_cards[card]?.tiles?.keys.orEmpty())

/**
 * Saves the layout on show when no saved card looks like it, and puts the programs of `card` among the account's tiles.
 * Tiles that a saved card holds and no other card shows make room for them.
 */
fun AccountContent.bringing(card: String, shown: Layout, kept: KeptCard, now: Instant): AccountContent {
    if (card !in saved_cards) return this
    val same = savedAs(shown)
    val keeping = when {
        shown.row.isEmpty() && shown.detail.isEmpty() -> this
        same != null -> withSettingsIn(same)
        else -> keeping(kept, shown, now)
    }
    val held = keeping.saved_cards.values.flatMap { it.tiles.keys }.toSet()
    val beside = shownBeside(shown)
    return keeping.copy(tiles = keeping.tiles.filterKeys { it !in held || it in beside } + keeping.saved_cards.getValue(card).tiles)
}

private fun AccountContent.keeping(kept: KeptCard, shown: Layout, now: Instant): AccountContent {
    val card = SavedCard(
        name = kept.name.take(SAVED_CARD_NAME_MAX_CHARS),
        layout = shown,
        tiles = tiles.filterKeys { it in shown.customTiles },
        made_at = now.toWire(),
    )
    return copy(saved_cards = saved_cards + (kept.id to card))
}

/** What the user set on the tiles while the card was on show goes with it, unless the agent has changed the program since. */
private fun AccountContent.withSettingsIn(card: String): AccountContent {
    val saved = saved_cards.getValue(card)
    val set = saved.tiles.mapValues { (tile, program) -> tiles[tile]?.takeIf { it.code == program.code && it.source == program.source } ?: program }
    return copy(saved_cards = saved_cards + (card to saved.copy(tiles = set)))
}

/** The custom tiles on the cards of the account but one that shows `replaced`. */
private fun AccountContent.shownBeside(replaced: Layout): Set<String> {
    val layouts = (listOfNotNull(main_card) + room_cards.values).mapNotNull(Card::layout)
    val at = layouts.indexOfFirst { it.looksLike(replaced) }
    return layouts.filterIndexed { index, _ -> index != at }.flatMap { it.customTiles }.toSet()
}

fun AccountContent.takingBack(replaced: ReplacedTiles): AccountContent =
    copy(tiles = tiles.filterKeys { it !in replaced.brought || it in replaced.before } + replaced.before)

fun AccountContent.withCardRenamed(card: String, name: String): AccountContent {
    val saved = saved_cards[card] ?: return this
    return copy(saved_cards = saved_cards + (card to saved.copy(name = name.trim().take(SAVED_CARD_NAME_MAX_CHARS))))
}

/** With the card go the request for its change and what its tiles remember, unless a tile is held elsewhere. */
fun AccountContent.withoutSavedCard(card: String): AccountContent {
    val left = saved_cards - card
    val forgotten = saved_cards[card]?.tiles?.keys.orEmpty() - tiles.keys - left.values.flatMap { it.tiles.keys }.toSet()
    return copy(saved_cards = left, tile_wishes = tile_wishes - card, tile_states = tile_states - forgotten)
}

internal fun savedCardRefusal(before: AccountContent, after: AccountContent): String? {
    val changed = after.saved_cards.filter { (id, card) -> before.saved_cards[id] != card }.values
    return when {
        changed.any { it.isTooLarge() } -> "card_too_large"
        after.saved_cards.size > SAVED_CARDS_MAX && after.saved_cards.keys.any { it !in before.saved_cards } -> "cards_full"
        else -> null
    }
}

private fun SavedCard.isTooLarge() = tiles.size > SAVED_CARD_TILES_MAX || name.length > SAVED_CARD_NAME_MAX_CHARS ||
    plan.length > SAVED_CARD_PLAN_MAX_CHARS || SavedCard.ADAPTER.encodedSize(this) > SAVED_CARD_MAX_BYTES
