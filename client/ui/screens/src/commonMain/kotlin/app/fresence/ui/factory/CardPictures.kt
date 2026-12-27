package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fresence.model.scene.CustomCard
import fresence.content.v1.SceneDrawing

/** Draws whole cards for the Factory. The editor implements it, since it already depends on this package. */
interface CardPictures {
    @Composable
    fun Card(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier, live: Boolean)

    object None : CardPictures {
        @Composable
        override fun Card(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier, live: Boolean) = Unit
    }
}
