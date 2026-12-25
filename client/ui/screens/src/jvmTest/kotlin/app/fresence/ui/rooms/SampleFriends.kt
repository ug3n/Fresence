package app.fresence.ui.rooms

import app.fresence.ui.model.PersonUi
import kotlin.time.Instant

internal fun sampleFriends(now: Instant): List<PersonUi> = sampleCards(now).filterIsInstance<PersonUi>()
