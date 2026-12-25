package app.fresence.service

import android.content.Context
import app.fresence.ui.platform.BackgroundSharing
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal const val SERVICE_PREFS = "service"
private const val KEEP_SHARING = "keep_sharing_in_background"
private val STOP_DELAY = 1.seconds

internal fun shouldRunService(keepSharing: Boolean, appVisible: Boolean): Boolean = keepSharing || appVisible

@OptIn(FlowPreview::class)
internal fun serviceWanted(keepSharing: Flow<Boolean>, appVisible: Flow<Boolean>, stopDelay: Duration = STOP_DELAY): Flow<Boolean> =
    combine(keepSharing, appVisible, ::shouldRunService).debounce { if (it) Duration.ZERO else stopDelay }.distinctUntilChanged()

class BackgroundSharingSetting(context: Context) : BackgroundSharing {
    private val prefs = context.getSharedPreferences(SERVICE_PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEEP_SHARING, true))

    override val enabled: StateFlow<Boolean> = state

    override fun set(enabled: Boolean) {
        prefs.edit().putBoolean(KEEP_SHARING, enabled).apply()
        state.value = enabled
    }
}
