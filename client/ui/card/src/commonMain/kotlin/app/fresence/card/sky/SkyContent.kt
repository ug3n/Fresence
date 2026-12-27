package app.fresence.card.sky

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalLoopTimes
import app.fresence.card.motion.LoopTime
import app.fresence.card.motion.tileMotion
import app.fresence.uikit.SlowFrame
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.eachSlowFrame
import app.fresence.uikit.rememberFed
import app.fresence.uikit.theme.Motion
import fresence.content.v1.WeatherCondition
import kotlin.math.ceil
import kotlin.time.Duration

internal const val WEATHER_TEXT_FRACTION = 0.45f
private const val FOG_BLUR_FRACTION = 0.12f
private const val GROUND_FADE_FRACTION = 0.3f
internal val SkyFrame: Duration = SlowFrame * 2
private const val NANOS_PER_MS = 1_000_000L
internal const val LAYER_BLUR_LIMIT_PX = 24f
private const val UPSCALE_EDGE_PX = 1

@Composable
internal fun rememberSkyClock(onScreen: () -> Boolean): State<Long> {
    val own = remember { LoopTime() }
    val time = LocalLoopTimes.current?.sky ?: own
    val motion = tileMotion()
    val runs = rememberFed(onScreen, motion) { onScreen() && motion }
    val paused = LocalLivePaused.current
    LaunchedEffect(time, runs, paused) {
        if (!runs) return@LaunchedEffect
        var last: Long? = null
        eachSlowFrame(SkyFrame) { nanos ->
            val now = nanos / NANOS_PER_MS
            last?.let { if (!paused()) time.advance(it, now) }
            last = now
        }
    }
    return time.elapsed
}

internal fun skyArea(groundHeight: Dp): Modifier =
    Modifier.fillMaxSize().padding(bottom = groundHeight).clipToBounds().then(if (groundHeight > 0.dp) Modifier.fadeOutBottom() else Modifier)

private fun Modifier.fadeOutBottom(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val fade = Brush.verticalGradient(0f to Color.Black, 1f - GROUND_FADE_FRACTION to Color.Black, 1f to Color.Transparent)
    onDrawWithContent {
        drawContent()
        drawRect(fade, blendMode = BlendMode.DstIn)
    }
}

internal fun Modifier.blurBy(layer: GraphicsLayer, radiusOf: (Size) -> Float): Modifier = drawWithContent {
    val radius = radiusOf(size)
    if (radius <= 0f) {
        drawContent()
        return@drawWithContent
    }
    val shrink = ceil(radius / LAYER_BLUR_LIMIT_PX)
    layer.renderEffect = BlurEffect(radius / shrink, radius / shrink, TileMode.Decal)
    val edge = UPSCALE_EDGE_PX
    layer.record(IntSize(ceil(size.width / shrink).toInt() + 2 * edge, ceil(size.height / shrink).toInt() + 2 * edge)) {
        translate(edge.toFloat(), edge.toFloat()) {
            scale(1f / shrink, Offset.Zero) { this@drawWithContent.drawContent() }
        }
    }
    scale(shrink, Offset.Zero) {
        translate(-edge.toFloat(), -edge.toFloat()) { drawLayer(layer) }
    }
}

@Stable
internal class SkyReveal {
    private val fade = Animatable(0f)
    private var shownAtOnce by mutableStateOf(false)
    var size by mutableStateOf(Size.Zero)
        private set
    val value: Float get() = if (shownAtOnce) 1f else fade.value

    fun measured(size: Size, entering: Boolean, ready: () -> Boolean) {
        val first = this.size.minDimension <= 0f
        this.size = size
        if (first && !entering && ready()) shownAtOnce = true
    }

    suspend fun fadeIn() {
        fade.animateTo(1f, Motion.valueFill)
    }
}

