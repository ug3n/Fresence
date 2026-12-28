package app.fresence.ui.editor

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private const val SHEET_REST_PX = 0.5f

internal class Finger(val down: Boolean, val pressed: Boolean, val wasPressed: Boolean)

internal enum class TouchSite { Editor, Backdrop, Sheet, ItemList }

internal enum class FingerEffect { StopList, CatchFlight, ConsumeDowns }

internal class FingerStep(val touch: SheetTouch, val effects: List<FingerEffect>)

internal data class SheetTouch(val firstOnSheet: Boolean = false) {
    fun on(site: TouchSite, fingers: List<Finger>): FingerStep {
        val landed = fingers.any { it.down }
        val first = landed && fingers.none { it.wasPressed }
        val second = landed && fingers.any { it.pressed && it.wasPressed }
        return when (site) {
            TouchSite.Editor -> FingerStep(if (first) SheetTouch(false) else this, consumed(second && firstOnSheet))
            TouchSite.Backdrop -> FingerStep(this, consumed(second))
            TouchSite.Sheet -> if (first) FingerStep(SheetTouch(true), listOf(FingerEffect.StopList)) else FingerStep(this, consumed(second))
            TouchSite.ItemList -> FingerStep(this, if (first) listOf(FingerEffect.CatchFlight) else emptyList())
        }
    }

    private fun consumed(yes: Boolean) = if (yes) listOf(FingerEffect.ConsumeDowns) else emptyList()
}

@Stable
internal class EditorSheetState(val carry: SheetCarry, private val scope: CoroutineScope) {
    val anchored = AnchoredDraggableState(SheetStop.Open)
    private var anchors: SheetAnchors? = null
    private var carried by mutableStateOf<Float?>(null)
    private var raised by mutableStateOf<Float?>(null)
    private var raisedFrom: SheetStop? = null
    private var raising by mutableStateOf(false)
    private val raisedStop get() = raised.takeIf { raising || away || stop == SheetStop.Raised }
    private var listPulled = false
    var listDragged = false
    private var fromCollapsed = false
    private var pastCollapsed = 0f

    val stop: SheetStop get() = if (away) anchored.targetValue else anchored.currentValue

    val lowest: Boolean get() = anchors?.let { height(it) <= it.collapsed + 1f } ?: false

    val flat: Boolean get() = with(anchored.anchors) { positionOf(SheetStop.Open) >= positionOf(SheetStop.Collapsed) - 1f }

    private val away by derivedStateOf {
        val offset = anchored.offset
        anchored.isAnimationRunning || (!offset.isNaN() && offset != anchored.anchors.positionOf(anchored.currentValue))
    }

    val moving: Boolean get() = away

    fun anchors(base: SheetAnchors): SheetAnchors = base.carrying(carried, raisedStop)

    fun height(base: SheetAnchors): Float = if (moving) -anchored.offset else anchors(base).height(anchored.currentValue)

    fun place(base: SheetAnchors) {
        val anchors = anchors(base)
        val known = this.anchors
        if (known != null && known.sameStops(anchors)) return
        this.anchors = anchors
        anchored.updateAnchors(anchors.draggable(), stop.takeIf { it != SheetStop.Carry || carried != null } ?: SheetStop.Open)
    }

    fun pull(dy: Float): Float {
        if (anchored.isAnimationRunning) scope.launch(start = CoroutineStart.UNDISPATCHED) { anchored.anchoredDrag(MutatePriority.UserInput) { } }
        val takenWithRounding = anchored.dispatchRawDelta(dy)
        if (takenWithRounding != 0f) raisedFrom = null
        return takenWithRounding.coerceIn(minOf(dy, 0f), maxOf(dy, 0f))
    }

    fun release(velocity: Float, speed: Float) {
        val anchors = anchors ?: return
        val to = anchors.released(height(anchors), velocity, speed)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { settle(to, velocity) }
    }

