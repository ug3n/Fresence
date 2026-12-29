package app.fresence.ui.editor.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import app.fresence.model.scene.REQUEST_PICTURES_MAX
import app.fresence.model.scene.RequestPicture
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_photo_add
import app.fresence.ui.resources.ask_photo_remove
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.stringResource

private val ButtonBox = 40.dp
private val ButtonFace = 36.dp
private val PictureSize = 40.dp
private val PictureGap = 10.dp
private val PictureStep = PictureSize + PictureGap
private val FanSpread = 26.dp
internal val PicturesEndInset = 12.dp
internal val PicturesTopInset = 12.dp
internal val PicturesButtonTop = 10.dp
private val CrossSize = 22.dp
internal val PicturesCrossOut = 6.dp
private val TextGap = 8.dp
private const val FIRST_LEAN = -9f
private const val LAST_LEAN = 7f
private const val GROWS_FROM = 0.6f

/** What the text of the field leaves free at its end for the button or the folded pictures. */
internal fun askPicturesRoom(count: Int): Dp = foldedPictures(count) + PicturesEndInset + TextGap

internal fun foldedPictures(count: Int) = if (count > 1) PictureSize + FanSpread else ButtonBox

/** The button that adds a picture to a request; with pictures a fan of them that hover or focus spreads into a row. */
@Composable
internal fun AskPictures(
    pictures: List<RequestPicture>,
    onAdd: () -> Unit,
    onRemove: (RequestPicture) -> Unit,
    modifier: Modifier = Modifier,
    buttonTop: Dp = PicturesButtonTop,
    plain: Boolean = false,
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val count = pictures.size
    val spread by animateFloatAsState(if (count > 0 && (hovered || focused)) 1f else 0f, Motion.settle, label = "ask-fan")
    val full = count >= REQUEST_PICTURES_MAX
    val row = PictureSize * count + PictureGap * (count - 1).coerceAtLeast(0) + if (full) 0.dp else PictureStep
    val span = { lerp(foldedPictures(count), if (count == 0) ButtonBox else row, spread) }
    val crosses = remember { List(REQUEST_PICTURES_MAX) { FocusRequester() } }
    val addFocus = remember { FocusRequester() }
    Box(
        modifier.sized({ span() + PicturesEndInset + PicturesCrossOut }, PicturesTopInset + PictureSize + PicturesCrossOut).hoverable(hover).onFocusChanged {
            focused =
                it.hasFocus
        },
    ) {
        if (count > 0) SpreadBacking(span) { spread }
        if (!full) {
            AddPicture(
                onAdd,
                Modifier.focusRequester(addFocus).align(Alignment.TopEnd)
                    .offset { IntOffset(-(PicturesEndInset + PictureStep * count * spread).roundToPx(), buttonTop.roundToPx()) }
                    .graphicsLayer { alpha = if (count == 0) 1f else spread.coerceIn(0f, 1f) },
                plain,
            )
        }
        pictures.forEachIndexed { index, picture ->
            key(picture) {
                val along = if (count == 1) 1f else index / (count - 1f)
                val inFan by animateDpAsState(if (count == 1) 0.dp else FanSpread * (1f - along), Motion.panel(Dp.VisibilityThreshold), label = "ask-fan-place")
                val inRow by animateDpAsState(PictureStep * (count - 1 - index), Motion.panel(Dp.VisibilityThreshold), label = "ask-row-place")
                FanPicture(
                    picture,
                    lean = { lerp(lerp(FIRST_LEAN, LAST_LEAN, along), 0f, spread) },
                    crossed = { spread.coerceIn(0f, 1f) },
                    onRemove = {
                        val next = if (index + 1 < count) index + 1 else index - 1
                        if (focused) crosses.getOrElse(next) { addFocus }.requestFocus()
                        onRemove(picture)
                    },
                    crosses[index],
                    Modifier.align(Alignment.TopEnd).offset {
                        IntOffset(-(PicturesEndInset + lerp(inFan, inRow, spread)).roundToPx(), PicturesTopInset.roundToPx())
                    },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.SpreadBacking(span: () -> Dp, shown: () -> Float) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        Modifier.align(Alignment.TopEnd).offset(x = -PicturesCrossOut, y = PicturesCrossOut)
            .graphicsLayer { alpha = shown().coerceIn(0f, 1f) }
            .sized({ span() + PicturesEndInset + PicturesCrossOut }, PictureSize + PicturesCrossOut)
            .background(color, RoundedCornerShape(20.dp)),
    )
}

@Composable
private fun AddPicture(onClick: () -> Unit, modifier: Modifier = Modifier, plain: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val named = stringResource(Res.string.ask_photo_add)
    Box(modifier) {
        Tooltip(named) {
            Box(
                Modifier.size(ButtonBox).clip(RoundedCornerShape(14.dp)).pressable(onClick = onClick).semantics { contentDescription = named },
                Alignment.Center,
            ) {
                val face = if (plain) Color.Transparent else colors.secondaryContainer
                Box(Modifier.size(ButtonFace).background(face, RoundedCornerShape(12.dp)), Alignment.Center) {
                    Symbol("add_photo_alternate", size = 20.dp, tint = if (plain) colors.onSurfaceVariant else colors.onSecondaryContainer)
                }
            }
        }
    }
}

private fun Modifier.sized(width: () -> Dp, height: Dp) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(width().roundToPx(), height.roundToPx()))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun FanPicture(
    picture: RequestPicture,
    lean: () -> Float,
    crossed: () -> Float,
    onRemove: () -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val arrived = remember { Animatable(0f) }
    LaunchedEffect(Unit) { arrived.animateTo(1f, Motion.arrive()) }
    val remove = stringResource(Res.string.ask_photo_remove)
    Box(modifier.size(PictureSize)) {
        Box(
            Modifier.size(PictureSize).graphicsLayer {
                rotationZ = lean()
                alpha = arrived.value.coerceIn(0f, 1f)
                scaleX = lerp(GROWS_FROM, 1f, arrived.value)
                scaleY = scaleX
            }.background(colors.surfaceContainerHighest, RoundedCornerShape(16.dp)).padding(2.dp).clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceContainerLow),
        ) {
            AsyncImage(picture.bytes, null, Modifier.size(PictureSize), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        }
        RemoveCross(
            remove,
            onRemove,
            Modifier.align(Alignment.TopEnd).offset(x = PicturesCrossOut, y = -PicturesCrossOut)
                .graphicsLayer { alpha = crossed() }
                .focusRequester(focus),
        )
    }
}

/** The cross on the corner of a picture in the field. */
@Composable
internal fun RemoveCross(named: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(CrossSize)
            .background(colors.surfaceContainerHighest, CircleShape).padding(2.dp)
            .background(colors.secondaryContainer, CircleShape).clip(CircleShape)
            .pressable(onClick = onClick).semantics { contentDescription = named },
        Alignment.Center,
    ) {
        Symbol("close", size = 13.dp, tint = colors.onSecondaryContainer)
    }
}
