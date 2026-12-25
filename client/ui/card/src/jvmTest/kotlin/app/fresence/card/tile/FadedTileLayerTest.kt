package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant
import fresence.content.v1.ComputerTile as ComputerSpec

private val Now = Instant.parse("2026-12-01T12:00:00Z")

@Composable
private fun Host(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalNow provides remember { mutableStateOf(Now) }, LocalZone provides TimeZone.UTC) {
        MaterialTheme { BoxWithConstraints(Modifier.size(180.dp, 84.dp)) { content() } }
    }
}

@OptIn(ExperimentalTestApi::class)
class FadedTileLayerTest {
    @Test
    fun aDimmedComputerTileFadesWithoutAnAlphaSaveLayerPerFrame() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), computer = ComputerSpec(device = ByteString.of(1), elements = listOf("cpu")))
        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), null, offline = false), null)
        setContent { Host { ComputerTile(view, dimmed = true, Modifier.size(180.dp, 84.dp)) } }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertNoAutoAlphaLayer(fadedLayers())
    }

    @Test
    fun anOfflineTileFadesWithoutAnAlphaSaveLayerPerFrame() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), forms = listOf(Form.FORM_TIMER), measure = MeasureTile())
        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), null, offline = true), null)
        setContent { Host { WidgetTile(view, photoFile = null, clipFile = null, dimmed = false, Modifier.size(180.dp, 84.dp)) } }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertNoAutoAlphaLayer(fadedLayers())
    }

    private fun assertNoAutoAlphaLayer(layers: List<Pair<Float, CompositingStrategy>>) {
        assertTrue(layers.isNotEmpty(), "the tile has no faded layer at all, the test looks at the wrong tile")
        layers.forEach { (alpha, strategy) ->
            assertTrue(strategy != CompositingStrategy.Auto, "a layer at alpha $alpha is Auto: the compositor saves a layer for it every frame")
        }
    }

    private fun ComposeUiTest.fadedLayers(): List<Pair<Float, CompositingStrategy>> {
        val seen = mutableSetOf<LayoutInfo>()
        val found = mutableListOf<Pair<Float, CompositingStrategy>>()
        fun visit(node: SemanticsNode) {
            var info: LayoutInfo? = node.layoutInfo
            while (info != null && seen.add(info)) {
                val size = Size(info.width.toFloat(), info.height.toFloat())
                info.getModifierInfo().forEach { modifierInfo ->
                    val elements = (modifierInfo.modifier as? InspectableValue)?.inspectableElements?.associate { it.name to it.value }.orEmpty()

                    @Suppress("UNCHECKED_CAST")
                    val block = elements["block"] as? GraphicsLayerScope.() -> Unit
                    val probe = LayerProbe(size).also { block?.invoke(it) }
                    if (block != null && probe.alpha < 1f) found += probe.alpha to probe.compositingStrategy
                }
                info = info.parentInfo
            }
            node.children.forEach(::visit)
        }
        visit(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return found
    }

    private class LayerProbe(override val size: Size) : GraphicsLayerScope {
        override var scaleX = 1f
        override var scaleY = 1f
        override var alpha = 1f
        override var translationX = 0f
        override var translationY = 0f
        override var shadowElevation = 0f
        override var rotationX = 0f
        override var rotationY = 0f
        override var rotationZ = 0f
        override var cameraDistance = 8f
        override var transformOrigin = TransformOrigin.Center
        override var shape: Shape = RectangleShape
        override var clip = false
        override var compositingStrategy = CompositingStrategy.Auto
        override val density = 1f
        override val fontScale = 1f
    }

    private companion object {
        const val SETTLE_MS = 2_000L
    }
}
