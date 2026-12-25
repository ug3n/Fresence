package app.fresence.uikit

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

interface DynamicColors {
    @Composable
    fun scheme(dark: Boolean): ColorScheme?
}
