package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fresence.model.PendingWrite
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.StickerId
import app.fresence.model.stickerSize
import app.fresence.ui.model.StickerUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_draw_on
import app.fresence.uikit.Symbol
import fresence.content.v1.Sticker
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val DRAWING_ROOM_BYTES = 512

// from and tilt: where the sticker viewer shows the sticker, in root px and degrees.
class Continued(val by: String, val sticker: Sticker, val from: Rect, val tilt: Float)

class StickBack(val taken: Boolean, val offered: (StickerUi) -> Boolean, val onOpen: (note: StickerUi, from: Rect, tilt: Float) -> Unit)

class FrontActions(
    val stickBack: StickBack? = null,
    private val viewfinder: Boolean = true,
    val onExchange: (StickerId) -> Unit = {},
    internal val answer: PhotoAnswer? = null,
    val refused: @Composable (PendingWrite) -> Unit = {},
) {
    internal fun on(note: StickerUi): Boolean = note.refused != null ||
        note.exchange?.waiting == true ||
        answersFromPhone(note) ||
        answersHere(note) ||
        (note.mechanic == null && stickBack?.offered(note) == true)

    internal fun answersFromPhone(note: StickerUi): Boolean = !viewfinder && asksMe(note)

    internal fun answersHere(note: StickerUi): Boolean = answer != null && note.refused == null && asksMe(note)

    private fun asksMe(note: StickerUi): Boolean = note.owner == null &&
        note.exchange != null &&
        !note.exchange.answered &&
        note.exchange.friend == null
}

@Composable
internal fun FrontLine(line: StringResource) {
    Text(
        stringResource(line),
        Modifier.padding(horizontal = 16.dp),
        OnVeil,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyLarge,
    )
}

internal fun Sticker.hasDrawingRoom(): Boolean = STICKER_MAX_BYTES - stickerSize(this) >= DRAWING_ROOM_BYTES

@Composable
internal fun DrawOnButton(onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier = Modifier.height(56.dp), shapes = ButtonDefaults.shapes()) {
        Symbol("draw", size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.sticker_draw_on))
    }
}
