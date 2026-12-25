package app.fresence.ui.room

import app.fresence.ui.resources.Res
import app.fresence.ui.resources.photo_ttl_12h
import app.fresence.ui.resources.photo_ttl_1h
import app.fresence.ui.resources.photo_ttl_24h
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

enum class Lifetime(val label: StringResource, val duration: Duration) {
    HOUR(Res.string.photo_ttl_1h, 1.hours),
    HALF_DAY(Res.string.photo_ttl_12h, 12.hours),
    DAY(Res.string.photo_ttl_24h, 24.hours),
}

val DefaultLifetime = Lifetime.DAY
