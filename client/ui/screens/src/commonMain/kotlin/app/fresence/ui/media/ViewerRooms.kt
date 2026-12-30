package app.fresence.ui.media

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.LocalStageReach
import app.fresence.card.tile.RoomsPlace
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.model.offersChoice
import app.fresence.ui.model.roomLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.posts_seen_in
import app.fresence.ui.resources.posts_time_left
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia
import app.fresence.uikit.theme.OnMediaMuted
import app.fresence.uikit.time.shortSpanText
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

const val VIEWER_ROOMS = "viewer_rooms"
const val VIEWER_ROOMS_LINE = "viewer_rooms_line"
private val PillHeight = 40.dp
private val RowHeight = 48.dp
private val RowInset = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
private val CardRowInset = PaddingValues(vertical = 4.dp)
private val ScreenRowInset = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
internal val ROOMS_STAY_AFTER_TOGGLE = 3.seconds
private val FailureStays = 6.seconds

private enum class RoomsFace { PILL, TOGGLES, FAILURE, AWAY }

private data class RoomsShown(val post: String, val face: RoomsFace)

@Stable
private class RoomsStay(private var failure: PostFailure?) {
    private var open by mutableStateOf(false)
    private var failureShown by mutableStateOf(failure != null)
    var toggled by mutableIntStateOf(0)
        private set

    val face: RoomsFace
        get() = when {
            failureShown -> RoomsFace.FAILURE
            open -> RoomsFace.TOGGLES
            else -> RoomsFace.PILL
        }

    fun open() {
        open = true
    }

    fun toggled() {
        toggled++
    }

    fun close() {
        open = false
    }

    suspend fun leave(latest: PostFailure?) {
        if (latest != failure) failureShown = latest != null
        failure = latest
        if (!failureShown && toggled == 0) return
        delay(if (failureShown) FailureStays else ROOMS_STAY_AFTER_TOGGLE)
        failureShown = false
        if (toggled > 0) open = false
    }
}

@Composable
private fun ClosesAboveViewer(open: Boolean, close: () -> Unit) {
    BackHandler(enabled = open, onBack = close)
    val popup = LocalMediaScreen.current?.popup
    if (popup != null && open) {
        DisposableEffect(popup, close) {
            popup.close = close
            onDispose { popup.close = null }
        }
    }
}

private class RoomsFrame(val inset: PaddingValues, val anchor: Alignment, val content: Alignment, val noticeTop: Dp = 0.dp, val noticeBottom: Dp = 0.dp)

private val RoomsPlace.frame: RoomsFrame
    get() = when (this) {
        RoomsPlace.Lightbox -> RoomsFrame(RowInset, Alignment.BottomCenter, Alignment.Center)
        is RoomsPlace.Screen -> RoomsFrame(ScreenRowInset, Alignment.TopStart, Alignment.CenterStart, noticeTop = 4.dp)
        is RoomsPlace.Card -> RoomsFrame(CardRowInset, Alignment.BottomCenter, Alignment.Center, noticeBottom = 4.dp)
    }

private fun RoomsFace.among(targets: List<RoomChoice>): RoomsFace = if (this == RoomsFace.TOGGLES && !targets.offersChoice) RoomsFace.PILL else this

@Composable
internal fun ViewerRooms(post: PostState, id: String, place: RoomsPlace = RoomsPlace.Lightbox) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val row = ui.posts.firstOrNull { it.media.bytes.hex() == id }
    val failure = row?.let { ui.failures[it.media] }
    val stay = remember(id) { RoomsStay(failure) }
    LaunchedEffect(stay, stay.toggled, failure) { stay.leave(failure) }
    val reached = LocalStageReach.current
    val covered = ui.removal != null || reached && LocalRunner.current.notices.shown != null
    val face = if (covered || row == null) RoomsFace.AWAY else stay.face.among(ui.targets)
    ClosesAboveViewer(open = reached && face == RoomsFace.TOGGLES, stay::close)
    val frame = place.frame
    Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).testTag(VIEWER_ROOMS), contentAlignment = frame.anchor) {
        KeyedContent(
            RoomsShown(id, face),
            transitionSpec = {
                val arrives = initialState.value.face == RoomsFace.AWAY
                if (arrives) fadeIn(Motion.swapInOverlap) togetherWith ExitTransition.None else swapInPlace(clip = false)
            },
            contentAlignment = frame.anchor,
            contentKey = { it.face },
            label = "viewer_rooms",
        ) { shown ->
            val held = remember(shown.post) { row }
            val drawn = ui.posts.firstOrNull { it.media.bytes.hex() == shown.post } ?: held
            Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(frame.inset), contentAlignment = frame.content) {
                drawn?.let { RoomsFaceContent(shown.face, it, post, ui, stay::open, stay::toggled, place) }
            }
        }
        if (reached) {
            NoticeSlot(top = frame.noticeTop, bottom = frame.noticeBottom, compact = place is RoomsPlace.Card)
        }
    }
}

