package app.fresence.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.fresence.R
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.uikit.now
import app.fresence.uikit.time.ShortDuration
import app.fresence.uikit.time.shortDuration
import app.fresence.uikit.time.shortDurationText
import fresence.media.v1.Kind
import kotlin.time.Duration
import kotlin.time.Instant

private val BandScrim = ColorProvider(Color.Black.copy(alpha = 0.45f))
private val BandPadding = 12.dp
private val NarrowBandPadding = 10.dp
private val BandFace = 32.dp
private val NarrowBandFace = 28.dp
private val FaceGap = 10.dp
private const val EMPTY_GLYPH_FRACTION = 0.4f
private const val SHORT_STATUS_SEPARATOR = " · "

internal sealed interface HeroBackdrop {
    data class Art(val url: String) : HeroBackdrop
    data class Still(val post: WidgetPost) : HeroBackdrop
}

internal fun heroBackdrop(member: WidgetMember, now: Instant): HeroBackdrop? {
    if (member.presence is WidgetPresence.Hidden) return null
    member.post?.takeIf { it.item.expiresAt > now }?.let { return HeroBackdrop.Still(it) }
    if (member.presence is WidgetPresence.Offline) return null
    return member.art?.let(HeroBackdrop::Art)
}

internal fun heroElapsed(member: WidgetMember, now: Instant): Duration? {
    if (member.presence != WidgetPresence.Online) return null
    val start = member.gameStart ?: return null
    return (now - start).coerceAtLeast(Duration.ZERO)
}

@Composable
internal fun Hero(member: WidgetMember, size: DpSize, wide: Boolean, modifier: GlanceModifier = GlanceModifier.size(size.width, size.height)) {
    Box(modifier, contentAlignment = Alignment.BottomStart) {
        HeroPicture(member, size)
        HeroBand(member, wide)
    }
}

@Composable
private fun HeroPicture(member: WidgetMember, size: DpSize) {
    val source = heroBackdrop(member, now())
    val width = px(size.width)
    val height = px(size.height)
    val still = (source as? HeroBackdrop.Still)?.post
    val file = rememberMediaFile(still?.item?.ref, still?.file)
    val photo = rememberBitmaps(listOfNotNull((source as? HeroBackdrop.Art)?.url, file.takeIf { still?.item?.ref?.kind == Kind.KIND_PHOTO }), width, height)
    val bitmap = photo ?: still?.let {
        if (it.item.ref.kind == Kind.KIND_CLIP) {
            rememberClipStill(it.item.ref.id.key(), it.thumbhash, file, width, height, shape = null)
        } else {
            rememberClipBlur(it.thumbhash, width, height)
        }
    }
    if (bitmap != null) {
        Image(ImageProvider(bitmap), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        TonalFill(member, size)
    }
}

@Composable
private fun TonalFill(member: WidgetMember, size: DpSize) {
    val palette = LocalPalette.current
    val glyph = if (member.presence is WidgetPresence.Hidden) "visibility_off" else activityGlyph(member)
    Box(
        GlanceModifier.fillMaxSize().background(palette.of { it.secondaryContainer }),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (glyph != null) {
            val side = minOf(size.width, size.height) * EMPTY_GLYPH_FRACTION
            Box(GlanceModifier.padding(top = BandPadding)) {
                SymbolImage(glyph, side, palette.of(MUTED_ALPHA) { it.onSecondaryContainer })
            }
        }
    }
}

@Composable
private fun elapsedText(elapsed: Duration): String = when (val d = shortDuration(elapsed)) {
    is ShortDuration.Minutes -> shortDurationText(elapsed)
    is ShortDuration.HoursMinutes -> LocalContext.current.getString(R.string.widget_elapsed_hours_minutes, d.hours, d.paddedMinutes)
}

@Composable
private fun HeroBand(member: WidgetMember, wide: Boolean) {
    val elapsed = heroElapsed(member, now())?.let { elapsedText(it) }
    val playing = (member.activity as? WidgetActivity.Playing)?.game
    val status = if (!wide && elapsed != null && playing != null) elapsed + SHORT_STATUS_SEPARATOR + playing else statusLine(member)
    val padding = if (wide) BandPadding else NarrowBandPadding
    Row(
        GlanceModifier.fillMaxWidth().background(BandScrim).padding(padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(member, if (wide) BandFace else NarrowBandFace, activity = true)
        Spacer(GlanceModifier.width(FaceGap))
        Column(GlanceModifier.defaultWeight()) {
            Text(memberName(member), style = TextStyle(color = White, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(status, style = TextStyle(color = White, fontSize = 12.sp), maxLines = 1)
        }
        if (wide && elapsed != null) {
            Spacer(GlanceModifier.width(FaceGap))
            Text(elapsed, style = TextStyle(color = White, fontSize = 22.sp))
        }
    }
}
