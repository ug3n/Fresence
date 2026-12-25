package app.fresence.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

object Elements {
    class Spec(val id: String, val body: String, val validFor: Duration)

    val all: List<Spec> = listOf(
        Spec("battery", "battery", 30.minutes),
        Spec("cpu", "load", 3.minutes),
        Spec("memory", "storage", 3.minutes),
        Spec("disk", "storage", 6.hours),
        Spec("uptime", "uptime", 1.days),
        Spec("steps", "steps", 1.hours),
        Spec("sleep", "sleep", 1.days),
        Spec("app", "app", 3.minutes),
        Spec("media", "media", 3.minutes),
        Spec("game", "game", 3.minutes),
        Spec("weather", "weather", 2.days),
        Spec("chess", "chess", 6.hours),
        Spec("time_zone", "time_zone", 1.days),
        Spec("dnd", "dnd", 3.minutes),
        Spec("air", "air", 6.hours),
        Spec("flight", "flight", 30.minutes),
    )

    private val byId = all.associateBy { it.id }

    fun spec(id: String): Spec? = byId[id]
}
