
@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.media

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.Motion
import kotlin.time.Duration.Companion.seconds

internal val ScreenSpring = Motion.panel(Motion.RestFraction)

internal val ScreenCloseSpring = Motion.flight(Motion.RestFraction)

internal const val CHROME_STARTS = 0.75f
internal const val SHADE_STARTS = 0.9f
internal const val BOX_STARTS = 0.6f
internal const val EDGES_START = 0.97f
internal const val VANISH_STARTS = 0.5f

internal fun chromeWindow(progress: Float) = ((progress - CHROME_STARTS) / (1f - CHROME_STARTS)).coerceIn(0f, 1f)
internal fun edgeWindow(progress: Float) = ((progress - EDGES_START) / (1f - EDGES_START)).coerceIn(0f, 1f)
internal fun shadeWindow(covered: Float) = ((covered - SHADE_STARTS) / (1f - SHADE_STARTS)).coerceIn(0f, 1f)
internal fun nearTile(progress: Float) = (1f - progress / (1f - CHROME_STARTS)).coerceIn(0f, 1f)
internal fun vanishWindow(progress: Float) = (progress / VANISH_STARTS).coerceIn(0f, 1f)
internal fun boxWindow(progress: Float) = ((progress - BOX_STARTS) / (1f - BOX_STARTS)).coerceIn(0f, 1f).let { it * it }
internal val SlideSpring = Motion.panel<Float>()
internal val LandingSpring = Motion.panel(1f)
internal val PageRestSlop = 2.dp
internal val PagesLeftToRight = LocalLayoutDirection provides LayoutDirection.Ltr
internal const val SWIPE_COMMITS = 0.18f
val SwipeFling = 400.dp
internal val ViewerPageGap = 16.dp
internal val LightboxMediaSide = 16.dp
val LocalMediaScreen = staticCompositionLocalOf<MediaScreen?> { null }

// The alpha the layers around a tile draw it at. The overlay starts the flight from it.
val LocalDrawnAlpha = compositionLocalOf<() -> Float> { { 1f } }
val LocalStageReach = compositionLocalOf { true }

// What lies open over the picture: a tap on the picture or outside it, Escape and Back close it before the viewer.
@Stable
class StagePopup {
    var close by mutableStateOf<(() -> Unit)?>(null)

    fun dismiss(): Boolean = close?.invoke() != null
}
internal val LocalViewerSide = compositionLocalOf { 0.dp }
internal val LocalViewerCorner = compositionLocalOf { 0.dp }
internal val ScreenMediaCorner = 24.dp
internal val LocalViewerDecodeSize = compositionLocalOf<IntSize?> { null }

@Composable
internal fun windowHoldsLightbox(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { lightboxSize(DpSize(window.width.toDp(), window.height.toDp())) != null }
}
internal const val PINCH_OPENS = 1.15f
internal const val PINCH_CLOSES = 0.87f
internal val DismissReach = 96.dp
internal const val DISMISS_FULL = 600f
internal const val PULL_SHRINKS = 0.4f
internal const val LIGHTBOX_SCRIM_ALPHA = 0.6f
internal val LightboxCorner = 28.dp
internal const val LIGHTBOX_HEIGHT_SHARE = 0.8f
internal const val LIGHTBOX_ASPECT = 560f / 760f
internal val LightboxMinWindow = DpSize(840.dp, 700.dp)
internal const val WRAP_JUMP = 0.5f
internal val SeekTapReach = 32.dp
internal val SeekLabelAboveFinger = 40.dp
internal val EdgeStroke = 3.dp
internal val EdgeHeldStroke = 6.dp
internal val EdgeThumb = 6.dp
internal val EdgeHeldThumb = 8.dp
internal fun stageGlyphScrim(scrim: Color) = scrim.copy(alpha = 0.6f)
internal val StageGlyphTint = Color.White
internal val GlyphDisc = 64.dp
const val CLIP_GLYPH_TAG = "clip_glyph"
const val PLAYBACK_RIM_TAG = "playback_rim"
const val PLAYBACK_EDGE_TAG = "playback_edge"
internal val StageGlyphSize = 40.dp
val LastClipLinger = 3.seconds
