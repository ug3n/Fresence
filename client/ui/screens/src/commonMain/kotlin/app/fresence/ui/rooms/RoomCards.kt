package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.media.PostRound
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.ui.layer.placedAs
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.ListGap
import app.fresence.ui.platform.maxLanesOf
import app.fresence.ui.platform.minLaneWidthOf
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.leave_confirm
import app.fresence.ui.resources.room_broken_hint
import app.fresence.ui.resources.roomcards_leave
import app.fresence.ui.resources.roomcards_refused_note
import app.fresence.ui.resources.roomcards_update_banner
import app.fresence.ui.resources.roompage_leave_summary
import app.fresence.ui.resources.roompage_leave_title
import app.fresence.ui.resources.update_now
import app.fresence.ui.room.CardLanes
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.clip.FabDip
import app.fresence.ui.room.landsBelowBar
import app.fresence.ui.room.rememberClearBounds
import app.fresence.ui.rooms.unfold.ListLifting
import app.fresence.ui.rooms.unfold.Unfolding
import app.fresence.ui.rooms.unfold.liftedBy
import app.fresence.ui.rooms.unfold.raisedBy
import app.fresence.ui.rooms.unfold.rememberUnfolding
import app.fresence.uikit.Button
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.DestructiveButton
import app.fresence.uikit.Disclosed
import app.fresence.uikit.Symbol
import app.fresence.uikit.ignoreSecondFinger
import app.fresence.uikit.theme.floatingSurface
import app.fresence.uikit.theme.pageControl
import okio.ByteString
import org.jetbrains.compose.resources.stringResource

internal val CardCorner = 28.dp
internal val CardShape = RoundedCornerShape(CardCorner)
internal val CardPadding = 12.dp
private const val OWN_CARD_KEY = "own"

class ExpandFollow(val scroll: ScrollState, val viewport: () -> Rect, val clearance: Dp, val dip: FabDip? = null, val posts: PostRound = PostRound()) {
    internal val lifting = ListLifting(viewport)
}

@Composable
private fun rememberExpandFollow(cards: List<RoomCardUi>, scroll: ScrollState, clearance: Dp, dip: FabDip?, viewport: () -> Rect): ExpandFollow {
    val posts = remember { PostRound() }
    val latestViewport by rememberUpdatedState(viewport)
    SideEffect { posts.ordered(cards.filterNot { it.isMe }.map { it.account.bytes.hex() }) }
    return remember(scroll, clearance, dip) { ExpandFollow(scroll, { latestViewport() }, clearance, dip, posts) }
}

