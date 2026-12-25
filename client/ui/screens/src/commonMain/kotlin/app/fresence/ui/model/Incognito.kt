package app.fresence.ui.model

import app.fresence.ui.resources.Res
import app.fresence.ui.resources.incognito_15m
import app.fresence.ui.resources.incognito_1h
import app.fresence.ui.resources.incognito_3h
import app.fresence.ui.resources.incognito_morning
import app.fresence.ui.resources.incognito_no_end
import app.fresence.ui.resources.incognito_unit_hour
import app.fresence.ui.resources.incognito_unit_hours
import app.fresence.ui.resources.incognito_unit_min
import app.fresence.ui.resources.incognito_unit_morning
import app.fresence.uikit.time.nextMorning
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

enum class IncognitoChoice(val label: StringResource, val unit: StringResource, val value: String? = null, val symbol: String? = null) {
    QUARTER_HOUR(Res.string.incognito_15m, Res.string.incognito_unit_min, value = "15"),
    HOUR(Res.string.incognito_1h, Res.string.incognito_unit_hour, value = "1"),
    THREE_HOURS(Res.string.incognito_3h, Res.string.incognito_unit_hours, value = "3"),
    MORNING(Res.string.incognito_morning, Res.string.incognito_unit_morning, symbol = "bedtime"),
    UNTIL_TURNED_OFF(Res.string.incognito_no_end, Res.string.incognito_no_end, symbol = "all_inclusive"),
    ;

    fun until(now: Instant, zone: TimeZone): Instant? = when (this) {
        QUARTER_HOUR -> now + 15.minutes
        HOUR -> now + 1.hours
        THREE_HOURS -> now + 3.hours
        MORNING -> nextMorning(now, zone)
        UNTIL_TURNED_OFF -> null
    }
}
