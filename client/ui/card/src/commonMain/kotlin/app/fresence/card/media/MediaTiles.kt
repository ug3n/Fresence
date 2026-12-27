@file:Suppress("ktlint:compose:mutable-state-autoboxing", "ktlint:compose:param-order-check", "ktlint:standard:max-line-length")

package app.fresence.card.media

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.ScreenPresence
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.card.motion.withinAnimationLimit
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_nothing_playing
import app.fresence.card.sky.symbol
import app.fresence.card.tile.ArtImage
import app.fresence.card.tile.ArtLook
import app.fresence.card.tile.ArtPalette
import app.fresence.card.tile.ArtStore
import app.fresence.card.tile.ArtlessCover
import app.fresence.card.tile.Backdrop
import app.fresence.card.tile.BackdropLook
import app.fresence.card.tile.BackdropOffer
import app.fresence.card.tile.BackdropStacks
import app.fresence.card.tile.BackdropThing
import app.fresence.card.tile.Exchange
import app.fresence.card.tile.FitText
import app.fresence.card.tile.IDLE_GLYPH_FRACTION
import app.fresence.card.tile.Layers
import app.fresence.card.tile.LinearMeter
import app.fresence.card.tile.Loads
import app.fresence.card.tile.LocalRoomStill
import app.fresence.card.tile.LocalTileShape
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.MediaSource
import app.fresence.card.tile.Picture
import app.fresence.card.tile.RuleLayout
import app.fresence.card.tile.RuleText
import app.fresence.card.tile.RuleTime
import app.fresence.card.tile.Strip
import app.fresence.card.tile.StripOf
import app.fresence.card.tile.StripState
import app.fresence.card.tile.YoutubeForm
import app.fresence.card.tile.artSidePx
import app.fresence.card.tile.awaitFrame
import app.fresence.card.tile.cols
import app.fresence.card.tile.glyph
import app.fresence.card.tile.idle
import app.fresence.card.tile.idleMedia
import app.fresence.card.tile.inset
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.layoutFor
import app.fresence.card.tile.mediaConditions
import app.fresence.card.tile.mediaSource
import app.fresence.card.tile.mediaTarget
import app.fresence.card.tile.muted
import app.fresence.card.tile.neutralPalette
import app.fresence.card.tile.outline
import app.fresence.card.tile.rememberAdmitted
import app.fresence.card.tile.rememberArtStore
import app.fresence.card.tile.rememberStrip
import app.fresence.card.tile.rows
import app.fresence.card.tile.shortArtistName
import app.fresence.card.tile.shortTrackTitle
import app.fresence.card.tile.shows
import app.fresence.card.tile.slot
import app.fresence.card.tile.songKey
import app.fresence.card.tile.symbol
import app.fresence.card.tile.trackKey
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.FrameCount
import app.fresence.uikit.LocalNow
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.Symbol
import app.fresence.uikit.TICK_MS
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.rememberFed
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.clock
import app.fresence.uikit.time.mediaProgress
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val ArtShape = RoundedCornerShape(10.dp)

internal const val SPIN_TURN_MS = 12_000
private const val DEGREES_PER_MS = 360f / SPIN_TURN_MS
private const val MS_PER_S = 1000f
const val BACKDROP_ALPHA = 0.08f
internal val TallArtMinHeight = 120.dp
private val PlayerVideoFrameMinWidth = 240.dp
private val PlayerTimesMinTextWidth = 168.dp
const val PLAYER_ART_SHARE = 0.3f
const val VIDEO_ASPECT = 16f / 9f
private const val VIDEO_SESSION_SHARE = 0.45f
private val TextGap = 8.dp
private val TitleLineGap = 1.dp
private const val SESSION_MIN_COLS = 4
private const val SESSION_MIN_ROWS = 2
const val STRIP_MAX_COLS = 2
private const val SubtitleSeparator = " · "
private val TallSessionGlyph = 44.dp
private val IdleGap = 12.dp
private val SquareGlyph = 32.dp
private val GrooveStroke = 1.dp
val VinylBlack = Color(0xFF141416)
val PosterChipRadius = 12.dp
private val PosterChipShape = RoundedCornerShape(PosterChipRadius)
val PosterChipMargin = 6.dp
private val PosterChipHorizontal = 10.dp
private val ShapedChipHorizontal = 6.dp
private val PosterChipVertical = 7.dp
private val PosterGlyph = 48.dp
private val PosterGlyphLift = 48.dp
internal const val GROOVE_ALPHA = 0.07f
internal val GrooveRadii = listOf(0.92f, 0.82f, 0.72f, 0.62f)
const val VINYL_LABEL_FRACTION = 0.5f
const val VINYL_HOLE_FRACTION = 0.06f
private const val RESTING_DISC_FRACTION = 0.86f
private const val RESTING_DISC_SHIFT = 0.07f
internal const val DISC_OF_SIDE = RESTING_DISC_FRACTION / 2
internal const val DECK_CENTER_X = 0.5f - DISC_OF_SIDE * RESTING_DISC_SHIFT
internal const val DECK_CENTER_Y = 0.5f + DISC_OF_SIDE * RESTING_DISC_SHIFT
internal const val RESTING_LABEL_FRACTION = 0.36f
internal const val RESTING_PIVOT_X = 1.02f
internal const val RESTING_PIVOT_Y = 0.9f
internal const val RESTING_PIVOT_RADIUS = 0.09f
internal const val RESTING_ARM_TURN = -14f
internal const val RESTING_ARM_LEAN = 0.15f
internal const val RESTING_ARM_LENGTH = 1.05f
internal const val RESTING_ARM_WIDTH = 0.06f
internal const val RESTING_HEAD_LENGTH = 0.1f
internal const val RESTING_HEAD_WIDTH = 0.11f
internal const val RESTING_HEAD_DROP = 0.08f
private const val HEADPHONES_BAND_RADIUS = 0.36f
private const val HEADPHONES_BAND_WIDTH = 0.09f
private const val HEADPHONES_DROP = 0.04f
private const val HEADPHONES_BAND_ALPHA = 0.3f
private const val HEADPHONES_CUP_ALPHA = 0.6f
private const val HEADPHONES_CUP_WIDTH = 0.2f
private const val HEADPHONES_CUP_HEIGHT = 0.34f
private const val HEADPHONES_CUP_ROUNDING = 2.4f
internal const val PLATTER_LINE_ALPHA = 0.3f
internal const val PLATTER_SPINDLE_ALPHA = 0.6f
internal const val PLATTER_SPINDLE_FRACTION = 0.07f
internal val PLATTER_RIM_STROKE = 2.dp
internal val PLATTER_RING_STROKE = 1.5.dp
internal const val VINYL_GLYPH_FRACTION = 0.2f
const val PAUSED_SATURATION = 0.15f
const val PAUSED_ART_ALPHA = 0.7f
const val PAUSED_GLYPH_ALPHA = 0.55f
const val BADGE_SCRIM_ALPHA = 0.45f
const val LENGTH_SCRIM_ALPHA = 0.7f
private val LengthShape = RoundedCornerShape(4.dp)
internal val LengthMargin = 4.dp
private val LengthHorizontal = 4.dp
private val LengthTextSize = 11.sp
val LengthGlyphLift = 14.dp
private val LengthVertical = 1.dp
internal val PausedFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(PAUSED_SATURATION) })

