package app.fresence

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoPicker
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.TakenMedia
import app.fresence.uikit.DynamicColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.LocalDate

internal fun demoEntry(scope: CoroutineScope, enter: (AppState) -> Unit): DemoPicker? = null

internal fun demoFromIntent(scope: CoroutineScope, intent: Intent?, enter: (AppState) -> Unit): Boolean = false

internal fun demoPick(context: Context, intent: Intent?): (suspend () -> TakenMedia)? = null

internal fun Platform.demoFaulted(intent: Intent?): Platform = this

internal fun demoSeasonDate(intent: Intent?): LocalDate? = null

internal val runningDemo: String? = null

internal fun demoRestore(intent: Intent?): Map<String, String> = emptyMap()

@Composable
internal fun DebugTools(dynamicColors: DynamicColors?, onDemo: (() -> Unit)?, content: @Composable () -> Unit) = content()
