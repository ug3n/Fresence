package app.fresence.ui.season

import androidx.compose.runtime.compositionLocalOf
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import fresence.content.v1.StickerShape
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.number

enum class SeasonParticles { SNOW }

enum class Season(
    private val firstDay: Pair<Month, Int>,
    private val lastDay: Pair<Month, Int>,
    val particles: SeasonParticles?,
    val shapes: List<StickerShape>,
    val icon: AppIcon?,
) {
    NEW_YEAR(
        Month.DECEMBER to 1,
        Month.JANUARY to 31,
        SeasonParticles.SNOW,
        listOf(StickerShape.STICKER_SHAPE_SNOWFLAKE, StickerShape.STICKER_SHAPE_STAR, StickerShape.STICKER_SHAPE_BAUBLE),
        AppIcon.WREATH,
    ),
    ;

    fun covers(date: LocalDate): Boolean {
        val day = dayKey(date.month, date.day)
        val start = dayKey(firstDay.first, firstDay.second)
        val end = dayKey(lastDay.first, lastDay.second)
        return if (start <= end) day in start..end else day >= start || day <= end
    }

    fun mark(date: LocalDate): String {
        val started = dayKey(date.month, date.day) >= dayKey(firstDay.first, firstDay.second)
        return "${name.lowercase()}-${if (started) date.year else date.year - 1}"
    }
}

private fun dayKey(month: Month, day: Int) = month.number * 100 + day

fun activeSeason(date: LocalDate): Season? = Season.entries.firstOrNull { it.covers(date) }

val LocalSeason = compositionLocalOf<Season?> { null }

fun seasonIconPass(icons: AppIcons, date: LocalDate, off: Boolean, ran: String): String? {
    val season = activeSeason(date)?.takeUnless { off }
    val icon = season?.icon
    if (season != null && icon != null) {
        val mark = season.mark(date)
        if (ran == mark) return null
        if (icons.current.value == AppIcon.RINGS) icons.select(icon)
        return mark
    }
    if (ran.isEmpty() || Season.entries.none { it.icon == icons.current.value }) return null
    icons.select(AppIcon.RINGS)
    return if (off) "" else null
}
