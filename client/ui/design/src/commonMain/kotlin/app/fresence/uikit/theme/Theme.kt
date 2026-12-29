@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.LocalSymbolGlyphs
import app.fresence.uikit.rememberSymbolGlyphs
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.google_sans
import app.fresence.uikit.resources.google_sans_code
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.FontResource

private val LightColors = lightColorScheme(
    primary = Color(0xFF000000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3B3B3B),
    primaryFixedDim = Color(0xFFFFFFFF),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFFC6C6C6),
    secondary = Color(0xFF5E5E5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E2E2),
    onSecondaryContainer = Color(0xFF1B1B1B),
    tertiary = Color(0xFF474747),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDADADA),
    onTertiaryContainer = Color(0xFF1B1B1B),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF9F9F9),
    onBackground = Color(0xFF1B1B1B),
    surface = Color(0xFFF9F9F9),
    onSurface = Color(0xFF1B1B1B),
    surfaceVariant = Color(0xFFE2E2E2),
    onSurfaceVariant = Color(0xFF474747),
    surfaceTint = Color(0xFF000000),
    inverseSurface = Color(0xFF303030),
    inverseOnSurface = Color(0xFFF1F1F1),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFFC6C6C6),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF9F9F9),
    surfaceDim = Color(0xFFDADADA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F3),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFE2E2E2),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF1B1B1B),
    primaryContainer = Color(0xFFD4D4D4),
    primaryFixedDim = Color(0xFFFFFFFF),
    onPrimaryContainer = Color(0xFF000000),
    inversePrimary = Color(0xFF474747),
    secondary = Color(0xFFC6C6C6),
    onSecondary = Color(0xFF303030),
    secondaryContainer = Color(0xFF474747),
    onSecondaryContainer = Color(0xFFE2E2E2),
    tertiary = Color(0xFFE2E2E2),
    onTertiary = Color(0xFF303030),
    tertiaryContainer = Color(0xFF474747),
    onTertiaryContainer = Color(0xFFE2E2E2),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF131313),
    onBackground = Color(0xFFE2E2E2),
    surface = Color(0xFF131313),
    onSurface = Color(0xFFE2E2E2),
    surfaceVariant = Color(0xFF474747),
    onSurfaceVariant = Color(0xFFC6C6C6),
    surfaceTint = Color(0xFFFFFFFF),
    inverseSurface = Color(0xFFE2E2E2),
    inverseOnSurface = Color(0xFF303030),
    outline = Color(0xFF919191),
    outlineVariant = Color(0xFF474747),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF393939),
    surfaceDim = Color(0xFF131313),
    surfaceContainerLowest = Color(0xFF0E0E0E),
    surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainer = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    surfaceContainerHighest = Color(0xFF353535),
)

val LocalDarkColorScheme = staticCompositionLocalOf { DarkColors }

val QrInk = Color(0xFF10201D)
val QrPlate = Color.White

/** The light that runs over a tile just drawn. */
val Glare = Color.White

val PaperKnob = Color.White.copy(alpha = 0.95f)

internal val BundledWeights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

@Composable
private fun bundledFamily(font: FontResource): FontFamily = FontFamily(BundledWeights.map { Font(font, it) })

// FontFamily.Monospace crashes Compose Desktop on Linux without Noto, DejaVu or Roboto Mono installed.
val MonoFamily: FontFamily
    @Composable get() = bundledFamily(Res.font.google_sans_code)

@Composable
fun flexFamily(width: Float, weight: Int, round: Float = 0f): FontFamily = flexVariation(FontWeight(weight), flexSettings(width, weight, round))

internal fun flexSettings(width: Float, weight: Int, round: Float) =
    FontVariation.Settings(FontVariation.width(width), FontVariation.weight(weight), FontVariation.Setting("ROND", round))

private val Cyrillic = '\u0400'..'\u04FF'

@Composable
fun flexFamilyFor(text: String, width: Float, weight: Int, round: Float = 0f): FontFamily =
    if (text.any { it in Cyrillic }) bundledFamily(Res.font.google_sans) else flexFamily(width, weight, round)

@Composable
fun fresenceTypography(): Typography {
    val family = bundledFamily(Res.font.google_sans)
    return remember(family) {
        fun TextStyle.sans() = copy(fontFamily = family)
        with(Typography()) {
            Typography(
                displayLarge.sans(), displayMedium.sans(), displaySmall.sans(),
                headlineLarge.sans(), headlineMedium.sans(), headlineSmall.sans(),
                titleLarge.sans(), titleMedium.sans(), titleSmall.sans(),
                bodyLarge.sans(), bodyMedium.sans(), bodySmall.sans(),
                labelLarge.sans(), labelMedium.sans(), labelSmall.sans(),
            )
        }
    }
}

fun fallbackColorScheme(dark: Boolean): ColorScheme = if (dark) DarkColors else LightColors

val ColorScheme.fresh: Color get() = primaryFixedDim

@Composable
fun FresenceTheme(dynamicColors: DynamicColors?, content: @Composable () -> Unit) {
    val symbols = LocalSymbolFamily.current ?: Font(Res.font.material_symbols_rounded).let { font -> remember(font) { FontFamily(font) } }
    val glyphs = LocalSymbolGlyphs.current ?: rememberSymbolGlyphs()
    MaterialTheme(colorScheme = fresenceColorScheme(dynamicColors), motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
        CompositionLocalProvider(
            LocalIndication provides StateLayerIndication,
            LocalRippleConfiguration provides null,
            LocalSymbolFamily provides symbols,
            LocalSymbolGlyphs provides glyphs,
            LocalDarkColorScheme provides (dynamicColors?.scheme(true) ?: DarkColors),
            content = content,
        )
    }
}

