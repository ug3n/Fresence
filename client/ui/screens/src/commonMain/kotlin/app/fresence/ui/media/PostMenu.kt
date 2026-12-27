package app.fresence.ui.media

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.dust.Dust
import app.fresence.card.media.dust.DustGrains
import app.fresence.card.media.dust.rememberDustRenderer
import app.fresence.card.resources.lifetime_kind_clip
import app.fresence.card.resources.lifetime_kind_photo
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.Lifetime
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.rememberClipStill
import app.fresence.media.FileFrameBox
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.model.MediaId
import app.fresence.ui.GroupPosition
import app.fresence.ui.RetryAction
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SettingsRowGap
import app.fresence.ui.groupPosition
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.model.roomLabel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.reasonOr
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.lifetime_delete_clip
import app.fresence.ui.resources.lifetime_delete_photo
import app.fresence.ui.resources.media_notified
import app.fresence.ui.resources.media_notify_friends
import app.fresence.ui.resources.posts_delete_confirm
import app.fresence.ui.resources.posts_last_room_clip
import app.fresence.ui.resources.posts_last_room_photo
import app.fresence.ui.resources.posts_last_room_title
import app.fresence.ui.resources.posts_left
import app.fresence.ui.resources.posts_not_sent
import app.fresence.ui.resources.posts_open_full
import app.fresence.ui.resources.posts_row_left
import app.fresence.ui.resources.posts_row_waiting_space
import app.fresence.ui.resources.posts_title
import app.fresence.ui.resources.series_own_count
import app.fresence.ui.resources.settings_failed_changed
import app.fresence.ui.resources.settings_failed_deleted
import app.fresence.ui.room.LocalMenuShared
import app.fresence.ui.room.MediaMenuElevation
import app.fresence.ui.room.MediaMenuShape
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.room.SourceTile
import app.fresence.ui.room.icon
import app.fresence.ui.room.label
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Button
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.DestructiveButton
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalNow
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.action_cancel
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.shortSpanText
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes
import app.fresence.uikit.resources.Res as KitRes

internal val PostThumbRadius = 12.dp
private val PostThumbShape = RoundedCornerShape(PostThumbRadius)
private val PostThumbSlot = SlotShape.rounded(PostThumbRadius)
private val PostsTileShape = RoundedCornerShape(20.dp)
private val PostsStackSize = 44.dp
private val PostsThumbRing = 2.dp
private val FailedBadgeOverhang = 6.dp
private val CameraBarHeight = 92.dp
private val BlockGap = 8.dp
private val PostedGap = 12.dp
internal val PostedHeroHeight = 220.dp
private val PostedHeroRadius = 22.dp
private val PostHeroSlot = SlotShape.rounded(PostedHeroRadius)
private val PostThumbSide = 64.dp
private val PostedHeroStillSide = 400.dp

private object PostPhotoShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val from = with(density) { PostThumbSide.toPx() }
        val to = with(density) { PostedHeroHeight.toPx() }
        val grown = ((size.minDimension - from) / (to - from)).coerceIn(0f, 1f)
        val radius = with(density) { lerp(PostThumbRadius.toPx(), PostedHeroRadius.toPx(), grown) }
        return Outline.Rounded(RoundRect(Rect(Offset.Zero, size), CornerRadius(radius)))
    }
}
private val PostedBadgeInset = 12.dp
private val PostedBellBadgeSize = 32.dp
private val PostedActionHeight = 48.dp
private val PostedBellWidth = 64.dp
private val ConfirmGap = Arrangement.spacedBy(8.dp)
internal const val POST_DUST_TAG = "post_dust"
private const val TILE_REVEAL_THRESHOLD = 0.001f

private typealias ThumbModifier = @Composable (MediaId) -> Modifier
private typealias BellModifier = @Composable AnimatedVisibilityScope.() -> Modifier

private data class BellKey(val media: MediaId)

@Composable
fun PostMenuContent(
    post: PostState,
    outbox: OutboxState,
    modifier: Modifier = Modifier,
    viewing: MediaViewing? = null,
    onSource: (PhotoSource) -> Unit = post::pick,
    onOpenConnection: (() -> Unit)? = null,
) {
    PostsFlow(post, viewing, modifier) { thumb -> PostMenuTiles(post, outbox, thumb, onSource, onOpenConnection) }
}

