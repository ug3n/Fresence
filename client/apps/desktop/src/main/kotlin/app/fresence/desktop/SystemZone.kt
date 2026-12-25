package app.fresence.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import app.fresence.desktop.os.osCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.minutes

private val ZoneRefresh = 1.minutes

internal fun interface ZoneSource {
    fun current(): TimeZone?
}

@Composable
internal fun rememberSystemZone(active: Boolean): State<TimeZone> = produceState(systemZone(), active) {
    if (!active) return@produceState
    while (true) {
        value = withContext(Dispatchers.IO) { systemZone() }
        delay(ZoneRefresh)
    }
}

// The JVM caches its zone at start, so a zone change made while the app runs is seen only by asking the OS.
private fun systemZone(): TimeZone = runCatching { osCapabilities.zone.current() }.getOrNull() ?: TimeZone.currentSystemDefault()
