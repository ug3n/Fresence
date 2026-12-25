package app.fresence.ui.security

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.security_friend
import app.fresence.ui.resources.story_server
import app.fresence.ui.resources.story_you
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private const val PACKET_Y = 0.3f
private const val HOP = 0.1f
private const val PULSE = 0.1f

private const val TRANSIT_MS = 8000
private const val FLICKER_TICKS = 10

private const val SAMPLE = "Mossmail"
private const val CIPHER_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

internal const val TERMINAL_DIM = 0.6f
internal val TerminalBackground = Color(0xFF0F1417)
internal val TerminalInk = Color(0xFFDDE4E1)

@Composable
internal fun terminalAccent(): Color = MaterialTheme.colorScheme.let { if (it.surface.luminance() < 0.5f) it.primary else it.inversePrimary }

internal fun scramble(plain: String, count: Int, seed: Int): String {
    val random = Random(seed)
    return buildString {
        plain.forEachIndexed { i, ch -> append(if (i < count) CIPHER_ALPHABET[random.nextInt(CIPHER_ALPHABET.length)] else ch) }
    }
}

private fun hop(leg: Float) = PACKET_Y - HOP * sin(PI.toFloat() * leg)

private class Route(val leg1: Float, val leg2: Float) {
    val x = if (leg2 > 0f) mix(MIDDLE, RIGHT, leg2) else mix(LEFT, MIDDLE, leg1)
    val y = if (leg2 > 0f) hop(leg2) else hop(leg1)
    val offset get() = Offset(x, y)
}

private fun transitDecrypted(t: Float) = ramp(t, 0.74f, 0.84f)
private fun transitSealedShare(t: Float) = ramp(t, 0.1f, 0.22f) - transitDecrypted(t)
private fun transitRoute(t: Float) = Route(travel(t, 0.28f, 0.4f), travel(t, 0.56f, 0.68f))

@Composable
internal fun TransitScene() {
    val c = MaterialTheme.colorScheme
    val t = rememberLoop(TRANSIT_MS)
    val lit = { transitDecrypted(t.value) * (1f - ramp(t.value, 0.95f, 1f)) }
    val sealed by remember { derivedStateOf { transitSealedShare(t.value) >= 0.5f } }
    val packetText by remember {
        derivedStateOf {
            val share = transitSealedShare(t.value)
            scramble(SAMPLE, (SAMPLE.length * share).roundToInt(), (share * FLICKER_TICKS).toInt())
        }
    }
    Box(Modifier.fillMaxSize()) {
        Links(Offset(LEFT, NODE_Y) to Offset(RIGHT, NODE_Y))
        Station(LEFT, NODE_Y, "smartphone", stringResource(Res.string.story_you), c.primaryContainer, c.onPrimaryContainer)
        Station(
            MIDDLE,
            NODE_Y,
            "dns",
            stringResource(Res.string.story_server),
            c.surfaceContainerHighest,
            c.onSurfaceVariant,
            scale = { 1f + PULSE * bump(t.value, 0.48f, 0.07f) },
        )
        Badge(MIDDLE, NODE_Y, "visibility_off", c.inverseSurface, c.inverseOnSurface, scale = { 1f + 0.5f * bump(t.value, 0.48f, 0.07f) })
        Station(
            RIGHT, NODE_Y, "smartphone", stringResource(Res.string.security_friend),
            c.surfaceContainerHighest, c.onSurfaceVariant,
            scale = { 1f + PULSE * bump(t.value, 0.86f, 0.04f) },
            litContainer = c.primaryContainer, litInk = c.onPrimaryContainer, lit = lit,
        )
        Packet(
            pos = { transitRoute(t.value).offset },
            text = packetText,
            icon = if (sealed) "lock" else "sports_esports",
            container = if (sealed) c.inverseSurface else c.primary,
            ink = if (sealed) c.inverseOnSurface else c.onPrimary,
            alpha = { fade(t.value) },
        )
    }
}
