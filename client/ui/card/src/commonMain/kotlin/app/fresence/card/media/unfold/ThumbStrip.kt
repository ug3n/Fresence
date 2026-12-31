package app.fresence.card.media.unfold

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.COOKIE_TURN
import app.fresence.card.media.CookieCut
import app.fresence.card.media.CookieLine
import app.fresence.card.media.LandingSpring
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.SeriesStill
import app.fresence.card.media.ViewerButton
import app.fresence.card.media.chromeWindow
import app.fresence.card.media.cookieShare
import app.fresence.card.resources.Res
import app.fresence.card.resources.media_next
import app.fresence.card.resources.media_previous
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.uikit.onMouseHover
import app.fresence.uikit.scroll.WheelLatch
import app.fresence.uikit.scroll.stepPerWheelNotch
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.LocalDarkColorScheme
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.min
import kotlin.math.roundToInt

const val CARD_MEDIA_BACK = "card_media_back"
const val CARD_MEDIA_AHEAD = "card_media_ahead"
const val CARD_MEDIA_COOKIE = "card_media_cookie"

fun cardMediaThumbTag(id: String) = "card_media_thumb_$id"

private val HoverSlop = 6.dp
private val CellCorner = RoundedTileRadius
private val CellCornerSize = object : CornerSize {
    override fun toPx(shapeSize: Size, density: Density) = with(density) { min(CellCorner.toPx(), shapeSize.width / 3) }
}
private val ArrowInset = 4.dp
private val ArrowSide = 28.dp
private const val DIMMED = 0.6f
private const val COOKIE_REACH = 1.03f
private const val CELLS_FADE = 3f

internal class ThumbStripState(private val viewer: MediaViewerState, val row: ThumbRow, sizes: UnfoldSizes, private val hover: HoverFlip) {
    val side = sizes.inset
    private var followed = viewer.heading
    var target by mutableFloatStateOf(row.keepsInView(followed, 0f))
        private set
    lateinit var scroll: State<Float>
    var waiting: Long? by mutableStateOf(null)
        private set
    val ends: Ends get() = row.more(target)
    var coordinates: LayoutCoordinates? = null
    val wheel = WheelLatch(::step)
    var pointed: Offset? by mutableStateOf(null)
        private set

    private fun hovered(page: Int) {
        viewer.pick(page)
        followed = viewer.heading
    }

    fun clicked(page: Int) {
        viewer.pick(page)
        follow()
    }

    fun step(by: Int) {
        viewer.pick(viewer.heading + by)
        follow()
    }

    fun turned(page: Int) {
        if (page != followed) follow()
    }

    fun shift(presses: Int) {
        forgetHover()
        target = row.shifted(presses, target)
    }

    fun moved(at: Offset, inside: Boolean, uptimeMs: Long) {
        val root = coordinates?.takeIf { it.isAttached }?.localToRoot(at) ?: return
        val under = if (inside && at.y in 0f..row.height) row.under(at, scroll.value) else null
        pointed = if (inside && at.y in 0f..row.height) row.along(at, scroll.value) else null
        hover.moved(root, under, uptimeMs)
        waiting = hover.dwellSince
    }

    fun due(uptimeMs: Long) {
        hover.due(uptimeMs)?.let(::hovered)
        waiting = hover.dwellSince
    }

    private fun follow() {
        forgetHover()
        followed = viewer.heading
        target = row.keepsInView(followed, target)
    }

    private fun forgetHover() {
        hover.forget()
        waiting = null
    }
}

@Composable
internal fun rememberThumbStrip(viewer: MediaViewerState, count: Int, width: Int, sizes: UnfoldSizes): ThumbStripState {
    val slop = with(LocalDensity.current) { HoverSlop.toPx() }
    val strip = remember(viewer, count, width) {
        ThumbStripState(viewer, ThumbRow(count, width.toFloat(), sizes), sizes, HoverFlip(slop))
    }
    strip.scroll = animateFloatAsState(strip.target, LandingSpring)
    LaunchedEffect(strip) { snapshotFlow { viewer.heading }.collect(strip::turned) }
    val waiting = strip.waiting
    LaunchedEffect(strip, waiting) {
        if (waiting == null) return@LaunchedEffect
        animate(0f, 1f, animationSpec = Motion.constantPace(HOVER_DWELL_MS.toInt())) { _, _ -> }
        strip.due(waiting + HOVER_DWELL_MS)
    }
    return strip
}

internal fun Modifier.flipsPosts(strip: ThumbStripState): Modifier = stepPerWheelNotch(strip.wheel)
    .onPlaced { strip.coordinates = it }
    .onMouseHover(strip, strip::moved)

