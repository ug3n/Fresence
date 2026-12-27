package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import app.fresence.model.PendingWrite
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.stickerSize
import app.fresence.ui.model.StickerUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_draw_on
import app.fresence.uikit.Symbol
import fresence.content.v1.Sticker
import org.jetbrains.compose.resources.stringResource

private const val DRAWING_ROOM_BYTES = 512

// from and tilt: where the sticker viewer shows the sticker, in root px and degrees.
class Continued(val by: String, val sticker: Sticker, val from: Rect, val tilt: Float)

class StickBack(val taken: Boolean, val offered: (StickerUi) -> Boolean, val onOpen: (note: StickerUi, from: Rect, tilt: Float) -> Unit)

class FrontActions(val stickBack: StickBack? = null, val refused: @Composable (PendingWrite) -> Unit = {}) {
    internal fun on(note: StickerUi): Boolean = note.refused != null || stickBack?.offered(note) == true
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
