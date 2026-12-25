@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.fresence.FresenceActivity
import app.fresence.R
import app.fresence.app
import app.fresence.card.media.BADGE_SCRIM_ALPHA
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.platform.mark
import app.fresence.uikit.now
import app.fresence.uikit.time.ShortUnit
import app.fresence.uikit.time.shortSpan
import app.fresence.watchMediaIntent
import fresence.content.v1.TileShape
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

val ShownMediaKey = stringPreferencesKey("shown_media")
private val TargetMedia = ActionParameters.Key<String>("media")
private val WatchedMedia = ActionParameters.Key<String>("watched")
private val WatchedExpiry = ActionParameters.Key<Long>("watched_expiry")

private val EdgeInset = 10.dp
private val TallEdgeInset = 12.dp
private val SmallCircle = 30.dp
private val LargeCircle = 48.dp
private val BandAvatar = 36.dp
private val ExpirySize = 30.dp
private val WhiteRing = 2.dp
private val ClipRingStroke = 3.dp
private val ClipRingGap = 5.dp
private val CircleGap = 8.dp
private val WideMinWidth = 260.dp
private val TallMinHeight = 300.dp
private const val MAX_SMALL_CIRCLES = 3
private const val MAX_LARGE_CIRCLES = 3
private val ScrimColor = ColorProvider(Color.Black.copy(alpha = BADGE_SCRIM_ALPHA))
private val StageDim = ColorProvider(Color.Black.copy(alpha = 0.2f))
private val FreshColor = ColorProvider(Color(0xFFFFB4A9))
private val OnFreshColor = ColorProvider(Color(0xFF3B0907))
private val BandSubline = ColorProvider(Color.White.copy(alpha = 0.75f))
private val BandAvatarGap = 14.dp
private val CountHeight = 24.dp
private val BadgeGap = 4.dp
private val BadgeColumn = 80.dp
private val FreshRing = 2.5.dp
private val FreshRingGap = 1.5.dp
private const val THUMB_PLAY_FRACTION = 0.4f
private val SquareClipMargin = 28.dp
private val MaxPlayDisc = 48.dp
private const val PLAY_DISC_FRACTION = 0.2f
private const val PLAY_GLYPH_FRACTION = 0.46f
private const val PLAY_RIM_FRACTION = 0.196f

private enum class PhotoLayout { SQUARE, WIDE, TALL }

private class ClipSpot(val side: Dp, val top: Dp, val bottom: Dp, val playInCenter: Boolean = false)

private fun clipSpot(layout: PhotoLayout, size: DpSize): ClipSpot = when (layout) {
    PhotoLayout.SQUARE -> ClipSpot(minOf(size.width, size.height) - SquareClipMargin * 2, 0.dp, SquareClipMargin / 2)
    PhotoLayout.WIDE -> {
        val header = EdgeInset + CountHeight + BadgeGap
        listOf(
            ClipSpot(minOf(size.width - BadgeColumn * 2, size.height - EdgeInset * 2), EdgeInset, EdgeInset, playInCenter = true),
            ClipSpot(minOf(size.width - EdgeInset * 2, size.height - header - EdgeInset), header, EdgeInset, playInCenter = true),
        ).maxBy { it.side }
    }
    PhotoLayout.TALL -> {
        val band = LargeCircle + TallEdgeInset * 2
        val header = TallEdgeInset + CountHeight + BadgeGap
        listOf(
            ClipSpot(minOf(size.width - BadgeColumn * 2, size.height - band - TallEdgeInset * 2), TallEdgeInset, band + TallEdgeInset),
            ClipSpot(minOf(size.width - TallEdgeInset * 2, size.height - band - header - BadgeGap), header, band + BadgeGap),
        ).maxBy { it.side }
    }
}

class PhotoWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition
    override val previewSizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 110.dp), DpSize(WideMinWidth, 110.dp), DpSize(WideMinWidth, TallMinHeight)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val emptyHint = context.getString(R.string.widget_photos_empty)
        val seenMedia = context.app.seenMedia
        provideFeedContent(context, HomeWidget.PHOTOS, { photoView(it, Clock.System.now()) }) { media, joinHint ->
            val seen by seenMedia.expiries.collectAsState()
            PhotoContent(media, currentState<Preferences>()[ShownMediaKey], seen.keys, joinHint, emptyHint)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val emptyHint = context.getString(R.string.widget_photos_empty)
        provideFeedPreview(context, { photoView(null, Clock.System.now()) }) { media, joinHint ->
            PhotoContent(media, null, emptySet(), joinHint, emptyHint)
        }
    }
}

@Composable
private fun PhotoContent(media: List<RoomMedia>?, shownId: String?, seen: Set<String>, joinHint: String, emptyHint: String) {
    when {
        media == null -> WidgetSurface { Hint(joinHint) }
        media.isEmpty() -> EmptyPhotos(emptyHint)
        else -> MediaFrame(media, shownId, seen)
    }
}

class PhotoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PhotoWidget()
}

class ShowMedia : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val watched = parameters[WatchedMedia]
        val expiry = parameters[WatchedExpiry]
        if (watched != null && expiry != null) {
            context.app.seenMedia.mark(mapOf(watched to Instant.fromEpochMilliseconds(expiry)), Clock.System.now())
        }
        parameters[TargetMedia]?.let { target -> updateAppWidgetState(context, glanceId) { it[ShownMediaKey] = target } }
        PhotoWidget().update(context, glanceId)
    }
}

private fun showMedia(item: RoomMedia) = actionRunCallback<ShowMedia>(actionParametersOf(TargetMedia to item.id))

private fun watchAndShow(watched: RoomMedia, next: RoomMedia?) = actionRunCallback<ShowMedia>(
    actionParametersOf(
        *listOfNotNull(
            WatchedMedia to watched.id,
            WatchedExpiry to watched.expiresAt.toEpochMilliseconds(),
            next?.let { TargetMedia to it.id },
        ).toTypedArray(),
    ),
)

@Composable
private fun EmptyPhotos(text: String) {
    val tone = LocalPalette.current.card
    WidgetSurface {
        Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
            SymbolImage("photo_camera", 32.dp, tone.content, MUTED_ALPHA)
            Spacer(GlanceModifier.height(8.dp))
            Text(text, style = TextStyle(color = tone.muted, fontSize = 14.sp, textAlign = TextAlign.Center))
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun MediaFrame(items: List<RoomMedia>, shownId: String?, seen: Set<String>) {
    val shown = items.shown(shownId, seen) ?: return
    val size = LocalSize.current
    val layout = when {
        size.height >= TallMinHeight && size.width >= WideMinWidth -> PhotoLayout.TALL
        size.width >= WideMinWidth -> PhotoLayout.WIDE
        else -> PhotoLayout.SQUARE
    }
    val upNext = items.unseenAfter(shown.id, seen)
    val unseen = items.count { it.id !in seen }
    val next = items.afterTap(shown, seen)
    val tap = when {
        shown.id !in seen -> watchAndShow(shown, next)
        next != null -> showMedia(next)
        else -> actionStartActivity<FresenceActivity>()
    }
    val inset = if (layout == PhotoLayout.TALL) TallEdgeInset else EdgeInset
    val feed = LocalContext.current.app.widgets
    PrefetchArt(items.filter { it.id != shown.id }.filterIsInstance<RoomMedia.Shot>().mapNotNull { feed.cachedFile(it.item.ref)?.let(::File) }, size)
    WidgetSurface(padding = 0.dp, onClick = tap) {
        FullBleed(shown, DpSize(size.width, size.height), layout)
        Box(GlanceModifier.fillMaxSize().padding(inset), contentAlignment = Alignment.TopStart) { UnseenCount(unseen, compact = layout == PhotoLayout.SQUARE) }
        Box(GlanceModifier.fillMaxSize().padding(inset), contentAlignment = Alignment.TopEnd) { Expiry(shown) }
        when (layout) {
            PhotoLayout.SQUARE -> Box(GlanceModifier.fillMaxSize().padding(inset), contentAlignment = Alignment.BottomStart) { OwnerChip(shown) }
            PhotoLayout.WIDE -> Box(GlanceModifier.fillMaxSize().padding(inset), contentAlignment = Alignment.BottomStart) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RingedAvatar(shown.owner, SmallCircle)
                    Spacer(GlanceModifier.width(CircleGap))
                    OwnerChip(shown)
                    Spacer(GlanceModifier.defaultWeight())
                    Circles(upNext, SmallCircle, MAX_SMALL_CIRCLES)
                }
            }
            PhotoLayout.TALL -> Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                Row(GlanceModifier.fillMaxWidth().background(ScrimColor).padding(inset), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(shown.owner, BandAvatar)
                    Spacer(GlanceModifier.width(BandAvatarGap))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(memberName(shown.owner), style = TextStyle(color = White, fontSize = 16.sp, fontWeight = FontWeight.Medium), maxLines = 1)
                        if (upNext.isNotEmpty()) {
                            Text(
                                LocalContext.current.getString(R.string.widget_photos_up_next),
                                style = TextStyle(color = BandSubline, fontSize = 12.sp),
                                maxLines = 1,
                            )
                        }
                    }
                    Circles(upNext, LargeCircle, MAX_LARGE_CIRCLES)
                }
            }
        }
    }
}

