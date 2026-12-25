package app.fresence.uikit.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

@Composable
internal expect fun flexVariation(weight: FontWeight, settings: FontVariation.Settings): FontFamily
