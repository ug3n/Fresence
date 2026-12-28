package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.cat.CatColumn
import app.fresence.card.cat.keepsClearOfCat
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.grid.rememberTileOpenState
import app.fresence.card.media.FriendPosts
import app.fresence.card.media.LocalDrawnAlpha
import app.fresence.card.media.LocalMediaFetch
import app.fresence.card.media.Registers
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.scene.LivingTiles
import app.fresence.card.scene.LocalLivingTiles
import app.fresence.card.scene.LocalTileActs
import app.fresence.card.tile.AccessState
import app.fresence.card.tile.ComputerGroups
import app.fresence.card.tile.DrawnRims
import app.fresence.card.tile.LocalAccess
import app.fresence.card.tile.LocalWeatherAwaited
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpenState
import app.fresence.card.tile.TilePhase
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.cover
import app.fresence.card.tile.kind
import app.fresence.card.tile.postId
import app.fresence.card.tile.seriesItem
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.visibility
import app.fresence.model.PersonCardView
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.layer.NodePlace
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.layer.placedAs
import app.fresence.ui.model.PersonUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_detail
import app.fresence.ui.room.HeldArea
import app.fresence.ui.room.HoldAnchor
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldStep
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.clickMovedAway
import app.fresence.ui.room.clickOnlyOnTap
import app.fresence.ui.room.foldedWhileHeld
import app.fresence.ui.room.holdAnchor
import app.fresence.ui.room.holdRing
import app.fresence.ui.room.holdSlot
import app.fresence.ui.room.liftedWhileHeld
import app.fresence.ui.room.notesCopiedWhileHeld
import app.fresence.ui.room.opensHoldMenu
import app.fresence.ui.room.rememberHeldCard
import app.fresence.ui.room.shakesWhenFull
import app.fresence.ui.room.sticker.NoteOverhang
import app.fresence.ui.room.sticker.NoteSize
import app.fresence.ui.room.sticker.RowEnd
import app.fresence.ui.room.sticker.StickerOffer
import app.fresence.ui.room.sticker.StickerRow
import app.fresence.ui.room.sticker.rowWidth
import app.fresence.ui.room.sticker.watchesNoteCorner
import app.fresence.ui.rooms.unfold.MediaFoot
import app.fresence.ui.rooms.unfold.Unfolding
import app.fresence.ui.rooms.unfold.UnfoldingSurface
import app.fresence.ui.rooms.unfold.rememberUnfolding
import app.fresence.ui.rooms.unfold.unfolds
import app.fresence.ui.splash.LandingAvatar
import app.fresence.uikit.ExpandChevron
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameCount
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalNow
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.StatePart
import app.fresence.uikit.fixedHeight
import app.fresence.uikit.rememberFedState
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.pageSurface
import app.fresence.uikit.theme.pressSpring
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

internal const val CARD_ROW_TAG = "card_row"
private val SectionGap = 16.dp
private val NoteGap = 4.dp
private val NoteClearance = NoteSize - NoteOverhang - CardPadding + NoteGap
private val ExampleDrawnAlpha = { SAMPLE_CONTENT_ALPHA }
private val NAMED_COMPUTER_MS = 4.seconds
private const val ROOM_THRESHOLD = 0.001f

internal val LineSwap = ContentTransform(
    fadeIn(Motion.swapIn),
    fadeOut(Motion.swapOut),
    sizeTransform = SizeTransform(clip = false) { _, _ -> Motion.panel(IntSize.VisibilityThreshold) },
)

private class MediaSpot(val grid: GridKind, val kind: WidgetKind)

private fun PersonCardView.mediaSpot(post: String): MediaSpot? {
    fun List<WidgetView>.holding(): WidgetView? = firstOrNull { view ->
        view.widget.kind.showsSeries && (view.state as? WidgetState.Shown)?.elements?.keys?.any { it.substringAfter(':') == post } == true
    }
    return row.holding()?.let { MediaSpot(GridKind.ROW, it.widget.kind) } ?: detail.holding()?.let { MediaSpot(GridKind.DETAIL, it.widget.kind) }
}

