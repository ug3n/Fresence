package app.fresence.ui.room

import app.fresence.model.MediaKind
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.photo_ttl_12h
import app.fresence.ui.resources.photo_ttl_1h
import app.fresence.ui.resources.photo_ttl_24h
import fresence.content.v1.PersonSettings
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

enum class Lifetime(val label: StringResource, val duration: Duration) {
    HOUR(Res.string.photo_ttl_1h, 1.hours),
    HALF_DAY(Res.string.photo_ttl_12h, 12.hours),
    DAY(Res.string.photo_ttl_24h, 24.hours),
}

val DefaultLifetime = Lifetime.DAY

fun lifetimeOf(settings: PersonSettings?, kind: MediaKind): Lifetime {
    val own = if (kind == MediaKind.KIND_CLIP) settings?.clip_ttl else settings?.photo_ttl
    val stored = (own ?: settings?.media_ttl)?.let { it.getSeconds().seconds + it.getNano().nanoseconds }
    if (stored == null || stored <= Duration.ZERO) return DefaultLifetime
    return Lifetime.entries.minBy { (it.duration - stored).absoluteValue }
}
