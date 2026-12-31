@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.media

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.resources.clip_sound_on
import app.fresence.card.resources.media_copy
import app.fresence.card.resources.media_share
import app.fresence.card.resources.media_share_copied
import app.fresence.card.resources.media_share_saved
import app.fresence.card.resources.viewer_delete_again
import app.fresence.card.resources.viewer_delete_clip
import app.fresence.card.resources.viewer_delete_photo
import app.fresence.card.sky.at
import app.fresence.card.sky.symbol
import app.fresence.card.tile.ClipMeter
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.POST_RING_AGE
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.RingAvatar
import app.fresence.card.tile.RoomsPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.ShareReply
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.label
import app.fresence.card.tile.meterSeek
import app.fresence.card.tile.muted
import app.fresence.card.tile.pick
import app.fresence.card.tile.postedAt
import app.fresence.card.tile.symbol
import app.fresence.uikit.Answer
import app.fresence.uikit.Haptic
import app.fresence.uikit.IconButton
import app.fresence.uikit.PAGE_DOTS_MAX
import app.fresence.uikit.PageScrubber
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.position
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val ViewerBackdropColor = Color.Black
const val VIEWER_DOTS = "viewer_dots"
const val VIEWER_SHARE = "viewer_share"
const val VIEWER_SHARE_ANSWER = "viewer_share_answer"
const val VIEWER_CLOSE = "viewer_close"
const val VIEWER_PRESENCE = "viewer_presence"
const val VIEWER_METER = "viewer_meter"
const val VIEWER_DELETE = "viewer_delete"
private val OwnButtonSize = 48.dp
private val OwnBarGap = 4.dp
private val ViewerButtonSize = 56.dp
private val MeterMinWidth = 360.dp
private val RoomsMaxWidth = 480.dp
private val SoundToggleSize = 48.dp
internal val PhotoButtonSize = 40.dp
internal val PhotoGlyphSize = 18.dp
private val PhotoOpticalSizes = mapOf("close" to 22.dp, "share" to 16.dp, "content_copy" to 16.dp)
private val ScreenOpticalSizes = mapOf("close" to 28.dp, "share" to 20.dp, "content_copy" to 20.dp, "delete" to 22.dp)
private val ButtonGlyphSize = 24.dp
private val CardGlyphSize = 20.dp
private const val PHOTO_ALPHA = 0.55f
private val PhotoInk = Color.White.copy(alpha = 0.75f)
internal val PhotoTouchSize = 48.dp
private val PhotoAnswerHeight = 28.dp

internal enum class ButtonGround { PAGE, PHOTO, CARD, SCREEN }

// The player reports its position every frame, and a fill animation restarted on every report crawls far behind it.
internal const val METER_FRAME_STEP = 0.05f

@Composable
internal fun ViewerMediaSpace(
    footer: Dp,
    framed: Boolean,
    modifier: Modifier = Modifier,
    cut: () -> Boolean = { true },
    content: @Composable BoxScope.() -> Unit,
) {
    val below by animateDpAsState(footer, Motion.panel(Dp.VisibilityThreshold))
    val frame = if (framed) {
        Modifier.windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)
            .padding(top = MediaSpaceTop + MediaSpaceHeader, bottom = MediaSpaceBottom + below)
            .padding(horizontal = LocalViewerSide.current)
    } else {
        Modifier
    }
    Box(modifier.fillMaxSize().then(frame).cutWhile { framed && cut() }, contentAlignment = Alignment.Center, content = content)
}

private val MediaSpaceTop = 16.dp
private val MediaSpaceBottom = 32.dp
private val MediaSpaceHeader = 64.dp
private val MediaSpaceFooter = 160.dp

private val MeterRowHeight = 48.dp
private val RoomsRowHeight = 48.dp
private val BarGap = 24.dp
private val MediaGap = 16.dp

internal val TileOpening.meteredReel: SeriesItem.Reel?
    get() = (items.firstOrNull { it.id == series?.id } as? SeriesItem.Reel)?.takeIf { it.file != null }

private val TileOpening.stacksOwnBar: Boolean get() = ownActions != null && items.size > PAGE_DOTS_MAX

private val TileOpening.showsRooms: Boolean get() = ownActions?.rooms != null

private val TileOpening.meterRow: Dp get() = if (showsRooms && items.none { it is SeriesItem.Reel }) 0.dp else MeterRowHeight

private val TileOpening.roomsToBottom: Dp
    get() = RoomsRowHeight + BarGap + if (stacksOwnBar) OwnButtonSize + OwnBarGap + ViewerButtonSize else OwnButtonSize

internal val TileOpening.mediaFooter: Dp
    get() = if (showsRooms) maxOf(MediaSpaceFooter, meterRow + roomsToBottom + MediaGap) else MediaSpaceFooter

