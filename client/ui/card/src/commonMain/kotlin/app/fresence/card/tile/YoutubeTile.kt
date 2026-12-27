package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.media.LengthBadge
import app.fresence.card.media.LengthMargin
import app.fresence.card.media.PAUSED_ART_ALPHA
import app.fresence.card.media.PausedFilter
import app.fresence.card.media.PlaybackDuration
import app.fresence.card.media.PlayerLayout
import app.fresence.card.media.STRIP_MAX_COLS
import app.fresence.card.media.TallArtMinHeight
import app.fresence.card.media.VIDEO_ASPECT
import app.fresence.card.media.VideoPlatform
import app.fresence.card.media.art
import app.fresence.card.media.bleeds
import app.fresence.card.media.isBareVideo
import app.fresence.card.media.isTracked
import app.fresence.card.media.playerLayout
import app.fresence.card.media.tickStep
import app.fresence.card.media.videoPlatform
import app.fresence.model.toDuration
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.LocalNow
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.VideoPalette
import app.fresence.uikit.time.clock
import app.fresence.uikit.time.mediaProgress
import fresence.content.v1.Media
import fresence.content.v1.Widget

private val Media.platform get() = videoPlatform ?: VideoPlatform.YOUTUBE
val YoutubeScreen = Color(0xFF0F0F0F)
val VideoFrameRadius = 8.dp
private val FrameShape = RoundedCornerShape(VideoFrameRadius)
val EdgeBarHeight = 3.dp
const val EDGE_TRACK_ALPHA = 0.3f
const val SESSION_FRAME_SHARE = 0.5f
val CardTextVertical = 6.dp
val TimesGap = 8.dp
const val BARE_TINT = 0.3f
private val HeroSize = 20.sp

