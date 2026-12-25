package app.fresence.lab

import android.os.VibrationEffect
import app.fresence.platform.haptic.HapticRendering
import app.fresence.platform.haptic.Segment
import app.fresence.uikit.Haptic

private const val CATALOG_PREFIX = "oplus_"
private const val SHORT_MS = 60
private const val MEDIUM_MS = 250

internal enum class LabControl { BUTTON, HOLD }

internal enum class Strength(val title: String, val level: Int) {
    SOFT("Soft", 800),
    MEDIUM("Medium", 1600),
    STRONG("Strong", 2400),
}

internal sealed interface LabSound {
    data class App(val haptic: Haptic) : LabSound
    data class Oplus(val id: Int) : LabSound
    data class Android(val rendering: HapticRendering) : LabSound
}

internal class Variant(val name: String, val sound: LabSound)

internal data class LabPick(val variant: String, val strength: Strength) {
    val label: String get() = if (catalogSound(variant) != null) "$variant@${strength.level}" else variant
}

internal enum class LabEvent(val title: String, val action: String, val control: LabControl, val now: Haptic, others: List<Variant>) {
    SEND("Photo sent", "Send", LabControl.BUTTON, Haptic.SENT, oplus(2, 53, 49, 367)),
    ERROR(
        "Something failed",
        "Fail",
        LabControl.BUTTON,
        Haptic.SEND_FAILED,
        oplus(154, 153, 76) +
            Variant("system_double", LabSound.Android(HapticRendering.Predefined(VibrationEffect.EFFECT_DOUBLE_CLICK))) +
            wave("wave_two_hits", 20L to 200, 90L to 0, 20L to 200),
    ),
    LAND("Tile or sticker lands", "Drop", LabControl.BUTTON, Haptic.DROPPED, oplus(69, 2, 73, 49)),
    LIFT("Tile lifted", "Lift", LabControl.BUTTON, Haptic.TILE_LIFTED, oplus(68, 9, 69, 367)),
    JOIN("Joined a room", "Join", LabControl.BUTTON, Haptic.JOINED, oplus(53, 50, 74, 156)),
    CHARGE(
        "Charge before a menu",
        "Hold here",
        LabControl.HOLD,
        Haptic.HOLD_CHARGING,
        oplus(50, 70, 73) +
            wave("wave_soft", 80L to 20, 80L to 40, 80L to 65, 80L to 95) +
            Variant("silent", LabSound.Android(HapticRendering.Silent)),
    ),
    ;

    val variants: List<Variant> = listOf(Variant("now", LabSound.App(now))) + others
}

private fun oplus(vararg ids: Int): List<Variant> = ids.map { Variant(oplusName(it), LabSound.Oplus(it)) }

private fun wave(name: String, vararg segments: Pair<Long, Int>) =
    Variant(name, LabSound.Android(HapticRendering.Waveform(segments.map { (ms, amplitude) -> Segment(ms, amplitude) })))

internal fun oplusName(id: Int) = "$CATALOG_PREFIX$id"

private fun catalogSound(name: String): LabSound? = name.removePrefix(CATALOG_PREFIX).toIntOrNull()?.let { LabSound.Oplus(it) }

internal fun LabEvent.sound(name: String): LabSound? = variants.firstOrNull { it.name == name }?.sound ?: catalogSound(name)

internal class CatalogEffect(val id: Int, val ms: Int, val title: String)

internal enum class CatalogGroup(val title: String, private val lengths: IntRange) {
    SHORT("Short, up to $SHORT_MS ms", 0..SHORT_MS),
    MEDIUM("Medium, up to $MEDIUM_MS ms", SHORT_MS + 1..MEDIUM_MS),
    LONG("Long", MEDIUM_MS + 1..Int.MAX_VALUE),
    ;

    val effects: List<CatalogEffect> get() = OplusCatalog.filter { it.ms in lengths }
}

private val OplusCatalog = listOf(
    CatalogEffect(288, 14, "clicky press"),
    CatalogEffect(289, 14, "linear press"),
    CatalogEffect(303, 26, "key up"),
    CatalogEffect(305, 26, "weak key up"),
    CatalogEffect(12, 29, "key slide"),
    CatalogEffect(68, 30, "weak grain"),
    CatalogEffect(9, 30, "big scale"),
    CatalogEffect(0, 35, "weakest"),
    CatalogEffect(302, 35, "key down"),
    CatalogEffect(304, 35, "weak key down"),
    CatalogEffect(157, 36, "keyboard weak"),
    CatalogEffect(158, 36, "keyboard medium"),
    CatalogEffect(159, 36, "keyboard strong"),
    CatalogEffect(11, 37, "key click"),
    CatalogEffect(1, 45, "weak"),
    CatalogEffect(69, 45, "strong grain"),
    CatalogEffect(13, 50, "sniper"),
    CatalogEffect(152, 66, "level step"),
    CatalogEffect(367, 80, "recent tasks"),
    CatalogEffect(368, 80, "virtual key"),
    CatalogEffect(49, 80, "3D touch"),
    CatalogEffect(2, 110, "moderate"),
    CatalogEffect(53, 110, "rush"),
    CatalogEffect(154, 146, "level edge"),
    CatalogEffect(167, 151, "assistant"),
    CatalogEffect(406, 155, "lock screen"),
    CatalogEffect(409, 187, "screenshot"),
    CatalogEffect(73, 200, "attach"),
    CatalogEffect(55, 210, "double kill"),
    CatalogEffect(54, 220, "first blood"),
    CatalogEffect(75, 230, "kill"),
    CatalogEffect(430, 260, "slider key"),
    CatalogEffect(407, 266, "fingerprint added"),
    CatalogEffect(76, 290, "double kill 2"),
    CatalogEffect(153, 297, "volume edge"),
    CatalogEffect(308, 330, "alert slider"),
    CatalogEffect(471, 350, "clear history"),
    CatalogEffect(472, 350, "clear tasks"),
    CatalogEffect(50, 350, "spread out"),
    CatalogEffect(70, 350, "long"),
    CatalogEffect(3, 480, "triple"),
    CatalogEffect(74, 620, "breathe out"),
    CatalogEffect(527, 650, "circle to search"),
    CatalogEffect(156, 709, "fingerprint ok"),
)