private const val PRESSED_LAYER_ALPHA = 0.12f
private const val FOCUSED_LAYER_ALPHA = 0.10f
private const val HOVERED_LAYER_ALPHA = 0.08f

object StateLayerIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = StateLayerNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === StateLayerIndication

    override fun hashCode(): Int = StateLayerIndication::class.hashCode()
}

val TextFocusBleed = 6.dp

data class FocusLayer(private val shape: Shape, private val color: Color = Color.Unspecified, private val bleed: Dp = 0.dp) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = StateLayerNode(interactionSource, shape, true, bleed, color)
}

private suspend fun Animatable<Float, *>.followStateLayer(source: InteractionSource, focusOnly: Boolean = false) = coroutineScope {
    val pressed = mutableSetOf<PressInteraction.Press>()
    val hovered = mutableSetOf<HoverInteraction.Enter>()
    val focused = mutableSetOf<FocusInteraction.Focus>()
    source.interactions.collect { interaction ->
        when (interaction) {
            is PressInteraction.Press -> pressed += interaction
            is PressInteraction.Release -> pressed -= interaction.press
            is PressInteraction.Cancel -> pressed -= interaction.press
            is HoverInteraction.Enter -> hovered += interaction
            is HoverInteraction.Exit -> hovered -= interaction.enter
            is FocusInteraction.Focus -> focused += interaction
            is FocusInteraction.Unfocus -> focused -= interaction.focus
        }
        val target = when {
            focusOnly -> if (focused.isNotEmpty()) FOCUSED_LAYER_ALPHA else 0f
            pressed.isNotEmpty() -> PRESSED_LAYER_ALPHA
            focused.isNotEmpty() -> FOCUSED_LAYER_ALPHA
            hovered.isNotEmpty() -> HOVERED_LAYER_ALPHA
            else -> 0f
        }
        launch { animateTo(target, if (target > value) Motion.stateLayerIn else Motion.stateLayerOut) }
    }
}

@Composable
internal fun stateLayerAlpha(source: InteractionSource): Float {
    val layer = remember { Animatable(0f) }
    LaunchedEffect(source) { layer.followStateLayer(source) }
    return layer.value
}

private class StateLayerNode(
    private val source: InteractionSource,
    private val shape: Shape = RectangleShape,
    private val focusOnly: Boolean = false,
    private val bleed: Dp = 0.dp,
    private val color: Color = Color.Unspecified,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {
    private val layer = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch { layer.followStateLayer(source, focusOnly) }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (layer.value <= 0f) return
        val outline = shape.createOutline(Size(size.width + 2 * bleed.toPx(), size.height), layoutDirection, this)
        translate(left = -bleed.toPx()) { drawOutline(outline, color.takeOrElse { currentValueOf(LocalContentColor) }.copy(alpha = layer.value)) }
    }
}

private val PressInset = 3.dp

@Composable
fun Modifier.pressSpring(interactions: InteractionSource, enabled: Boolean = true, held: Boolean = false): Modifier =
    pressSpring(interactions, enabled) { held }

@Composable
fun Modifier.pressSpring(interactions: InteractionSource, enabled: Boolean = true, held: () -> Boolean): Modifier {
    val pressed = key(interactions) { interactions.collectIsPressedAsState() }
    val enabledNow = rememberUpdatedState(enabled)
    val heldNow = rememberUpdatedState(held)
    val active = { (pressed.value || heldNow.value()) && enabledNow.value }
    val depth = remember { Animatable(if (Snapshot.withoutReadObservation(active)) 1f else 0f) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(depth, spec, pressed) {
        snapshotFlow(active).collectLatest { depth.animateTo(if (it) 1f else 0f, spec) }
    }
    return graphicsLayer {
        val scale = 1f - depth.value * 2 * PressInset.toPx() / size.width.coerceAtLeast(1f)
        scaleX = scale
        scaleY = scale
    }
}

val ColorScheme.cardSurface: Color get() = if (surface.luminance() < 0.5f) surfaceContainerHigh else surfaceContainerLowest

val ColorScheme.pageSurface: Color get() = if (surface.luminance() < 0.5f) surface else surfaceContainerHighest

val ColorScheme.sheetSurface: Color get() = if (surface.luminance() < 0.5f) surfaceContainerLow else surfaceContainerLowest

val ColorScheme.dockedSheetSurface: Color get() = if (surface.luminance() < 0.5f) surfaceContainer else surfaceContainerLowest

val ColorScheme.floatingSurface: Color get() = if (surface.luminance() < 0.5f) surfaceContainerHighest else surfaceContainerLowest

val ColorScheme.pageControl: Color get() = if (surface.luminance() < 0.5f) secondaryContainer else surfaceContainerLowest

fun ColorScheme.lightEdge(): BorderStroke? = if (surface.luminance() < 0.5f) null else BorderStroke(1.dp, outlineVariant)

@Composable
fun fresenceColorScheme(dynamicColors: DynamicColors?): ColorScheme {
    val dark = isSystemInDarkTheme()
    return dynamicColors?.scheme(dark) ?: fallbackColorScheme(dark)
}
