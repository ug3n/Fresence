package app.fresence.ui.room

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.AccountId
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.room.sticker.warmStickerEditorStrings
import app.fresence.ui.status.StatusState
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleValue
import fresence.local.v1.QuickActions
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

sealed interface HoldItem {
    data object Show : HoldItem
    data class Hide(val choice: IncognitoChoice) : HoldItem
    data object Note : HoldHandle
    data object HideOptions : HoldItem
    data object EditCard : HoldItem
    data object ChangePhoto : HoldHandle
    data object Rename : HoldHandle
    data object Sticker : HoldItem
}

// Sits on the card's header, and shows only where the card does.
sealed interface HoldHandle : HoldItem

enum class HoldStep { MAIN, HIDE, NOTE }

sealed interface HoldTarget {
    val growsCard: Boolean

    data object Own : HoldTarget {
        override val growsCard get() = true
    }

    data class Friend(val account: AccountId, val name: String, val stickers: Int = 0) : HoldTarget {
        override val growsCard get() = false
        val full: Boolean get() = stickers >= STICKERS_PER_ROOM
    }
}

internal class StickerRefusal(val account: AccountId)

private sealed interface Reopening {
    data class Waiting(val target: String, val step: HoldStep) : Reopening

    data object Done : Reopening
}

private val HoldTarget.savedId: String get() = (this as? HoldTarget.Friend)?.account?.bytes?.hex().orEmpty()

private const val REVEALED = 0.99f

// The card stays after a close so that it folds its own slot away.
private data class Holding(
    val card: HeldCard? = null,
    val target: HoldTarget = HoldTarget.Own,
    val step: HoldStep = HoldStep.MAIN,
    val open: Boolean = false,
    val pressAt: Offset? = null,
    val floats: Boolean = false,
    val preparing: HoldTarget? = null,
)

@Stable
class HoldMenu(quickActions: () -> QuickActions = { QuickActions() }) {
    internal val quick: QuickActions by derivedStateOf(quickActions)
    private var reopening: Reopening? by mutableStateOf(null)
    internal val reopened: Boolean get() = reopening == Reopening.Done
    internal val restoring: Boolean get() = reopening is Reopening.Waiting
    private val presses = mutableStateListOf<HoldPress>()
    val holding: Boolean by derivedStateOf { presses.isNotEmpty() }
    internal val chargingTarget: HoldTarget? by derivedStateOf { presses.lastOrNull { it.charging != null }?.charging }
    internal val preparing: Boolean get() = session.preparing != null && !open
    internal val shownTarget: HoldTarget get() = if (open) target else session.preparing ?: target
    private var session by mutableStateOf(Holding())
    val open: Boolean get() = session.open
    val target: HoldTarget get() = session.target
    var step: HoldStep
        get() = session.step
        set(value) {
            session = session.copy(step = value)
        }
    internal val holder: HeldCard? get() = session.card
    internal val pressAt: Offset? get() = session.pressAt

    // Answered once per opening, for the card and the footer both.
    internal val floats: Boolean get() = session.floats
    internal var motion: SettleValue? by mutableStateOf(null)
    internal val reveal: Float get() = if (reopened) 1f else motion?.value?.coerceIn(0f, 1f) ?: 0f
    internal var footerHeight by mutableIntStateOf(0)
    internal var opens = 0
        private set
    var hovered: HoldItem? by mutableStateOf(null)
        internal set
    internal var card: LayoutCoordinates? = null
    internal var cardBounds by mutableStateOf(Rect.Zero)

    // Unclipped, unlike the bounds, which stay the same while a card taller than the list scrolls.
    internal var cardOrigin by mutableStateOf(Offset.Zero)
    private var recreated: HeldCard? = null
    internal val targets = mutableMapOf<HoldItem, LayoutCoordinates>()
    internal var onPick: (HoldItem) -> Unit = {}
    internal var pointerHover by mutableStateOf(false)
    private var onSticker: (HoldTarget.Friend) -> Unit = {}
    private var onFull: () -> Unit = {}
    internal var refusal by mutableStateOf<StickerRefusal?>(null)
        private set

    internal fun holds(held: HeldCard): Boolean = open && holder === held

    fun show(step: HoldStep = HoldStep.MAIN, at: Offset? = null) {
        reopening = null
        opens++
        session = session.copy(step = step, open = true, pressAt = at, floats = !target.growsCard || at != null && session.floats)
    }

    internal inner class HoldPress(private val held: HeldCard) {
        var charging: HoldTarget? by mutableStateOf(null)
            private set
        private var prepared: HoldTarget? = null

        fun charge(prepare: Boolean) {
            charging = held.target
            if (open || !prepare || motion?.running == true || held.target is HoldTarget.Friend) return
            prepare(held, HoldStep.MAIN)
            prepared = held.target
        }

        fun end(): Boolean {
            presses.remove(this)
            unprepare(prepared)
            return charging != null && chargingTarget == null
        }
    }