@Composable
private fun PostMenuTiles(post: PostState, outbox: OutboxState, thumb: ThumbModifier, onSource: (PhotoSource) -> Unit, onOpenConnection: (() -> Unit)?) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val outboxUi by outbox.uiState.collectAsStateWithLifecycle()
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(CameraBarHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val reveal by animateFloatAsState(if (ui.posts.isNotEmpty() || outboxUi.rows.isNotEmpty()) 1f else 0f, Motion.panel(TILE_REVEAL_THRESHOLD))
            if (reveal > 0f) {
                val tile = Modifier.weight(reveal.coerceAtLeast(TILE_REVEAL_THRESHOLD)).fillMaxHeight().alpha(reveal)
                PostsTile(post, outboxUi.failed.size, thumb, onOpenConnection.takeUnless { outboxUi.overOwnQuota }, tile)
            }
            post.photoSources.forEach { source ->
                SourceTile(source.icon, stringResource(source.label), Modifier.weight(1f).fillMaxHeight().alpha(if (ui.canCapture) 1f else DISABLED_ALPHA)) {
                    if (ui.canCapture) onSource(source)
                }
            }
        }
    }
}

@Composable
private fun PostsTile(post: PostState, failed: Int, thumb: ThumbModifier, onOpenConnection: (() -> Unit)?, modifier: Modifier = Modifier) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val newest = ui.posts.maxByOrNull { it.postedAt ?: it.expiresAt }
    val description = stringResource(Res.string.posts_title)
    val badge by animateFloatAsState(if (failed > 0) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
    PressSurface(
        onClick = if (failed > 0 && onOpenConnection != null) onOpenConnection else post::openPosts,
        shape = PostsTileShape,
        color = scheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        Column(
            Modifier.semantics { contentDescription = description },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Box {
                Box(Modifier.offset(5.dp, (-5).dp).size(PostsStackSize).clip(PostThumbShape).background(scheme.outlineVariant))
                val tile = if (newest != null) thumb(newest.media) else Modifier
                Box(Modifier.size(PostsStackSize + FailedBadgeOverhang).padding(end = FailedBadgeOverhang, bottom = FailedBadgeOverhang)) {
                    Box(Modifier.fillMaxSize().clip(PostThumbShape).background(scheme.surfaceContainerHighest))
                    Box(Modifier.fillMaxSize().padding(PostsThumbRing).then(tile).testTag(POSTS_TILE_THUMB_TAG)) {
                        if (newest != null) {
                            PostThumb(post, newest, Modifier.fillMaxSize())
                        } else {
                            Box(Modifier.fillMaxSize().clip(PostThumbShape).background(scheme.surfaceContainer), contentAlignment = Alignment.Center) {
                                Symbol("photo_library", tint = scheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (badge > 0f) {
                        Surface(
                            shape = CircleShape,
                            color = scheme.error,
                            contentColor = scheme.onError,
                            modifier = Modifier.align(Alignment.BottomEnd).offset(FailedBadgeOverhang, FailedBadgeOverhang).alpha(badge),
                        ) { Symbol("priority_high", Modifier.padding(2.dp), size = 14.dp) }
                    }
                }
            }
            val label = if (failed >
                0
            ) {
                pluralStringResource(Res.plurals.posts_not_sent, failed, failed)
            } else {
                stringResource(Res.string.series_own_count, ui.count, MAX_POSTS)
            }
            val labelColor by animateColorAsState(if (failed > 0) scheme.error else scheme.onSurfaceVariant, MaterialTheme.motionScheme.defaultEffectsSpec())
            AnimatedContent(label, transitionSpec = { swapInPlace() }) { text ->
                Text(text, style = MaterialTheme.typography.labelMedium, color = labelColor)
            }
        }
    }
}

const val POSTS_TILE_THUMB_TAG = "posts_tile_thumb"
const val POST_THUMB_TAG = "post_thumb"
private val ThumbBoundsThreshold = Rect(0.02f, 0.02f, 0.02f, 0.02f)
private val ThumbBounds = BoundsTransform { _, _ -> Motion.panel(ThumbBoundsThreshold) }
private val PostsPageInset = 6.dp

@Composable
fun LastRoomConfirm(post: PostState) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    ui.lastRoom?.let { request ->
        val kind = ui.posts.firstOrNull { it.media == request.media }?.kind
        val delete = stringResource(if (kind == Kind.KIND_CLIP) Res.string.lifetime_delete_clip else Res.string.lifetime_delete_photo)
        val room = roomLabel(request.room.name)
        ConfirmDialog(
            title = stringResource(Res.string.posts_last_room_title, room),
            body = stringResource(if (kind == Kind.KIND_CLIP) Res.string.posts_last_room_clip else Res.string.posts_last_room_photo, room),
            confirm = delete,
            onConfirm = { post.confirmLastRoom(request) },
            onDismiss = post::dismissLastRoom,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun PostsFlow(post: PostState, viewing: MediaViewing?, modifier: Modifier = Modifier, menu: (@Composable (ThumbModifier) -> Unit)? = null) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val detail = ui.sheet
    val lastDetail = lastWhile(detail, detail != null)
    val page = when {
        detail != null -> PostsPage.Detail(detail.media)
        menu != null && !ui.postsOpen -> PostsPage.Menu
        else -> PostsPage.List
    }
    val inset = if (menu != null) Modifier.padding(PostsPageInset) else Modifier
    val hosted = LocalMenuShared.current
    val flyAbove = hosted?.open != false
    val flow = updateTransition(page, "posts_flow")
    MarkFrames(FrameAction.MEDIA_MENU) { flow.isRunning }
    val pages: @Composable SharedTransitionScope.() -> Unit = {
        val sharing = this
        flow.AnimatedContent(
            transitionSpec = { postsSwap(post, underViewer = viewing?.overlayShows == true, inMenu = menu != null) },
            contentAlignment = Alignment.BottomCenter,
        ) { target ->
            val thumb: ThumbModifier = { id ->
                with(sharing) {
                    Modifier.sharedElement(
                        rememberSharedContentState(id),
                        this@AnimatedContent,
                        boundsTransform = ThumbBounds,
                        renderInOverlayDuringTransition = flyAbove,
                    )
                }
            }
            val row = (target as? PostsPage.Detail)?.let { shown ->
                ui.posts.firstOrNull { it.media == shown.media } ?: lastDetail?.takeIf { it.media == shown.media }
            }
            when {
                target == PostsPage.Menu && menu != null -> menu(thumb)
                row != null -> {
                    val entered = transition.targetState == EnterExitState.Visible
                    val deleted = ui.posts.none { it.media == row.media }
                    val crumble by transition.animateFloat({ Motion.deletedExit }, "deleted_exit") { state ->
                        if (state == EnterExitState.PostExit && deleted) 1f else 0f
                    }
                    val aboveAll = with(sharing) { Modifier.renderInSharedTransitionScopeOverlay(zIndexInOverlay = 1f, renderInOverlay = { true }) }
                    val leaving = if (deleted && menu != null) {
                        with(sharing) { Modifier.renderInSharedTransitionScopeOverlay(zIndexInOverlay = LEAVING_PAGE_Z, renderInOverlay = { true }) }
                    } else {
                        Modifier
                    }
                    Box(leaving) {
                        if (deleted && menu != null) LeavingSurface { crumble }
                        Box(inset) {
                            PostedBody(
                                post,
                                viewing,
                                row,
                                with(sharing) { postedEnds(row.media, thumb, ui.friendsNotified(row), entered, flyAbove) },
                                shown = entered,
                                crumble = if (deleted) ({ crumble }) else null,
                                dustModifier = aboveAll,
                            )
                        }
                    }
                }
                else -> Box(inset) { PostsListBody(post, viewing, thumb) }
            }
        }
    }
    if (hosted != null) Box(modifier) { hosted.scope.pages() } else SharedTransitionLayout(modifier, content = pages)
}

private fun AnimatedContentTransitionScope<PostsPage>.postsSwap(post: PostState, underViewer: Boolean, inMenu: Boolean): ContentTransform {
    val left = initialState as? PostsPage.Detail
    val swap = swapInPlace()
    return if (left != null && targetState is PostsPage.Detail && underViewer) {
        ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = SnapUnclipped)
    } else if (left == null || post.ui.posts.any { it.media == left.media }) {
        swap
    } else {
        val size = if (inMenu) SnapUnclipped else swap.sizeTransform
        ContentTransform(fadeIn(Motion.swapInAfterDeletedRest), ExitTransition.KeepUntilTransitionsFinished, sizeTransform = size)
    }
}

private const val LEAVING_PAGE_Z = 0.5f
private val SnapUnclipped = SizeTransform(clip = false) { _, _ -> snap() }

@Composable
private fun BoxScope.LeavingSurface(crumble: () -> Float) {
    Box(
        Modifier.matchParentSize().graphicsLayer {
            alpha = restAlpha(crumble())
            shadowElevation = MediaMenuElevation.toPx()
            shape = MediaMenuShape
        }.background(MaterialTheme.colorScheme.surfaceContainerHigh, MediaMenuShape),
    )
}

private fun restAlpha(crumble: Float) = 1f - (crumble * Motion.DeletedRestFadeSpeed).coerceAtMost(1f)

private sealed interface PostsPage {
    data object Menu : PostsPage

    data object List : PostsPage

    data class Detail(val media: MediaId) : PostsPage
}

@Composable
private fun PostsListBody(post: PostState, viewing: MediaViewing?, thumb: ThumbModifier) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val rows = MaterialTheme.colorScheme.surfaceContainerHighest
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fadeOut = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val placed: LazyItemScope.() -> Modifier = {
        Modifier.animateItem(fadeInSpec = fade, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = fadeOut)
    }
    val list = rememberLazyListState()
    viewing?.let { FollowPagedRow(list, ui.posts, it.current.id) }
    LazyColumn(Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)), state = list) {
        item(key = "title") {
            Column(Modifier.padding(bottom = BlockGap)) {
                SettingsGroup(
                    stringResource(Res.string.posts_title),
                    action = {
                        Text(
                            stringResource(Res.string.series_own_count, ui.count, MAX_POSTS),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    },
                ) {}
            }
        }
        itemsIndexed(ui.posts, key = { _, row -> row.media.bytes.hex() }) { i, row ->
            Box(placed().padding(bottom = if (i == ui.posts.lastIndex) 0.dp else SettingsRowGap)) {
                PostListRow(post, viewing, row, groupPosition(i, ui.posts.size), rows, thumb(row.media))
            }
        }
    }
}

// The row the viewer opened from stays put until it pages: a partly visible one would move under the flight.
@Composable
private fun FollowPagedRow(list: LazyListState, posts: List<PostRow>, shown: String) {
    val latestPosts by rememberUpdatedState(posts)
    val latestShown by rememberUpdatedState(shown)
    LaunchedEffect(list) {
        snapshotFlow { latestShown }.drop(1).collect { id ->
            val item = latestPosts.indexOfFirst { it.media.bytes.hex() == id } + 1
            if (item > 0 && !list.showsFully(item)) list.requestScrollToItem(item)
        }
    }
}

private fun LazyListState.showsFully(index: Int): Boolean {
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    return item.offset >= layoutInfo.viewportStartOffset && item.offset + item.size <= layoutInfo.viewportEndOffset
}

private const val DISABLED_ALPHA = 0.38f
private const val BADGE_START_SCALE = 0.6f

@Composable
@Suppress("ktlint:compose:modifier-naming", "ktlint:compose:modifier-without-default-check")
private fun PostListRow(post: PostState, viewing: MediaViewing?, row: PostRow, position: GroupPosition, container: Color, thumb: Modifier) {
    val now by LocalNow.current
    val ui by post.uiState.collectAsStateWithLifecycle()
    val failure = ui.failures[row.media]?.takeIf { it.act != PostAct.NOTIFY }
    val kind = stringResource(row.kind.label)
    SettingsItem(
        position,
        leading = { PostThumb(post, row, thumb.size(PostThumbSide), PostThumbSlot, { PostPhotoShape }, { post.view(row.media) }, viewing) },
        title = row.rooms.map { roomLabel(it.name) }.joinToString(),
        summary = failure?.error.reasonOr(
            if (row.awaitsSpace) {
                stringResource(Res.string.posts_row_waiting_space, kind)
            } else {
                stringResource(Res.string.posts_row_left, kind, shortSpanText(row.expiresAt - now))
            },
            if (failure?.act == PostAct.DELETE) Res.string.settings_failed_deleted else Res.string.settings_failed_changed,
        ),
        onClick = { post.open(row.media) },
        container = container,
        failed = failure != null,
        hover = false,
    ) {
        if (failure != null) {
            RetryAction { post.retry(row.media) }
        } else {
            Symbol("chevron_right", size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun PostThumb(
    post: PostState,
    row: PostRow,
    modifier: Modifier = Modifier,
    shape: SlotShape = PostThumbSlot,
    drawn: (SlotShape) -> Shape = { it },
    onClick: (() -> Unit)? = null,
    viewing: MediaViewing? = null,
    stillSide: Dp = if (shape == PostHeroSlot) PostedHeroStillSide else PostThumbSide,
    onPhoto: @Composable BoxScope.() -> Unit = {},
) {
    var failed by remember(row.ref) { mutableStateOf(false) }
    val bitmap by produceState(post.cachedThumbnail(row.ref), row.ref) {
        value = post.thumbnail(row.ref)
        failed = value == null
    }
    val colors = MaterialTheme.colorScheme
    val opens = if (onClick != null) {
        val label = stringResource(Res.string.posts_open_full)
        Modifier.semantics { contentDescription = label }.pressable(onClickLabel = label, role = null, hover = false) { onClick() }
    } else {
        Modifier
    }
    val viewing = viewing?.takeIf { onClick != null }
    val clip = row.clip
    val still = clip?.let { rememberPostedStill(post, row.media, it, stillSide) }
    val place = row.media.bytes.hex()
    val hosting = viewing?.takeIf { it.current.id == place }
    val picture = hosting?.drawn != true
    Box(
        modifier
            .testTag(POST_THUMB_TAG)
            .mediaSlot(hosting?.slot, shape, drawn)
            .then(if (picture) Modifier.background(colors.surfaceContainer) else Modifier)
            .then(opens),
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (clip != null) still else bitmap
        if (shown != null && picture) {
            ThumbStill(post, row, shown)
        } else if (shown == null && picture && (failed || row.kind == Kind.KIND_CLIP)) {
            Symbol(if (row.kind == Kind.KIND_CLIP) "videocam" else "photo_camera", tint = colors.onSurfaceVariant)
        }
        hosting?.ThumbPicture(place, Modifier.matchParentSize())
        onPhoto()
    }
}

@Composable
private fun ThumbStill(post: PostState, row: PostRow, still: ImageBitmap) {
    val file = row.clip?.let { post.files.file(row.media.bytes.hex()) }
    val fill = Modifier.fillMaxSize()
    if (file != null) FileFrameBox(file, still, fill) else Image(still, null, fill, contentScale = ContentScale.Crop)
}

@Composable
private fun rememberPostedStill(post: PostState, media: MediaId, clip: ClipPost, side: Dp): ImageBitmap? {
    val asker = remember { Any() }
    DisposableEffect(post, media) {
        // Not the viewer's key for this post: whichever left first would drop the other's request.
        val key = "post-thumb-${asker.hashCode()}"
        post.files.show(key, setOf(media))
        onDispose { post.files.hide(key) }
    }
    val px = with(LocalDensity.current) { side.roundToPx() }
    return rememberClipStill(clip, post.files.file(media.bytes.hex()), px) ?: clipPreview(clip.thumbhash)
}

private val fresence.media.v1.Kind.label: StringResource
    get() = if (this == Kind.KIND_CLIP) CardRes.string.lifetime_kind_clip else CardRes.string.lifetime_kind_photo

@Composable
@Suppress("ktlint:compose:modifier-naming", "ktlint:compose:modifier-without-default-check")
private fun PostedBody(
    post: PostState,
    viewing: MediaViewing?,
    row: PostRow,
    ends: PostedEnds,
    shown: Boolean,
    crumble: (() -> Float)? = null,
    dustModifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val ui by post.uiState.collectAsStateWithLifecycle()
    val failure = ui.failures[row.media]
    val layer = rememberGraphicsLayer()
    val capturing = crumble != null || ui.askingDelete == row.media
    val renderer = rememberDustRenderer(warm = capturing)
    var capture by remember { mutableStateOf<DustCapture?>(null) }
    var gpuShown by remember { mutableStateOf(false) }
    val density = LocalDensity.current.density
    LaunchedEffect(capturing) {
        if (!capturing || capture != null) return@LaunchedEffect
        withFrameNanos { }
        val image = layer.toImageBitmap()
        capture = DustCapture(image, DustGrains(image.width, image.height, density, row.media.hashCode()))
    }
    val shot = capture
    LaunchedEffect(shot, renderer) { if (shot != null) renderer?.load(shot.image, shot.grains) }
    val onGpu = renderer != null && !renderer.failed
    val dust = if (crumble != null && shot != null && !onGpu) remember(shot) { Dust(shot.image, shot.grains) } else null
    val photoGone = crumble != null && shot != null && (!onGpu || gpuShown)
    val rest = Modifier.graphicsLayer { alpha = restAlpha(crumble?.invoke() ?: 0f) }
    val places = remember { DustPlaces() }
    Box {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PostedGap)) {
            Box(Modifier.onPlaced { places.photo = it }) {
                val captured = Modifier.drawWithContent {
                    if (!capturing) {
                        drawContent()
                    } else if (!photoGone) {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    }
                }
                val badges = remember { Animatable(0f) }
                val leaving = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                val held = viewing?.let { it.current.id == row.media.bytes.hex() && it.overlayShows } == true
                val badgesOn = shown && !held
                LaunchedEffect(badgesOn) { badges.animateTo(if (badgesOn) 1f else 0f, if (badgesOn) Motion.handoffFade else leaving) }
                PostThumb(
                    post,
                    row,
                    ends.thumb.fillMaxWidth().height(PostedHeroHeight).then(captured),
                    PostHeroSlot,
                    { PostPhotoShape },
                    onClick = { post.view(row.media) },
                    viewing = viewing,
                ) {
                    val popped = Modifier.graphicsLayer {
                        alpha = badges.value
                        scaleX = BADGE_START_SCALE + (1f - BADGE_START_SCALE) * badges.value
                        scaleY = scaleX
                    }.padding(PostedBadgeInset)
                    PostedExpiry(row, popped.align(Alignment.TopStart))
                    NotifiedBadge(ends, popped.align(Alignment.TopEnd))
                }
            }
            Column(rest, verticalArrangement = Arrangement.spacedBy(PostedGap)) {
                val roomsFailure = failure?.takeIf { it.act == PostAct.ROOMS }
                if (roomsFailure != null) {
                    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            roomErrorText(roomsFailure.error),
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.error,
                        )
                        TextButton(onClick = { post.retry(row.media) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(KitRes.string.action_retry)) }
                    }
                }
                RoomToggles(
                    ui.targets,
                    ui.changingRooms[row.media] ?: row.rooms.mapTo(mutableSetOf()) { it.id },
                    onToggle = { post.togglePosted(row.media, it) },
                )
                AnimatedContent(ui.askingDelete == row.media || crumble != null, transitionSpec = { swapInPlace() }, label = "posted_actions") { asking ->
                    Row(Modifier.fillMaxWidth().height(PostedActionHeight), horizontalArrangement = if (asking) ConfirmGap else Arrangement.Start) {
                        if (asking) DeleteConfirm(post, row) else PostedActions(post, row, failure?.takeIf { it.act == PostAct.NOTIFY }, ends)
                    }
                }
            }
        }
        if (dust != null) {
            Canvas(Modifier.matchParentSize().onPlaced { places.body = it }.testTag(POST_DUST_TAG).then(dustModifier)) {
                translate(places.photoOffset().x, places.photoOffset().y) { with(dust) { draw(crumble?.invoke() ?: 0f) } }
            }
        } else if (crumble != null && shot != null && renderer != null) {
            Box(Modifier.matchParentSize().onPlaced { places.body = it }.testTag(POST_DUST_TAG).then(dustModifier)) {
                val reach = shot.grains.reach
                val around = Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(
                        Constraints.fixed(
                            shot.image.width + reach.left + reach.right,
                            shot.image.height + reach.top + reach.bottom,
                        ),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(places.photoOffset().round() + reach.offset) }
                }
                renderer.Show({ crumble() }, onFirstFrame = { gpuShown = true }, modifier = around)
            }
        }
    }
}

private class PostedEnds(val thumb: Modifier, val sent: Transition<Boolean>, val bell: BellModifier)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.postedEnds(media: MediaId, thumb: ThumbModifier, notified: Boolean, shown: Boolean, flyAbove: Boolean): PostedEnds {
    // The bell is drawn above the page, so a page that is leaving starts over at rest and takes its bell with it.
    val sent = key(shown) { updateTransition(notified, "posted_bell") }
    return PostedEnds(thumb(media), sent) {
        val end = this
        Modifier.sharedElement(rememberSharedContentState(BellKey(media)), end, boundsTransform = ThumbBounds, renderInOverlayDuringTransition = flyAbove)
    }
}

private class DustCapture(val image: ImageBitmap, val grains: DustGrains)

private class DustPlaces {
    var photo: LayoutCoordinates? = null
    var body: LayoutCoordinates? = null

    fun photoOffset(): Offset {
        val from = body?.takeIf { it.isAttached } ?: return Offset.Zero
        val to = photo?.takeIf { it.isAttached } ?: return Offset.Zero
        return from.localPositionOf(to, Offset.Zero)
    }
}

@Composable
private fun PostedExpiry(row: PostRow, modifier: Modifier = Modifier) {
    val now by LocalNow.current
    val colors = MaterialTheme.colorScheme
    val remaining = row.expiresAt - now
    val ending = remaining <= Lifetime(row.postedAt, row.expiresAt).endingWithin
    val spoken = stringResource(Res.string.posts_left, shortSpanText(remaining))
    Surface(
        shape = CircleShape,
        color = if (ending) colors.error else colors.secondaryContainer,
        contentColor = if (ending) colors.onError else colors.onSecondaryContainer,
        modifier = modifier,
    ) {
        Text(
            shortSpanText(remaining),
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics { contentDescription = spoken },
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun NotifiedBadge(ends: PostedEnds, modifier: Modifier = Modifier) {
    ends.sent.AnimatedVisibility({ it }, modifier, EnterTransition.None, ExitTransition.None) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = ends.bell(this).size(PostedBellBadgeSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Symbol("notifications_active", size = 18.dp, contentDescription = stringResource(Res.string.media_notified))
            }
        }
    }
}

@Composable
private fun RowScope.PostedActions(post: PostState, row: PostRow, notifyFailure: PostFailure?, ends: PostedEnds) {
    val colors = MaterialTheme.colorScheme
    val full = Modifier.fillMaxHeight()
    val haptics = rememberHaptics()
    val notifying = { act: () -> Unit ->
        if (!ends.sent.targetState) {
            haptics.play(Haptic.SWITCH_ON)
            act()
        }
    }
    DestructiveButton(
        icon = "delete",
        label = stringResource(if (row.kind == Kind.KIND_CLIP) Res.string.lifetime_delete_clip else Res.string.lifetime_delete_photo),
        onClick = { post.askDelete(row.media) },
        modifier = full.weight(1f),
        hover = false,
    )
    ends.sent.AnimatedVisibility(
        visible = { !it },
        enter = expandHorizontally(Motion.panel(IntSize.VisibilityThreshold), expandFrom = Alignment.Start),
        exit = shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold), shrinkTowards = Alignment.Start),
    ) {
        val slot = Modifier.padding(start = 8.dp).then(ends.bell(this))
        if (notifyFailure != null) {
            val reason = roomErrorText(notifyFailure.error)
            FilledTonalButton(
                onClick = { notifying { post.retry(row.media) } },
                modifier = slot.then(full).semantics { contentDescription = reason },
                hover = false,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer),
                shapes = ButtonDefaults.shapes(),
            ) {
                Symbol("notifications_off", size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(KitRes.string.action_retry))
            }
        } else {
            FilledTonalButton(
                onClick = { notifying { post.notify(row.media) } },
                modifier = slot.then(full).width(PostedBellWidth),
                enabled = !row.awaitsSpace,
                hover = false,
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(0.dp),
            ) { Symbol("notifications", size = 20.dp, contentDescription = stringResource(Res.string.media_notify_friends)) }
        }
    }
}

