package app.fresence.desktop

import androidx.compose.runtime.Composable
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoPicker
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import kotlinx.coroutines.CoroutineScope

internal fun demoEntry(scope: CoroutineScope, version: String, enter: (AppState) -> Unit): DemoPicker? = null

@Composable
internal fun DebugTools(dynamicColors: DynamicColors?, onDemo: (() -> Unit)?, inDemo: Boolean, content: @Composable () -> Unit) = content()

internal fun demoStart(scope: CoroutineScope, version: String): AppState? = null

internal fun Platform.demoFaulted(): Platform = this
