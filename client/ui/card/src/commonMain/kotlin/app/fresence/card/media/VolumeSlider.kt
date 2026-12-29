package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.VerticalSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.SeriesPlayback
import app.fresence.media.Loudness
import app.fresence.uikit.handCursor
import app.fresence.uikit.pointer.HoverPopup
import app.fresence.uikit.scroll.WheelLatch
import app.fresence.uikit.scroll.stepPerWheelNotch
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.theme.MediaShade
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia

const val VOLUME_SLIDER = "volume_slider"

private val PillWidth = 40.dp
private val PillHeight = 112.dp
private val TrackLength = 96.dp
private val TrackWidth = 4.dp
private val ThumbWidth = 16.dp
private val LineWidth = 84.dp
private val LineHeight = 32.dp
private val LineStroke = 3.dp
private val LineThumb = 10.dp
private val LineShadow = 1.5.dp
private val SolidOnMedia = OnMedia.copy(alpha = 1f)
private const val WHEEL_STEP = 0.05f
private const val TRACK_ALPHA = 0.24f
private const val LINE_TRACK_ALPHA = 0.35f

@Composable
internal fun VolumeHover(loudness: Loudness, playback: SeriesPlayback, ground: ButtonGround, buttonSize: Dp, label: String, button: @Composable () -> Unit) {
    val drag = remember { MutableInteractionSource() }
    val dragged by drag.collectIsDraggedAsState()
    val current by rememberUpdatedState(playback)
    val wheel = remember(loudness) {
        WheelLatch { down ->
            current.interact()
            loudness.set(loudness.shown - down * WHEEL_STEP)
        }
    }
    if (ground == ButtonGround.PHOTO) {
        LineBeside(dragged, button, Modifier.stepPerWheelNotch(wheel)) {
            LevelLine(rememberLevel(loudness, playback), drag, label)
        }
    } else {
        HoverPopup(
            anchorHeight = buttonSize,
            held = dragged,
            panel = { LevelPill(rememberLevel(loudness, playback), ground, drag, label) },
            bothModifier = Modifier.stepPerWheelNotch(wheel),
            anchor = button,
        )
    }
}

private fun Modifier.volumeSlider(label: String) =
    handCursor().focusProperties { canFocus = false }.testTag(VOLUME_SLIDER).semantics { contentDescription = label }

@Composable
private fun LineBeside(held: Boolean, button: @Composable () -> Unit, modifier: Modifier = Modifier, line: @Composable () -> Unit) {
    val over = remember { MutableInteractionSource() }
    val hovered by over.collectIsHoveredAsState()
    val open = hovered || held
    val alpha = animateFloatAsState(
        if (open) 1f else 0f,
        if (open) MaterialTheme.motionScheme.fastEffectsSpec() else Motion.hoverLeave,
    )
    val drawn by remember { derivedStateOf { alpha.value > 0f } }
    Row(modifier.hoverable(over), verticalAlignment = Alignment.CenterVertically) {
        button()
        Box(Modifier.widthIn(max = LineWidth).fillMaxWidth().height(LineHeight).graphicsLayer { this.alpha = alpha.value }) {
            if (open || drawn) line()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberLevel(loudness: Loudness, playback: SeriesPlayback): SliderState {
    val state = remember { SliderState(loudness.shown) }
    state.onValueChange = {
        playback.interact()
        loudness.set(it)
    }
    SideEffect { state.value = loudness.shown }
    return state
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LevelPill(state: SliderState, ground: ButtonGround, drag: MutableInteractionSource, label: String) {
    val onPage = ground == ButtonGround.PAGE
    val fill = if (onPage) MaterialTheme.colorScheme.surfaceContainerHigh else MediaDim
    val ink = if (onPage) MaterialTheme.colorScheme.primary else OnMedia
    Box(Modifier.size(PillWidth, PillHeight).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        VerticalSlider(
            state,
            Modifier.volumeSlider(label).size(PillWidth, TrackLength),
            reverseDirection = true,
            interactionSource = drag,
            thumb = { Box(Modifier.width(ThumbWidth).height(TrackWidth).background(ink, CircleShape)) },
            track = { at ->
                Canvas(Modifier.size(TrackWidth, TrackLength)) {
                    fun up(share: Float) = Offset(center.x, size.height * (1 - share))
                    drawLine(ink.copy(alpha = TRACK_ALPHA), up(0f), up(1f), size.width, StrokeCap.Round)
                    drawLine(ink, up(0f), up(at.value), size.width, StrokeCap.Round)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LevelLine(state: SliderState, drag: MutableInteractionSource, label: String) {
    Slider(
        state,
        Modifier.volumeSlider(label).fillMaxWidth().height(LineHeight),
        interactionSource = drag,
        thumb = { Spacer(Modifier.size(LineThumb)) },
        track = { at ->
            Canvas(Modifier.fillMaxWidth().height(LineStroke)) {
                fun along(share: Float) = Offset(size.width * share, center.y)
                drawLine(MediaShade, along(0f), along(1f), size.height + LineShadow.toPx() * 2, StrokeCap.Round)
                drawLine(OnMedia.copy(alpha = LINE_TRACK_ALPHA), along(0f), along(1f), size.height, StrokeCap.Round)
                drawLine(SolidOnMedia, along(0f), along(at.value), size.height, StrokeCap.Round)
                // The thumb is drawn here, on the line's own centre: the slider's thumb slot places it off the line.
                drawCircle(MediaShade, (LineThumb / 2 + LineShadow).toPx(), along(at.value))
                drawCircle(SolidOnMedia, (LineThumb / 2).toPx(), along(at.value))
            }
        },
    )
}
