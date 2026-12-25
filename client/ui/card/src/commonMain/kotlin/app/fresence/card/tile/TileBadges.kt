package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.clip_sound_on
import app.fresence.card.resources.tile_no_clip
import app.fresence.card.resources.tile_no_photo
import app.fresence.card.resources.tile_sample
import app.fresence.uikit.Haptic
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.time.leftUntilText
import fresence.content.v1.TileShape
import org.jetbrains.compose.resources.stringResource
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val NoMediaBadgeMinWidth = 96.dp
private val NoMediaBadgeInset = 12.dp
private const val NO_CLIP_SYMBOL = "videocam_off"
private const val NO_PHOTO_SYMBOL = "no_photography"
private val ExpiryEnding = 3.hours
private const val ENDING_SHARE = 4
private val SoundToggleSize = 24.dp
private val SoundToggleTouchSize = 48.dp
private val SoundToggleMinSide = 110.dp
private val SoundGlyphSize = 14.dp

data class Lifetime(val postedAt: Instant?, val expiresAt: Instant) {
    val endingWithin: Duration get() = postedAt?.let { minOf(ExpiryEnding, (expiresAt - it) / ENDING_SHARE) } ?: ExpiryEnding

    fun endsSoon(now: Instant): Boolean = expiresAt - now <= endingWithin

    internal fun arcLeft(now: Instant): Float = stretchedNearTheEnd(((expiresAt - now) / endingWithin).toFloat().coerceIn(0f, 1f))

    private fun stretchedNearTheEnd(share: Float): Float = sqrt(share)
}

@Composable
internal fun BoxWithConstraintsScope.SpokenTimeLeft(expiresAt: Instant) {
    val spoken = leftUntilText(expiresAt)
    Spacer(Modifier.matchParentSize().semantics { contentDescription = spoken })
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun BoxWithConstraintsScope.SoundToggle(sound: ClipSound, shape: TileShape, frameInset: Dp, modifier: Modifier) {
    if (!sound.available || minOf(maxWidth, maxHeight) < SoundToggleMinSide) return
    val spot = remember(maxWidth, maxHeight, shape) { badgeSpot(maxWidth, maxHeight, shape, DpSize(SoundToggleSize, SoundToggleSize)) }
    val haptics = rememberHaptics()
    val colors = MaterialTheme.colorScheme
    val loud = sound.loud
    val label = stringResource(Res.string.clip_sound_on)
    Box(Modifier.align(spot.corner.alignment).padding(spot.inset + frameInset).then(modifier), contentAlignment = Alignment.Center) {
        Box(Modifier.size(SoundToggleSize).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Symbol(if (loud) "volume_up" else "volume_off", size = SoundGlyphSize, tint = colors.onSecondaryContainer)
        }
        Spacer(
            Modifier
                .matchParentSize()
                .wrapContentSize(Alignment.Center, unbounded = true)
                .requiredSize(SoundToggleTouchSize)
                .toggleable(loud, interactionSource = null, indication = null, role = Role.Switch) {
                    haptics.play(if (loud) Haptic.SWITCH_OFF else Haptic.SWITCH_ON)
                    sound.toggle()
                }
                .semantics { contentDescription = label },
        )
    }
}

@Composable
fun BoxWithConstraintsScope.SampleBadge() = CornerBadge(null, stringResource(Res.string.tile_sample))

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.NoMediaBadge(kind: WidgetKind) {
    if (maxWidth < NoMediaBadgeMinWidth) return
    val (icon, text) = if (kind == WidgetKind.CLIPS) NO_CLIP_SYMBOL to Res.string.tile_no_clip else NO_PHOTO_SYMBOL to Res.string.tile_no_photo
    ScrimBadge(icon, stringResource(text), Modifier.align(Alignment.BottomCenter).padding(bottom = NoMediaBadgeInset))
}

@Composable
private fun BoxWithConstraintsScope.CornerBadge(icon: String?, text: String) {
    val shape = LocalTileShape.current
    val spot = remember(maxWidth, maxHeight, shape) { badgeSpot(maxWidth, maxHeight, shape) }
    ScrimBadge(icon, text, Modifier.align(spot.corner.alignment).padding(spot.inset))
}

@Composable
fun ScrimBadge(icon: String?, text: String, modifier: Modifier = Modifier, container: Color = Color.Black.copy(alpha = 0.4f), content: Color = Color.White) {
    CompositionLocalProvider(LocalContentColor provides content) {
        Row(
            modifier
                .background(container, CircleShape)
                .padding(start = if (icon != null) 6.dp else 8.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon?.let { Symbol(it, size = 12.dp) }
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
        }
    }
}
