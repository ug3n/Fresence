package app.fresence.desktop.windows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.os.WindowBadge
import app.fresence.model.AppModel
import app.fresence.model.MediaItem
import app.fresence.model.ModelSource
import app.fresence.ui.platform.Platform
import app.fresence.uikit.theme.fresenceColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Font
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.Window
import java.awt.image.BufferedImage
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

private const val BADGE_SIZE = 16
private const val MAX_SHOWN = 9

internal object WindowsBadge : WindowBadge {
    @Composable
    override fun UnseenBadge(window: Window, agent: ModelSource, platform: Platform) = TaskbarBadge(window, agent, platform)
}

@Composable
private fun TaskbarBadge(window: Window, agent: ModelSource, platform: Platform) {
    val taskbar = remember { windowBadgeTaskbar() } ?: return
    val seenMedia = platform.seenMedia ?: return
    val model by agent.model.collectAsState()
    val seen by seenMedia.expiries.collectAsState()
    val unseen by produceState(0, model.media, model.me?.account, seen) {
        while (true) {
            val now = Clock.System.now()
            val media = model.unseenFriendMedia(now, seen.keys)
            value = media.size
            delay((media.minOfOrNull { it.expiresAt } ?: break) - now)
        }
    }
    val colors = fresenceColorScheme(platform.dynamicColors)
    val background = colors.primary
    val foreground = colors.onPrimary
    LaunchedEffect(unseen, background, foreground) {
        val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        val image = if (unseen > 0) withContext(Dispatchers.Default) { badgeImage(unseen, background, foreground, scale) } else null
        taskbar.setWindowIconBadge(window, image)
    }
    DisposableEffect(window) { onDispose { taskbar.setWindowIconBadge(window, null) } }
}

internal fun AppModel.unseenFriendMedia(now: Instant, seen: Set<String>): List<MediaItem> = media.items.values.flatten()
    .filter { it.owner != me?.account && it.expiresAt > now && it.ref.id.bytes.hex() !in seen }
    .distinctBy { it.ref.id }

private fun windowBadgeTaskbar(): Taskbar? =
    if (Taskbar.isTaskbarSupported()) Taskbar.getTaskbar().takeIf { it.isSupported(Taskbar.Feature.ICON_BADGE_IMAGE_WINDOW) } else null

private fun badgeImage(count: Int, background: Color, foreground: Color, scale: Double): BufferedImage {
    val size = (BADGE_SIZE * scale).roundToInt()
    val text = if (count > MAX_SHOWN) "$MAX_SHOWN+" else count.toString()
    return BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().run {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = java.awt.Color(background.toArgb(), true)
            fillOval(0, 0, size, size)
            font = Font("Segoe UI", Font.BOLD, (size * if (text.length > 1) 0.56 else 0.72).roundToInt())
            color = java.awt.Color(foreground.toArgb(), true)
            val bounds = fontMetrics.getStringBounds(text, this)
            drawString(text, ((size - bounds.width) / 2).toFloat(), ((size - bounds.height) / 2 + fontMetrics.ascent).toFloat())
            dispose()
        }
    }
}