private fun Modifier.cutWhile(cut: () -> Boolean): Modifier = drawWithContent {
    if (cut()) clipRect { this@drawWithContent.drawContent() } else drawContent()
}

@Composable
internal fun ViewerChrome(
    opening: TileOpening,
    owner: PostRingEntry?,
    modifier: Modifier = Modifier,
    mediaWidth: Dp = Dp.Infinity,
    avatar: @Composable () -> Unit = { owner?.avatar?.invoke(RingAvatar) },
) {
    val playback = opening.series ?: return
    val colors = MaterialTheme.colorScheme
    val item = opening.viewer?.shown ?: opening.items.firstOrNull { it.id == playback.id }
    val meterRow by animateDpAsState(opening.meterRow, Motion.panel(Dp.VisibilityThreshold))
    val at = { opening.items.indexOfFirst { it.id == (opening.viewer?.shown?.id ?: playback.id) }.coerceAtLeast(0) }
    Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard).padding(top = 16.dp, bottom = 32.dp)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            avatar()
            Column(Modifier.weight(1f)) {
                Text(
                    owner?.name?.invoke().orEmpty(),
                    Modifier.testTag(POST_RING_NAME),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                owner?.presence?.invoke()?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        Modifier.testTag(VIEWER_PRESENCE),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ViewerAge(opening, item, opening.viewer?.screenPager, Alignment.CenterEnd)
        }
        NotDownloadedSlot(item != null && item.file == null, item?.unavailable == true, Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(meterRow)) {
            if (opening.meteredReel != null) {
                ClipMeterRow(opening, Modifier.align(Alignment.Center).widthIn(max = mediaWidth.coerceAtLeast(MeterMinWidth)).fillMaxSize())
            }
        }
        val own = opening.ownActions?.takeIf { item != null }
        val count = opening.items.size
        val ownInline = own != null && !opening.stacksOwnBar
        own?.rooms?.let { rooms ->
            Box(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = RoomsMaxWidth).fillMaxWidth().height(RoomsRowHeight)
                    .wrapContentHeight(Alignment.Bottom, unbounded = true),
            ) { item?.let { rooms(it, RoomsPlace.Lightbox) } }
        }
        Spacer(Modifier.height(BarGap))
        if (own != null && item != null && !ownInline) {
            Box(Modifier.align(Alignment.CenterHorizontally)) { OwnDelete(opening, own, item) }
            Spacer(Modifier.height(OwnBarGap))
        }
        val buttonSize = if (ownInline) OwnButtonSize else ViewerButtonSize
        Row(
            Modifier.align(Alignment.CenterHorizontally),
            horizontalArrangement = Arrangement.spacedBy(if (ownInline) OwnBarGap else 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val share = opening.share
            if (share == null) {
                Spacer(Modifier.size(buttonSize))
            } else {
                ViewerShare(share, item, buttonSize)
            }
            val viewer = opening.viewer
            PageScrubber(
                count,
                { viewer?.let { it.pager.position - it.firstPage } ?: at().toFloat() },
                { "${it + 1} / $count" },
                onSelect = { viewer?.run { pick(firstPage + it) } },
                onScrub = { viewer?.run { goTo(firstPage + it) } },
                Modifier.testTag(VIEWER_DOTS),
                bubble = false,
            )
            if (own != null && item != null && ownInline) OwnDelete(opening, own, item)
            ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, buttonSize) { playback.fullscreen = false }
        }
    }
}

@Composable
internal fun Modifier.arrivesOnItsPage(opening: TileOpening, playback: SeriesPlayback): Modifier {
    val arrived = remember(playback) { Animatable(0f) }
    val effects = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(arrived) { arrived.animateTo(1f, effects) }
    return fadesOffPage(opening.viewer?.screenPager, opening, playback.id).graphicsLayer { alpha = arrived.value }
}

@Composable
internal fun ClipMeterRow(opening: TileOpening, modifier: Modifier = Modifier) {
    val playback = opening.series ?: return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.arrivesOnItsPage(opening, playback)
            .padding(start = if (playback.hasSound) 12.dp else 24.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playback.hasSound) SoundToggle(playback)
        SeekMeter(
            playback,
            colors.primary,
            Modifier.weight(1f).fillMaxHeight().padding(start = if (playback.hasSound) 4.dp else 0.dp, end = 12.dp),
        )
        PlayTime(playback.length, colors.onSurfaceVariant)
    }
}

@Composable
internal fun ViewerAge(
    opening: TileOpening,
    item: SeriesItem?,
    screen: PagerState?,
    alignment: Alignment,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    ground: ButtonGround = ButtonGround.PAGE,
    color: Color = ground.ink(),
) {
    Box(modifier, contentAlignment = alignment) {
        val posts = if (screen == null) listOfNotNull(item) else opening.items
        val ages = posts.mapNotNull { post -> post.postedAt?.let { post.id to agoText(it) } }
        ages.groupBy({ it.second }, { it.first }).forEach { (age, ids) ->
            val tag = if (item?.id in ids) Modifier.testTag(POST_RING_AGE) else Modifier.clearAndSetSemantics {}
            Text(age, tag.fadesThroughHalf(screen, opening, ids), color = color, style = style)
        }
    }
}

