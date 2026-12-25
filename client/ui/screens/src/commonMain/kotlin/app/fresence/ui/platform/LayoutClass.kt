package app.fresence.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class LayoutClass { PHONE, DESKTOP }

private val DesktopMinWidth = 840.dp
internal val WideMinWidth = 1200.dp

internal fun layoutClass(computer: Boolean, windowWidth: Dp) = if (computer && windowWidth >= DesktopMinWidth) LayoutClass.DESKTOP else LayoutClass.PHONE

@Composable
fun rememberLayoutClass(computer: Boolean): LayoutClass {
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val layout by remember(window, density, computer) {
        derivedStateOf { layoutClass(computer, with(density) { window.containerSize.width.toDp() }) }
    }
    return layout
}
