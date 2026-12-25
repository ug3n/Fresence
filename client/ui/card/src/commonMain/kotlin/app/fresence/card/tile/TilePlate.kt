package app.fresence.card.tile

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import fresence.content.v1.Form
import fresence.content.v1.Widget
import androidx.compose.ui.graphics.lerp as lerpColor
import fresence.content.v1.Color as ColorRole

private const val HALF_LUMINANCE = 0.5f
private const val NIGHT_DEPTH = 0.45f
private const val BOARD_SKY = 0.75f

internal val Color.isDark: Boolean get() = luminance() < HALF_LUMINANCE

internal val ColorScheme.isDark: Boolean get() = surface.isDark

internal val ColorScheme.signColors: Pair<Color, Color>
    get() = if (isDark) primaryContainer to onPrimaryContainer else primary to onPrimary

private val ColorScheme.nightColors: Pair<Color, Color>
    get() = if (isDark) surfaceContainerHighest to onSurface else lerpColor(primary, scrim, NIGHT_DEPTH) to onPrimary

internal val Widget.drawsMoon: Boolean get() = kind == WidgetKind.WEATHER && shownForm == Form.FORM_MOON

private fun ColorScheme.blendsIntoCard(ink: Color): Boolean = ink.isDark == isDark

internal fun ColorScheme.boardRole(widget: Widget): ColorRole = when {
    widget.color == ColorRole.COLOR_UNSPECIFIED && !isDark && primaryContainer.isDark -> ColorRole.COLOR_PRIMARY
    else -> widget.color
}

private fun ColorScheme.skyColors(role: ColorRole): Pair<Color, Color> {
    val (fill, ink) = tileColors(role)
    return if (blendsIntoCard(ink)) lerpColor(fill, ink, BOARD_SKY) to fill else fill to ink
}

internal fun ColorScheme.plateColors(widget: Widget, hasData: Boolean): Pair<Color, Color> = when {
    widget.drawsAppBoard && boardRole(widget) != ColorRole.COLOR_UNSPECIFIED -> skyColors(boardRole(widget))
    widget.color != ColorRole.COLOR_UNSPECIFIED -> tileColors(widget.color)
    widget.drawsMoon -> nightColors
    hasData && widget.drawsUptimeSign -> signColors
    widget.drawsAppBoard && !isDark -> primaryContainer to onPrimaryContainer
    else -> tileColors(null)
}