@Composable
internal fun ThumbStrip(strip: ThumbStripState, viewer: MediaViewerState, items: List<SeriesItem>, place: CardMediaPlace, modifier: Modifier = Modifier) {
    Box(
        modifier
            .graphicsLayer { alpha = (place.p * CELLS_FADE).coerceIn(0f, 1f) }
            .claimsHold(cardAmbient().claims),
    ) {
        val rolled = animateOffsetAsState(strip.pointed ?: strip.row.place(viewer.heading), Motion.panel(Offset.VisibilityThreshold))
        Box(Modifier.matchParentSize().cutToSides(strip.side)) {
            items.forEachIndexed { at, item ->
                key(item.id) {
                    Thumb(strip, item, at, current = at == viewer.heading, { rolled.value }, { place.p }) {
                        val face = place.face(item.id) ?: items.asReversed().firstNotNullOfOrNull { place.face(it.id) }
                        strip.row.travelling(at, strip.scroll.value, face, place.p)
                    }
                }
            }
        }
        val line = with(LocalDensity.current) { CookieLine.toPx() }
        val overhang = (strip.row.cell(0, 0f).width * (COOKIE_REACH - 1f) + line) / 2
        Box(Modifier.matchParentSize().cutToSides(strip.side - overhang)) {
            RollingCookie(strip, { rolled.value }) { place.p }
        }
        val arrives = Modifier.graphicsLayer { alpha = chromeWindow(place.p) }.padding(horizontal = ArrowInset)
        Arrow(strip.ends.back, "chevron_left", stringResource(Res.string.media_previous), CARD_MEDIA_BACK, Alignment.CenterStart, { strip.shift(-1) }, arrives)
        Arrow(strip.ends.ahead, "chevron_right", stringResource(Res.string.media_next), CARD_MEDIA_AHEAD, Alignment.CenterEnd, { strip.shift(1) }, arrives)
    }
}

/** Cuts at the sides only: a thumbnail flies in from the pill above the row. */
private fun Modifier.cutToSides(side: Float) = drawWithContent {
    clipRect(side, -size.width, size.width - side, size.width) { this@drawWithContent.drawContent() }
}

/** The cookie outline over the thumbnails: it rolls along the row after the mouse, and to the current post when the mouse is away. */
@Composable
private fun RollingCookie(strip: ThumbStripState, rolled: () -> Offset, unfolded: () -> Float) {
    val color = MaterialTheme.colorScheme.primary
    val line = with(LocalDensity.current) { CookieLine.toPx() }
    Box(
        Modifier.standingAt {
            val centre = strip.row.spot(rolled()) - Offset(strip.scroll.value, 0f)
            Rect(centre, (strip.row.cell(0, 0f).width * COOKIE_REACH + line) / 2)
        }
            .testTag(CARD_MEDIA_COOKIE)
            .graphicsLayer {
                val seen = unfolded().coerceIn(0f, 1f)
                scaleX = seen
                scaleY = seen
                rotationZ = rolled().let { it.x + it.y } * COOKIE_TURN
            }
            .border(CookieLine, color, CookieCut(1f, CellCornerSize)),
    )
}

/** [unfolded] keeps a thumbnail in the shape of its face in the pill at the start and the end of its flight. */
@Composable
private fun Thumb(strip: ThumbStripState, item: SeriesItem, at: Int, current: Boolean, rolled: () -> Offset, unfolded: () -> Float, stands: () -> Rect) {
    val chosen by animateFloatAsState(if (current) 1f else 0f, Motion.swapInOverlap)
    val side = strip.row.cell(at, 0f).width.roundToInt()
    Box(
        Modifier.standingAt(stands)
            .testTag(cardMediaThumbTag(item.id))
            .graphicsLayer {
                shape = CookieCut(cookieShare((rolled() - strip.row.place(at)).getDistance(), 0) * unfolded().coerceIn(0f, 1f), CellCornerSize)
                clip = true
            }
            .focusProperties { canFocus = false }
            .selectable(selected = current, interactionSource = null, indication = null) { strip.clicked(at) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = lerp(DIMMED, 1f, chosen) }
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) { SeriesStill(item, cropped = true, side, Modifier.fillMaxSize(), live = false) }
    }
}

@Composable
private fun BoxScope.Arrow(shown: Boolean, symbol: String, label: String, tag: String, side: Alignment, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val seen by animateFloatAsState(if (shown) 1f else 0f, Motion.swapInOverlap)
    if (!shown && seen == 0f) return
    Box(Modifier.align(side).then(modifier).graphicsLayer { alpha = seen }) {
        MaterialTheme(colorScheme = LocalDarkColorScheme.current) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                ViewerButton(symbol, label, tag, ArrowSide, onClick = onClick)
            }
        }
    }
}