@Composable
fun RoomCards(
    ui: RoomUiState,
    onUpdate: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    scroll: ScrollState = rememberScrollState(),
    mounted: Int = Int.MAX_VALUE,
    cardsEnter: () -> Boolean = { true },
    hold: HoldMenu? = null,
    reveal: MediaReveal? = null,
    onReveal: (MediaReveal, WatchMiss?) -> Unit = { _, _ -> },
    media: MediaFiles? = null,
    incomingSticker: AccountId? = null,
    onOpenSticker: ((PersonUi, Int, Rect, Rect) -> Unit)? = null,
    viewingStickers: AccountId? = null,
    stickerOrder: (AccountId) -> List<ByteString> = { emptyList() },
    own: OwnCard? = null,
    samples: SamplesPlace? = null,
    handoff: AccountId? = null,
    layout: LayoutClass = LayoutClass.PHONE,
    maxLanes: Int = maxLanesOf(layout),
    fabDip: FabDip? = null,
) {
    val viewport = rememberClearBounds(contentPadding)
    val alone = !ui.joining && ui.cards.all { (it as? PersonUi)?.me == true }
    val ownOpens = alone || (ui.joining && !ui.refused)
    val ownHere = remember(own, alone) { if (alone) own else own?.withoutTryOn() }
    val beside = samples as? SamplesPlace.Beside
    val aside = beside?.samples?.takeIf { alone }.orEmpty()
    val rings = rememberRoomRings(ui, handoff.takeIf { samples?.onArrive != null }) { samples?.onArrive?.invoke() }
    val outside = handoff.takeIf { samples?.onArrive == null }?.bytes?.hex()
    val handedOver = rememberHandedOver(outside)
    val bottomClearance = contentPadding.calculateBottomPadding()
    val follow = rememberExpandFollow(ui.cards, scroll, bottomClearance, fabDip) { viewport.value }
    Column(
        modifier.fillMaxWidth().placedAs(viewport)
            .then(rings.around).ignoreSecondFinger { scroll.isScrollInProgress }.verticalScroll(scroll).landsBelowBar(contentPadding),
    ) {
        Column(Modifier.fillMaxWidth().liftedBy(follow.lifting).padding(contentPadding), verticalArrangement = Arrangement.spacedBy(ListGap)) {
            if (ui.broken) BrokenHint()
            Disclosed(Unit.takeIf { ui.updateNeeded }) { UpdateBanner(onUpdate) }
            Column(Modifier.fillMaxWidth().raisedBy(follow.lifting)) {
                Disclosed(ui.takeIf { ui.refused }) { RefusedCard(it.inviterName, Modifier.padding(bottom = ListGap)) }
                CardLanes(
                    ui.cards.take(mounted).filter { it.account.bytes.hex() != outside } + aside,
                    keyOf = RoomCardUi::laneKey,
                    minLaneWidth = minLaneWidthOf(layout),
                    maxLanes = maxLanes,
                    gap = ListGap, animateMoves = false, modifier = Modifier.raisedBy(follow.lifting),
                    enter = { key -> cardsEnter() && key !in handedOver && aside.none { it.account.bytes.hex() == key } },
                    leave = { key -> cardsEnter() && key !in handedOver },
                    aside = { it.example },
                ) { lane ->
                    @Composable
                    fun LaneCard(unfolding: Unfolding = rememberCardUnfolding(layout, follow)) = CardItem(
                        lane, follow, hold, reveal, onReveal, media, incomingSticker, onOpenSticker, viewingStickers, stickerOrder,
                        lane.launchEntry(own).then(rings.on(lane.account)), own = ownHere, ownOpens = ownOpens, layout = layout, unfolding = unfolding,
                    )
                    if (beside != null && lane.example) {
                        beside.sample(lane, follow)
                    } else {
                        if (lane.isMe) WithUnder(beside, rememberCardUnfolding(layout, follow)) { LaneCard(it) } else LaneCard()
                    }
                }
                Disclosed(ui.takeIf { ui.refused }, gap = ListGap) { LeaveRefused(it.name, onLeave) }
            }
            if (!ui.joining && ui.inviter == null) (samples as? SamplesPlace.Below)?.content?.invoke(follow)
        }
    }
}

private fun RoomCardUi.laneKey(): String = if (isMe) OWN_CARD_KEY else account.bytes.hex()

private fun OwnCard.withoutTryOn() = OwnCard(name, null, arrival, posts)

private fun RoomCardUi.launchEntry(own: OwnCard?): Modifier = Modifier.launchEntry(own?.arrival?.entry.takeIf { isMe }, LaunchEntry.OWN)

private val RoomCardUi.isMe get() = (this as? PersonUi)?.me == true

@Composable
private inline fun WithUnder(beside: SamplesPlace.Beside?, unfolding: Unfolding, card: @Composable (Unfolding) -> Unit) {
    // The lanes lay out this column, not the card in it, and a zIndex orders only siblings.
    Column(Modifier.raisedBy(unfolding)) {
        Box(Modifier.raisedBy(unfolding).onSizeChanged { beside?.run { onCardHeight(room, it.height) } }) { card(unfolding) }
        beside?.under?.invoke()
    }
}

@Composable
private fun rememberCardUnfolding(layout: LayoutClass, follow: ExpandFollow?): Unfolding =
    rememberUnfolding(takesMedia = layout == LayoutClass.DESKTOP, CardShape, CardPadding, follow?.lifting)

@Composable
private fun rememberHandedOver(outside: String?): Set<String> {
    val before = remember { HashSet<String>() }
    SideEffect { outside?.let(before::add) }
    return if (outside == null) before else before + outside
}

