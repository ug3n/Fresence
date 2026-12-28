@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

const val TICK_MS = 1000L
private const val SECONDS_PER_MINUTE = 60
private val MinuteWaits = 10.seconds

val LocalNow = staticCompositionLocalOf<State<Instant>> { error("no clock") }

val LocalMinute = staticCompositionLocalOf<State<Instant>?> { null }

val LocalFrozenAt = staticCompositionLocalOf<Instant?> { null }

val LocalZone = staticCompositionLocalOf { TimeZone.currentSystemDefault() }

@Composable
fun rememberTicker(clock: Clock = Clock.System, running: Boolean = true): State<Instant> {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val ticking = running && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    return produceState(clock.now(), clock, ticking) {
        if (!ticking) return@produceState
        while (true) {
            val now = clock.now()
            value = now
            delay((TICK_MS - now.toEpochMilliseconds() % TICK_MS).milliseconds)
        }
    }
}

fun minuteOf(at: Instant): Instant = Instant.fromEpochSeconds(at.epochSeconds - at.epochSeconds.mod(SECONDS_PER_MINUTE))

// A plain state rather than derivedStateOf: a derived minute carries the ticker as a dependency, so every second each derived
// state built on the minute would be recomputed.
@Composable
@Suppress("ktlint:compose:state-param-check")
fun rememberMinute(ticker: State<Instant>, marks: FrameMarks? = null): State<Instant> {
    val minute = remember(ticker) { mutableStateOf(minuteOf(Snapshot.withoutReadObservation { ticker.value })) }
    LaunchedEffect(minute, marks) {
        snapshotFlow { ticker.value }.collect { now ->
            val started = minuteOf(now)
            if (marks?.moving != true || now - started >= MinuteWaits) minute.value = started
        }
    }
    return minute
}

@Composable
fun minute(): State<Instant> = LocalMinute.current ?: rememberMinute(LocalNow.current)

@Composable
fun now(): Instant = minute().value

@Composable
fun <T> derivedAtMinute(key: Any?, compute: (Instant) -> T): T {
    val minute = minute()
    val derive = remember(key, minute) { compute }
    val value = remember(derive, minute) { mutableStateOf(derive(Snapshot.withoutReadObservation { minute.value })) }
    LaunchedEffect(value) { snapshotFlow { derive(minute.value) }.collect { value.value = it } }
    return value.value
}

@Composable
fun secondNow(): Instant = LocalNow.current.value