@Composable
private fun UnseenCount(count: Int, compact: Boolean) {
    if (count == 0) return
    val label = if (compact) "$count" else LocalContext.current.resources.getQuantityString(R.plurals.friend_media_new, count, count)
    Box(
        GlanceModifier.height(CountHeight).cornerRadius(CountHeight / 2).background(FreshColor).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = OnFreshColor, fontSize = 12.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun FullBleed(item: RoomMedia, size: DpSize, layout: PhotoLayout) {
    when (item) {
        is RoomMedia.Shot -> ShotArt(rememberMediaFile(item.item.ref), size)
        is RoomMedia.Video -> ClipStage(item, size, clipSpot(layout, size))
    }
}

@Composable
internal fun ShotArt(file: String?, size: DpSize) {
    Art(rememberShownPicture(file)?.let(::File), "photo_camera", LocalPalette.current.onPicture, size)
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun ClipStage(item: RoomMedia.Video, size: DpSize, spot: ClipSpot) {
    val blur = rememberClipBlur(item.thumbhash, px(size.width), px(size.height))
    if (blur != null) Image(ImageProvider(blur), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Spacer(GlanceModifier.fillMaxSize().background(StageDim))
    val disc = minOf(spot.side * PLAY_DISC_FRACTION, MaxPlayDisc)
    val watch = actionStartActivity(watchMediaIntent(LocalContext.current, MediaTarget(item.room, item.owner.account, item.item.ref.id)))
    Box(GlanceModifier.fillMaxSize().padding(top = spot.top, bottom = spot.bottom), contentAlignment = Alignment.Center) {
        Box(GlanceModifier.size(spot.side).clickable(watch), contentAlignment = Alignment.Center) {
            ClipFrame(item, spot.side, item.shape)
            if (spot.playInCenter) {
                PlayBadge(disc)
            } else {
                Box(
                    GlanceModifier.fillMaxSize().padding(end = spot.side * PLAY_RIM_FRACTION - disc / 2, bottom = spot.side * PLAY_RIM_FRACTION - disc / 2),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    PlayBadge(disc)
                }
            }
        }
    }
}

@Composable
private fun PlayBadge(size: Dp) {
    val palette = LocalPalette.current
    val glyph = size * PLAY_GLYPH_FRACTION
    val side = px(glyph)
    val bitmap = remember(side) { Glyphs.play(side) }
    Box(GlanceModifier.size(size).cornerRadius(size / 2).background(palette.of { it.primary }), contentAlignment = Alignment.Center) {
        Image(ImageProvider(bitmap), null, GlanceModifier.size(glyph), colorFilter = ColorFilter.tint(palette.of { it.onPrimary }))
    }
}

@Composable
private fun Expiry(item: RoomMedia) {
    val palette = LocalPalette.current
    Box(
        GlanceModifier.size(ExpirySize).cornerRadius(ExpirySize / 2).background(palette.of { it.inverseSurface }),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            expiryBadge(item.expiresAt - now()),
            style = TextStyle(color = palette.of { it.inverseOnSurface }, fontSize = 11.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

@Composable
private fun expiryBadge(left: Duration): String {
    val span = shortSpan(left)
    val format = when (span.unit) {
        ShortUnit.MINUTES -> R.string.widget_expiry_minutes
        ShortUnit.HOURS -> R.string.widget_expiry_hours
    }
    return LocalContext.current.getString(format, span.amount)
}

@Composable
private fun OwnerChip(item: RoomMedia) {
    Text(
        memberName(item.owner),
        GlanceModifier
            .cornerRadius(12.dp)
            .background(ScrimColor)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clickable(actionStartActivity<FresenceActivity>()),
        style = TextStyle(color = White, fontSize = 12.sp, fontWeight = FontWeight.Medium),
        maxLines = 1,
    )
}

@Composable
private fun RingedAvatar(member: WidgetMember, size: Dp) {
    Box(GlanceModifier.size(size).cornerRadius(size / 2).background(White).padding(WhiteRing)) {
        Avatar(member, size - WhiteRing * 2)
    }
}

@Composable
private fun Circles(upNext: List<RoomMedia>, size: Dp, max: Int) {
    val shown = if (upNext.size > max) upNext.take(max - 1) else upNext
    val more = upNext.size - shown.size
    Row(verticalAlignment = Alignment.CenterVertically) {
        shown.forEachIndexed { i, item ->
            if (i > 0) Spacer(GlanceModifier.width(CircleGap))
            Box(GlanceModifier.clickable(showMedia(item))) { FreshDot(item, size) }
        }
        if (more > 0) {
            Spacer(GlanceModifier.width(CircleGap))
            More(more, size, upNext[shown.size])
        }
    }
}

@Composable
private fun FreshDot(item: RoomMedia, size: Dp) {
    val inner = size - (FreshRing + FreshRingGap) * 2
    Box(GlanceModifier.size(size).cornerRadius(size / 2).background(FreshColor).padding(FreshRing)) {
        Box(GlanceModifier.fillMaxSize().cornerRadius(size / 2).background(ScrimColor).padding(FreshRingGap), contentAlignment = Alignment.Center) {
            CircleStill(item, inner)
            if (item is RoomMedia.Video) SymbolImage("play_arrow", inner * THUMB_PLAY_FRACTION, White)
        }
    }
}

@Composable
private fun ClipFrame(item: RoomMedia.Video, size: Dp, shape: TileShape) {
    val stroke = px(ClipRingStroke).toFloat()
    val side = px(size)
    val ring = remember(shape, side, stroke) { Glyphs.outline(shape, side, stroke) }
    val inner = size - ClipRingGap * 2
    val still = rememberClipStill(item.id, item.thumbhash, rememberMediaFile(item.item.ref), px(inner), px(inner), shape)
    Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
        MaskImage(ring, DpSize(size, size), LocalPalette.current.of { it.primary })
        if (still != null) Image(ImageProvider(still), null, GlanceModifier.size(inner), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun CircleStill(item: RoomMedia, size: Dp) {
    val side = px(size)
    val still = when (item) {
        is RoomMedia.Shot -> {
            val file = rememberMediaFile(item.item.ref)
            rememberBitmaps(listOfNotNull(file?.let(::File)), side, side)?.let { remember(it) { it.masked(TileShape.TILE_SHAPE_CIRCLE) } }
        }
        is RoomMedia.Video -> rememberClipStill(item.id, item.thumbhash, rememberMediaFile(item.item.ref), side, side, TileShape.TILE_SHAPE_CIRCLE)
    }
    if (still != null) Image(ImageProvider(still), null, GlanceModifier.size(size).cornerRadius(size / 2), contentScale = ContentScale.Crop)
}

@Composable
private fun More(count: Int, size: Dp, next: RoomMedia) {
    val palette = LocalPalette.current
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(palette.of { it.surfaceContainerHighest }).clickable(showMedia(next)),
        contentAlignment = Alignment.Center,
    ) {
        Text("+$count", style = TextStyle(color = palette.of { it.onSurfaceVariant }, fontSize = 12.sp, fontWeight = FontWeight.Medium))
    }
}
