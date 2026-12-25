package app.fresence.model

import kotlin.time.Instant

const val IQAIR = "iqair"

// tail: the last characters of the key for a masked row, empty when the key is too short to show any; never the key.
data class OwnKeyView(val provider: String, val tail: String, val addedAt: Instant?)

data class IntegrationsState(val own: List<OwnKeyView> = emptyList()) {
    val held: Set<String> get() = own.map { it.provider }.toSet()

    fun holds(provider: String): Boolean = provider in held
}