@Composable
internal fun ViewerShare(share: (SeriesItem) -> Unit, item: SeriesItem?, size: Dp, ground: ButtonGround = ButtonGround.PAGE) {
    ShareReplySwap(share) { reply ->
        if (reply == null) {
            ViewerShareButton(share, item, size, ground)
        } else {
            ViewerAnswer(share, item, reply, if (ground == ButtonGround.PHOTO) PhotoAnswerHeight else size)
        }
    }
}

@Composable
internal fun ViewerShareAnswer(share: (SeriesItem) -> Unit, item: SeriesItem?, height: Dp, modifier: Modifier = Modifier) {
    ShareReplySwap(share, modifier.fillMaxWidth().height(height)) { reply ->
        if (reply != null) ViewerAnswer(share, item, reply, height, Modifier.wrapContentWidth())
    }
}

@Composable
internal fun ViewerShareButton(share: (SeriesItem) -> Unit, item: SeriesItem?, size: Dp, ground: ButtonGround = ButtonGround.PAGE) {
    val copies = (share as? ShareAction)?.copies == true
    ViewerButton(
        if (copies) "content_copy" else "share",
        stringResource(if (copies) Res.string.media_copy else Res.string.media_share),
        VIEWER_SHARE,
        size,
        enabled = item?.file != null,
        ground = ground,
    ) {
        item?.let(share)
    }
}

@Composable
private fun ShareReplySwap(share: (SeriesItem) -> Unit, modifier: Modifier = Modifier, face: @Composable (ShareReply?) -> Unit) {
    AnimatedContent(
        (share as? ShareAction)?.reply?.value,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = { swapInPlace(clip = false) },
        contentAlignment = Alignment.Center,
    ) { reply -> face(reply) }
}

@Composable
internal fun SeekMeter(playback: SeriesPlayback, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.testTag(VIEWER_METER).meterSeek(playback, rememberHaptics()), contentAlignment = Alignment.Center) {
        ClipMeter(
            { playback.progress },
            wavy = !playback.paused && !playback.ended && !playback.failed,
            modifier = Modifier.fillMaxWidth().height(24.dp),
            color = color,
            tickStep = METER_FRAME_STEP,
            follows = { playback.seeking },
        )
    }
}

private val ButtonGround.ownButtonSize: Dp get() = if (this == ButtonGround.PAGE || this == ButtonGround.SCREEN) OwnButtonSize else PhotoButtonSize

private val ButtonGround.glyphSize: Dp
    get() = when (this) {
        ButtonGround.PAGE, ButtonGround.SCREEN -> ButtonGlyphSize
        ButtonGround.PHOTO -> PhotoGlyphSize
        ButtonGround.CARD -> CardGlyphSize
    }

private fun ButtonGround.glyphSize(symbol: String): Dp = when (this) {
    ButtonGround.PHOTO -> PhotoOpticalSizes[symbol]
    ButtonGround.SCREEN -> ScreenOpticalSizes[symbol]
    ButtonGround.PAGE, ButtonGround.CARD -> null
} ?: glyphSize

@Composable
private fun ButtonGround.ink(): Color = when (this) {
    ButtonGround.PAGE, ButtonGround.SCREEN -> Color.White
    ButtonGround.PHOTO -> PhotoInk
    ButtonGround.CARD -> MaterialTheme.colorScheme.onSurface
}

@Composable
private fun GroundButton(
    label: String,
    ground: ButtonGround,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    ink: Color = ground.ink(),
    content: @Composable () -> Unit,
) {
    val onPhoto = ground == ButtonGround.PHOTO
    val pointed = remember { MutableInteractionSource() }
    val hovered by pointed.collectIsHoveredAsState()
    val lit = animateFloatAsState(if (hovered) 1f else 0f, if (hovered) Motion.stateLayerIn else Motion.stateLayerOut)
    val glyph = if (onPhoto) modifier.hoverable(pointed).graphicsLayer { alpha = ink.alpha + (1f - ink.alpha) * lit.value } else modifier
    Tooltip(label) {
        IconButton(
            onClick,
            glyph,
            enabled,
            IconButtonDefaults.iconButtonColors(contentColor = if (onPhoto) ink.copy(alpha = 1f) else ink),
            hover = !onPhoto,
            content = content,
        )
    }
}

private val DeleteArmedFor = 3.seconds

@Composable
fun rememberDeleteArm(item: Any?): Answer<Unit> = key(item) { rememberAnswer { DeleteArmedFor } }