enum class PlayerLayout { ROW, SESSION }

fun playerLayout(cols: Int, rows: Int): PlayerLayout = if (cols >= SESSION_MIN_COLS && rows >= SESSION_MIN_ROWS) PlayerLayout.SESSION else PlayerLayout.ROW

val Media.art: String? get() = art_url.takeIf { it.isNotEmpty() }

val RecentTrack.art: String? get() = art_url.takeIf { it.isNotEmpty() }

val RecentTrack.endedAt: Instant get() = ended_at?.toInstant() ?: Instant.fromEpochSeconds(0)

@Composable
fun Art(
    url: String?,
    placeholder: String,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    artModifier: Modifier = Modifier,
    fallbacks: List<String> = emptyList(),
    colorFilter: ColorFilter? = null,
    fadeAfterBlank: Boolean = false,
    artless: (@Composable () -> Unit)? = null,
) {
    val urls = remember(url, fallbacks) { listOfNotNull(url) + fallbacks }
    var tried by remember(urls) { mutableStateOf(0) }
    val shown = urls.getOrNull(tried)
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().then(artModifier).clipUnlessRectangle(shape).background(LocalContentColor.current.copy(alpha = BACKDROP_ALPHA))) {
            if (shown !=
                null
            ) {
                Picture(shown, onError = { tried += 1 }, Modifier.fillMaxSize(), colorFilter = colorFilter, fadeAfterBlank = fadeAfterBlank)
            } else {
                artless?.invoke()
            }
        }
        if (shown == null && artless == null) Symbol(placeholder, tint = muted())
    }
}

private fun Modifier.clipUnlessRectangle(shape: Shape): Modifier = if (shape == RectangleShape) this else clip(shape)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun Placeholder(symbol: String, text: String, modifier: Modifier, textModifier: Modifier = Modifier) {
    var cut by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Symbol(symbol, tint = muted())
        if (!cut) {
            FitText(text, textModifier, style = MaterialTheme.typography.labelMedium, color = muted(), maxLines = 2, textAlign = TextAlign.Center, onFit = {
                if (!it) {
                    cut =
                        true
                }
            })
        }
    }
}

@Stable
class MediaFace internal constructor(
    internal val media: Media,
    internal val onRecord: Boolean,
    internal val ownerAway: Boolean,
    internal val backdrop: BackdropOffer,
    internal val nextBackdrop: BackdropOffer,
    internal val art: ArtStore,
    internal val loads: List<String>,
    internal val strip: StripState<Media>,
)

private val CoverLengthSlack = 2.seconds

private data class CoverOwner(private val artist: String, private val length: Duration?) {
    fun mayBe(other: CoverOwner): Boolean {
        val mine = artist.shortArtistName().lowercase()
        val theirs = other.artist.shortArtistName().lowercase()
        val sameLength = length == null || other.length == null || (length - other.length).absoluteValue <= CoverLengthSlack
        return sameLength && (mine in theirs || theirs in mine)
    }

    fun filledBy(other: CoverOwner) = CoverOwner(artist.ifEmpty { other.artist }, length ?: other.length)
}

private data class Song(override val key: Any, val coverOwner: CoverOwner) : BackdropThing {
    override fun same(other: BackdropThing?) = other is Song && other.key == key && coverOwner.mayBe(other.coverOwner)

    override fun filledBy(other: BackdropThing?) = if (other is Song) copy(coverOwner = coverOwner.filledBy(other.coverOwner)) else this
}

private fun Media.songBy(artist: String) = Song(songKey, CoverOwner(artist, length?.toDuration()?.takeIf { it.isPositive() }))

internal fun Media.coverOffer(): BackdropOffer? = if (title.isEmpty() && art_url.isEmpty()) null else BackdropOffer(songBy(artist), coverLook())

private fun Media.coverLook() = art?.let { BackdropLook.Ready(Backdrop.Picture(it)) } ?: BackdropLook.Waiting