private fun List<WidgetView>.drawn(): Boolean = any { it.state is WidgetState.Shown || it.state is WidgetState.Unknown || it.visibility() == Visibility.DIMMED }

private fun PersonCardView.posts(): List<ResolvedElement> = (row + detail)
    .filter { it.widget.kind.showsSeries }
    .flatMap { (it.state as? WidgetState.Shown)?.elements?.values.orEmpty() }
    .distinctBy { it.element.id }

private fun PersonCardView.without(removed: Set<String>): PersonCardView {
    if (removed.isEmpty()) return this
    fun WidgetView.kept(): WidgetView {
        val shown = (state as? WidgetState.Shown)?.takeIf { widget.kind.showsSeries } ?: return this
        val elements = shown.elements.filterValues { it.postId !in removed }
        return copy(state = shown.copy(elements = elements, lastSeen = elements.values.maxOfOrNull { it.observedAt }))
    }
    return copy(row = row.map { it.kept() }, detail = detail.map { it.kept() }, posts = posts.filter { it.postId !in removed })
}

@Composable
private fun ReportsTileViewer(posts: OwnCardPosts, opening: TileOpenState, series: TileSeries?) {
    val latest by rememberUpdatedState(series?.items.orEmpty())
    val viewed = (opening.phase as? TilePhase.Viewing)?.item
    if (viewed == null || latest.none { it.id == viewed }) return
    DisposableEffect(posts, opening) {
        posts.viewOnCard(viewed, CardViewer(shown = { latest.mapTo(HashSet()) { it.id } }, close = opening::close))
        onDispose(posts::closeViewer)
    }
}

private fun List<SeriesItem>.newest(kind: WidgetKind): SeriesItem? = lastOrNull { it.kind == kind }

private val WeatherWait = 60.seconds

@Composable
private fun firstMinute(counts: Boolean): State<Boolean> {
    val now = LocalNow.current
    val start = rememberSaveable { Snapshot.withoutReadObservation { now.value.epochSeconds } }
    return rememberFedState(now, start, counts) { counts && (now.value.epochSeconds - start).seconds < WeatherWait }
}

@Composable
private fun cardLocals(card: PersonUi): Array<ProvidedValue<*>> = arrayOf(
    LocalDrawnAlpha provides if (card.example) ExampleDrawnAlpha else LocalDrawnAlpha.current,
    LocalLivingTiles provides remember { LivingTiles() },
    LocalWeatherAwaited provides firstMinute(counts = card.me && !card.example),
    LocalTileActs provides (LocalTileActs.current?.takeIf { card.me && !card.example } ?: NoActs),
)

private fun PersonCardView.drawnSpot(post: String, expanded: Boolean): MediaSpot? = mediaSpot(post)?.takeIf { expanded || it.grid == GridKind.ROW }

private fun FriendPosts.holds(posts: List<SeriesItem>, seen: Set<String>?, spotOf: (String) -> MediaSpot?, scroll: CardScroll, pick: (String) -> Unit) =
    holds(posts, seen, open = { if (spotOf(it) == null) pick(it) else reveals(it) }) { scroll.bringIntoView.bringIntoView() }

private fun FriendPosts.revealing(grid: GridKind, spotOf: (String) -> MediaSpot?): Revealing? {
    val post = revealed ?: return null
    val spot = spotOf(post.id)?.takeIf { it.grid == grid } ?: return null
    return Revealing(spot.kind, opens = true, onDone = { revealDone() }, serial = post.serial, item = post.id)
}

