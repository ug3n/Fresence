package app.fresence.demo

import app.fresence.model.AppModel
import app.fresence.model.IQAIR
import app.fresence.model.IntegrationsState
import app.fresence.model.OwnKeyView
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

internal const val SAMPLE_KEY_TAIL = "x7Qa"
const val SAMPLE_REJECTED_KEY = "rejected-key"

internal fun sampleIntegrations(model: AppModel, now: Instant): IntegrationsState {
    if (model.me == null) return IntegrationsState()
    return IntegrationsState(own = listOf(OwnKeyView(IQAIR, SAMPLE_KEY_TAIL, now - 12.days)))
}
