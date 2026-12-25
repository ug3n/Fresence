package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import app.fresence.card.motion.PropPose
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

internal enum class PropMove { HANG, FALL, RETURN }

private val Nail = TransformOrigin(0.885f, 0.2f)
private const val HANG_TURN = 21f
private const val STRAIGHTEN_MS = 300f
private const val FALL_MS = 700
private const val BACK_MS = 900

private fun settling(ms: Int, period: Float, decay: Float) = 1f - exp(-ms / decay) * cos(2 * PI.toFloat() * ms / period)

internal class PropMotion {
    private var move: PropMove? = null
    private var ms = 0
    private var hungMs = 0
    private var straightens = false

    val moved: Boolean get() = move != null

    fun start(next: PropMove) {
        if (next == PropMove.RETURN && (move == null || move == PropMove.RETURN)) return
        straightens = move == PropMove.HANG
        if (next == PropMove.HANG) hungMs = 0
        move = next
        ms = 0
    }

    fun tick() {
        ms++
        hungMs++
        if (move == PropMove.RETURN && ms >= BACK_MS) move = null
    }

    fun pose(sunk: Float): PropPose = when (move) {
        null -> PropPose()
        PropMove.HANG -> PropPose(turn = hung() * (1f - sunk), pivot = Nail)
        PropMove.FALL -> if (sunk > 0f) PropPose(alpha = sunk) else falling()
        PropMove.RETURN -> if (straightens) {
            PropPose(turn = hung() * (1f - smooth(ms / STRAIGHTEN_MS)) * (1f - sunk), pivot = Nail)
        } else {
            val back = settling(ms, period = 620f, decay = 120f).coerceAtLeast(0f)
            PropPose(zoom = back + (1f - back) * sunk)
        }
    }

    private fun hung() = -HANG_TURN * settling(hungMs, period = 640f, decay = 380f)

    private fun falling(): PropPose {
        if (ms >= FALL_MS) return PropPose(alpha = 0f)
        val t = ms / 1000f
        return PropPose(Offset(-8f * t, 15f * t + 520f * t * t), hung() - 60f * t - 260f * t * t, pivot = Nail)
    }
}
