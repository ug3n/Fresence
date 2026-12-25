package app.fresence.card.tile

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.toSize

class HoldClaims {
    private val areas = mutableMapOf<Any, LayoutCoordinates>()

    fun covers(from: LayoutCoordinates, point: Offset): Boolean = areas.values.any {
        it.isAttached && from.isAttached && Rect(Offset.Zero, it.size.toSize()).contains(it.localPositionOf(from, point))
    }

    internal fun claim(owner: Any, area: LayoutCoordinates) {
        areas[owner] = area
    }

    internal fun release(owner: Any) {
        areas.remove(owner)
    }
}

@Suppress("ktlint:compose:modifier-composed-check")
fun Modifier.claimsHold(claims: HoldClaims): Modifier = composed {
    val owner = remember { Any() }
    DisposableEffect(owner) { onDispose { claims.release(owner) } }
    onGloballyPositioned { claims.claim(owner, it) }
}
