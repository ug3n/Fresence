package app.fresence.ui.avatar

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.media.LocalLogWarn
import app.fresence.media.RecentCache
import app.fresence.ui.model.Presence
import app.fresence.uikit.Symbol
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.decodeToImageBitmap

private val BadgeBorder = 2.dp
const val DndBadgeScale = 0.425f
const val DndBadgeOverhang = 0.05f
const val DndMoonScale = 0.25f
private const val INITIAL_MAX_SHARE = 0.67f
private const val OFFLINE_IMAGE_ALPHA = 0.4f
private const val AVATAR_CACHE_SIZE = 64
private val AvatarImages = RecentCache<ByteString, Result<ImageBitmap>>(AVATAR_CACHE_SIZE)

@Composable
fun rememberAvatarImage(bytes: ByteArray?): ImageBitmap? {
    val logWarn = LocalLogWarn.current
    return remember(bytes) {
        if (bytes == null) {
            null
        } else {
            val hash = bytes.toByteString().sha256()
            (
                AvatarImages[hash] ?: runCatching { bytes.decodeToImageBitmap() }
                    .onFailure { logWarn("avatar_decode_failed", emptyArray(), it) }
                    .also { AvatarImages[hash] = it }
                ).getOrNull()
        }
    }
}

private const val ZERO_WIDTH_JOINER = 0x200D
private val SkinTones = 0x1F3FB..0x1F3FF
private val EmojiTags = 0xE0020..0xE007F
private val RegionalIndicators = 0x1F1E6..0x1F1FF
private val CombiningMarks = setOf(CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK)

private fun String.codePointAt(index: Int): Int {
    val high = this[index]
    val low = getOrNull(index + 1)
    return if (high.isHighSurrogate() && low != null && low.isLowSurrogate()) 0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) else high.code
}

private fun charCount(codePoint: Int) = if (codePoint >= 0x10000) 2 else 1

private fun extendsCluster(codePoint: Int) =
    codePoint in SkinTones || codePoint in EmojiTags || (codePoint < 0x10000 && codePoint.toChar().category in CombiningMarks)

fun String.initial(): String? {
    val text = trim()
    if (text.isEmpty()) return null
    val first = text.codePointAt(0)
    var end = charCount(first)
    if (first in RegionalIndicators && end < text.length && text.codePointAt(end) in RegionalIndicators) end += 2
    while (end < text.length) {
        val next = text.codePointAt(end)
        end += when {
            extendsCluster(next) -> charCount(next)
            next == ZERO_WIDTH_JOINER && end + 1 < text.length -> 1 + charCount(text.codePointAt(end + 1))
            else -> break
        }
    }
    return text.substring(0, end).uppercase()
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun Avatar(
    name: String?,
    presence: Presence,
    size: Dp = 40.dp,
    sealed: Boolean = false,
    dnd: Boolean = false,
    image: ImageBitmap? = null,
    presenceBadge: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val offline = presence is Presence.Offline
    val fade = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    val away = animateFloatAsState(if (offline) 1f else 0f, fade)
    val dotShown = !offline && presence != Presence.Unknown
    val badge = animateFloatAsState(if (dotShown) 1f else 0f, fade)
    val badgeMounted by remember { derivedStateOf { badge.value > 0f } }
    val hasImage = image != null && !sealed && presence !is Presence.Incognito
    val pictured = animateFloatAsState(if (hasImage) 1f else 0f, fade)
    val ink = ColorProducer { lerp(colors.onSecondaryContainer, colors.outline, away.value) }
    Box(Modifier.size(size)) {
        Box(
            Modifier.matchParentSize().drawBehind {
                val fill = lerp(colors.secondaryContainer, colors.surfaceContainer, away.value)
                drawCircle(lerp(fill, colors.surfaceContainer, pictured.value))
            },
        ) {
            Crossfade(presence is Presence.Incognito, Modifier.matchParentSize(), fade, label = "avatar_hidden") { hidden ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (hidden) {
                        Symbol("visibility_off", size = size * 0.5f, tint = colors.onSecondaryContainer)
                    } else if (sealed) {
                        Symbol("lock", size = size * 0.5f, tint = colors.onSecondaryContainer)
                        Symbol("lock", Modifier.graphicsLayer { alpha = away.value }, size = size * 0.5f, tint = colors.outline)
                    } else if (image != null) {
                        Image(
                            image,
                            contentDescription = null,
                            modifier = Modifier.matchParentSize().clip(CircleShape).graphicsLayer {
                                alpha = lerp(1f, OFFLINE_IMAGE_ALPHA, away.value)
                            },
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        val letter = if (size > 48.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium
                        val fit = with(LocalDensity.current) { (size * INITIAL_MAX_SHARE).toSp() }
                        val sized = if (letter.fontSize > fit) letter.copy(fontSize = fit) else letter
                        val lineBox = with(LocalDensity.current) { sized.lineHeight.toDp() }
                        val scaled = LocalDensity.current.fontScale > 1f
                        BasicText(
                            name?.initial() ?: "?",
                            style = if (scaled && lineBox > size) sized.copy(lineHeight = sized.fontSize) else sized,
                            color = ink,
                        )
                    }
                }
            }
        }
        if (presenceBadge && dnd && presence == Presence.Online) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(size * DndBadgeOverhang, size * DndBadgeOverhang)
                    .size(size * DndBadgeScale)
                    .background(colors.surfaceContainer, CircleShape)
                    .padding(BadgeBorder)
                    .background(colors.tertiaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Symbol("bedtime", size = size * DndMoonScale, tint = colors.onTertiaryContainer) }
        } else if (presenceBadge && badgeMounted) {
            val (fill, edge) = when (presence) {
                is Presence.Incognito -> colors.secondary to colors.surfaceContainer
                else -> colors.primary to colors.surfaceContainer
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .graphicsLayer { alpha = badge.value }
                    .size(size * 0.33f)
                    .background(edge, CircleShape)
                    .padding(BadgeBorder)
                    .background(fill, CircleShape),
            )
        }
    }
}
