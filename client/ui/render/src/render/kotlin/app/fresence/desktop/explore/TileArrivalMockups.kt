package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 420
private const val SCALE = 2f
private const val DURATION_MS = 3200
private const val SLOWDOWN = 3

// Tiles of a live card come and go on data: battery arrives at 400 ms, the player leaves at 1400 ms and comes back at 2400 ms
// (`tile-arrival/arrival.mp4`, `arrival-slow.mp4`).
class TileArrivalMockups {
    private val hidden = mutableStateOf(setOf(WidgetKind.BATTERY))
    private var only: WidgetKind? = null

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp)) {
                    Column(Modifier.background(scheme.cardSurface, FsCardShape).padding(12.dp)) {
                        CardGrid(FsOwnPhone, GridKind.DETAIL, photoFile = null, clipFile = null, visibility = { _, view ->
                            if (view.widget.kind in hidden.value || only?.let { view.widget.kind != it } == true) Visibility.HIDDEN else Visibility.SHOWN
                        })
                    }
                    Text("Below the card", Modifier.padding(top = 8.dp))
                }
            }
        }
    }

    private fun record(name: String, slowdown: Int, alone: WidgetKind? = null, phases: (Int) -> Set<WidgetKind> = ::mixed) = scene().use { scene ->
        only = alone
        hidden.value = phases(0)
        scene.settle(waitMs = 500).close()
        saveVideo("tile-arrival/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            hidden.value = phases(ms)
        }
    }

    private fun mixed(ms: Int) = when {
        ms < 400 -> setOf(WidgetKind.BATTERY)
        ms < 1400 -> emptySet()
        ms < 2400 -> setOf(WidgetKind.MEDIA)
        else -> emptySet()
    }

    private fun lone(ms: Int) = if (ms in 1400 until 2400) setOf(WidgetKind.BATTERY) else emptySet()

    @Test
    fun arrival() {
        record("arrival", 1)
        record("arrival-slow", SLOWDOWN)
    }

    @Test
    fun lastTile() {
        record("last-tile", 1, WidgetKind.BATTERY, ::lone)
        record("last-tile-slow", SLOWDOWN, WidgetKind.BATTERY, ::lone)
    }
}