    internal fun pressDown(held: HeldCard) = HoldPress(held).also(presses::add)

    // The footer is composed unseen, so the card knows its height in the first frame of the menu.
    private fun prepare(held: HeldCard, step: HoldStep) {
        session = session.copy(step = step, floats = !held.target.growsCard, preparing = held.target)
        hold(held)
    }

    private fun unprepare(target: HoldTarget?) {
        if (session.preparing == target) session = session.copy(preparing = null)
    }

    internal fun showAt(held: HeldCard, at: Offset?, step: HoldStep = HoldStep.MAIN) {
        // A card still turned keeps the answer it opened with, or its slot would jump.
        val floats = if (held === holder && reveal > 0f) session.floats else !held.target.growsCard || at != null && held.slotIsFarBelow(at)
        hold(held)
        session = session.copy(target = held.target, floats = floats)
        show(step, at)
    }

    internal fun placed(held: HeldCard, coordinates: LayoutCoordinates) {
        held.coordinates = coordinates
        if (recreated == null && (reopening as? Reopening.Waiting)?.target == held.target.savedId) recreated = held
        val shows = holder ?: if (restoring) recreated else held
        if (shows === held) place(coordinates, held)
    }

    internal fun left(held: HeldCard) {
        if (holder !== held) return
        dismiss()
        session = session.copy(card = null)
    }

    private fun hold(held: HeldCard) {
        if (!open) held.anchored(HoldAnchor.LINE, Rect.Zero)
        session = session.copy(card = held)
        held.coordinates?.let { place(it, held) }
    }

    internal suspend fun keepHeldInView() {
        val held = holder?.takeIf { open && target.growsCard } ?: return
        snapshotFlow { reveal >= REVEALED && footerHeight > 0 }.first { it }
        awaitDrawn()
        held.bringClearIntoView()
    }

    internal suspend fun reopen() {
        val waiting = reopening as? Reopening.Waiting ?: return
        var prepared: HoldTarget? = null
        try {
            awaitDrawn(frames = 2)
            val held = recreated?.takeIf { reopening == waiting } ?: return
            prepare(held, waiting.step)
            prepared = held.target
            awaitDrawn()
            held.bringClearIntoView(grown = if (held.target.growsCard) footerHeight + held.slotGap else 0f)
            awaitDrawn()
            val inView = held.coordinates?.takeIf { it.isAttached }?.boundsInRoot()?.isEmpty == false
            if (inView && reopening == waiting) openAtRest(held, waiting)
        } finally {
            unprepare(prepared)
            if (reopening == waiting) reopening = null
        }
    }

    private fun openAtRest(held: HeldCard, waiting: Reopening.Waiting) {
        reopening = Reopening.Done
        session = session.copy(target = held.target, step = waiting.step, open = true)
    }

    private fun place(coordinates: LayoutCoordinates, held: HeldCard) {
        card = coordinates
        cardBounds = coordinates.boundsInRoot()
        cardOrigin = coordinates.positionInRoot()
    }

    internal fun opensOn(target: HoldTarget) = !pointerHover || target is HoldTarget.Own

    internal fun writeSticker(friend: HoldTarget.Friend, coordinates: LayoutCoordinates) {
        if (friend.full) {
            refusal = StickerRefusal(friend.account)
            onFull()
            return
        }
        card = coordinates
        cardBounds = coordinates.boundsInRoot()
        onSticker(friend)
    }

    internal fun stickerEntry(onFull: () -> Unit = {}, onSticker: (HoldTarget.Friend) -> Unit) {
        this.onSticker = onSticker
        this.onFull = onFull
    }

    internal fun held(card: HeldCard, at: Offset?) {
        when (val target = card.target) {
            is HoldTarget.Friend -> card.coordinates?.let { writeSticker(target, it) }
            HoldTarget.Own -> showAt(card, at)
        }
    }

    fun dismiss() {
        reopening = null
        session = session.copy(open = false)
        hovered = null
    }

    internal fun back(hidden: Boolean) {
        when {
            step == HoldStep.NOTE && !hidden -> step = HoldStep.HIDE
            step != HoldStep.MAIN -> step = HoldStep.MAIN
            else -> dismiss()
        }
    }

    internal fun pick(item: HoldItem) {
        if (!open) return
        when (item) {
            HoldItem.Note -> step = HoldStep.NOTE
            HoldItem.HideOptions -> step = HoldStep.HIDE
            else -> {
                onPick(item)
                dismiss()
            }
        }
    }

    internal fun itemUnder(point: Offset): HoldItem? {
        val at = card?.takeIf { it.isAttached }?.localToRoot(point) ?: return null
        val onCard = cardBounds.contains(at)
        return targets.entries.firstOrNull { (item, target) ->
            (onCard || item !is HoldHandle) && target.isAttached && at in target.boundsInRoot()
        }?.key
    }

