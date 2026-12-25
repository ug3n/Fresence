package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.WeatherSky
import app.fresence.card.sky.blurBy
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.WeatherCondition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val Now = Instant.parse("2026-09-30T09:00:00Z")
private val PhoneDensities = listOf(2.75f, 3.5f)
private val RadiusX = Regex("radiusX=([0-9.Ee+-]+)")

private class WatchedLayers(private val inner: GraphicsContext) : GraphicsContext by inner {
    val layers = mutableListOf<GraphicsLayer>()

    override fun createGraphicsLayer(): GraphicsLayer = inner.createGraphicsLayer().also { layers += it }
}

private fun Color.premultiplied(): List<Float> = listOf(red * alpha, green * alpha, blue * alpha, alpha)

private fun GraphicsLayer.blurRadius(): Float? = (renderEffect as? BlurEffect)?.let { RadiusX.find(it.toString())?.groupValues?.get(1)?.toFloat() }

@OptIn(ExperimentalTestApi::class)
class SkyBlurLayersTest {
    @Test
    fun aSkyWithBakedCloudsDrawsNoBlurLayerOnAPhone() {
        for (density in PhoneDensities) {
            for (condition in listOf(WeatherCondition.WEATHER_CONDITION_PARTLY, WeatherCondition.WEATHER_CONDITION_CLOUDS)) {
                runComposeUiTest {
                    lateinit var watched: WatchedLayers
                    setContent {
                        val context = LocalGraphicsContext.current
                        watched = remember(context) { WatchedLayers(context) }
                        CompositionLocalProvider(
                            LocalGraphicsContext provides watched,
                            LocalDensity provides Density(density),
                            LocalNow provides mutableStateOf(Now),
                            LocalCloudSprites provides CloudSprites(inline = true),
                        ) {
                            MaterialTheme {
                                Box(Modifier.size(176.dp)) {
                                    WeatherSky(WeatherNow("London", condition, 12.0, sunrise = Now - 4.hours, sunset = Now + 8.hours), wide = false)
                                }
                            }
                        }
                    }
                    onRoot().captureToImage()
                    val radii = watched.layers.mapNotNull { it.blurRadius() }
                    assertTrue(radii.isEmpty(), "$condition at $density: blur radii $radii px drawn under baked clouds")
                }
            }
        }
    }

    @Test
    fun aShrunkBlurLooksLikeTheFullSizeOne() = runComposeUiTest {
        val radius = 48f
        val side = 240
        val cloud: DrawScope.() -> Unit = {
            drawCircle(Color.White, size.minDimension * 0.25f, Offset(size.width * 0.4f, size.height * 0.5f))
            drawCircle(Color(0xFF6080C0), size.minDimension * 0.18f, Offset(size.width * 0.65f, size.height * 0.4f))
        }
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Row {
                    Box(Modifier.size(side.dp).clipToBounds().testTag("full")) {
                        Canvas(Modifier.size(side.dp).graphicsLayer { renderEffect = BlurEffect(radius, radius, TileMode.Decal) }, onDraw = cloud)
                    }
                    Box(Modifier.size(side.dp).clipToBounds().testTag("shrunk")) {
                        val layer = rememberGraphicsLayer()
                        Canvas(Modifier.size(side.dp).blurBy(layer) { radius }, onDraw = cloud)
                    }
                }
            }
        }
        val full = onNodeWithTag("full").captureToImage().toPixelMap()
        val shrunk = onNodeWithTag("shrunk").captureToImage().toPixelMap()
        val diffs = (0 until side).flatMap { y ->
            (0 until side).map { x -> Triple(x, y, full[x, y].premultiplied().zip(shrunk[x, y].premultiplied()).maxOf { (a, b) -> abs(a - b) }) }
        }
        val worst = diffs.maxBy { it.third }
        val mean = diffs.sumOf { it.third.toDouble() } / diffs.size
        val found = "worst ${worst.third * 255} levels at ${worst.first},${worst.second}, mean ${mean * 255} levels"
        assertTrue(worst.third <= 0.06f && mean <= 0.01, "shrunk blur differs: $found")
    }
}
