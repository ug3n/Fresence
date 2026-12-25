package app.fresence.lab

import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticPrimitive.CLICK
import app.fresence.uikit.HapticPrimitive.LOW_TICK
import app.fresence.uikit.HapticPrimitive.QUICK_FALL
import app.fresence.uikit.HapticPrimitive.QUICK_RISE
import app.fresence.uikit.HapticPrimitive.SLOW_RISE
import app.fresence.uikit.HapticPrimitive.SPIN
import app.fresence.uikit.HapticPrimitive.THUD
import app.fresence.uikit.HapticPrimitive.TICK
import app.fresence.uikit.HapticStep

/** SCRUB repeats the sound under a moving finger, as the app does with ticks. */
internal enum class PixelControl { BUTTON, SCRUB, HOLD }

private fun p(primitive: HapticPrimitive, scale: Float = 1f, delayMs: Int = 0) = HapticStep(primitive, scale, delayMs)

private fun steps(vararg steps: HapticStep) = PixelSound.Steps(steps.toList())

private fun system(effect: SystemEffect) = PixelSound.System(effect)

internal enum class PixelEvent(val title: String, val hint: String, val control: PixelControl, val now: Haptic, others: List<PixelSound>) {
    TICK_STEP(
        "Tick",
        "A choice picked, a menu item under the finger, trim snapped",
        PixelControl.SCRUB,
        Haptic.CHOICE_PICKED,
        listOf(system(SystemEffect.TICK), steps(p(TICK, 0.6f)), steps(p(TICK)), steps(p(CLICK, 0.3f))),
    ),
    SCRUB(
        "Frequent tick",
        "Scrubbing, zoom steps, petting the cat",
        PixelControl.SCRUB,
        Haptic.SCRUB_STEP,
        listOf(steps(p(TICK, 0.3f)), steps(p(LOW_TICK, 0.5f)), steps(p(LOW_TICK)), system(SystemEffect.TICK)),
    ),
    CLICKED(
        "Click",
        "Clip starts, a menu pick, a tile tap",
        PixelControl.BUTTON,
        Haptic.MENU_PICKED,
        listOf(system(SystemEffect.CLICK), steps(p(CLICK, 0.7f)), steps(p(CLICK)), steps(p(THUD, 0.4f))),
    ),
    HEAVY(
        "Heavy click",
        "The hold menu opens, a clip is full, a tile pushed out",
        PixelControl.BUTTON,
        Haptic.HOLD_DONE,
        listOf(system(SystemEffect.HEAVY_CLICK), steps(p(CLICK)), steps(p(THUD)), steps(p(CLICK), p(LOW_TICK, delayMs = 20))),
    ),
    SENT(
        "Success",
        "A photo or clip sent, a room joined",
        PixelControl.BUTTON,
        Haptic.SENT,
        listOf(
            steps(p(TICK, 0.5f), p(CLICK, 0.8f, 60)),
            steps(p(QUICK_RISE, 0.5f), p(CLICK, 0.8f, 20)),
            steps(p(LOW_TICK), p(TICK, 0.8f, 50), p(CLICK, delayMs = 50)),
            steps(p(SPIN, 0.5f)),
        ),
    ),
    FAILED(
        "Failure",
        "Something failed or was refused",
        PixelControl.BUTTON,
        Haptic.SEND_FAILED,
        listOf(
            system(SystemEffect.DOUBLE_CLICK),
            steps(p(CLICK, 0.7f), p(CLICK, 0.7f, 100)),
            steps(p(THUD), p(THUD, 0.7f, 80)),
            steps(p(CLICK), p(CLICK, 0.8f, 60), p(CLICK, 0.6f, 60)),
        ),
    ),
    ARMED(
        "Swipe armed",
        "Letting go now will act; a tile lifted",
        PixelControl.BUTTON,
        Haptic.SWIPE_ARMED,
        listOf(steps(p(CLICK, 0.6f)), steps(p(QUICK_RISE, 0.5f)), system(SystemEffect.CLICK), steps(p(TICK))),
    ),
    DISARMED(
        "Swipe disarmed",
        "The finger moved back",
        PixelControl.BUTTON,
        Haptic.SWIPE_DISARMED,
        listOf(steps(p(TICK, 0.3f)), steps(p(QUICK_FALL, 0.4f)), steps(p(LOW_TICK, 0.7f))),
    ),
    ON(
        "Switch on",
        "A switch, incognito, a clip resumed",
        PixelControl.BUTTON,
        Haptic.SWITCH_ON,
        listOf(steps(p(CLICK, 0.6f)), steps(p(TICK, 0.5f), p(CLICK, 0.6f, 40)), steps(p(QUICK_RISE, 0.4f))),
    ),
    OFF(
        "Switch off",
        "The same switch turned back",
        PixelControl.BUTTON,
        Haptic.SWITCH_OFF,
        listOf(steps(p(TICK, 0.6f)), steps(p(CLICK, 0.4f), p(TICK, 0.4f, 40)), steps(p(QUICK_FALL, 0.4f))),
    ),
    LAND(
        "Landing",
        "A tile or sticker lands",
        PixelControl.BUTTON,
        Haptic.DROPPED,
        listOf(
            steps(p(CLICK, 0.8f), p(LOW_TICK, 0.6f, 10)),
            steps(p(THUD, 0.7f)),
            steps(p(QUICK_FALL, 0.6f), p(CLICK, 0.7f)),
            system(SystemEffect.HEAVY_CLICK),
        ),
    ),
    TORN(
        "Sticker torn off",
        "A sticker peels off its stack",
        PixelControl.BUTTON,
        Haptic.STICKER_TORN,
        listOf(steps(p(CLICK), p(QUICK_FALL, delayMs = 20)), steps(p(SPIN, 0.4f)), steps(p(TICK), p(TICK, 0.7f, 30), p(CLICK, delayMs = 30))),
    ),
    CHARGE(
        "Charge before a menu",
        "Builds up while the finger holds, then the heavy click",
        PixelControl.HOLD,
        Haptic.HOLD_CHARGING,
        listOf(
            steps(p(SLOW_RISE)),
            steps(p(QUICK_RISE, 0.6f), p(QUICK_RISE)),
            steps(p(LOW_TICK, 0.4f), p(LOW_TICK, 0.6f, 60), p(LOW_TICK, 0.8f, 50), p(TICK, delayMs = 40)),
            PixelSound.Envelope(sharpness = 0.2f, ms = 320, peak = 1f),
        ),
    ),
    ;

    val presets: List<PixelSound> = listOf(PixelSound.App) + others + PixelSound.None
}
