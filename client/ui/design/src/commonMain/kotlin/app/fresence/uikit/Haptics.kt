@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.time.TimeSource

private val TornCrackle = listOf(
    HapticStep(HapticPrimitive.TICK, scale = 0.5f),
    HapticStep(HapticPrimitive.TICK, scale = 0.7f, delayMs = 30),
    HapticStep(HapticPrimitive.CLICK, delayMs = 30),
)
private val PeelTick = listOf(HapticStep(HapticPrimitive.LOW_TICK))

enum class Haptic(val token: HapticToken, val vendor: Int? = null, val rich: List<HapticStep>? = null) {
    JOINED(HapticToken.CONFIRM, OplusEffect.FINGERPRINT),
    JOIN_FAILED(HapticToken.REJECT),
    SENT(HapticToken.CONFIRM),
    SEND_FAILED(HapticToken.REJECT),
    CLIP_STARTED(HapticToken.CLICK),
    CLIP_RELEASED(HapticToken.LAND, OplusEffect.WEAK_GRANULAR),
    CLIP_ENDING(HapticToken.TICK, OplusEffect.WEAKEST),
    CLIP_FULL(HapticToken.HEAVY),
    CLIP_SENT(HapticToken.CONFIRM),
    CLIP_PAUSED(HapticToken.TOGGLE_OFF),
    CLIP_RESUMED(HapticToken.TOGGLE_ON),
    CLIP_CANCELLED(HapticToken.REJECT),
    CAMERA_FLIPPED(HapticToken.TICK),
    SWIPE_ARMED(HapticToken.THRESHOLD_ON),
    SWIPE_DISARMED(HapticToken.THRESHOLD_OFF),
    ZOOM_STEP(HapticToken.FREQUENT_TICK),
    TRIM_SNAPPED(HapticToken.TICK),
    TRIM_ZOOMED(HapticToken.THRESHOLD_ON),
    SCRUB_STEP(HapticToken.FREQUENT_TICK),
    SEEK_END(HapticToken.TICK),
    CHOICE_PICKED(HapticToken.TICK),
    CAT_PETTED(HapticToken.FREQUENT_TICK, rich = PeelTick),
    DETAIL_OPENED(HapticToken.FREQUENT_TICK),
    MENU_HOVERED(HapticToken.TICK),
    MENU_PICKED(HapticToken.CLICK),
    INCOGNITO_ON(HapticToken.TOGGLE_ON),
    INCOGNITO_OFF(HapticToken.TOGGLE_OFF),
    HOLD_CHARGING(HapticToken.RISE),
    HOLD_DONE(HapticToken.HEAVY),
    TILE_LIFTED(HapticToken.THRESHOLD_ON),
    TILE_CARRIED(HapticToken.THRESHOLD_ON),
    CELL_FREE(HapticToken.TICK),
    CELL_TAKEN(HapticToken.FREQUENT_TICK),
    DROPPED(HapticToken.LAND),
    PUSH_STRAIN(HapticToken.FREQUENT_TICK),
    PUSHED_OUT(HapticToken.HEAVY),
    DROP_REFUSED(HapticToken.REJECT),
    SWITCH_ON(HapticToken.TOGGLE_ON),
    SWITCH_OFF(HapticToken.TOGGLE_OFF),
    STICKER_LANDED(HapticToken.LAND),
    STICKER_POKE(HapticToken.FREQUENT_TICK),
    STICKER_SQUEEZE(HapticToken.CLICK),
    STICKER_SQUEEZE_RELEASE(HapticToken.TICK),
    STICKER_DESK(HapticToken.CLICK),
    STICKER_DESK_BUMP(HapticToken.TICK),
    STICKER_PEEL_TICK(HapticToken.FREQUENT_TICK, rich = PeelTick),
    STICKER_TORN(HapticToken.THRESHOLD_ON, OplusEffect.JERK, rich = TornCrackle),
    TILE_TAPPED(HapticToken.CLICK),
    TILE_REFUSED(HapticToken.REJECT),
    SHAKE_STEP(HapticToken.TICK, OplusEffect.WEAK_GRANULAR),
    SHAKE_DONE(HapticToken.CONFIRM, OplusEffect.SPREAD_OUT),
}

private fun monotonicMs(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}

class Haptics(private val engine: HapticEngine?, private val compose: HapticFeedback, private val clock: () -> Long = monotonicMs()) {
    private var lastTickMs: Long? = null

    fun play(haptic: Haptic) {
        if (engine?.deviceClass == HapticClass.NONE || throttled(haptic.token)) return
        if (engine?.play(haptic) == true) return
        haptic.token.compose?.let(compose::performHapticFeedback)
    }

    private fun throttled(token: HapticToken): Boolean {
        if (engine == null || !token.frequent) return false
        val now = clock()
        val last = lastTickMs
        if (last != null && now - last < engine.deviceClass.tickIntervalMs) return true
        lastTickMs = now
        return false
    }

    fun stop() {
        engine?.stop()
    }

    suspend fun <T> onFailure(haptic: Haptic, action: suspend () -> T): T = attempt(action).onFailure { play(haptic) }.getOrThrow()
}

val LocalHaptics = staticCompositionLocalOf<Haptics?> { null }

/** Plays the outcome a screen state came to; one it was already in when the screen opened stays silent. */
@Composable
fun HapticOnChange(outcome: Haptic?) {
    val haptics = rememberHaptics()
    val seen = remember { arrayOf(outcome) }
    LaunchedEffect(outcome) {
        if (seen[0] == outcome) return@LaunchedEffect
        seen[0] = outcome
        outcome?.let(haptics::play)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val compose = LocalHapticFeedback.current
    return LocalHaptics.current ?: remember(compose) { Haptics(null, compose) }
}
