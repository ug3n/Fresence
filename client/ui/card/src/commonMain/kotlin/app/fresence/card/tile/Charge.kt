package app.fresence.card.tile

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_battery_low
import app.fresence.card.resources.tile_charged
import app.fresence.card.resources.tile_charging
import app.fresence.card.resources.tile_on_battery
import app.fresence.model.BatteryRow
import org.jetbrains.compose.resources.stringResource

const val BATTERY_SOURCE = "battery"
const val LOW_BATTERY_PERCENT = 20
const val FULL_PERCENT = 100
const val TANK_ALPHA = 0.16f
private const val BOLT_FRACTION = 0.8f
const val BOLT_SYMBOL = "bolt"
const val LOW_BATTERY_SYMBOL = "battery_alert"
const val BATTERY_SYMBOL = "battery_full"
val BatteryGlyphSize = 16.dp

data class Charge(val percent: Int, val charging: Boolean) {
    val fraction: Float get() = percent / FULL_PERCENT.toFloat()
    val low: Boolean get() = !charging && percent <= LOW_BATTERY_PERCENT
    val full: Boolean get() = charging && percent >= FULL_PERCENT
    val glyph: String get() = when {
        charging -> BOLT_SYMBOL
        low -> LOW_BATTERY_SYMBOL
        else -> BATTERY_SYMBOL
    }
}

fun MeasureReading?.charge(): Charge? = this?.fill?.let { Charge(wholePercent(it.coerceIn(0f, 1f)), charging) }

internal fun BatteryRow.charge(): Charge? = element?.element?.reading().charge()

@Composable
fun Charge?.levelColor(): Color = if (this?.low == true) MaterialTheme.colorScheme.error else LocalContentColor.current

@Composable
fun Charge.status(): String = stringResource(
    when {
        full -> Res.string.tile_charged
        charging -> Res.string.tile_charging
        low -> Res.string.tile_battery_low
        else -> Res.string.tile_on_battery
    },
)