@Composable
fun PersonCard(
    card: PersonUi,
    modifier: Modifier = Modifier,
    hold: HoldMenu? = null,
    reveal: MediaReveal? = null,
    onReveal: (MediaReveal, WatchMiss?) -> Unit = { _, _ -> },
    media: MediaFiles? = null,
    incomingSticker: Boolean = false,
    onOpenSticker: ((Int, Rect, Rect) -> Unit)? = null,
    showStickers: Boolean = true,
    stickerOrder: List<ByteString> = emptyList(),
    follow: ExpandFollow? = null,
    own: OwnCard? = null,
    onExampleTap: (() -> Unit)? = null,
    openAtStart: Boolean = false,
    unfolding: Unfolding = rememberUnfolding(takesMedia = false, CardShape, CardPadding),
) {
    val removed = own?.posts?.removed?.collectAsStateWithLifecycle()?.value.orEmpty()
    val view = remember(card.card, removed) { card.card.without(removed) }
    val tryOn = own?.tryOn
    val haptics = rememberHaptics()
    val access = if (card.me) LocalAccess.current else AccessState.None
    val target = if (card.me) HoldTarget.Own else HoldTarget.Friend(card.account, view.name.value, card.stickers.size)
    val room = animateFloatAsState(if (card.stickers.isNotEmpty() || incomingSticker) 1f else 0f, Motion.panel(ROOM_THRESHOLD))
    val notes = remember { NodePlace(Rect.Zero) { it.boundsInRoot() } }
    val account = card.account.bytes.hex()
    var phase by rememberSaveable(account, stateSaver = CardPhase.Saver) { mutableStateOf(CardPhase.initial(openAtStart)) }
    val expanded = phase.expanded
    val tileless = phase.tileless
    val currentPhase by rememberUpdatedState { phase }
    val send by rememberUpdatedState { event: CardEvent -> phase = phase.on(event) }
    val named = rememberNamedComputer(account)
    val shown = view.sealed == null
    val body = lastWhile(view, shown)
    val computers = remember(body) { (body.row + body.detail).mapNotNull { it.widget.computer?.device }.distinct() }
    val computerGroups = remember(computers, named.view) { ComputerGroups(computers, named.view?.widget?.computer?.device) { named.view = it } }
    val hasRow = body.row.drawn()
    val hasDetail = body.detail.drawn()
    val tappable = shown && hasDetail
    val taps = tappable && !unfolding.open
    val hiddenFriend = !card.me && !shown
    val held = rememberHeldCard(hold.takeUnless { hiddenFriend }, HeldArea(follow?.clearance ?: 0.dp) { follow?.viewport?.invoke()?.height ?: 0f })
    val heldStep = held.step
    val stickers = lastWhile(card.stickers, !hiddenFriend)
    // The footer of the held own card takes the whole width, so the notes on its corner step aside.
    val notesAway = card.me && heldStep != null && !held.floats
    val stickersFade = animateFloatAsState(if (hiddenFriend || notesAway) 0f else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val arrival = rememberStarterArrival(tryOn?.pages?.first() ?: body, own?.arrival?.starter)
    val spot = remember(reveal?.post, body) { reveal?.let { body.mediaSpot(it.post) } }
    val posts = remember(body) { body.posts() }
    val postsWithRemoved = remember(card.card) { card.card.posts() + card.card.posts }
    val avatarImage = rememberAvatarImage(view.avatar?.bytes)
    val tilelessReveal = reveal?.takeIf { spot == null }
    val tilelessPost = tileless.view?.id ?: tilelessReveal?.post ?: tileless.picked
    val cardMedia = rememberCardMedia(media, account, postsWithRemoved, tilelessPost)
    val share = rememberMediaShare(media?.share)
    val seen = cardMedia.seenExpiries()
    val items = cardMedia.items(posts)
    val owner = rememberOwnerEntry(card, avatarImage, follow?.posts)
    val cardRims = remember(account) { DrawnRims() }
    val seenIds = seen?.keys ?: items.mapTo(HashSet()) { it.id }
    val ownActions = own?.posts?.cardActions?.collectAsStateWithLifecycle()?.value
    val series = items.takeIf { it.isNotEmpty() }?.let {
        TileSeries(
            items,
            seenIds,
            own = card.me,
            onOpened = cardMedia.markOpened,
            onShare = share,
            ownActions = ownActions,
            owner = owner,
            drawnRims = media?.drawnRims ?: cardRims,
            cover = remember(items.map { it.id }) { items.cover(seenIds).id },
            place = unfolding.offered,
        )
    }
    val fraction = rememberSettle(if (expanded && hasDetail) 1f else 0f, Motion.panel(ROOM_THRESHOLD))
    val detailShown = remember { Section(fraction) }
    val scroll = remember { CardScroll(detailShown, { currentPhase() }) { send(it) } }
    val latestMedia by rememberUpdatedState(cardMedia)
    val viewer = remember { TilelessViewer({ send(it) }, { latestMedia.markOpened(it) }, { scroll.frame }) }
    val allPosts = cardMedia.items(view.posts)
    val pillItems = allPosts.filter { shown && view.drawnSpot(it.id, expanded) == null }
    val pillSeen = seen?.keys.takeUnless { card.me }
    val stack = pillStack(pillItems, pillSeen)
    val mediaViewing = (tileless as? TilelessPhase.Viewing)?.let { viewing ->
        val paged = viewer.pages(viewing, stack.series(unfolding.offered != null), allPosts)
        val pagedSeries = TileSeries(
            paged,
            seen?.keys ?: paged.mapTo(HashSet()) { it.id },
            own = card.me,
            onOpened = viewer.markOpened,
            onShare = share,
            ownActions = ownActions.takeIf { viewing.paged },
            owner = owner,
            place = unfolding.offered,
        )
        rememberMediaViewing(pagedSeries, viewing.item.id, DpSize(ThumbSize - ThumbRing * 2, ThumbSize - ThumbRing * 2), viewer.close)
    }
    mediaViewing?.Registers()
    val stateMarks = LocalFrameMarks.current
    val viewedPost = (tileless as? TilelessPhase.Viewing)?.shown
    DisposableEffect(stateMarks, viewedPost) {
        stateMarks.state(StatePart.VIEWER, viewedPost?.let { "$account/$it" })
        onDispose { stateMarks.state(StatePart.VIEWER, null) }
    }
    val photo = items.newest(WidgetKind.PHOTOS)
    val clip = items.newest(WidgetKind.CLIPS)
    val fetch = LocalMediaFetch.current.copy(photoUnavailable = photo?.unavailable == true, clipUnavailable = clip?.unavailable == true)
    val missing = reveal != null && media?.unavailable(reveal.post) == true
    val tilelessItem = tilelessReveal?.takeIf { !missing }?.let { it.element.seriesItem(media?.file(it.post)) }?.takeIf { it.file != null }
    fun revealing(grid: GridKind): Revealing? = when {
        reveal != null && spot?.grid == grid && (media == null || media.file(reveal.post) != null) ->
            Revealing(spot.kind, opens = true, onDone = { onReveal(reveal, null) }, serial = reveal.serial, item = reveal.post)
        else -> owner.posts?.revealing(grid) { view.drawnSpot(it, expanded) }
    }
    MarkFrames(FrameCount.EXPANDED_CARDS, expanded && tappable)
    MarkFrames(FrameAction.CARD_TOGGLE) { detailShown.moving }
    val density = LocalDensity.current
    var touched by remember { mutableStateOf(false) }
    fun toggle(open: Boolean) {
        send(CardEvent.Toggle(open))
        if (open) haptics.play(Haptic.DETAIL_OPENED)
    }
    SideEffect {
        owner.posts?.holds(allPosts.takeIf { shown }.orEmpty(), pillSeen, { view.drawnSpot(it, expanded) }, scroll) { send(CardEvent.PillPicked(it)) }
        viewer.picked(tileless.picked, allPosts.firstOrNull { it.id == tileless.picked }, own?.posts, mediaViewing)
        viewer.watching(reveal, spot?.grid, missing, tilelessItem, onReveal)
        scroll.shown(account, follow, expanded, hasDetail, incomingSticker, density)
    }
    LaunchedEffect(viewer, scroll) {
        launch { viewer.run() }
        scroll.run()
    }
    val press = remember { MutableInteractionSource() }
    val detailLabel = stringResource(Res.string.editor_detail)
    val notesCount = if (notesAway) 0 else card.stickers.size + if (incomingSticker) 1 else 0
    val notesFootprint by animateDpAsState(if (notesCount == 0) 0.dp else rowWidth(notesCount) + RowEnd, Motion.panel(Dp.VisibilityThreshold))
    var overCorner by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalMediaFetch provides fetch, *cardLocals(card)) {
        Box(modifier.fillMaxWidth().watchesNoteCorner(card.stickers.size) { overCorner = it }) {
            UnfoldingSurface(
                unfolding,
                Modifier
                    .fillMaxWidth()
                    .bottomSpace { NoteOverhang * room.value }
                    .unfolds(unfolding, MaterialTheme.colorScheme.pageSurface)
                    .then(if (card.example) Modifier.sampleOutline(MaterialTheme.colorScheme.outlineVariant) else Modifier)
                    .then(if (held.menu == null) Modifier.pressSpring(press, enabled = taps) else Modifier.shakesWhenFull(held.menu, target))
                    .liftedWhileHeld(held, CardShape, LiftElevation)
                    .bringIntoViewRequester(scroll.bringIntoView)
                    .onSizeChanged { scroll.size = unfolding.closed(it) }
                    .onGloballyPositioned {
                        held.coordinates = it
                        scroll.placed(Rect(it.positionInRoot(), unfolding.closed(it.size).toSize()))
                    }
                    .then(if (taps) Modifier.onTouch { touched = it } else Modifier)
                    .clickMovedAway(enabled = taps) { toggle(!expanded) }
                    .clickable(press, indication = FocusLayer(CardShape), enabled = taps, onClickLabel = detailLabel) { toggle(!expanded) }
                    .clickOnlyOnTap()
                    .opensHoldMenu(held, haptics, target, enabled = !unfolding.open),
                color = if (card.example) MaterialTheme.colorScheme.sampleSurface else MaterialTheme.colorScheme.cardSurface,
            ) {
                val dimmed = if (card.example) Modifier.alpha(SAMPLE_CONTENT_ALPHA) else Modifier
                CatColumn(shown && tryOn == null && !card.example && heldStep == null, card.friendOnline, CardPadding, dimmed) {
                    val chargeRing = (if (held.menu != null) Modifier.holdRing(held.menu, target) else Modifier).keepsClearOfCat()
                    CardHeader(card, target, held, named.view, own?.name, onExampleTap) {
                        LandingAvatar(card, card.presence.toPresence(), avatarImage, chargeRing.holdAnchor(held, HoldAnchor.AVATAR))
                    }
                    val enter = sectionEnter()
                    val exit = sectionExit()
                    val pager = tryOn?.let { rememberTryOnPager(it) }
                    val faded = if (heldStep == HoldStep.HIDE) HIDE_TILES_ALPHA else 1f
                    val tilesAlpha = animateFloatAsState(faded, MaterialTheme.motionScheme.defaultEffectsSpec())

                    @Composable
                    fun Tiles(grids: PersonCardView, kind: GridKind, landing: StarterArrival?, modifier: Modifier = Modifier) {
                        val opening = rememberTileOpenState(kind, unfolding.offered)
                        own?.posts?.let { ReportsTileViewer(it, opening, series) }
                        CardGrid(
                            if (kind == GridKind.ROW) grids.row else grids.detail,
                            kind,
                            photo?.file,
                            clip?.file,
                            Modifier.padding(top = SectionGap).then(modifier),
                            reveal = revealing(kind),
                            arrival = remember(landing, grids) { landing?.tiles(grids.starterTiles(kind)) },
                            series = series,
                            computers = computerGroups,
                            liveValues = card.live,
                            access = access,
                            opening = opening,
                            shownTiles = held.tiles.getValue(kind).takeIf { target is HoldTarget.Own && tryOn == null },
                        )
                    }

                    @Composable
                    fun Sections(grids: PersonCardView, landing: StarterArrival?) {
                        AnimatedVisibility(grids.row.drawn(), Modifier, enter, exit) { Tiles(grids, GridKind.ROW, landing, Modifier.testTag(CARD_ROW_TAG)) }
                        if (tryOn == null) MediaFoot(unfolding)
                        WarmSection(expanded && hasDetail, detailShown, touched) { Tiles(grids, GridKind.DETAIL, landing, unfolding.givesWay) }
                    }
                    Fold(shown) {
                        Column(Modifier.graphicsLayer { alpha = tilesAlpha.value }) {
                            if (tryOn == null || pager == null) {
                                Sections(body, arrival)
                            } else {
                                TryOnPager(pager) { page -> Sections(tryOn.pages[page], arrival.takeIf { page == 0 }) }
                            }
                            AnimatedVisibility(
                                shown && (hasDetail || pillItems.isNotEmpty()),
                                enter = enter,
                                exit = exit,
                            ) {
                                Column(Modifier.fillMaxWidth().foldedWhileHeld(held)) {
                                    Spacer(Modifier.size(CardPadding))
                                    if (pager != null) {
                                        TryOnDots(pager, tryOn.arrows, Modifier.clearOfNotes { notesFootprint })
                                    } else {
                                        AnimatedContent(
                                            stack,
                                            unfolding.givesWay,
                                            transitionSpec = { LineSwap },
                                            contentKey = { it.items.isNotEmpty() },
                                            label = "detail_toggle",
                                        ) { (live, fresh) ->
                                            if (live.isNotEmpty()) {
                                                FreshPill(
                                                    live,
                                                    fresh,
                                                    expands = hasDetail,
                                                    modifier = Modifier.centredUnlessNotes { notesFootprint },
                                                    viewing = mediaViewing,
                                                    onOpen = { viewer.pick(live, pillSeen) },
                                                )
                                            } else {
                                                Box(Modifier.clearOfNotes { notesFootprint }.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                    ExpandChevron(expanded, { fraction.value }, detailLabel, press = press, onToggle = { toggle(it) })
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    AnimatedVisibility(!tappable && pillItems.isEmpty(), enter = enter, exit = exit) {
                        Spacer(Modifier.fixedHeight { NoteClearance * room.value * (1f - held.docking) })
                    }
                    if (held.menu != null) {
                        // The own footer takes the whole width; a floating one does so over the notes.
                        val beside = { if (held.floats) 0.dp else (notesFootprint - CardPadding).coerceAtLeast(0.dp) }
                        Box(Modifier.fillMaxWidth().endInset(beside).holdSlot(held, SectionGap))
                    }
                }
            }
            if (stickers.isNotEmpty() && !unfolding.footGone && (card.stickers.isNotEmpty() || stickersFade.value > 0f)) {
                StickerRow(
                    stickers,
                    Modifier.align(Alignment.BottomEnd).padding(end = RowEnd).placedAs(notes)
                        .notesCopiedWhileHeld(held)
                        .graphicsLayer { alpha = if (showStickers) room.value.coerceIn(0f, 1f) * stickersFade.value * unfolding.footShown else 0f },
                    order = stickerOrder,
                    incoming = incomingSticker,
                    onScreen = showStickers,
                    onOpen = { index -> onOpenSticker?.invoke(index, scroll.frame, notes.value) },
                )
            }
            StickerOffer(target, held, pointed = overCorner && !incomingSticker && showStickers && !unfolding.raised) { room.value }
        }
    }
}

@Stable
private class NamedComputer {
    var view by mutableStateOf<WidgetView?>(null)
}

@Composable
private fun rememberNamedComputer(account: String): NamedComputer {
    val named = remember(account) { NamedComputer() }
    LaunchedEffect(named.view) {
        if (named.view != null) {
            delay(NAMED_COMPUTER_MS)
            named.view = null
        }
    }
    return named
}

private val LiftElevation = 6.dp
private const val HIDE_TILES_ALPHA = 0.38f

// The footprint animates, so it is read at layout and the card is not recomposed for every frame of it.
private fun Modifier.endInset(inset: () -> Dp) = layout { measurable, constraints ->
    val width = (constraints.maxWidth - inset().roundToPx()).coerceAtLeast(0)
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(0, 0) }
}