    // Foundation's animateToWithDecay drags one frame past the anchor before it stops.
    private suspend fun settle(to: SheetStop, velocity: Float) = anchored.anchoredDrag(to) { anchors, target ->
        val start = anchored.offset
        val goal = anchors.positionOf(target)
        if (start.isNaN() || goal.isNaN() || start == goal) return@anchoredDrag
        val way = minOf(start, goal)..maxOf(start, goal)
        val decay = exponentialDecay<Float>()
        val coasts = velocity != 0f && (goal - start) * velocity > 0f && (decay.calculateTargetValue(start, velocity) - goal) * velocity >= 0f
        if (coasts) {
            AnimationState(start, velocity).animateDecay(decay) {
                dragTo(value.coerceIn(way), this.velocity)
                if (value !in way) cancelAnimation()
            }
        }
        val left = anchored.offset
        if (left != goal) animate(left, goal, if (coasts) 0f else velocity, Motion.panel(SHEET_REST_PX)) { value, speed -> dragTo(value.coerceIn(way), speed) }
    }

    fun preScroll(dy: Float): Float = if (dy < 0f) listPull(dy) else 0f

    fun postScroll(dy: Float): Float {
        if (!listDragged || dy <= 0f) return 0f
        val taken = listPull(dy)
        if (!fromCollapsed) return taken
        pastCollapsed += dy - taken
        return dy
    }

    fun endListPull(velocity: Float, speed: Float, collapsedHeight: Float, listAtTop: Boolean): Boolean {
        val closes = pastCollapsed > 0f && lowest && listAtTop && letsGo(velocity, speed, collapsedHeight)
        grab(collapsed = false)
        return closes
    }

    private fun letsGo(velocity: Float, speed: Float, collapsedHeight: Float) = fromCollapsed && (velocity > speed || pastCollapsed > collapsedHeight / 2)

    fun preFling(velocity: Float, speed: Float): Float {
        listDragged = false
        if (!listPulled) return 0f
        listPulled = false
        release(velocity, speed)
        return velocity
    }

    fun postFling(velocity: Float, speed: Float): Float {
        if (velocity <= 0f) return 0f
        listPulled = false
        release(velocity, speed)
        return velocity
    }

    private fun listPull(dy: Float): Float = if (listDragged) pull(dy).also { if (it != 0f) listPulled = true } else 0f

    fun endListDrag(speed: Float) {
        listDragged = false
        if (moving && !anchored.isAnimationRunning) release(0f, speed)
    }

    fun grab(collapsed: Boolean) {
        fromCollapsed = collapsed
        pastCollapsed = 0f
    }

    fun drag(dy: Float): Float = pull(dy).also { pastCollapsed += dy - it }

    fun letGo(velocity: Float, speed: Float, collapsedHeight: Float): Boolean {
        if (letsGo(velocity, speed, collapsedHeight)) return true
        release(velocity, speed)
        return false
    }

    fun toggle(collapsed: Boolean) {
        raisedFrom = null
        go(if (collapsed) SheetStop.Open else SheetStop.Collapsed)
    }

    fun raise(height: Float) {
        val base = anchors ?: return
        raising = true
        val higher = base.carrying(carried, height)
        if (higher.height(SheetStop.Raised) <= this.height(base) + 1f) return
        raisedFrom = stop
        raised = height
        raising = true
        anchors = higher
        anchored.updateAnchors(higher.draggable(), anchored.targetValue)
        go(SheetStop.Raised)
    }

    fun lower() {
        if (!raising) return
        raising = false
        val back = raisedFrom
        raisedFrom = null
        if (back != null) go(back)
    }

    fun catchFlight() {
        if (anchored.isAnimationRunning) scope.launch(start = CoroutineStart.UNDISPATCHED) { anchored.anchoredDrag(MutatePriority.UserInput) { } }
    }

    fun keepLowered(height: Float) {
        val base = anchors ?: return
        carried = height
        raisedFrom = null
        val anchors = base.carrying(height, raisedStop)
        this.anchors = anchors
        anchored.updateAnchors(anchors.draggable(), SheetStop.Carry)
    }

    suspend fun reset() {
        listDragged = false
        anchored.snapTo(SheetStop.Open)
        raised = null
        raising = false
        raisedFrom = null
        carried = null
    }

    private fun go(stop: SheetStop) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { anchored.animateTo(stop, Motion.panel(SHEET_REST_PX)) }
    }
}

@Composable
internal fun rememberEditorSheetState(): EditorSheetState {
    val carry = rememberSheetCarry()
    return remember { EditorSheetState(carry, carry.scope) }
}
