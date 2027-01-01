package app.fresence.ui.rooms.ask

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.scene.TileSpot
import app.fresence.model.PlaceSearch
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.KnobValue
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAsk
import app.fresence.model.tiles.TileAskType
import app.fresence.uikit.attempt
import fresence.content.v1.FieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class AskedTile(val tile: String, val act: String, val knob: KnobValue?, val ask: TileAsk, val spot: TileSpot) {
    var typed by mutableStateOf("")
        private set
    var picked: FieldValue? by mutableStateOf(null)
        private set
    var refusal: TileAnswered? by mutableStateOf(null)

    fun type(text: String) {
        typed = text
        refusal = null
    }

    fun pick(value: FieldValue) {
        picked = value
        refusal = null
    }

    fun entered(): FieldValue? = when (ask.type) {
        TileAskType.TEXT -> typed.takeIf { it.isNotBlank() }?.let { FieldValue(text = it) }
        TileAskType.NUMBER -> typed.trim().replace(',', '.').toDoubleOrNull()?.let { FieldValue(number = it) }
        else -> picked
    }
}

@Stable
internal class TileAsking(
    private val tiles: CustomTiles,
    val places: PlaceSearch?,
    val pickers: AskPickers?,
    private val scope: CoroutineScope,
    private val refused: (String, Throwable?) -> Unit,
) {
    var question: AskedTile? by mutableStateOf(null)
        private set

    private var sending: Job? = null

    fun ask(asked: AskedTile) {
        if (question == null) question = asked
    }

    fun cancel() {
        question = null
    }

    fun answer(asked: AskedTile, value: FieldValue) {
        if (question !== asked || sending?.isActive == true) return
        sending = scope.launch {
            var cause: Throwable? = null
            val answered = attempt { tiles.answerTileAsk(asked.tile, asked.act, value, asked.knob) }
                .getOrElse {
                    cause = it
                    TileAnswered.Unavailable
                }
            when (answered) {
                TileAnswered.Added -> if (question === asked) question = null

                TileAnswered.Empty -> Unit

                TileAnswered.TooLong, TileAnswered.Invalid, TileAnswered.Unavailable, is TileAnswered.Refused -> {
                    asked.refusal = answered
                    refused(asked.tile, cause)
                }
            }
        }
    }
}
