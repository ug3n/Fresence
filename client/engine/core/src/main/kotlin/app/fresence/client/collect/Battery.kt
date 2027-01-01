package app.fresence.client.collect

import fresence.content.v1.Battery

private const val PERCENT = 100f

data class BatteryReading(val percent: Int, val charging: Boolean)

data class DevicePower(val powered: Boolean = true, val batterySaver: Boolean = false)

fun BatteryReading.toBattery() = Battery(level = percent / PERCENT, charging = charging)
