package app.fresence.ui.room

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import org.jetbrains.compose.resources.stringResource

private val QuickGlyph = 18.dp
private val QuickTarget = 48.dp
private const val QUICK_ALPHA = 0.45f
private const val QUICK_REST_SCALE = 0.6f
internal const val LATE_TAP_MS = 500

private class GlyphPlace(var at: LayoutCoordinates? = null) {
    val center get() = at?.takeIf { it.isAttached }?.boundsInRoot()?.center
}

@Composable
internal fun QuickButton(target: HoldTarget, hidden: Boolean, held: HeldCard, covered: () -> Boolean, modifier: Modifier = Modifier) {
    val menu = held.menu ?: return
    val action = menu.quick.on(target, hidden, computer = menu.pointerHover) ?: return
    val offered = !covered() && held.step == null && (target as? HoldTarget.Friend)?.full != true
    val settled = animateFloatAsState(if (offered) 1f else 0f, snap(if (offered) LATE_TAP_MS else 0))
    val pointed by held.pointer.collectIsHoveredAsState()
    val shown = offered && (pointed || !menu.quick.waitsForPointer(target))
    val presence = animateFloatAsState(if (shown) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val spot = remember { GlyphPlace() }
    val label = stringResource(action.label)
    val pointer = remember { MutableInteractionSource() }
    val engaged = pointer.isEngaged()
    val ink = animateFloatAsState(if (shown && engaged) 1f else QUICK_ALPHA, MaterialTheme.motionScheme.fastEffectsSpec())
    val touch = if (shown) {
        Modifier
            .claimsHold(cardAmbient().claims)
            .hoverable(pointer)
            .clip(CircleShape)
            .pressable(interactionSource = pointer, hover = false, indication = null) {
                if (settled.value == 1f) menu.runQuick(action, target, held, spot.center)
            }
            .semantics { contentDescription = label }
    } else {
        Modifier
    }
    Box(
        modifier
            .hangsAroundGlyph()
            .onGloballyPositioned { spot.at = it }
            .graphicsLayer {
                alpha = presence.value
                scaleX = QUICK_REST_SCALE + (1f - QUICK_REST_SCALE) * presence.value
                scaleY = scaleX
            }
            .then(touch),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(action.symbol, Modifier.graphicsLayer { alpha = ink.value }, MaterialTheme.motionScheme.fastEffectsSpec()) { symbol ->
            Symbol(symbol, size = QuickGlyph, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InteractionSource.isEngaged(): Boolean {
    val hovered by collectIsHoveredAsState()
    val pressed by collectIsPressedAsState()
    val focused by collectIsFocusedAsState()
    return hovered || pressed || focused
}

private fun Modifier.hangsAroundGlyph() = layout { measurable, _ ->
    val target = QuickTarget.roundToPx()
    val glyph = QuickGlyph.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(target, target))
    layout(glyph, glyph) { placeable.place((glyph - target) / 2, (glyph - target) / 2) }
}