@Composable
fun BoxWithConstraintsScope.YoutubeForm(widget: Widget, media: Media, live: Boolean) {
    when {
        widget.rows >= widget.cols -> if (maxHeight >= TallArtMinHeight && shows("title")) YoutubeCard(media) else YoutubeCell(media)
        widget.cols <= STRIP_MAX_COLS -> YoutubeStrip(media)
        playerLayout(widget.cols, widget.rows) == PlayerLayout.SESSION -> VideoPoster(media, live)
        else -> YoutubeRow(media)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun VideoFrame(media: Media, modifier: Modifier) {
    var failed by remember(media.art) { mutableStateOf(false) }
    val url = media.art?.takeUnless { failed }
    Box(modifier.background(YoutubeScreen), contentAlignment = Alignment.Center) {
        key(media.songKey) {
            var kept by remember { mutableStateOf<String?>(null) }
            if (url != null || kept != null) {
                Box(Modifier.fillMaxSize().fadedAlpha(if (media.playing) 1f else PAUSED_ART_ALPHA)) {
                    val filter = if (media.playing) null else PausedFilter
                    KeptPicture(url, kept, onKeep = { kept = it }, onError = { failed = true }, Modifier.fillMaxSize(), colorFilter = filter)
                }
            } else {
                Box(Modifier.fillMaxSize().background(media.platform.accent.copy(alpha = BARE_TINT)))
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun EdgeProgress(media: Media, modifier: Modifier) {
    val ticker = LocalNow.current
    val fill by animatedFill({ mediaProgress(media, ticker.value) ?: 0f }, tickStep(media), holdMs = Motion.ChangeHoldMs)
    Canvas(modifier.fillMaxWidth().height(EdgeBarHeight)) {
        drawRect(Color.White.copy(alpha = EDGE_TRACK_ALPHA))
        drawRect(if (media.playing) media.platform.accent else Color.White, size = size.copy(width = size.width * fill))
    }
}

@Composable
private fun BoxScope.FrameTime(media: Media, barred: Boolean) {
    val length = media.length?.toDuration()?.takeIf { it.isPositive() } ?: return
    val lift = if (isTracked(media) && barred) EdgeBarHeight else 0.dp
    LengthBadge(clock(length).text(), Modifier.align(Alignment.BottomEnd).padding(end = LengthMargin, bottom = LengthMargin + lift).slot("length"))
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun YoutubeProgress(media: Media, times: Boolean) {
    val ticker = LocalNow.current
    Row(horizontalArrangement = Arrangement.spacedBy(TimesGap), verticalAlignment = Alignment.CenterVertically) {
        LinearMeter({
            mediaProgress(media, ticker.value) ?: 0f
        }, wavy = false, Modifier.weight(1f).slot("progress"), color = if (media.playing) media.platform.accent else muted(), tickStep = tickStep(media))
        if (times && shows("duration")) PlaybackDuration(media)
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun VideoText(media: Media, modifier: Modifier = Modifier, channelColor: Color = muted(), titleStyle: TextStyle = MaterialTheme.typography.titleSmall) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        RuleText(
            "title",
            media.title,
            Modifier.fillMaxWidth().weight(1f, fill = false),
            titleStyle,
            fallbacks = mapOf(SlotFallback.SHORT to media.shortTitle()),
        )
        val channel = media.artist.takeIf { it.isNotEmpty() && shows("channel") }
        if (channel != null) RuleText("channel", channel, Modifier.fillMaxWidth(), MaterialTheme.typography.bodySmall, color = channelColor)
    }
}

@Composable
private fun BoxWithConstraintsScope.YoutubeCell(media: Media) {
    VideoFrame(media, Modifier.fillMaxSize().slot("frame"))
    if (!isTracked(media)) return
    if (bleeds) EdgeProgress(media, Modifier.align(Alignment.BottomCenter)) else RimProgress(media)
}

@Composable
private fun RimProgress(media: Media) {
    val ticker = LocalNow.current
    val fill by animatedFill({ mediaProgress(media, ticker.value) ?: 0f }, tickStep(media), holdMs = Motion.ChangeHoldMs)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val track = rememberEdgeTrack(size)
    val bar = Modifier.fillMaxSize().onSizeChanged { size = it }
    Spacer(if (track != null) bar.edgeProgress(track, { fill }, if (media.playing) media.platform.accent else Color.White) else bar)
}

@Composable
private fun BoxWithConstraintsScope.YoutubeStrip(media: Media) {
    val tracked = isTracked(media)
    Column(Modifier.fillMaxSize().padding(inset()), if (tracked) Arrangement.SpaceBetween else Arrangement.Center) {
        VideoText(media, Modifier.weight(1f, fill = false))
        if (tracked) YoutubeProgress(media, times = false)
    }
}

@Composable
private fun BoxWithConstraintsScope.YoutubeCard(media: Media) {
    val pad = inset()
    Column(Modifier.fillMaxSize()) {
        FramedThumb(media, Modifier.fillMaxWidth().aspectRatio(VIDEO_ASPECT), RectangleShape)
        VideoText(media, Modifier.padding(horizontal = pad, vertical = CardTextVertical))
    }
}

@Composable
private fun BoxWithConstraintsScope.YoutubeRow(media: Media) {
    val pad = inset()
    Row(Modifier.fillMaxSize().padding(pad), Arrangement.spacedBy(pad), Alignment.CenterVertically) {
        FramedThumb(media, Modifier.fillMaxHeight().aspectRatio(VIDEO_ASPECT), timed = false)
        VideoText(media, Modifier.weight(1f))
    }
}

private const val LIVE_TEXT = "LIVE"
private val ChipShape = RoundedCornerShape(6.dp)
private val ChipPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
private val LiveDot = 6.dp

@Composable
private fun Chip(id: String, text: String, platform: VideoPlatform, dot: Boolean = false) {
    Row(
        Modifier.clip(ChipShape).background(platform.chip).padding(ChipPadding),
        Arrangement.spacedBy(4.dp),
        Alignment.CenterVertically,
    ) {
        if (dot) Box(Modifier.size(LiveDot).clip(CircleShape).background(platform.onChip))
        RuleText(id, text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold), color = platform.onChip)
    }
}

@Composable
private fun posterTitle(media: Media): TextStyle {
    val base = MaterialTheme.typography.titleSmall
    return if (media.isBareVideo) base.copy(fontSize = HeroSize, fontWeight = FontWeight.ExtraBold) else base
}

@Composable
private fun BoxWithConstraintsScope.VideoPoster(media: Media, live: Boolean) {
    val platform = media.platform
    val pad = inset()
    val tracked = isTracked(media)
    val ticker = LocalNow.current
    Box(Modifier.fillMaxSize()) {
        VideoFrame(media, Modifier.fillMaxSize().slot("frame"))
        if (!media.isBareVideo) Box(Modifier.fillMaxSize().background(VideoPalette.PosterScrim))
        Column(Modifier.fillMaxSize().padding(pad), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (live && shows("live")) Chip("live", LIVE_TEXT, platform, dot = true) else Spacer(Modifier.width(1.dp))
                if (shows("platform")) Chip("platform", platform.label, platform)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CompositionLocalProvider(LocalContentColor provides VideoPalette.PosterText) {
                    VideoText(media, Modifier.fillMaxWidth(), channelColor = VideoPalette.PosterSoftText, titleStyle = posterTitle(media))
                    if (tracked) {
                        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(TimesGap), Alignment.CenterVertically) {
                            LinearMeter(
                                { mediaProgress(media, ticker.value) ?: 0f },
                                wavy = false,
                                Modifier.weight(1f).slot("progress"),
                                color = if (media.playing) platform.accent else VideoPalette.PosterText,
                                tickStep = tickStep(media),
                            )
                            if (shows("length")) PlaybackDuration(media, "length", VideoPalette.PosterSoftText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun FramedThumb(media: Media, modifier: Modifier, shape: Shape = FrameShape, barred: Boolean = true, timed: Boolean = true) {
    Box(modifier.clip(shape).slot("frame")) {
        VideoFrame(media, Modifier.fillMaxSize())
        if (timed) FrameTime(media, barred)
        if (barred && isTracked(media)) EdgeProgress(media, Modifier.align(Alignment.BottomCenter))
    }
}