@Composable
private fun RoomsFaceContent(face: RoomsFace, row: PostRow, post: PostState, ui: PostUiState, onOpen: () -> Unit, onToggle: () -> Unit, place: RoomsPlace) {
    val shownFailure = remember(row.media) { ui.failures[row.media] }
    when (face) {
        RoomsFace.AWAY -> Unit
        RoomsFace.PILL -> when (place) {
            RoomsPlace.Lightbox -> if (ui.targets.offersChoice) RoomsPill(row, onOpen) else Unit
            is RoomsPlace.Screen -> QuietRooms(row, onOpen.takeIf { ui.targets.offersChoice }, Modifier.offset(y = -place.lineUp).testTag(VIEWER_ROOMS_LINE))
            is RoomsPlace.Card -> RoomsLine(row, ui.targets.offersChoice, onOpen, place.buttons)
        }
        RoomsFace.FAILURE -> FailurePill(shownFailure) { post.retry(row.media) }
        RoomsFace.TOGGLES -> RoomToggles(
            ui.targets,
            ui.changingRooms[row.media] ?: row.rooms.mapTo(mutableSetOf()) { it.id },
            onToggle = { room ->
                onToggle()
                post.togglePosted(row.media, room)
            },
        )
    }
}

@Composable
private fun RoomsPill(row: PostRow, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Pill("group", colors.surfaceContainerHigh, colors.onSurface, onClick, onClickLabel = stringResource(Res.string.posts_seen_in)) {
        AnimatedContent(
            row.rooms,
            transitionSpec = { swapInPlace(clip = false) },
            contentAlignment = Alignment.CenterStart,
            label = "viewer_rooms_pill",
        ) { rooms ->
            val names = rooms.map { roomLabel(it.name) }.joinToString()
            Text(names, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun QuietRooms(row: PostRow, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val now by LocalNow.current
    Pressable(
        onClick ?: {},
        modifier.height(PillHeight).clip(CircleShape),
        enabled = onClick != null && LocalStageReach.current,
        onClickLabel = stringResource(Res.string.posts_seen_in),
    ) {
        Row(
            Modifier.height(PillHeight).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.rooms.size > 1) {
                SwappingLine(row.rooms.map { roomLabel(it.name) }.joinToString(), Modifier.weight(1f, fill = false), OnMedia)
            }
            SwappingLine(stringResource(Res.string.posts_time_left, shortSpanText(row.expiresAt - now)), color = OnMediaMuted)
            if (onClick != null) Symbol("keyboard_arrow_down", size = 18.dp, tint = OnMedia)
        }
    }
}

@Composable
private fun RoomsLine(row: PostRow, named: Boolean, onClick: () -> Unit, buttons: @Composable () -> Unit) {
    val seenIn = stringResource(Res.string.posts_seen_in)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (!named) {
                TimeLeft(row, Modifier.padding(horizontal = 8.dp))
            } else {
                Pressable(onClick, Modifier.height(PillHeight).clip(CircleShape), enabled = LocalStageReach.current, onClickLabel = seenIn) {
                    Row(Modifier.height(PillHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Symbol("group", size = 20.dp)
                        RoomsAndTimeLeft(row, Modifier.weight(1f, fill = false).padding(start = 8.dp, end = 4.dp))
                        Symbol("keyboard_arrow_down", size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        buttons()
    }
}

@Composable
private fun RoomsAndTimeLeft(row: PostRow, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SwappingLine(row.rooms.map { roomLabel(it.name) }.joinToString(), Modifier.weight(1f, fill = false))
        TimeLeft(row)
    }
}

@Composable
private fun TimeLeft(row: PostRow, modifier: Modifier = Modifier) {
    val now by LocalNow.current
    SwappingLine(shortSpanText(row.expiresAt - now), modifier, MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SwappingLine(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    AnimatedContent(
        text,
        modifier,
        transitionSpec = { swapInPlace(clip = false) },
        contentAlignment = Alignment.CenterStart,
        label = "viewer_rooms_line",
    ) { Text(it, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun FailurePill(failure: PostFailure?, onRetry: () -> Unit) {
    if (failure == null) return
    val colors = MaterialTheme.colorScheme
    Pill("refresh", colors.errorContainer, colors.onErrorContainer, onRetry, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(roomErrorText(failure.error), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Pill(
    symbol: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    text: @Composable () -> Unit,
) {
    Pressable(
        onClick,
        modifier.height(PillHeight).clip(CircleShape).background(container),
        enabled = LocalStageReach.current,
        onClickLabel = onClickLabel,
    ) {
        Row(
            Modifier.height(PillHeight).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(symbol, size = 20.dp, tint = content)
            CompositionLocalProvider(LocalContentColor provides content, content = text)
        }
    }
}