@Composable
private fun RowScope.DeleteConfirm(post: PostState, row: PostRow) {
    val colors = MaterialTheme.colorScheme
    val full = Modifier.fillMaxHeight().weight(1f)
    OutlinedButton(onClick = post::keepPost, modifier = full, shapes = ButtonDefaults.shapes()) { Text(stringResource(KitRes.string.action_cancel)) }
    Button(
        onClick = { post.delete(row.media) },
        modifier = full,
        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
        shapes = ButtonDefaults.shapes(),
    ) { Text(stringResource(Res.string.posts_delete_confirm)) }
}

@Composable
internal fun PostSheet(onDismiss: () -> Unit, desktop: Boolean, done: Boolean = true, closing: Boolean = false, content: @Composable () -> Unit) {
    if (desktop) {
        if (closing) {
            LaunchedEffect(onDismiss) { onDismiss() }
            return
        }
        FresenceDialog(
            onDismissRequest = onDismiss,
            text = content,
            confirmButton = {
                if (done) {
                    TextButton(onClick = onDismiss, modifier = Modifier.focusRequester(rememberFocusOnShow()), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.action_done))
                    }
                }
            },
        )
    } else {
        FresenceSheet(onDismiss = onDismiss, padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), closing = closing) { content() }
    }
}
