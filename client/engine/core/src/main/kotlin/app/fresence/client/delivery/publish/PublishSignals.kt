package app.fresence.client.delivery.publish

import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.runtime.Reconnect
import fresence.content.v1.Card
import kotlinx.coroutines.flow.StateFlow

internal class PublishSignals(
    val roomsLoaded: StateFlow<Boolean>,
    val synced: StateFlow<Boolean>,
    val privacy: PrivacyFlow,
    val present: StateFlow<Boolean>,
    val starterCard: StateFlow<Card?>,
    val ownCardBack: StateFlow<Boolean>,
    val reconnect: Reconnect,
    val tileReads: StateFlow<Set<String>>,
)
