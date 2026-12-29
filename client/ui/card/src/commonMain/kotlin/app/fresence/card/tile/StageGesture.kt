package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import app.fresence.card.media.PINCH_CLOSES
import app.fresence.card.media.PINCH_OPENS
import app.fresence.card.sky.at
import app.fresence.uikit.theme.rubber
import kotlin.math.abs
import kotlin.math.sign

// The pager judges a slow release by the drag it tracked itself, and it never sees the stage's swipe, so a swipe past the
// commit distance is handed to it as a fling. SwipeFling is the pager's own fling threshold (MinFlingVelocityDp).
internal fun committedFling(velocity: Float, travel: Float, commits: Float, fling: Float): Float =
    if (abs(travel) > commits && abs(velocity) < fling) fling * travel.sign else velocity

internal enum class StageGesture { TAP, SWIPE, DISMISS, PINCH, PAN, PASS }

internal fun stageGestureAfter(travel: Offset, slop: Float, zoomed: Boolean, paged: Boolean, dismissible: Boolean): StageGesture = when {
    travel.getDistance() <= slop -> StageGesture.TAP
    zoomed -> StageGesture.PAN
    abs(travel.x) > abs(travel.y) && paged -> StageGesture.SWIPE
    dismissible && abs(travel.y) > abs(travel.x) -> StageGesture.DISMISS
    else -> StageGesture.PASS
}

internal fun Offset.slopShare(slop: Float): Offset = this * (slop / getDistance())

internal data class StageConfig(
    val slop: Float,
    val reach: Float,
    val swipeCommits: Float,
    val swipeFling: Float,
    val doubleTapMin: Long,
    val doubleTapTimeout: Long,
    val fullscreen: Boolean,
    val hasZoom: Boolean,
    val hasDismiss: Boolean,
)

internal data class TapMemory(val at: Long = Long.MIN_VALUE, val where: Offset = Offset.Zero)

internal class StageFinger(val position: Offset, val pressed: Boolean, val at: Long)

internal class StageFacts(val pressed: Int, val span: Float, val finger: StageFinger?, val zoomed: Boolean, val paged: Boolean)

internal class StageEnd(
    val outsideRim: () -> Boolean,
    val photo: () -> Boolean,
    val scale: () -> Float,
    val pastReach: (speed: Offset) -> Boolean,
    val velocity: () -> Velocity,
)

internal sealed interface StageInput {
    class Move(val facts: StageFacts) : StageInput
    data object Held : StageInput
    class Scaled(val scale: Float) : StageInput
    class PannedPastEdge(val dx: Float) : StageInput
    class End(val end: StageEnd) : StageInput
    data object Cancel : StageInput
}

internal sealed interface StageEffect {
    data object CancelHold : StageEffect
    data object ConsumeFinger : StageEffect
    data object ConsumeAll : StageEffect
    data object Sample : StageEffect
    class Transform(val withZoom: Boolean, val handsOver: Boolean = false, val panX: Float? = null) : StageEffect
    class Pause(val paused: Boolean) : StageEffect
    class Release(val velocity: Float, val turnsBack: Boolean = false) : StageEffect
    data object ResetArmed : StageEffect
    data object OpenFullscreen : StageEffect
    data object CloseFullscreen : StageEffect
    data object Grab : StageEffect
    class SwipeBy(val dx: Float) : StageEffect
    class Follow(val pulled: Offset) : StageEffect
    data object ReleaseZoom : StageEffect
    data object GrabZoom : StageEffect
    data object SettleHome : StageEffect
    data object Close : StageEffect
    data object Tap : StageEffect
    class DoubleTap(val at: Offset) : StageEffect
    class DragAway(val speed: Offset) : StageEffect
    class SettleDismiss(val speed: Offset) : StageEffect
}

internal class Reduced(val touch: StageTouch, val effects: List<StageEffect>)

