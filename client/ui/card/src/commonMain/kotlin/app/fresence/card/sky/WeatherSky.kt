package app.fresence.card.sky

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.motion.LocalEntering
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalLoopTimes
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.motion.LoopTime
import app.fresence.card.motion.ON_SCREEN_FRACTION
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.minute
import app.fresence.uikit.rememberFed
import app.fresence.uikit.theme.Motion
import fresence.content.v1.WeatherCondition
import kotlinx.coroutines.delay
import kotlin.math.ceil

internal const val WEATHER_TEXT_FRACTION = 0.45f
private const val FOG_BLUR_FRACTION = 0.12f
private const val GROUND_FADE_FRACTION = 0.3f
internal const val SKY_FRAME_MS = 1000L / 15
internal const val LAYER_BLUR_LIMIT_PX = 24f
private const val UPSCALE_EDGE_PX = 1

@Composable
private fun rememberSkyClock(onScreen: () -> Boolean): State<Long> {
    val own = remember { LoopTime() }
    val time = LocalLoopTimes.current?.sky ?: own
    val motion = tileMotion()
    val runs = rememberFed(onScreen, motion) { onScreen() && motion }
    val paused = LocalLivePaused.current
    LaunchedEffect(time, runs, paused) {
        if (!runs) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (true) {
            delay(SKY_FRAME_MS)
            val now = withFrameMillis { it }
            if (!paused()) time.advance(last, now)
            last = now
        }
    }
    return time.elapsed
}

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
@Suppress("ktlint:standard:max-line-length")
internal fun WeatherSky(
    weather: WeatherNow?,
    wide: Boolean,
    modifier: Modifier = Modifier,
    textShare: Float = WEATHER_TEXT_FRACTION,
    groundHeight: Dp = 0.dp,
    seed: Int = 0,
    reveal: SkyReveal = remember { SkyReveal() },
) {
    val sprites = LocalCloudSprites.current
    val minute = minute()
    val painter =
        remember(weather, wide, textShare, minute, sprites, seed) {
            derivedStateOf { SkyPainter(SkyScene(weather, minute.value), wide, textShare, sprites.leaves, seed) }
        }
    val scene = derivedAtMinute(weather) { at -> SkyLayers(SkyScene(weather, at)) }
    val scheme = MaterialTheme.colorScheme
    val content = LocalContentColor.current
    val colors = remember(content, scheme.primary, scheme.inversePrimary, scheme.scrim, scene.warmth) {
        SkyColors(content, scheme.primary, scheme.inversePrimary, scheme.scrim, scene.warmth)
    }
    val presence = rememberScreenPresence(ON_SCREEN_FRACTION)
    val clock = rememberSkyClock { presence.visible }
    val sky = Modifier.fillMaxSize().padding(bottom = groundHeight).clipToBounds().then(if (groundHeight > 0.dp) Modifier.fadeOutBottom() else Modifier)
    val arrived = LocalTileValue.current
    val entering = LocalEntering.current
    val ready by remember(weather, painter, sprites, scene.showsClouds) {
        derivedStateOf { !scene.showsClouds || reveal.size.minDimension > 0f && painter.value.cloudsBaked(sprites, reveal.size) }
    }
    LaunchedEffect(ready) {
        if (ready) reveal.fadeIn()
    }
    val unread = remember { mutableStateOf<Pair<SkyPainter, SkyColors>?>(null) }
    SideEffect { if (unread.value == null) unread.value = painter.value to colors }
    Box(modifier.fillMaxSize().clipToBounds().then(presence.tracker).graphicsLayer { alpha = arrived() }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - reveal.value }) {
            val (tone, toneColors) = unread.value ?: return@Canvas
            if (reveal.value < 1f) drawUnreadTone(tone, toneColors)
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }) {
            Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawTone(colors) } }
            val mask = remember(painter) { derivedStateOf { painter.value.precipitationMask() } }
            Box(sky) {
                if (scene.showsRainbow) {
                    val groundFade = remember(painter) { derivedStateOf { painter.value.rainbowGroundFade() } }
                    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                        with(painter.value) { drawRainbow(colors) }
                        drawRect(mask.value, blendMode = BlendMode.DstIn)
                        drawRect(groundFade.value, blendMode = BlendMode.DstIn)
                    }
                }
                if (scene.showsSun) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawClear(colors, clock.value % SKY_LOOP_MS) } }
                if (scene.fog) {
                    val layer = rememberGraphicsLayer()
                    Canvas(Modifier.fillMaxSize().blurBy(layer) { it.maxDimension * FOG_BLUR_FRACTION }) {
                        with(painter.value) { drawFog(colors, clock.value % SKY_LOOP_MS) }
                    }
                }
            }
            if (scene.night) Canvas(Modifier.fillMaxSize()) { drawRect(colors.nightWash, alpha = painter.value.scene.twilight.washIn(colors.darkTheme)) }
            Box(sky.onSizeChanged { reveal.measured(it.toSize(), entering) { ready } }) {
                if (scene.dusk) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawDuskGlare(colors) } }
                if (scene.precipitation) {
                    Box(Modifier.fillMaxSize()) {
                        Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawPrecipitation(colors, clock.value % SKY_LOOP_MS) } }
                        if (scene.showsClouds) {
                            Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawClouds(sprites, colors, clock.value) } }
                            if (painter.value.wet) {
                                Canvas(Modifier.fillMaxSize()) {
                                    with(painter.value) {
                                        drawPrecipitationAhead(
                                            colors,
                                            clock.value % SKY_LOOP_MS,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (scene.showsLeaves) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawLeaves(colors, clock.value % SKY_LOOP_MS) } }
                if (scene.mist) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawMist(colors, clock.value % SKY_LOOP_MS) } }
                if (scene.showsFlash) {
                    Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawFlash(colors, clock.value % SKY_LOOP_MS) } }
                }
                if (scene.showsFrost) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawFrost(colors) } }
                if (scene.showsDust) Canvas(Modifier.fillMaxSize()) { with(painter.value) { drawDust(colors, clock.value % SKY_LOOP_MS) } }
            }
        }
    }
}

private fun DrawScope.drawUnreadTone(painter: SkyPainter, colors: SkyColors) {
    with(painter) { drawTone(colors) }
    if (!painter.scene.isDay) drawRect(colors.nightWash, alpha = painter.scene.twilight.washIn(colors.darkTheme))
}

private data class SkyLayers(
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