@Composable
internal fun rememberSkyColors(warmth: Float): SkyColors {
    val scheme = MaterialTheme.colorScheme
    val content = LocalContentColor.current
    return remember(content, scheme.primary, scheme.inversePrimary, scheme.scrim, warmth) {
        SkyColors(content, scheme.primary, scheme.inversePrimary, scheme.scrim, warmth)
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
@NonRestartableComposable
internal fun BoxScope.SkyContent(weather: WeatherNow?, painter: () -> SkyPainter, groundHeight: Dp, clock: () -> Long, travel: () -> SkyTravel) {
    val sky = skyArea(groundHeight)
    val scene = derivedAtMinute(weather) { at -> SkyLayers(SkyScene(weather, at)) }
    val colors = rememberSkyColors(scene.warmth)
    Canvas(Modifier.matchParentSize()) { with(painter()) { drawTone(colors) } }
    Box(sky) { SkyBehindClouds(scene, colors, painter, clock) }
    if (scene.night) Canvas(Modifier.matchParentSize()) { drawRect(colors.nightWash, alpha = painter().scene.twilight.washIn(colors.darkTheme)) }
    Box(sky) {
        if (scene.dusk) Canvas(Modifier.fillMaxSize()) { with(painter()) { drawDuskGlare(colors) } }
        if (scene.precipitation) SkyPrecipitation(scene, colors, painter, clock, travel)
        SkyOverlays(scene, colors, painter, clock, travel)
    }
}

@Composable
@NonRestartableComposable
private fun BoxScope.SkyBehindClouds(scene: SkyLayers, colors: SkyColors, painter: () -> SkyPainter, clock: () -> Long) {
    if (scene.showsRainbow) {
        val mask = remember(painter) { derivedStateOf { painter().precipitationMask() } }
        val groundFade = remember(painter) { derivedStateOf { painter().rainbowGroundFade() } }
        Canvas(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            with(painter()) { drawRainbow(colors) }
            drawRect(mask.value, blendMode = BlendMode.DstIn)
            drawRect(groundFade.value, blendMode = BlendMode.DstIn)
        }
    }
    if (scene.showsSun) Canvas(Modifier.matchParentSize()) { with(painter()) { drawClear(colors, clock() % SKY_LOOP_MS) } }
    if (scene.fog) {
        val layer = rememberGraphicsLayer()
        Canvas(Modifier.matchParentSize().blurBy(layer) { it.maxDimension * FOG_BLUR_FRACTION }) {
            with(painter()) { drawFog(colors, clock() % SKY_LOOP_MS) }
        }
    }
}

@Composable
@NonRestartableComposable
private fun BoxScope.SkyPrecipitation(scene: SkyLayers, colors: SkyColors, painter: () -> SkyPainter, clock: () -> Long, travel: () -> SkyTravel) {
    val sprites = LocalCloudSprites.current
    Canvas(Modifier.matchParentSize()) { with(painter()) { drawPrecipitation(colors, clock() % SKY_LOOP_MS, travel()) } }
    if (!scene.showsClouds) return
    Canvas(Modifier.matchParentSize()) { with(painter()) { drawClouds(sprites, colors, travel()) } }
    if (painter().wet) Canvas(Modifier.matchParentSize()) { with(painter()) { drawPrecipitationAhead(colors, clock() % SKY_LOOP_MS, travel()) } }
}

@Composable
@NonRestartableComposable
private fun BoxScope.SkyOverlays(scene: SkyLayers, colors: SkyColors, painter: () -> SkyPainter, clock: () -> Long, travel: () -> SkyTravel) {
    if (scene.showsLeaves) Canvas(Modifier.matchParentSize()) { with(painter()) { drawLeaves(colors, travel()) } }
    if (scene.mist) Canvas(Modifier.matchParentSize()) { with(painter()) { drawMist(colors, clock() % SKY_LOOP_MS) } }
    if (scene.showsFlash) Canvas(Modifier.matchParentSize()) { with(painter()) { drawFlash(colors, clock() % SKY_LOOP_MS) } }
    if (scene.showsFrost) Canvas(Modifier.matchParentSize()) { with(painter()) { drawFrost(colors) } }
    if (scene.showsDust) Canvas(Modifier.matchParentSize()) { with(painter()) { drawDust(colors, clock() % SKY_LOOP_MS) } }
}

internal fun DrawScope.drawUnreadTone(painter: SkyPainter, colors: SkyColors) {
    with(painter) { drawTone(colors) }
    if (!painter.scene.isDay) drawRect(colors.nightWash, alpha = painter.scene.twilight.washIn(colors.darkTheme))
}

internal data class SkyLayers(
    val showsRainbow: Boolean,
    val showsSun: Boolean,
    val fog: Boolean,
    val mist: Boolean,
    val night: Boolean,
    val precipitation: Boolean,
    val showsClouds: Boolean,
    val showsFlash: Boolean,
    val showsFrost: Boolean,
    val showsDust: Boolean,
    val warmth: Float,
    val dusk: Boolean,
    val showsLeaves: Boolean,
) {
    constructor(scene: SkyScene) : this(
        scene.showsRainbow, scene.showsSun, scene.condition == WeatherCondition.WEATHER_CONDITION_FOG,
        scene.haze > 0f && scene.condition != WeatherCondition.WEATHER_CONDITION_FOG, !scene.isDay,
        scene.showsClouds || scene.showsWind || scene.showsHaze,
        scene.showsClouds, scene.showsFlash, scene.showsFrost, scene.showsDust, scene.warmth, scene.twilight.active, scene.showsLeaves,
    )
}
