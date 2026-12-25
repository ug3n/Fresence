package app.fresence.ui.platform

import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

class Traffic(val receivedBytes: Long, val sentBytes: Long, val sinceBoot: Duration)

class EnergyUsage(val batteryUnrestricted: Boolean, val traffic: Traffic?, val vendorAutostart: Boolean = false)

fun perDay(bytes: Long, over: Duration): Long = if (over <= Duration.ZERO) 0 else (bytes / (over / 1.days)).roundToLong()
