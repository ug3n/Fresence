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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.LocalStageReach
import app.fresence.ui.model.roomLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.posts_left_after_rooms
import app.fresence.ui.resources.posts_seen_in
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.shortSpanText
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

const val VIEWER_ROOMS = "viewer_rooms"
private val PillHeight = 40.dp
private val RowHeight = 48.dp
private val RowInset = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
private val CardRowInset = PaddingValues(vertical = 4.dp)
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

@Composable
internal fun ViewerRooms(post: PostState, id: String, buttons: (@Composable () -> Unit)? = null) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val row = ui.posts.firstOrNull { it.media.bytes.hex() == id }
    val failure = row?.let { ui.failures[it.media] }
    val stay = remember(id) { RoomsStay(failure) }
    LaunchedEffect(stay, stay.toggled, failure) { stay.leave(failure) }
    val reached = LocalStageReach.current
    val covered = ui.removal != null || reached && LocalRunner.current.notices.shown != null
    val face = if (covered || row == null) RoomsFace.AWAY else stay.face
    ClosesAboveViewer(open = reached && face == RoomsFace.TOGGLES, stay::close)
    Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).testTag(VIEWER_ROOMS), contentAlignment = Alignment.BottomCenter) {
        AnimatedContent(
            RoomsShown(id, face),
            transitionSpec = {
                if (initialState.face == RoomsFace.AWAY) fadeIn(Motion.swapInOverlap) togetherWith ExitTransition.None else swapInPlace(clip = false)
            },
            contentAlignment = Alignment.BottomCenter,
            contentKey = { it.face },
            label = "viewer_rooms",
        ) { shown ->
            val held = remember(shown.post) { row }
            val drawn = ui.posts.firstOrNull { it.media.bytes.hex() == shown.post } ?: held
            val inset = if (buttons == null) RowInset else CardRowInset
            Box(Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(inset), contentAlignment = Alignment.Center) {
                drawn?.let { RoomsFaceContent(shown.face, it, post, ui, stay::open, stay::toggled, buttons) }
            }
        }
        if (reached) NoticeSlot(top = 0.dp, bottom = if (buttons == null) 0.dp else 4.dp, compact = buttons != null)
    }
}

@Composable
private fun RoomsFaceContent(
    face: RoomsFace,
    row: PostRow,
    post: PostState,
    ui: PostUiState,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    buttons: (@Composable () -> Unit)?,
) {
    val shownFailure = remember(row.media) { ui.failures[row.media] }
    when (face) {
        RoomsFace.AWAY -> Unit
        RoomsFace.PILL -> if (buttons == null) RoomsPill(row, onOpen) else RoomsLine(row, onOpen, buttons)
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
            row,
            transitionSpec = { swapInPlace(clip = false) },
            contentAlignment = Alignment.CenterStart,
            contentKey = { it.rooms },
            label = "viewer_rooms_pill",
        ) { PillText(it) }
    }
}

@Composable
private fun PillText(row: PostRow) {
    val now by LocalNow.current
    val rooms = row.rooms.map { roomLabel(it.name) }.joinToString()
    val left = stringResource(Res.string.posts_left_after_rooms, shortSpanText(row.expiresAt - now))
    Row {
        Text(rooms, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        Text(left, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun RoomsLine(row: PostRow, onClick: () -> Unit, buttons: @Composable () -> Unit) {
    val seenIn = stringResource(Res.string.posts_seen_in)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Pressable(onClick, Modifier.height(PillHeight).clip(CircleShape), enabled = LocalStageReach.current, onClickLabel = seenIn) {
                Row(Modifier.height(PillHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Symbol("group", size = 20.dp)
                    AnimatedContent(
                        row,
                        Modifier.weight(1f, fill = false).padding(start = 8.dp, end = 4.dp),
                        transitionSpec = { swapInPlace(clip = false) },
                        contentAlignment = Alignment.CenterStart,
                        contentKey = { it.media to it.rooms },
                        label = "viewer_rooms_line",
                    ) { RoomsAndTimeLeft(it) }
                    Symbol("keyboard_arrow_down", size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        buttons()
    }
}

@Composable
private fun RoomsAndTimeLeft(row: PostRow) {
    val now by LocalNow.current
    val style = MaterialTheme.typography.labelLarge
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            row.rooms.map { roomLabel(it.name) }.joinToString(),
            Modifier.weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = style,
        )
        Text(shortSpanText(row.expiresAt - now), maxLines = 1, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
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