private class CoveredMedia(val media: Media, val song: Song)

private class OfferedMedia(val covered: CoveredMedia, val backdrop: BackdropOffer)

private class LastShown(var covered: CoveredMedia?)

private fun ArtStore.keepsCover(offer: CoveredMedia, shown: CoveredMedia?): CoveredMedia {
    if (shown == null || !shown.song.same(offer.song)) return offer
    val sameCover = offer.media.art_url == shown.media.art_url
    if (!sameCover && offer.media.artUrl?.let(::look) is ArtLook.Drawn) return offer
    return CoveredMedia(offer.media.copy(art_url = shown.media.art_url), shown.song.filledBy(offer.song))
}

@Composable
fun rememberMediaFace(view: WidgetView): MediaFace = rememberMediaFace(view, null)

@Composable
internal fun rememberMediaFace(view: WidgetView, backdrops: BackdropStacks?): MediaFace {
    val resolved = (view.state as? WidgetState.Shown)?.elements?.get(MEDIA_ELEMENT)
    val element = resolved?.element?.media
    val ownerAway = resolved?.ownerAway == true
    val idleText = stringResource(Res.string.tile_nothing_playing)
    val real = element?.takeUnless { it.title.isEmpty() }
    val played = if (real == null) element?.recent.orEmpty() else emptyList()
    var lastReal by remember { mutableStateOf<Media?>(null) }
    SideEffect { if (real != null) lastReal = real }
    val agoLine = played.firstOrNull()?.let { agoText(it.endedAt) }
    val kept = played.firstOrNull()?.let { track ->
        (
            lastReal?.takeIf {
                it.title == track.title && it.art_url == track.art_url
            } ?: track.asMedia()
            ).copy(playing = false, artist = agoLine.orEmpty(), album = "")
    }
    val reported = real ?: kept ?: idleMedia(idleText)
    val art = rememberArtStore()
    val last = remember { LastShown(null) }
    val reportedArtist = (real?.artist ?: played.firstOrNull()?.artist).orEmpty()
    val covered = art.keepsCover(CoveredMedia(reported, reported.songBy(reportedArtist)), last.covered)
    val offered = covered.media
    val look = if (real != null) offered.coverLook() else element?.takeIf { it.art != null }?.coverLook() ?: BackdropLook.Gone
    val offer = OfferedMedia(covered, BackdropOffer(covered.song, look))
    val admitted = rememberAdmitted(offer, { it.covered.media.trackKey }) {
        it.covered.media.artUrl?.let(art::settled) != false && backdrops?.ready(it.backdrop) != false
    }
    val media = admitted.covered.media
    SideEffect { last.covered = admitted.covered }
    val onRecord = real != null && offered.trackKey == media.trackKey
    val strip = rememberStrip(media) { it.songKey }.also { art.coverStrip = it }
    return remember(media, onRecord, ownerAway, admitted.backdrop, offer.backdrop, art, reported.artUrl) {
        MediaFace(media, onRecord, ownerAway, admitted.backdrop, offer.backdrop, art, listOfNotNull(media.artUrl, reported.artUrl), strip)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.MediaTile(view: WidgetView, reserve: Dp = 0.dp, face: MediaFace = rememberMediaFace(view)) {
    val widget = view.widget
    val media = face.media
    val onRecord = face.onRecord
    val ownerAway = face.ownerAway
    val art = face.art
    art.Loads(face.loads, artSidePx)
    val palette = neutralPalette()
    Exchange(media, { mediaSource(widget, it) to it.kind }, Modifier.matchParentSize()) { shown ->
        val conditions = derivedAtMinute(Triple(widget, shown, ownerAway)) { now -> mediaConditions(widget, shown, now, ownerAway) }
        val layout = remember(widget, conditions) { MediaRule.layoutFor(mediaTarget(widget, shown), conditions) }
        RuleLayout(layout, conditions, widget to shown.textKey, Modifier.fillMaxSize()) {
            when (mediaSource(widget, shown)) {
                MediaSource.VINYL -> DeckForm(widget, shown.takeUnless { it.idle }, onRecord, palette, art)
                MediaSource.YOUTUBE -> YoutubeForm(widget, shown, live = TileCondition.LIVE in conditions)
                MediaSource.PLAYER -> MusicForm(widget, shown, palette, art, reserve)
            }
        }
    }
}

private val Media.artUrl: String? get() = art?.takeUnless { idle }

private val Media.textKey get() = listOf(title, artist, album, length, kind, idle)

private class TextFace(val media: Media, val tracked: Boolean) {
    val key get() = listOf(media.kind, media.idle, tracked)
}

@Composable
private fun TrackText(media: Media, modifier: Modifier = Modifier, slow: Boolean = false, content: @Composable (Media, Boolean) -> Unit) {
    Exchange(TextFace(media, isTracked(media)), { it.key }, modifier, slow = slow) { content(it.media, it.tracked) }
}

internal val MediaRule = TileRules.first { it.type == WidgetType.MEDIA }

internal enum class IdleLayout { GLYPH, STRIP, ROW, SQUARE, SESSION }

internal fun idleLayout(cols: Int, rows: Int): IdleLayout = when {
    cols == 1 -> IdleLayout.GLYPH
    rows == 1 && cols <= STRIP_MAX_COLS -> IdleLayout.STRIP
    rows == 1 -> IdleLayout.ROW
    playerLayout(cols, rows) == PlayerLayout.SESSION -> IdleLayout.SESSION
    else -> IdleLayout.SQUARE
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun Headphones(modifier: Modifier) {
    val ink = LocalContentColor.current
    Canvas(modifier) {
        val side = size.minDimension
        val radius = side * HEADPHONES_BAND_RADIUS
        val center = Offset(size.width / 2, size.height / 2 + side * HEADPHONES_DROP)
        val band = ink.copy(alpha = HEADPHONES_BAND_ALPHA)
        val cup = ink.copy(alpha = HEADPHONES_CUP_ALPHA)
        drawArc(
            band,
            180f,
            180f,
            false,
            Offset(center.x - radius, center.y - radius),
            Size(radius * 2, radius * 2),
            style = Stroke(side * HEADPHONES_BAND_WIDTH),
        )
        val cupSize = Size(side * HEADPHONES_CUP_WIDTH, side * HEADPHONES_CUP_HEIGHT)
        listOf(-1f, 1f).forEach { direction ->
            drawRoundRect(
                cup,
                Offset(center.x + direction * radius - cupSize.width / 2, center.y),
                cupSize,
                CornerRadius(cupSize.width / HEADPHONES_CUP_ROUNDING),
            )
        }
    }
}

private fun DrawScope.restingRadius() = size.minDimension / 2 * RESTING_DISC_FRACTION

private fun DrawScope.restingCenter(radius: Float) = Offset(size.width / 2 - radius * RESTING_DISC_SHIFT, size.height / 2 + radius * RESTING_DISC_SHIFT)

private fun DrawScope.restingArm(color: Color, center: Offset, radius: Float, turn: Float) {
    val pivot = center + Offset(radius * RESTING_PIVOT_X, -radius * RESTING_PIVOT_Y)
    rotate(turn, pivot) {
        val tip = pivot + Offset(-radius * RESTING_ARM_LEAN, radius * RESTING_ARM_LENGTH)
        drawLine(color, pivot, tip, radius * RESTING_ARM_WIDTH, StrokeCap.Round)
        drawLine(color, tip, tip + Offset(-radius * RESTING_HEAD_LENGTH, radius * RESTING_HEAD_DROP), radius * RESTING_HEAD_WIDTH, StrokeCap.Round)
    }
    drawCircle(color, radius * RESTING_PIVOT_RADIUS, pivot)
}

internal fun RecentTrack.asMedia() = Media(art_url = art_url, artist = artist, kind = MediaKind.MEDIA_KIND_MUSIC, playing = false, title = title)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun MediaArt(
    media: Media,
    art: ArtStore,
    palette: ArtPalette,
    modifier: Modifier,
    shape: Shape = ArtShape,
    glyph: Dp = 24.dp,
    glyphLift: Dp = 0.dp,
    artModifier: Modifier = Modifier,
    slides: Boolean = true,
    length: Boolean = false,
    idleNote: Boolean = false,
    idleScale: Float = 1f,
) {
    val coverModifier = modifier.clipUnlessRectangle(shape).clipToBounds()
    val body: @Composable (Media) -> Unit = { MediaArtBody(it, art, palette, glyph, glyphLift, artModifier, length, idleNote, idleScale) }
    val strip = art.coverStrip
    when {
        !slides -> Layers(media, { it.songKey }, coverModifier) { body(it) }
        strip != null -> StripOf(strip, media, { it.songKey }, coverModifier, body)
        else -> Strip(media, { it.songKey }, coverModifier, content = body)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-naming", "ktlint:compose:modifier-without-default-check")
private fun MediaArtBody(
    media: Media,
    art: ArtStore,
    palette: ArtPalette,
    glyph: Dp,
    glyphLift: Dp,
    artModifier: Modifier,
    length: Boolean,
    idleNote: Boolean,
    idleScale: Float,
) {
    val look = media.artUrl?.let(art::look) ?: ArtLook.Missing
    Box(Modifier.fillMaxSize().background(palette.placeholder), contentAlignment = Alignment.Center) {
        when {
            media.idle -> if (glyph > 0.dp) {
                if (idleNote) {
                    IdleNote(Modifier.padding(bottom = glyphLift).fillMaxSize(idleScale))
                } else {
                    Headphones(Modifier.padding(bottom = glyphLift).fillMaxSize(IDLE_GLYPH_FRACTION))
                }
            }
            else -> Layers(look, { it }, Modifier.fillMaxSize(), covers = { it != ArtLook.Waiting }) { shown ->
                when (shown) {
                    ArtLook.Waiting -> Unit
                    is ArtLook.Drawn -> ArtImage(shown.image, Modifier.fillMaxSize().then(artModifier))
                    ArtLook.Missing -> Artless(media, palette, glyph, glyphLift, artModifier)
                }
            }
        }
        if (length) VideoLength(media)
    }
}

@Composable
private fun Artless(media: Media, palette: ArtPalette, glyph: Dp, glyphLift: Dp, modifier: Modifier = Modifier) {
    if (media.kind == MediaKind.MEDIA_KIND_VIDEO) {
        Box(Modifier.fillMaxSize().then(modifier), contentAlignment = Alignment.Center) {
            Symbol("smart_display", Modifier.padding(bottom = glyphLift), size = glyph, tint = palette.accent)
        }
    } else {
        ArtlessCover(media.artist, media.title, Modifier.fillMaxSize().then(modifier), null)
    }
}

@Composable
private fun PlayerTitle(
    media: Media,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleSmall,
    textAlign: TextAlign = TextAlign.Start,
) = RuleText("title", media.title, modifier, style, textAlign = textAlign, fallbacks = mapOf(SlotFallback.SHORT to media.title.shortTrackTitle()))

@Composable
private fun PlayerTitles(
    media: Media,
    reserve: Dp,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
    textAlign: TextAlign = TextAlign.Start,
) {
    Exchange(media, { it.title }, modifier.padding(end = reserve)) { shown ->
        Column {
            PlayerTitle(shown, Modifier.fillMaxWidth().weight(1f, fill = false), titleStyle, textAlign)
            PlayerArtist(shown, textAlign)
        }
    }
}

@Composable
private fun PlayerArtist(media: Media, textAlign: TextAlign = TextAlign.Start, slow: Boolean = false) {
    val withAlbum = shows("artist_album")
    val id = if (withAlbum) "artist_album" else "artist"
    val artist = listOfNotNull(media.artist, media.album.takeIf { withAlbum }).filter { it.isNotEmpty() }.joinToString(SubtitleSeparator)
    val line = (artist to media.artist).takeIf { artist.isNotEmpty() && shows(id) }
    Exchange(line, { it }, Modifier.fillMaxWidth(), slow = slow) { shown ->
        if (shown != null) {
            RuleText(
                id,
                shown.first,
                Modifier.fillMaxWidth().padding(top = TitleLineGap),
                MaterialTheme.typography.bodySmall,
                color = muted(),
                textAlign = textAlign,
                fallbacks = mapOf(SlotFallback.SHORT to shown.second.shortArtistName()),
            )
        }
    }
}

private fun titlesArrangement(tracked: Boolean): Arrangement.Vertical = if (tracked) Arrangement.SpaceBetween else Arrangement.Center

@Composable
internal fun isTracked(media: Media): Boolean = derivedAtMinute(media) { now -> mediaProgress(media, now) != null }

@Composable
internal fun PlaybackDuration(media: Media, id: String = "duration", color: Color = Color.Unspecified) {
    Exchange(media, { it.length }) { shown ->
        RuleTime(id, widestTime(shown), style = MaterialTheme.typography.labelSmall, color = color.takeOrElse { muted() }, textAlign = TextAlign.End) {
            shown.length?.toDuration()?.let { clock(it).text() }
        }
    }
}

private val Digit = Regex("""\d""")

private fun widestTime(media: Media): String = clock((media.length?.toDuration() ?: Duration.ZERO)).text().replace(Digit, "8")

internal fun tickStep(media: Media): Float = media.length?.toDuration()?.takeIf { it.isPositive() }?.let { TICK_MS.toFloat() / it.inWholeMilliseconds } ?: 0f

private val ProgressGap = 6.dp

@Composable
private fun ProgressBar(shown: Boolean, media: Media, times: Boolean, gap: Dp = 0.dp) {
    if (shown) Box(Modifier.fillMaxWidth().padding(top = gap)) { MediaProgress(media, times) }
}

@Composable
private fun MediaProgress(media: Media, times: Boolean) {
    val ticker = LocalNow.current
    val music = media.kind != MediaKind.MEDIA_KIND_VIDEO
    val showDuration = times && music && media.length != null && shows("duration")
    Row(horizontalArrangement = Arrangement.spacedBy(TextGap), verticalAlignment = Alignment.CenterVertically) {
        LinearMeter(
            { mediaProgress(media, ticker.value) ?: 0f },
            wavy = music && media.playing && tileMotion(),
            Modifier.weight(1f).slot("progress"),
            color = animateColorAsState(
                if (media.playing) LocalContentColor.current else muted(),
                Motion.vinylSwap(),
            ).value,
            tickStep = tickStep(media),
        )
        if (showDuration) PlaybackDuration(media)
    }
}

@Composable
private fun BoxScope.VideoLength(media: Media) {
    val length = media.length?.toDuration() ?: return
    LengthBadge(clock(length).text(), Modifier.align(Alignment.BottomEnd).padding(LengthMargin))
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun LengthBadge(text: String, modifier: Modifier) {
    Text(
        text,
        modifier.clip(LengthShape).background(Color.Black.copy(alpha = LENGTH_SCRIM_ALPHA)).padding(horizontal = LengthHorizontal, vertical = LengthVertical),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = LengthTextSize, lineHeight = LengthTextSize),
        color = Color.White,
    )
}

internal val bleeds: Boolean @Composable get() = LocalTileShape.current == TileShape.TILE_SHAPE_ROUNDED

@Composable
private fun BoxWithConstraintsScope.MusicForm(widget: Widget, media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp) {
    when {
        widget.rows >= widget.cols -> if (maxHeight >= TallArtMinHeight &&
            shows("title")
        ) {
            PosterForm(media, palette, art, reserve, times = false, barByRule = true)
        } else {
            CoverSquare(media, palette, art)
        }
        widget.cols <= STRIP_MAX_COLS && media.kind == MediaKind.MEDIA_KIND_VIDEO -> TextStrip(media, reserve)
        playerLayout(widget.cols, widget.rows) == PlayerLayout.SESSION -> if (media.kind == MediaKind.MEDIA_KIND_VIDEO) {
            SessionVideoForm(media, palette, art, reserve)
        } else {
            SessionMusicForm(media, palette, art, reserve)
        }
        widget.rows == 1 && media.kind != MediaKind.MEDIA_KIND_VIDEO -> WideMusicForm(media, palette, art, reserve, times = widget.cols > STRIP_MAX_COLS)
        else -> PlayerForm(media, palette, art, reserve)
    }
}

@Composable
private fun BoxWithConstraintsScope.WideMusicForm(media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp, times: Boolean) {
    val pad = inset()
    val side = maxHeight - pad * 2
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxHeight().padding(start = pad), contentAlignment = Alignment.Center) {
            MediaArt(media, art, palette, Modifier.size(side).slot("art"), glyph = SquareGlyph, idleNote = true)
        }
        TrackedColumn(media, reserve, Modifier.weight(1f).fillMaxHeight().padding(pad), times = times)
    }
}

@Composable
private fun BoxWithConstraintsScope.CoverSquare(media: Media, palette: ArtPalette, art: ArtStore) {
    MediaArt(media, art, palette, Modifier.fillMaxSize().slot("art"), RectangleShape, glyph = SquareGlyph)
}

@Composable
private fun BoxWithConstraintsScope.PosterForm(media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp, times: Boolean, barByRule: Boolean) {
    MediaArt(
        media,
        art,
        palette,
        Modifier.fillMaxSize().slot("art"),
        RectangleShape,
        glyph = PosterGlyph,
        glyphLift = if (media.idle) 0.dp else PosterGlyphLift,
        idleNote = true,
        idleScale = IDLE_GLYPH_FRACTION,
    )
    PosterChip(palette) {
        TrackText(media, Modifier.fillMaxWidth()) { shown, tracked ->
            Column {
                PlayerTitles(shown, reserve, Modifier.fillMaxWidth())
                ProgressBar((!barByRule || shows("progress")) && tracked, shown, times, gap = ProgressGap)
            }
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.PosterChip(palette: ArtPalette, content: @Composable ColumnScope.() -> Unit) {
    val tinted = palette.fill.alpha > 0f
    Column(
        Modifier.align(Alignment.BottomCenter).padding(if (bleeds) PosterChipMargin else inset()).fillMaxWidth().slot("chip").clip(PosterChipShape)
            .background(if (tinted) palette.fill else Color.Black.copy(alpha = BADGE_SCRIM_ALPHA))
            .padding(horizontal = if (bleeds) PosterChipHorizontal else ShapedChipHorizontal, vertical = PosterChipVertical),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (tinted) palette.content else Color.White) { content() }
    }
}

@Composable
private fun TrackedColumn(
    media: Media,
    reserve: Dp,
    modifier: Modifier = Modifier,
    times: Boolean,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
) {
    TrackText(media, modifier) { shown, tracked ->
        Column(Modifier.fillMaxSize(), titlesArrangement(tracked)) {
            PlayerTitles(shown, reserve, Modifier.fillMaxWidth().weight(1f, fill = false), titleStyle)
            ProgressBar(tracked, shown, times)
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.PlayerForm(media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp) {
    val pad = inset()
    val videoFrame = maxWidth >= PlayerVideoFrameMinWidth && media.kind == MediaKind.MEDIA_KIND_VIDEO
    val bleed = bleeds && !videoFrame
    val aspect = if (videoFrame) VIDEO_ASPECT else 1f
    val artHeight = min(maxHeight - pad * 2, maxWidth * PLAYER_ART_SHARE / aspect)
    val textWidth = maxWidth - (if (bleed) maxHeight else artHeight * aspect + pad) - pad * 2
    if (textWidth < PlayerTimesMinTextWidth && maxHeight >= TallArtMinHeight && media.kind != MediaKind.MEDIA_KIND_VIDEO) {
        PosterForm(media, palette, art, reserve, times = true, barByRule = false)
        return
    }
    Row(Modifier.fillMaxSize()) {
        if (bleed) {
            MediaArt(media, art, palette, Modifier.fillMaxHeight().aspectRatio(1f).slot("art"), RectangleShape, glyph = SquareGlyph)
        } else {
            Box(Modifier.fillMaxHeight().padding(start = pad), contentAlignment = Alignment.Center) {
                MediaArt(
                    media,
                    art,
                    palette,
                    Modifier.size(artHeight * aspect, artHeight).slot("art"),
                    glyphLift = if (videoFrame && media.length != null) LengthGlyphLift else 0.dp,
                    length = videoFrame,
                )
            }
        }
        TrackedColumn(media, reserve, Modifier.weight(1f).fillMaxHeight().padding(pad), times = true)
    }
}

@Composable
private fun BoxWithConstraintsScope.SessionVideoForm(media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp) {
    Row(Modifier.fillMaxSize().padding(inset()), Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth(VIDEO_SESSION_SHARE).fillMaxHeight(), contentAlignment = Alignment.Center) {
            MediaArt(
                media,
                art,
                palette,
                Modifier.fillMaxWidth().aspectRatio(VIDEO_ASPECT).slot("art"),
                glyph = TallSessionGlyph,
                glyphLift = if (media.length != null) LengthGlyphLift else 0.dp,
                length = true,
            )
        }
        TrackText(media, Modifier.weight(1f).fillMaxHeight()) { shown, tracked ->
            Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f, fill = false)) {
                    PlayerTitles(shown, reserve, Modifier.fillMaxWidth().weight(1f, fill = false), titleStyle = MaterialTheme.typography.titleLarge)
                }
                ProgressBar(tracked, shown, times = true)
            }
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.TextStrip(media: Media, reserve: Dp) {
    TrackedColumn(media, reserve, Modifier.fillMaxSize().padding(inset()), times = false)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun IdleNote(modifier: Modifier) {
    BoxWithConstraints(modifier, Alignment.Center) {
        Symbol("music_note", size = minOf(maxWidth, maxHeight) * IDLE_NOTE_FRACTION, tint = LocalContentColor.current.copy(alpha = IDLE_NOTE_ALPHA))
    }
}

private const val IDLE_NOTE_FRACTION = 0.6f
private const val IDLE_NOTE_ALPHA = 0.45f

@Composable
private fun BoxWithConstraintsScope.SessionMusicForm(media: Media, palette: ArtPalette, art: ArtStore, reserve: Dp) {
    val pad = inset()
    val side = maxHeight - pad * 2
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxHeight().padding(start = pad), contentAlignment = Alignment.Center) {
            MediaArt(media, art, palette, Modifier.size(side).slot("art"), glyph = TallSessionGlyph, idleNote = true)
        }
        TrackText(media, Modifier.weight(1f).fillMaxHeight().padding(pad)) { shown, tracked ->
            Column(Modifier.fillMaxSize(), if (tracked) Arrangement.SpaceBetween else Arrangement.Center) {
                PlayerTitles(shown, reserve, Modifier.fillMaxWidth().weight(1f, fill = false), titleStyle = MaterialTheme.typography.titleLarge)
                ProgressBar(tracked, shown, times = true)
            }
        }
    }
}

private const val DECK_TITLE_LINES = 2
private const val NEEDLE_OUTER = 0.9f
private const val NEEDLE_INNER = 0.56f
private const val NEEDLE_SEARCH = 80f
internal const val RECORD_DROP_LIFT = 0.12f
private const val ARM_LIFT_SCALE = 0.08f
private const val ARM_SHADOW_ALPHA = 0.35f
private val ArmLiftShadow = 3.dp

@Composable
private fun BoxWithConstraintsScope.DeckForm(widget: Widget, media: Media?, onRecord: Boolean, palette: ArtPalette, art: ArtStore) {
    val shown = media ?: idleMedia(stringResource(Res.string.tile_nothing_playing))
    val pad = inset()
    when (idleLayout(widget.cols, widget.rows)) {
        IdleLayout.GLYPH -> VinylCell(media, shown, onRecord, palette, art)
        IdleLayout.STRIP -> VinylStrip(media, shown, onRecord, palette, art)
        IdleLayout.ROW -> Row(Modifier.fillMaxSize().padding(pad), Arrangement.spacedBy(IdleGap), Alignment.CenterVertically) {
            Deck(media, onRecord, palette, art, Modifier.fillMaxHeight().aspectRatio(1f))
            DeckTitles(shown, Modifier.weight(1f), textAlign = TextAlign.Center)
        }
        IdleLayout.SQUARE -> VinylSquare(media, shown, onRecord, palette, art)
        IdleLayout.SESSION -> Row(Modifier.fillMaxSize().padding(pad), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Deck(media, onRecord, palette, art, Modifier.fillMaxHeight().aspectRatio(1f))
            DeckTitles(shown, Modifier.weight(1f), MaterialTheme.typography.titleMedium, TextAlign.Center)
        }
    }
}

@Composable
private fun DeckTitles(
    shown: Media,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
    textAlign: TextAlign = TextAlign.Start,
) {
    val artistLine = MaterialTheme.typography.bodySmall.lineHeight
    val lines = with(LocalDensity.current) { titleStyle.lineHeight.toDp() * DECK_TITLE_LINES + artistLine.toDp() } + TitleLineGap
    Exchange(shown, { it.idle to it.title }, modifier.height(lines), slow = true) { track ->
        Column(Modifier.fillMaxHeight(), Arrangement.Center) {
            PlayerTitle(track, Modifier.fillMaxWidth().weight(1f, fill = false), titleStyle, textAlign)
            if (!track.idle) PlayerArtist(track, textAlign, slow = true)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun Deck(media: Media?, onRecord: Boolean, palette: ArtPalette, art: ArtStore, modifier: Modifier, swap: RecordSwap? = null, withArm: Boolean = true) {
    val ink = LocalContentColor.current
    val armColor = muted()
    var last by remember { mutableStateOf(media) }
    if (media != null) last = media
    val armOn = media != null && onRecord
    val record by animateFloatAsState(if (media != null) 1f else 0f, if (media != null) Motion.recordOn else Motion.recordOff, label = "deck record")
    val arm by animateFloatAsState(if (armOn) 1f else 0f, if (armOn) Motion.armOn else Motion.armOff, label = "deck arm")
    val presence = rememberScreenPresence()
    val angle = rememberDiscAngle(media?.playing == true, presence)
    if (swap != null && swap.held == null) swap.held = last
    SideEffect { swap?.takeCoverOf(last) }
    val held = swap?.held ?: last
    val change = rememberTrackChange(media, last, swap)
    BoxWithConstraints(modifier.then(presence.tracker).slot("disc")) {
        val radius = min(maxWidth, maxHeight) / 2 * RESTING_DISC_FRACTION
        val shift = radius * RESTING_DISC_SHIFT
        Canvas(Modifier.fillMaxSize()) { drawPlatter(ink) }
        held?.let { shownTrack ->
            DeckRecord(
                shownTrack,
                art,
                palette,
                radius,
                { record },
                { angle.value + if (swap != null) change.value else 0f },
                keyed = swap != null,
                Modifier.align(Alignment.Center).offset(-shift, shift),
            )
        }
        if (withArm) DeckArm(media?.takeIf { onRecord }, armColor, { arm }, { if (swap == null) change.value else 0f })
    }
}

private fun RecordSwap.takeCoverOf(track: Media?) {
    if (held?.songKey == track?.songKey && held?.art_url != track?.art_url) held = track
}

@Composable
private fun DeckArm(onRecord: Media?, color: Color, arm: () -> Float, up: () -> Float) {
    val ticker = LocalNow.current
    val progress = onRecord?.let { mediaProgress(it, ticker.value) } ?: 0f
    val sweep by animateFloatAsState(progress, Motion.armSeek, label = "deck sweep")
    Canvas(Modifier.fillMaxSize()) { drawDeckArm(color, arm(), sweep, up()) }
}

@Composable
private fun rememberDiscAngle(playing: Boolean, presence: ScreenPresence): Animatable<Float, AnimationVector1D> {
    val angle = remember { Animatable(0f) }
    val wants = playing && tileMotion()
    val stillness = LocalRoomStill.current
    val limit = LocalAnimationLimit.current
    val timed = stillness == null && withinAnimationLimit(wants)
    val spins = rememberFed(wants, stillness, limit, timed, presence) {
        (if (stillness == null) timed else wants && (limit == null || !stillness.still)) && presence.visible
    }
    MarkFrames(FrameCount.ANIMATED_TILES, spins)
    LaunchedEffect(spins) {
        if (spins) {
            angle.animateTo(angle.value + DEGREES_PER_MS * Motion.DiscRampMs / 2, Motion.discSpinUp)
            while (true) angle.animateTo(angle.value + 360f, tween(SPIN_TURN_MS, easing = LinearEasing))
        } else if (angle.velocity > 0f) {
            angle.animateTo(angle.value + angle.velocity / MS_PER_S * Motion.DiscCoastMs / 2, Motion.discSpinDown)
        }
    }
    return angle
}

@Composable
private fun rememberTrackChange(media: Media?, last: Media?, swap: RecordSwap?): Animatable<Float, AnimationVector1D> {
    val change = remember { Animatable(0f) }
    val latest by rememberUpdatedState(last)
    val track = media?.songKey
    var lastTrack by remember { mutableStateOf(track) }
    LaunchedEffect(track) {
        val changed = lastTrack != null && track != null && lastTrack != track
        if (changed && swap != null) awaitFrame(withFrameMillis { it } + Motion.ChangeHoldMs)
        if (track != null) lastTrack = track
        if (changed && swap != null) {
            swap.turnTo(latest, change)
        } else if (changed) {
            change.animateTo(1f, Motion.armLift)
            change.animateTo(0f, Motion.armSetDown)
        }
    }
    return change
}

private fun DrawScope.drawPlatter(ink: Color) {
    val r = restingRadius()
    val c = restingCenter(r)
    val outline = ink.copy(alpha = PLATTER_LINE_ALPHA)
    drawCircle(ink.copy(alpha = BACKDROP_ALPHA), r, c)
    drawCircle(outline, r, c, style = Stroke(PLATTER_RIM_STROKE.toPx()))
    drawCircle(outline, r * RESTING_LABEL_FRACTION, c, style = Stroke(PLATTER_RING_STROKE.toPx()))
    drawCircle(ink.copy(alpha = PLATTER_SPINDLE_ALPHA), r * PLATTER_SPINDLE_FRACTION, c)
}

@Composable
@Suppress("LongParameterList")
private fun DeckRecord(
    track: Media,
    art: ArtStore,
    palette: ArtPalette,
    radius: Dp,
    record: () -> Float,
    turn: () -> Float,
    keyed: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(radius * 2).graphicsLayer {
            val up = 1f + (1f - record()) * RECORD_DROP_LIFT
            scaleX = up
            scaleY = up
            alpha = record()
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(VinylBlack)
            val groove = Color.White.copy(alpha = GROOVE_ALPHA)
            GrooveRadii.forEach { drawCircle(groove, radius = size.minDimension / 2 * it, style = Stroke(GrooveStroke.toPx())) }
        }
        key(if (keyed) track.songKey else null) {
            MediaArt(
                track,
                art,
                palette,
                Modifier.size(radius * 2 * VINYL_LABEL_FRACTION),
                CircleShape,
                glyph = radius * 2 * VINYL_GLYPH_FRACTION,
                artModifier = Modifier.graphicsLayer { rotationZ = turn() % 360f },
                slides = false,
            )
        }
        Box(Modifier.size(radius * 2 * VINYL_HOLE_FRACTION).clip(CircleShape).background(VinylBlack))
    }
}

private fun DrawScope.drawDeckArm(color: Color, arm: Float, sweep: Float, up: Float) {
    val r = restingRadius()
    val c = restingCenter(r)
    val turn = RESTING_ARM_TURN + arm * (needleTurn(r, sweep) - RESTING_ARM_TURN)
    if (up > 0f) {
        translate(ArmLiftShadow.toPx() * up, ArmLiftShadow.toPx() * up) { restingArm(Color.Black.copy(alpha = ARM_SHADOW_ALPHA * up), c, r, turn) }
    }
    val pivot = c + Offset(r * RESTING_PIVOT_X, -r * RESTING_PIVOT_Y)
    scale(1f + ARM_LIFT_SCALE * up, pivot) { restingArm(color, c, r, turn) }
}

internal fun needleTurn(radius: Float, progress: Float): Float {
    val target = radius * (NEEDLE_OUTER - (NEEDLE_OUTER - NEEDLE_INNER) * progress.coerceIn(0f, 1f))
    val pivot = Offset(radius * RESTING_PIVOT_X, -radius * RESTING_PIVOT_Y)
    val head = Offset(-radius * (RESTING_ARM_LEAN + RESTING_HEAD_LENGTH), radius * (RESTING_ARM_LENGTH + RESTING_HEAD_DROP))
    fun reach(turn: Float): Float {
        val a = turn * PI.toFloat() / 180f
        return (pivot + Offset(head.x * cos(a) - head.y * sin(a), head.x * sin(a) + head.y * cos(a))).getDistance()
    }
    var low = RESTING_ARM_TURN
    var high = RESTING_ARM_TURN + NEEDLE_SEARCH
    repeat(24) {
        val mid = (low + high) / 2
        if (reach(mid) > target) low = mid else high = mid
    }
    return low
}
