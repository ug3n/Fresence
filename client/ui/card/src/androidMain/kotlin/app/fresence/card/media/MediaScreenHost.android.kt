package app.fresence.card.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

internal actual val ModulatedAlphaReachesNestedLayers = true

private const val DARK_ICONS = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS

@Composable
internal actual fun windowSystemBars(): SystemBars {
    val window = LocalContext.current.activityWindow() ?: return UntouchedSystemBars
    return remember(window) {
        SystemBars {
            val bars = window.insetsController ?: return@SystemBars {}
            val before = window.darkIcons(bars)
            bars.setSystemBarsAppearance(0, DARK_ICONS)
            return@SystemBars { bars.setSystemBarsAppearance(before, DARK_ICONS) }
        }
    }
}

// The theme's windowLight*Bar arrive as the old view flags, which systemBarsAppearance does not report.
@Suppress("DEPRECATION")
private fun Window.darkIcons(bars: WindowInsetsController): Int {
    val flags = decorView.systemUiVisibility
    var appearance = bars.systemBarsAppearance and DARK_ICONS
    if (flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR != 0) appearance = appearance or WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
    if (flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR != 0) appearance = appearance or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    return appearance
}

private tailrec fun Context.activityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.activityWindow()
    else -> null
}
