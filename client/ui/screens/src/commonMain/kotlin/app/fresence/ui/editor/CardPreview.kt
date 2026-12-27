package app.fresence.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.model.PersonCardView
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.Packs
import app.fresence.ui.factory.CardExample
import app.fresence.ui.factory.CardPictures
import app.fresence.uikit.now
import fresence.content.v1.SceneDrawing

/** A whole card with the readings of the preview: the row, the divider, the grid that opens. */
@Composable
fun CardPreview(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier = Modifier, live: Boolean = true) {
    val layout = card.layout ?: return
    val now = now()
    val view = remember(layout, drawings, now) {
        val samples = drawings.entries.fold(sampleElements(now)) { samples, (tile, drawing) ->
            val dated = drawing.copy(observed_at = drawing.observed_at ?: now.toWire())
            sceneElement(tile, listOf(dated))?.let { samples.withElement(it, now) } ?: samples
        }
        previewCard(layout, OwnReadings(), samples, now).card
    }
    CardGrids(view, modifier, live)
}

@Composable
internal fun CardGrids(view: PersonCardView, modifier: Modifier = Modifier, live: Boolean = true) {
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        CardGrid(view.row, GridKind.ROW, null, null, live = live, warmUp = false)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        CardGrid(view.detail, GridKind.DETAIL, null, null, live = live, warmUp = false)
    }
}

object EditorCardPictures : CardPictures {
    @Composable
    override fun Card(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier, live: Boolean) = CardPreview(card, drawings, modifier, live)

    override val builtins: List<CardExample> = Packs.map { pack -> CardExample(pack.name) { CardGrids(pack.preview(emptyList()).card, live = false) } }
}
