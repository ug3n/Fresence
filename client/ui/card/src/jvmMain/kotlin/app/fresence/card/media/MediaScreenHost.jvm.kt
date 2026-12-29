package app.fresence.card.media

import androidx.compose.runtime.Composable

internal actual val ModulatedAlphaReachesNestedLayers = false

@Composable
internal actual fun windowSystemBars(): SystemBars = UntouchedSystemBars