fun Answer<Unit>.tapDelete(delete: () -> Unit) {
    if (value == null) return show(Unit)
    clear()
    delete()
}

@Composable
internal fun OwnDelete(opening: TileOpening, own: OwnPostActions, item: SeriesItem, ground: ButtonGround = ButtonGround.PAGE) {
    val arm = rememberDeleteArm(item.id)
    val armed = arm.value != null
    val rest = when (item) {
        is SeriesItem.Reel -> Res.string.viewer_delete_clip
        is SeriesItem.Shot -> Res.string.viewer_delete_photo
    }
    val label = stringResource(if (armed) Res.string.viewer_delete_again else rest)
    val density = LocalDensity.current.density
    val viewer = opening.viewer
    val crumbles = LocalTileMotion.current && viewer?.place == null && opening.items.size > 1
    ViewerButton("delete", label, VIEWER_DELETE, ground.ownButtonSize, ground = ground, armed = armed) {
        arm.tapDelete {
            if (viewer == null) {
                own.delete(item)
            } else if (crumbles) {
                viewer.dust.scatter(viewer.zoomCoordinates, viewer.zoom.pose, density, item.id.hashCode()) { own.delete(item) }
            } else {
                viewer.dust.cut { own.delete(item) }
            }
        }
    }
}

private fun Modifier.fadesThroughHalf(pager: PagerState?, opening: TileOpening, ids: List<String>): Modifier =
    if (pager == null || opening.items.none { it.id in ids }) {
        this
    } else {
        graphicsLayer {
            val (own, others) = opening.items.partition { it.id in ids }.toList().map { posts -> posts.sumOf { pager.shareOf(opening, it.id).toDouble() } }
            alpha = if (own > 0) ((own - others) / (own + others)).toFloat().coerceAtLeast(0f) else 0f
        }
    }

@Composable
internal fun NotDownloadedSlot(missing: Boolean, unavailable: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        LeavesOnArrival(missing) { NotDownloadedPill(unavailable, Modifier.testTag(NOT_DOWNLOADED_TAG)) }
    }
}

@Composable
internal fun LeavesOnArrival(missing: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(missing, enter = EnterTransition.None, exit = fadeOut(Motion.handoffFade)) { content() }
}

@Composable
internal fun PlayTime(at: Duration, color: Color, style: TextStyle = MaterialTheme.typography.labelLarge) {
    Text(playClock(at), color = color, style = style.copy(fontFeatureSettings = "tnum"), maxLines = 1)
}

internal fun playClock(at: Duration): String = at.inWholeSeconds.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }

@Composable
internal fun SoundToggle(playback: SeriesPlayback, ground: ButtonGround = ButtonGround.PAGE) {
    val haptics = rememberHaptics()
    val host = cardAmbient().media
    val muted = host.muted
    val label = stringResource(Res.string.clip_sound_on)
    val ink = if (muted && ground == ButtonGround.PAGE) MaterialTheme.colorScheme.onSurfaceVariant else ground.ink()
    GroundButton(
        label,
        ground,
        {
            playback.interact()
            haptics.play(if (muted) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
            host.muted = !muted
        },
        Modifier.size(SoundToggleSize)
            .focusProperties { canFocus = false }
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(!muted)
            },
        LocalStageReach.current,
        ink,
    ) {
        Symbol(if (muted) "volume_off" else "volume_up", size = ground.glyphSize, contentDescription = label)
    }
}

@Composable
private fun ViewerAnswer(share: (SeriesItem) -> Unit, item: SeriesItem?, reply: ShareReply, height: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val text = stringResource(if (reply == ShareReply.COPIED) Res.string.media_share_copied else Res.string.media_share_saved)
    Row(
        modifier.height(height).testTag(VIEWER_SHARE_ANSWER).clip(CircleShape).background(colors.primaryContainer)
            .clickable { item?.let(share) }.padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol("check", size = 20.dp, tint = colors.onPrimaryContainer)
        Text(text, color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
internal fun ViewerButton(
    symbol: String,
    label: String,
    tag: String,
    size: Dp,
    enabled: Boolean = true,
    ground: ButtonGround = ButtonGround.PAGE,
    armed: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rest = if (ground == ButtonGround.PAGE) colors.surfaceContainerHigh else colors.errorContainer.copy(alpha = 0f)
    val fill = animateColorAsState(if (armed) colors.errorContainer else rest, Motion.swapRecolor)
    val ink = if (armed) colors.onErrorContainer else ground.ink()
    val enabledHere = enabled && LocalStageReach.current
    GroundButton(label, ground, onClick, Modifier.size(size).testTag(tag).drawBehind { drawCircle(fill.value) }, enabledHere, ink) {
        Symbol(symbol, size = ground.glyphSize(symbol), contentDescription = label)
    }
}
