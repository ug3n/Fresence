package app.fresence.ui.editor.sets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.AccountContent
import app.fresence.model.BroughtCard
import app.fresence.model.KeptCard
import app.fresence.model.bringing
import app.fresence.model.customTiles
import app.fresence.model.looksLike
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.withProgramRef
import app.fresence.model.storedTiles
import app.fresence.model.takingBack
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.elements
import app.fresence.ui.editor.slot
import app.fresence.ui.editor.withSlot
import fresence.content.v1.Card
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.time.Instant

/** What the edit that writes a card does to the rest of the account. */
internal interface AccountChange {
    /** Puts an earlier card back, whose tiles with problems stay held back like any other. */
    val takesBack: Boolean get() = false

    fun on(content: AccountContent, slot: Card?): Changed

    fun written(first: Changed) = Unit
}

/** `slot` is the card to write; `back` undoes the change in the account, given the cards as the undo leaves them. */
internal class Changed(
    val content: AccountContent,
    val slot: Card?,
    val back: (content: AccountContent, left: AccountContent) -> AccountContent = { content, _ -> content },
    val names: Map<String, String> = emptyMap(),
)

internal class AccountChanges(private val changes: List<AccountChange>) {
    // The account runs one edit again over older content, whose tiles are not the ones to take back.
    private var first: List<Changed>? = null

    fun on(content: AccountContent, slot: Card?): Changed {
        val ran = changes.runningFold(Changed(content, slot)) { before, change -> change.on(before.content, before.slot) }
        if (first == null) first = ran.drop(1)
        return ran.last()
    }

    fun written() = changes.zip(first.orEmpty()).forEach { (change, done) -> change.written(done) }
}

/** What the editor shows in a scope; `edited` is false while it is the card the account holds. */
internal class ShownCard(val layout: Layout?, val edited: Boolean)

internal sealed interface SetToShow {
    class Saved(val card: String) : SetToShow

    class Ready(val layout: Layout) : SetToShow
}

/** `set` put on show in `scope`. */
internal class CardUse(
    private val set: SetToShow,
    private val readySets: List<Layout>,
    private val scope: EditorScope,
    private val shown: ShownCard,
    private val kept: KeptCard,
    private val now: Instant,
    private val bind: (element: String) -> ByteString,
) : AccountChange {
    var planned = Layout()
        private set
    private var written by mutableStateOf<Changed?>(null)

    val inAccount: Boolean get() = written != null

    fun asWritten(layout: Layout): Layout = layout.renamed(written?.names.orEmpty())

    fun takesBackTiles(content: AccountContent, card: Card?): Boolean =
        written?.let { it.back(content, content.withSlot(scope, card)).storedTiles != content.storedTiles } ?: true

    fun plan(content: AccountContent): BroughtCard = bring(content).also { planned = it.layout }

    private fun bring(content: AccountContent): BroughtCard {
        val onShow = if (shown.edited) shown.layout else content.slot(scope)?.layout
        val room = (scope as? EditorScope.Room)?.room
        return when (set) {
            is SetToShow.Saved -> content.bringing(set.card, room, onShow, kept, now, readySets, bind)
            is SetToShow.Ready -> content.bringing(set.layout, room, onShow, kept, now, readySets, bind)
        }
    }

    override fun on(content: AccountContent, slot: Card?): Changed {
        val card = (set as? SetToShow.Saved)?.card
        val saved = card?.let { content.saved_cards[it] ?: return Changed(content, slot) }
        val brought = bring(content)
        val room = (scope as? EditorScope.Room)?.room
        val names = names(brought.layout)
        val used = brought.content.saved_cards[card]?.used
        return Changed(
            brought.content,
            slot?.copy(layout = slot.layout?.renamed(names)),
            { current, left ->
                val back = current.takingBack(brought.replaced, room, left)
                if (card == null || back.saved_cards[card]?.used != used) back else back.withUsed(card, saved?.used)
            },
            names,
        )
    }

    override fun written(first: Changed) {
        written = first
    }

    /** A tile may come in under another id than planned, when a card of another device has shown it since. */
    private fun names(brought: Layout): Map<String, String> = planned.elements().zip(brought.elements()).filter { (from, to) -> from != to }.toMap()

    fun takenBack(withoutRemoved: (AccountContent) -> AccountContent) = object : AccountChange {
        override val takesBack = true

        override fun on(content: AccountContent, slot: Card?): Changed {
            val back = written?.back?.invoke(content, content.withSlot(scope, slot))
            return Changed(back?.let(withoutRemoved) ?: content, slot)
        }
    }
}

/** An earlier card put back with nothing else to undo. */
internal object EarlierCard : AccountChange {
    override val takesBack = true

    override fun on(content: AccountContent, slot: Card?) = Changed(content, slot)
}

private fun Layout.renamed(names: Map<String, String>): Layout {
    fun Widget.renamed() = withProgramRef { ref -> names[ref.element]?.let { ref.copy(element = it) } ?: ref }
    return if (names.isEmpty()) this else copy(row = row.map(Widget::renamed), detail = detail.map(Widget::renamed))
}

internal sealed interface SetUse {
    val pending: Boolean
    val tilesInAccount: Set<String>

    class Changed(val use: CardUse) : SetUse {
        override val pending get() = !use.inAccount
        override val tilesInAccount get() = if (use.inAccount) use.planned.customTiles else emptySet()
    }

    class AlreadyShown(val layout: Layout) : SetUse {
        override val pending get() = false
        override val tilesInAccount get() = layout.customTiles
    }
}

internal fun Layout.showsSameTiles(other: Layout): Boolean = looksLike(other) && customTiles == other.customTiles

internal fun BroughtCard.keepsTilesAndSets(before: AccountContent): Boolean =
    content.storedTiles == before.storedTiles && content.saved_cards.keys == before.saved_cards.keys

private fun AccountContent.withUsed(card: String, used: Layout?): AccountContent {
    val saved = saved_cards[card] ?: return this
    return copy(saved_cards = saved_cards + (card to saved.copy(used = used)))
}

/** The shell line of a tile that came with a set or waits in an agent's call, for the user of this computer to allow. */
data class LineApproval(val tile: String, val line: String, val forAgent: Boolean = false)

private val Handhelds = setOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET)

/** The device a tile reads once the one it was made for has left the account: a custom tile needs the computer with the agent. */
internal fun AccountContent.readerFor(element: String, here: ByteString): ByteString {
    val handheld = devices.any { it.device_id == here && it.kind in Handhelds }
    return tile_agent?.device?.takeIf { handheld && element.startsWith(TILE_PREFIX) && it.size > 0 } ?: here
}
