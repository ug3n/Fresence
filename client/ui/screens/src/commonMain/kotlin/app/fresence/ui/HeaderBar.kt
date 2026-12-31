package app.fresence.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.HomeColumnWidth
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip

internal val BarGlyph = 16.dp
internal const val BAR_ICON_ALPHA = 0.6f
val RoomPanelWidth = 420.dp
internal val HeaderEnd = 4.dp

internal val CornerSlot = 48.dp

fun interface PageDoor {
    operator fun invoke()

    /** A finger came down on the way in; most often the page opens next. */
    fun touched() = Unit
}

@Composable
internal fun BarAction(symbol: String, description: String, onClick: () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.outline.copy(alpha = BAR_ICON_ALPHA)) {
        HeaderAction(symbol, description, onClick, glyph = BarGlyph)
    }
}

/** Lands on the spot of the home page's gear, so the way between the pages stays under the pointer. */
@Composable
internal fun BoxScope.CornerJump(symbol: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.align(Alignment.TopCenter).widthIn(max = HomeColumnWidth).fillMaxWidth().height(CornerSlot).padding(end = HeaderEnd),
        contentAlignment = Alignment.CenterEnd,
    ) {
        BarAction(symbol, description, onClick)
    }
}

@Composable
internal fun HeaderAction(symbol: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, glyph: Dp = 24.dp) {
    Tooltip(description) {
        IconButton(onClick = onClick, modifier = modifier.size(48.dp), shapes = IconButtonDefaults.shapes()) {
            Symbol(symbol, size = glyph, contentDescription = description)
        }
    }
}