internal data class StageTouch(
    val config: StageConfig,
    val started: Offset,
    val downAt: Long,
    val memory: TapMemory,
    val holding: Boolean,
    val pinchCloses: Boolean,
    val gesture: StageGesture = StageGesture.TAP,
    val held: Boolean = false,
    val travel: Offset = Offset.Zero,
    val upAt: Long = downAt,
    val startSpan: Float = 0f,
    val dismissFrom: Offset = Offset.Zero,
    val swipeFrom: Float = 0f,
    val handsOver: Boolean = false,
    val handedSide: Float = 0f,
    val over: Boolean = false,
) {
    fun on(input: StageInput): Reduced = when (input) {
        is StageInput.Move -> move(input.facts)
        StageInput.Held -> if (holding) Reduced(copy(held = true, holding = false), listOf(StageEffect.Pause(true))) else Reduced(this, emptyList())
        is StageInput.Scaled -> Reduced(if (input.scale > PINCH_OPENS) copy(pinchCloses = false) else this, emptyList())
        is StageInput.PannedPastEdge -> handOver(input.dx)
        is StageInput.End -> end(input.end)
        StageInput.Cancel -> cancel()
    }

    private fun cancel(): Reduced {
        val effects = mutableListOf<StageEffect>(StageEffect.CancelHold)
        if (held) effects += StageEffect.Pause(false)
        when (gesture) {
            StageGesture.TAP -> effects += StageEffect.ReleaseZoom
            StageGesture.SWIPE -> effects += StageEffect.Release(0f, turnsBack = true)
            StageGesture.DISMISS -> {
                effects += StageEffect.ResetArmed
                effects += StageEffect.SettleDismiss(Offset.Zero)
            }
            StageGesture.PINCH, StageGesture.PAN -> {
                effects += StageEffect.ReleaseZoom
                effects += StageEffect.SettleHome
            }
            StageGesture.PASS -> Unit
        }
        return Reduced(copy(over = true, memory = memory.copy(at = Long.MIN_VALUE)), effects)
    }

    private fun handOver(dx: Float): Reduced {
        if (gesture != StageGesture.PAN) return Reduced(this, emptyList())
        val next = copy(gesture = StageGesture.SWIPE, swipeFrom = travel.x - dx, handedSide = sign(dx))
        return Reduced(next, listOf(StageEffect.ReleaseZoom, StageEffect.Grab, StageEffect.SwipeBy(dx)))
    }

    private fun move(facts: StageFacts): Reduced {
        if (facts.pressed >= 2) return pinching(facts)
        if (gesture == StageGesture.PINCH || gesture == StageGesture.PAN) return carrying(facts)
        val finger = facts.finger ?: return Reduced(copy(over = true), emptyList())
        if (!finger.pressed) {
            val effects = listOfNotNull(StageEffect.Sample, StageEffect.ConsumeFinger.takeIf { gesture == StageGesture.TAP })
            return Reduced(copy(upAt = finger.at, over = true), effects)
        }
        val next = copy(travel = finger.position - started)
        val effects = mutableListOf<StageEffect>(StageEffect.Sample)
        if (gesture == StageGesture.TAP && next.travel.getDistance() > config.slop) {
            val crossed = next.crossed(facts, effects)
            if (crossed.gesture == StageGesture.PASS) return Reduced(crossed.copy(over = true), effects)
            crossed.following(effects)
            return Reduced(crossed, effects)
        }
        if (next.draggedBackToThePhoto()) return next.panAgain(effects)
        next.following(effects)
        return Reduced(next, effects)
    }

    private fun draggedBackToThePhoto() = gesture == StageGesture.SWIPE && handedSide != 0f && (travel.x - swipeFrom) * handedSide <= 0f

    private fun panAgain(effects: MutableList<StageEffect>): Reduced {
        effects += StageEffect.ConsumeFinger
        effects += StageEffect.SwipeBy(0f)
        effects += StageEffect.Release(0f)
        effects += StageEffect.GrabZoom
        effects += StageEffect.Transform(withZoom = false, handsOver = true, panX = travel.x - swipeFrom)
        return Reduced(copy(gesture = StageGesture.PAN, handedSide = 0f), effects)
    }

    private fun pinching(facts: StageFacts): Reduced {
        val effects = mutableListOf<StageEffect>(StageEffect.CancelHold)
        var next = copy(holding = false, handsOver = false)
        if (gesture != StageGesture.PINCH) {
            next = next.copy(gesture = StageGesture.PINCH, startSpan = facts.span)
            effects += StageEffect.Release(0f)
            effects += StageEffect.ResetArmed
        } else if (startSpan > 0f && !config.fullscreen && facts.span / startSpan > PINCH_OPENS) {
            effects += StageEffect.OpenFullscreen
        }
        if (config.hasZoom) effects += StageEffect.Transform(withZoom = true)
        effects += StageEffect.ConsumeAll
        return Reduced(next, effects)
    }

    private fun carrying(facts: StageFacts): Reduced {
        if (facts.pressed == 0) return Reduced(copy(over = true), emptyList())
        val finger = facts.finger?.takeIf { it.pressed }
        val next = if (finger == null) this else copy(travel = finger.position - started)
        val effects = mutableListOf<StageEffect>()
        if (handsOver) effects += StageEffect.Sample
        if (config.hasZoom) effects += StageEffect.Transform(withZoom = false, handsOver = handsOver && facts.pressed == 1)
        effects += StageEffect.ConsumeAll
        return Reduced(next, effects)
    }

    private fun crossed(facts: StageFacts, effects: MutableList<StageEffect>): StageTouch {
        effects += StageEffect.CancelHold
        val gesture = stageGestureAfter(travel, config.slop, facts.zoomed, facts.paged, config.fullscreen && config.hasDismiss)
        val next = copy(gesture = gesture, holding = false)
        return when (gesture) {
            StageGesture.SWIPE -> {
                effects += StageEffect.Grab
                next.copy(swipeFrom = travel.slopShare(config.slop).x)
            }
            StageGesture.DISMISS -> next.copy(dismissFrom = travel.slopShare(config.slop))
            StageGesture.PAN -> {
                val handsOver = facts.paged && abs(travel.x) > abs(travel.y)
                if (config.hasZoom) {
                    effects += StageEffect.Transform(withZoom = false, handsOver = handsOver)
                    effects += StageEffect.ConsumeFinger
                }
                next.copy(handsOver = handsOver)
            }
            else -> next
        }
    }

    private fun following(effects: MutableList<StageEffect>) {
        when (gesture) {
            StageGesture.SWIPE -> {
                effects += StageEffect.ConsumeFinger
                effects += StageEffect.SwipeBy(travel.x - swipeFrom)
            }
            StageGesture.DISMISS -> {
                effects += StageEffect.ConsumeFinger
                effects += StageEffect.Follow(travel - dismissFrom)
            }
            else -> Unit
        }
    }

    private fun end(end: StageEnd): Reduced {
        val effects = mutableListOf<StageEffect>(StageEffect.CancelHold)
        if (held) effects += StageEffect.Pause(false)
        val next = when (gesture) {
            StageGesture.TAP -> tapped(end, effects)
            StageGesture.SWIPE -> {
                effects += StageEffect.Release(committedFling(end.velocity().x, travel.x - swipeFrom, config.swipeCommits, config.swipeFling))
                this
            }
            StageGesture.DISMISS -> {
                val speed = end.velocity().let { Offset(it.x, it.y) }
                effects += StageEffect.ResetArmed
                effects += if (config.hasDismiss && end.pastReach(speed)) StageEffect.DragAway(speed) else StageEffect.SettleDismiss(speed)
                this
            }
            StageGesture.PINCH, StageGesture.PAN -> {
                effects += if (gesture == StageGesture.PINCH && pinchCloses && config.hasZoom && end.scale() < 1f + rubber(PINCH_CLOSES - 1f, 1f)) {
                    StageEffect.CloseFullscreen
                } else {
                    StageEffect.ReleaseZoom
                }
                effects += StageEffect.SettleHome
                copy(memory = memory.copy(at = Long.MIN_VALUE))
            }
            StageGesture.PASS -> this
        }
        return Reduced(next.copy(over = true), effects)
    }

    private fun doubledTap(end: StageEnd) = end.photo() && downAt - memory.at in config.doubleTapMin..config.doubleTapTimeout &&
        (started - memory.where).getDistance() <= config.slop * DOUBLE_TAP_SLOP_FACTOR

    private fun tapped(end: StageEnd, effects: MutableList<StageEffect>): StageTouch {
        effects += StageEffect.ReleaseZoom
        return when {
            held -> this
            end.outsideRim() -> this.also { effects += StageEffect.Close }
            doubledTap(end) -> copy(memory = memory.copy(at = Long.MIN_VALUE)).also { effects += StageEffect.DoubleTap(started) }
            else -> copy(memory = TapMemory(if (end.photo()) upAt else Long.MIN_VALUE, started)).also { effects += StageEffect.Tap }
        }
    }
}

private const val DOUBLE_TAP_SLOP_FACTOR = 5f
