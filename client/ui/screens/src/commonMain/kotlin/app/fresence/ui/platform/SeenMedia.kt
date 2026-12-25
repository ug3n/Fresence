@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.ui.platform

import androidx.compose.runtime.compositionLocalOf
import app.fresence.uikit.now
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Instant

interface SeenMedia {
    val expiries: StateFlow<Map<String, Instant>>
    suspend fun update(transform: (Map<String, Instant>) -> Map<String, Instant>)
}

class MemorySeenMedia(seen: Map<String, Instant> = emptyMap()) : SeenMedia {
    private val state = MutableStateFlow(seen)
    override val expiries: StateFlow<Map<String, Instant>> = state
    override suspend fun update(transform: (Map<String, Instant>) -> Map<String, Instant>) = state.update(transform)
}

val LocalSeenMedia = compositionLocalOf<SeenMedia?> { null }

suspend fun SeenMedia.mark(expiries: Map<String, Instant>, now: Instant) {
    if (expiries.isEmpty()) return
    update { seen -> seen.filterValues { it > now } + expiries }
}