@Composable
private fun LeaveRefused(room: String, onLeave: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ListGap)) {
        Text(
            stringResource(Res.string.roomcards_refused_note),
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var confirming by remember { mutableStateOf(false) }
        DestructiveButton(
            icon = "logout",
            label = stringResource(Res.string.roomcards_leave, room),
            onClick = { confirming = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            fill = MaterialTheme.colorScheme.floatingSurface,
        )
        if (confirming) {
            ConfirmDialog(
                title = stringResource(Res.string.roompage_leave_title, room),
                body = stringResource(Res.string.roompage_leave_summary),
                confirm = stringResource(Res.string.leave_confirm),
                onConfirm = onLeave,
                onDismiss = { confirming = false },
            )
        }
    }
}

@Composable
internal fun CardItem(
    lane: RoomCardUi,
    follow: ExpandFollow?,
    hold: HoldMenu?,
    reveal: MediaReveal?,
    onReveal: (MediaReveal, WatchMiss?) -> Unit,
    media: MediaFiles?,
    incomingSticker: AccountId?,
    onOpenSticker: ((PersonUi, Int, Rect, Rect) -> Unit)?,
    viewingStickers: AccountId?,
    stickerOrder: (AccountId) -> List<ByteString>,
    modifier: Modifier = Modifier,
    own: OwnCard? = null,
    ownOpens: Boolean = false,
    onExampleTap: (() -> Unit)? = null,
    layout: LayoutClass = LayoutClass.PHONE,
    unfolding: Unfolding = rememberCardUnfolding(layout, follow),
) {
    SwappingCard(lane, modifier.raisedBy(unfolding)) { card ->
        when (card) {
            is PersonUi -> PersonCard(
                card,
                hold = hold,
                reveal = reveal.takeIf { it?.account == card.account },
                onReveal = onReveal,
                media = media,
                incomingSticker = card.account == incomingSticker,
                onOpenSticker = onOpenSticker?.let { open -> { index, bounds, row -> open(card, index, bounds, row) } },
                showStickers = viewingStickers != card.account,
                stickerOrder = stickerOrder(card.account),
                follow = follow,
                own = own.takeIf { card.me },
                onExampleTap = onExampleTap,
                openAtStart = card.me && ownOpens,
                unfolding = unfolding,
            )
            is SealedUi -> SealedRow(card)
        }
    }
}

@Immutable
sealed interface SamplesPlace {
    // onArrive: set when the first friend already has a row, so their card opens there and not where the samples were.
    val onArrive: (() -> Unit)?

    data class Below(override val onArrive: (() -> Unit)? = null, val content: @Composable (ExpandFollow) -> Unit) : SamplesPlace

    // The samples stand in the lanes the friends will take, so the first friend enters where a sample was and the own card
    // keeps its lane. under stays below the own card.
    data class Beside(
        val samples: List<RoomCardUi>,
        val under: @Composable () -> Unit,
        val onCardHeight: (RoomId?, Int) -> Unit,
        override val onArrive: () -> Unit = {},
        val room: RoomId? = null,
        val sample: @Composable (RoomCardUi, ExpandFollow) -> Unit,
    ) : SamplesPlace
}

// The pages of the neighbour rooms are laid out too, so every page says which room its own card height belongs to.
internal fun SamplesPlace.onPage(room: RoomId): SamplesPlace = if (this is SamplesPlace.Beside) copy(room = room) else this

@Composable
internal fun BrokenHint(modifier: Modifier = Modifier) {
    Text(
        stringResource(Res.string.room_broken_hint),
        modifier.padding(horizontal = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
fun UpdateBanner(onUpdate: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.pageControl) {
        Row(
            Modifier.padding(start = 20.dp, top = CardPadding, end = CardPadding, bottom = CardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Symbol("system_update", size = 24.dp, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                stringResource(Res.string.roomcards_update_banner),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Button(onClick = onUpdate, modifier = Modifier.heightIn(min = 40.dp), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.update_now))
            }
        }
    }
}
