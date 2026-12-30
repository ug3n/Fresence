package app.fresence.ui.room.sticker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import app.fresence.card.sticker.StickerInks
import app.fresence.card.sticker.inkColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_colour_any
import app.fresence.ui.resources.sticker_colour_greys
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.Symbol
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.PaletteDarkest
import app.fresence.uikit.theme.PaletteLightest
import app.fresence.uikit.theme.PaperKnob
import fresence.content.v1.Ink
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

internal const val COLOUR_FIELD_TAG = "sticker-colour-field"
internal const val COLOUR_GREYS_TAG = "sticker-colour-greys"
internal const val COLOUR_LOUPE_TAG = "sticker-colour-loupe"

private const val HUE_SATURATION = 0.85f
private const val HUE_VALUE = 0.9f
private const val HUE_SECTOR = 60f
private const val FULL_HUE = 360f
private const val DEEPEST_TINT = 0.75f
private val Hues = List(7) { pureHue(it * HUE_SECTOR) }

private val PickerAir = 12.dp
private val PickerGap = 8.dp
private val FieldWidth = 240.dp
private val FieldHeight = 164.dp
private val GreysHeight = 28.dp
private val FieldShape = RoundedCornerShape(20.dp)
private val InkCell = 48.dp
private val SwatchSide = 34.dp
private val SwatchOutline = 1.5.dp
private val SpotRadius = 6.dp
private val SpotRim = 2.dp
private val LoupeSide = 60.dp
private val LoupeRim = 3.dp
private val LoupeRise = 62.dp

private fun pureHue(degrees: Float) = Color.hsv(degrees, HUE_SATURATION, HUE_VALUE)

// Each colourAt returns the pixel its brush paints there: compositeOver blends in sRGB as the gradients do, lerp would blend in Oklab.
internal enum class Palette {
    FIELD {
        override fun colourAt(at: Offset): Color {
            val tint = if (at.y < 0.5f) PaletteLightest else PaletteDarkest
            return tint.copy(alpha = DEEPEST_TINT * abs(1f - 2f * at.y)).compositeOver(pureHue(at.x * FULL_HUE))
        }
    },
    GREYS {
        override fun colourAt(at: Offset) = Color(1f - at.x, 1f - at.x, 1f - at.x)
    },
    ;

    abstract fun colourAt(at: Offset): Color
}

internal data class PickerSpot(val palette: Palette, val share: Offset, val inRoot: Offset, val held: Boolean) {
    val colour: Color get() = palette.colourAt(share)
}

private val StickerDraft.lettering: Boolean get() = tool == StickerTool.TEXT || words.picked

private fun StickerDraft.pickColour(argb: Int) {
    val forWords = lettering
    useColor(argb)
    if (forWords) useWordsColor(argb)
}

private fun StickerDraft.pickPreset(ink: Ink) {
    val forWords = lettering
    useInk(ink)
    if (forWords) useWordsColor(inkColor(ink).toArgb().takeUnless { ink == Ink.INK_BLACK })
}

@Composable
internal fun ColourPicker(draft: StickerDraft, popups: DockPopups, picked: () -> Unit) {
    Column(Modifier.padding(PickerAir), Arrangement.spacedBy(PickerGap)) {
        val field = Brush.horizontalGradient(Hues)
        val tints = Brush.verticalGradient(
            0f to PaletteLightest.copy(alpha = DEEPEST_TINT),
            0.5f to Color.Transparent,
            1f to PaletteDarkest.copy(alpha = DEEPEST_TINT),
        )
        PaletteArea(
            draft,
            popups,
            Palette.FIELD,
            FieldShape,
            stringResource(Res.string.sticker_colour_any),
            listOf(field, tints),
            Modifier.size(FieldWidth, FieldHeight).testTag(COLOUR_FIELD_TAG),
        )
        PaletteArea(
            draft,
            popups,
            Palette.GREYS,
            CircleShape,
            stringResource(Res.string.sticker_colour_greys),
            listOf(Brush.horizontalGradient(listOf(PaletteLightest, PaletteDarkest))),
            Modifier.size(FieldWidth, GreysHeight).testTag(COLOUR_GREYS_TAG),
        )
        Row(Modifier.width(FieldWidth).selectableGroup(), Arrangement.SpaceBetween) {
            StickerInks.forEach { ink -> InkSwatch(draft, ink, picked) }
        }
    }
}

@Composable
private fun PaletteArea(
    draft: StickerDraft,
    popups: DockPopups,
    palette: Palette,
    shape: Shape,
    name: String,
    paints: List<Brush>,
    modifier: Modifier = Modifier,
) {
    val area = remember { mutableStateOf(Rect.Zero) }
    fun take(position: Offset) {
        val size = area.value.size
        val share = Offset((position.x / size.width).coerceIn(0f, 1f), (position.y / size.height).coerceIn(0f, 1f))
        val spot = PickerSpot(palette, share, area.value.topLeft + Offset(share.x * size.width, share.y * size.height), held = true)
        popups.spot = spot
        draft.pickColour(spot.colour.toArgb())
    }
    fun release() {
        popups.spot = popups.spot?.copy(held = false)
    }
    Box(
        modifier.semantics { contentDescription = name }
            .onGloballyPositioned { area.value = Rect(it.positionInRoot(), it.size.toSize()) }
            .gestureOwner(
                palette,
                GestureHandlers(
                    onPress = { take(it.position) },
                    onDrag = { take(it.position) },
                    onTap = { release() },
                    onEnd = { _, _ -> release() },
                ),
                claims = true,
            )
            .drawWithContent {
                drawContent()
                val spot = popups.spot ?: return@drawWithContent
                if (spot.palette != palette || spot.colour.toArgb() != inkColor(draft.ink, draft.color).toArgb()) return@drawWithContent
                val at = Offset(spot.share.x * size.width, spot.share.y * size.height)
                drawCircle(PaperKnob, SpotRadius.toPx(), at, style = Stroke(SpotRim.toPx()))
            }
            .clip(shape),
    ) {
        paints.forEach { Box(Modifier.matchParentSize().background(it)) }
    }
}

@Composable
private fun InkSwatch(draft: StickerDraft, ink: Ink, picked: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = draft.ink == ink && draft.color == null
    val label = stringResource(InkNames.getValue(ink))
    Box(
        Modifier.size(InkCell).clip(CircleShape).pressable(role = Role.RadioButton) {
            draft.pickPreset(ink)
            picked()
        }.semantics {
            contentDescription = label
            selected = current
        },
        contentAlignment = Alignment.Center,
    ) {
        val color = inkColor(ink)
        Box(Modifier.size(SwatchSide).background(colors.outline, CircleShape).padding(SwatchOutline).background(color, CircleShape), Alignment.Center) {
            if (current) Symbol("check", size = 20.dp, tint = PaperKnob)
        }
    }
}

@Composable
internal fun PickerLoupe(popups: DockPopups, origin: () -> Offset) {
    val spot = popups.spot?.takeIf { it.held && popups.open == DockPick.INK } ?: return
    Box(
        Modifier.offset {
            val half = LoupeSide.roundToPx() / 2
            (spot.inRoot - origin()).round() - IntOffset(half, LoupeRise.roundToPx() + half)
        }.testTag(COLOUR_LOUPE_TAG).size(LoupeSide).background(PaperKnob, CircleShape).padding(LoupeRim).background(spot.colour, CircleShape),
    )
}
