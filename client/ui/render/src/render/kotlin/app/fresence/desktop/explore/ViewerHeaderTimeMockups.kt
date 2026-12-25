package app.fresence.desktop.explore

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.resources.demo_ferris_wheel
import app.fresence.card.resources.demo_mountains
import app.fresence.desktop.RenderSchemes
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.uikit.theme.fresenceTypography
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import app.fresence.card.resources.Res as CardRes

private const val SCALE = 2f
private const val OUTER_WIDTH_DP = 430
private const val OUTER_HEIGHT_DP = 884
private const val PHONE_WIDTH_DP = 390
private const val PHONE_HEIGHT_DP = 844
private const val PAGE_WIDTH_DP = 358
private const val PAGE_GAP_DP = 16
private const val SLOT_DP = 96
private const val DURATION_MS = 1600
private const val SWIPE_FROM_MS = 300
private const val SWIPE_TO_MS = 1100
private const val SLOWDOWN = 3
private const val OUT = "viewer-header-time"

private val TIMES = listOf("40 min ago", "2 h ago")

private enum class TimeLook(val letter: String) {
    A("a-current"),
    B("b-switch-at-half"),
    C("c-rides-the-page"),
    D("d-switch-on-settle"),
}

class ViewerHeaderTimeMockups {
    @Test
    fun swipes() {
        TimeLook.entries.forEach { look ->
            listOf(look.letter to 1, "${look.letter}-slow" to SLOWDOWN).forEach { (name, slowdown) ->
                val position = mutableFloatStateOf(0f)
                scene(look, position).use { scene ->
                    scene.settle(waitMs = 500).close()
                    saveVideo("$OUT/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms -> position.floatValue = positionAt(ms) }
                }
            }
            listOf(0.3f to "early", 0.5f to "mid").forEach { (at, name) ->
                val position = mutableFloatStateOf(at)
                scene(look, position).use { saveMockup("$OUT/${look.letter}-$name", it.settle(waitMs = 500)) }
            }
        }
    }

    private fun positionAt(ms: Int): Float {
        val t = ((ms - SWIPE_FROM_MS).toFloat() / (SWIPE_TO_MS - SWIPE_FROM_MS)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun scene(look: TimeLook, position: MutableFloatState) =
        ImageComposeScene((OUTER_WIDTH_DP * SCALE).toInt(), (OUTER_HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val colors = RenderSchemes[0]()
            MaterialTheme(colorScheme = colors, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF1B1B1F)), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(PHONE_WIDTH_DP.dp, PHONE_HEIGHT_DP.dp).clip(RoundedCornerShape(40.dp)).background(Color.Black)) {
                            Viewer(look) { position.floatValue }
                            Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(100.dp, 28.dp).background(Color(0xFF111111), CircleShape))
                        }
                    }
                }
            }
        }

    @Composable
    private fun Viewer(look: TimeLook, position: () -> Float) {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize().padding(top = 56.dp, bottom = 32.dp)) {
            Row(
                Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).background(colors.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Text("I", color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text("Ilya", color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Last seen 3 h ago",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HeaderTime(look, position)
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                Photo(CardRes.drawable.demo_mountains, 358, 330, 0, position)
                Photo(CardRes.drawable.demo_ferris_wheel, 248, 330, 1, position)
            }
            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).background(colors.surfaceContainerHigh, CircleShape))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 1).forEach { page ->
                        val on = 1f - abs(page - position()).coerceAtMost(1f)
                        Box(Modifier.size(width = 24.dp, height = 10.dp).background(Color.White.copy(alpha = 0.25f + 0.65f * on), RoundedCornerShape(5.dp)))
                    }
                }
                Box(Modifier.size(56.dp).background(colors.surfaceContainerHigh, CircleShape))
            }
        }
    }

    @Composable
    private fun Photo(file: DrawableResource, width: Int, height: Int, page: Int, position: () -> Float) {
        val pitch = PAGE_WIDTH_DP + PAGE_GAP_DP
        Image(
            painterResource(file),
            null,
            Modifier.size(width.dp, height.dp).graphicsLayer { translationX = (page - position()) * pitch * density }.clip(RoundedCornerShape(24.dp)),
            contentScale = ContentScale.Crop,
        )
    }

    @Composable
    private fun HeaderTime(look: TimeLook, position: () -> Float) {
        val slot = Modifier.width(SLOT_DP.dp)
        Box(slot.clipToBounds(), contentAlignment = Alignment.CenterEnd) {
            TIMES.forEachIndexed { page, text ->
                Text(
                    text,
                    Modifier.graphicsLayer {
                        val p = position()
                        when (look) {
                            TimeLook.A -> alpha = 1f - abs(page - p).coerceAtMost(1f)
                            TimeLook.B -> alpha = if (p.roundToInt() == page) abs(1f - 2 * p) else 0f
                            TimeLook.C -> translationX = (page - p) * SLOT_DP * density
                            TimeLook.D -> alpha = settleAlpha(p, page)
                        }
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }

    private fun settleAlpha(p: Float, page: Int): Float {
        val into = ((p - 0.8f) / 0.2f).coerceIn(0f, 1f)
        val out = (into * 2).coerceIn(0f, 1f)
        val enter = (into * 2 - 1).coerceIn(0f, 1f)
        return if (page == 0) 1f - out else enter
    }
}
