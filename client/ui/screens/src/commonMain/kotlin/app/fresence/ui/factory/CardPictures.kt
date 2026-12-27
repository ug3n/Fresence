package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fresence.model.scene.CustomCard
import fresence.content.v1.SceneDrawing
import org.jetbrains.compose.resources.StringResource

/** A built-in set shown as an example. */
class CardExample(val name: StringResource, val picture: @Composable () -> Unit)

/** Draws whole cards for the Factory. The editor implements it, since it already depends on this package. */
interface CardPictures {
    @Composable
    fun Card(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier, live: Boolean)

    /** The examples while the user has made no card. */
    val builtins: List<CardExample>

    object None : CardPictures {
        @Composable
        override fun Card(card: CustomCard, drawings: Map<String, SceneDrawing>, modifier: Modifier, live: Boolean) = Unit

        override val builtins: List<CardExample> = emptyList()
    }
}
