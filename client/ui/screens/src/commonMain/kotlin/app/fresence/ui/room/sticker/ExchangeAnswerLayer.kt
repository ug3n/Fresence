package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.model.StickerId
import app.fresence.ui.model.StickerUi
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.exchange_shoot
import app.fresence.ui.resources.exchange_your_photo_opens
import org.jetbrains.compose.resources.stringResource

private const val QUIET = 0.7f
private const val JUST_ABOVE = 0.5f

class PhotoAnswer internal constructor(
    internal val camera: StillCamera,
    internal val files: ShotFiles,
    internal val noCamera: () -> Unit = {},
    internal val send: suspend (note: StickerId, file: String) -> Boolean,
)

@Stable
internal class OpenAnswer {
    var asked by mutableStateOf<StickerUi?>(null)
        private set

    fun open(note: StickerUi, actions: FrontActions) {
        if (asked == null && actions.answersHere(note)) asked = note
    }

    fun close() {
        asked = null
    }

    // The flying shot is the friend's photo until it lands, so the pile keeps the exchange as it was at the tap.
    fun beneath(stickers: List<StickerUi>): List<StickerUi> {
        val open = asked ?: return stickers
        return stickers.map { if (it.sticker.id == open.sticker.id) it.copy(exchange = open.exchange) else it }
    }
}

@Composable
internal fun BoxScope.ExchangeAnswerLayer(answer: OpenAnswer, means: PhotoAnswer?, pile: StickerPile, stickers: List<StickerUi>) {
    val asked = answer.asked ?: return
    if (means == null) return
    val id = asked.sticker.id
    key(id) {
        val note = pile.note(id, tilt = 0f)
        ExchangeAnswerOverlay(
            asked,
            shown = stickers.find { it.sticker.id == id },
            pose = { pile.pose(note) },
            means.camera,
            means.files,
            noCamera = means.noCamera,
            send = { file -> means.send(StickerId(id), file) },
            onClose = answer::close,
            Modifier.zIndex(pile.layerOver(note)),
        )
    }
}

// Another sticker brought to front while the shot is in flight covers it together with its note.
private fun StickerPile.layerOver(note: PileNote): Float {
    val top = isFront(note.id)
    return if (top || note.free) Float.MAX_VALUE else layer(note, shown.indexOf(note.id), top = false) + JUST_ABOVE
}

@Composable
internal fun Modifier.noteTap(pile: StickerPile, note: PileNote, sticker: StickerUi, answer: OpenAnswer, actions: FrontActions): Modifier {
    val shoot = stringResource(Res.string.exchange_shoot)
    val front = pile.isFront(note.id)
    return semantics {
        if (!front) {
            onClick { true.also { pile.toFront(note) } }
        } else if (actions.answersHere(sticker)) {
            onClick(shoot) { true.also { answer.open(sticker, actions) } }
        }
    }
}

@Composable
internal fun YourPhotoOpensBothLine() {
    Text(
        stringResource(Res.string.exchange_your_photo_opens),
        Modifier.padding(horizontal = 16.dp),
        OnVeil.copy(alpha = QUIET),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyMedium,
    )
}