    internal companion object {
        fun saver(quickActions: () -> QuickActions = { QuickActions() }) = listSaver<HoldMenu, String>(
            save = { menu ->
                val saved = menu.reopening as? Reopening.Waiting
                    ?: Reopening.Waiting(menu.target.savedId, menu.step).takeIf { menu.open }
                saved?.let { listOf(it.target, it.step.name) }.orEmpty()
            },
            restore = { (target, step) -> HoldMenu(quickActions).apply { reopening = Reopening.Waiting(target, HoldStep.valueOf(step)) } },
        )
    }
}

@Composable
internal fun rememberHoldMenu(quickActions: QuickActions): HoldMenu {
    val quick = rememberUpdatedState(quickActions)
    return rememberSaveable(saver = HoldMenu.saver(quick::value)) { HoldMenu(quick::value) }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxScope.HoldMenuOverlay(
    menu: HoldMenu,
    state: StatusState,
    onSticker: (HoldTarget.Friend) -> Unit = {},
    warmup: suspend () -> Unit = ::warmHoldMenuStrings,
    dims: Boolean = true,
    hover: Boolean = false,
    onChangePhoto: () -> Unit = {},
    onRename: () -> Unit = {},
    onFull: () -> Unit = {},
    onEditCard: () -> Unit,
) {
    val haptics = rememberHaptics()
    val ui = lastWhile(state.ui.collectAsStateWithLifecycle().value, menu.open)
    val motion = rememberSettle(0f, Motion.page(Motion.RestFraction))
    var note by rememberSaveable(menu.opens) { mutableStateOf(ui.hidden?.note.orEmpty()) }
    SideEffect {
        menu.motion = motion
        menu.pointerHover = hover
        menu.stickerEntry(
            onFull = {
                haptics.play(Haptic.DROP_REFUSED)
                onFull()
            },
            onSticker = onSticker,
        )
        val actions = HoldActions(onSticker, onEditCard, onChangePhoto, onRename)
        menu.onPick = { item -> pickHoldItem(menu, state, item, note, actions) { haptics.play(it) } }
    }
    val currentWarmup by rememberUpdatedState(warmup)
    BackHandler(menu.open) { menu.back(ui.hidden != null) }
    LaunchedEffect(menu) {
        snapshotFlow { menu.open || menu.preparing || menu.chargingTarget is HoldTarget.Friend }.filter { it }.collect { currentWarmup() }
    }
    LaunchedEffect(menu) { menu.reopen() }
    LaunchedEffect(menu, menu.holder.takeIf { menu.open }) { menu.keepHeldInView() }
    HoldMenuFrame(remember(menu, motion) { HeldFrame(menu, motion) }, dims) { steps ->
        Footer {
            val friend = menu.shownTarget as? HoldTarget.Friend
            steps.AnimatedContent(transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using FooterSizes }) { step ->
                FooterStep(endFirst = step == HoldStep.NOTE) {
                    HoldFooter(StepMenu(menu, live = step == steps.targetState), ui, friend, step, note, { note = it }) {
                        if (ui.hidden != null) state.setNote(note)
                        menu.dismiss()
                    }
                }
            }
        }
        HoldHandles(menu, ui, steps)
    }
}

private suspend fun warmHoldMenuStrings() {
    warmEditorStrings()
    warmStickerEditorStrings()
}

private class HoldActions(val onSticker: (HoldTarget.Friend) -> Unit, val onEditCard: () -> Unit, val onChangePhoto: () -> Unit, val onRename: () -> Unit)

private fun pickHoldItem(menu: HoldMenu, state: StatusState, item: HoldItem, note: String, actions: HoldActions, play: (Haptic) -> Unit) {
    when (item) {
        HoldItem.Show -> {
            play(Haptic.INCOGNITO_OFF)
            state.show()
        }
        is HoldItem.Hide -> {
            play(Haptic.INCOGNITO_ON)
            state.hide(item.choice, note)
        }
        HoldItem.EditCard -> {
            play(Haptic.MENU_PICKED)
            actions.onEditCard()
        }
        HoldItem.ChangePhoto -> {
            play(Haptic.MENU_PICKED)
            actions.onChangePhoto()
        }
        HoldItem.Rename -> {
            play(Haptic.MENU_PICKED)
            actions.onRename()
        }
        HoldItem.Sticker -> (menu.target as? HoldTarget.Friend)?.takeIf { !it.full }?.let {
            play(Haptic.MENU_PICKED)
            actions.onSticker(it)
        }
        HoldItem.Note, HoldItem.HideOptions -> Unit
    }
}

// The footer's animateContentSize owns the size; the swap only fades, unclipped so the old step fades inside the resizing footer.
private val FooterSizes = SizeTransform(clip = false) { _, _ -> snap() }
