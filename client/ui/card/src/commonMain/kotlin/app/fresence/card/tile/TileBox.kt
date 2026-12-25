package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import app.fresence.uikit.time.direction

// BoxWithConstraints subcomposes in measure on every tile. With a known size the content composes in place and recomposes only
// when the measured constraints differ from it (an editor morph), one frame behind. A tile that opens keeps BoxWithConstraints:
// its handover between the grid, the opened size and full screen must not lag, and switching the box would drop its state.

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun TileBox(knownSize: DpSize?, modifier: Modifier, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val density = LocalDensity.current
    val known = knownSize?.let { with(density) { Constraints.fixed(it.width.roundToPx().coerceAtLeast(0), it.height.roundToPx().coerceAtLeast(0)) } }
    TileBox(known, modifier, Alignment.TopStart, content)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun TileBox(known: Constraints?, modifier: Modifier, contentAlignment: Alignment, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    if (known == null) {
        BoxWithConstraints(modifier, contentAlignment, content = content)
        return
    }
    val density = LocalDensity.current
    var measured by remember(known) { mutableStateOf(known) }
    Box(
        modifier.layout { measurable, constraints ->
            measured = constraints
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        },
        contentAlignment,
    ) {
        MeasuredScope(this, measured, density).content()
    }
}

@Composable
fun BoxWithConstraintsScope.TileInner(
    modifier: Modifier = Modifier,
    padding: PaddingValues = NoPadding,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val known = if (constraints.hasFixedWidth && constraints.hasFixedHeight) {
        with(density) {
            val horizontal = padding.calculateLeftPadding(direction).roundToPx() + padding.calculateRightPadding(direction).roundToPx()
            val vertical = padding.calculateTopPadding().roundToPx() + padding.calculateBottomPadding().roundToPx()
            Constraints.fixed((constraints.maxWidth - horizontal).coerceAtLeast(0), (constraints.maxHeight - vertical).coerceAtLeast(0))
        }
    } else {
        null
    }
    TileBox(known, modifier.fillMaxSize().then(if (padding === NoPadding) Modifier else Modifier.padding(padding)), contentAlignment, content)
}

private val NoPadding = PaddingValues()

internal class MeasuredScope(box: BoxScope, override val constraints: Constraints, density: Density) :
    BoxWithConstraintsScope,
    BoxScope by box {
    override val minWidth = with(density) { constraints.minWidth.toDp() }
    override val maxWidth = with(density) { if (constraints.hasBoundedWidth) constraints.maxWidth.toDp() else Dp.Infinity }
    override val minHeight = with(density) { constraints.minHeight.toDp() }
    override val maxHeight = with(density) { if (constraints.hasBoundedHeight) constraints.maxHeight.toDp() else Dp.Infinity }
}
