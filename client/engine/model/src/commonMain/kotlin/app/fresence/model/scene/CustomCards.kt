package app.fresence.model.scene

import fresence.content.v1.CardPlan
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Instant

/** The tiles a card from the agent is put together from: built-in and custom ones, or custom ones only. */
enum class CardMakeup { MIX, OWN }

/** One of the user's own sets, or a request for one. */
data class CustomCard(
    val id: String,
    val name: String,
    /** Null until the agent has laid the card out. */
    val layout: Layout?,
    /** Null for a card the user laid out. */
    val makeup: CardMakeup?,
    val madeAt: Instant?,
    val wish: TileWishView?,
    /** What it was asked for, kept through corrections. */
    val theme: String = "",
    /** Throwing it away loses more than the last drawing. */
    val usedOrCorrected: Boolean = false,
    /** The id a request of [CustomTiles.ask] had before the agent named it a change of this card. */
    val askedAs: String? = null,
)

/** A custom tile the agent has put for a card that is not stored yet. */
data class WorkTile(val id: String, val size: TileSize, val drawing: SceneDrawing)

/** The whole cards of the user. A request for one is taken back by [CustomTiles.stopAsking] and drawn by [TileAgentHost.start] under its id. */
interface CustomCards {
    /** Newest first, before them those with no layout yet. */
    val cards: StateFlow<List<CustomCard>>

    fun newCustomCard(): String

    /** Asks for a new card on a theme, or for a change of one that is there, whose makeup stays. */
    suspend fun askForCard(card: String, text: String, makeup: CardMakeup, madeAt: Instant? = null)

    /** The custom tiles of the card by tile id, drawn on this device from the programs the card holds. */
    fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>>

    /** In the order they were put; they live in the process the agent talks to, so another device has none. */
    fun cardInWork(card: String): Flow<List<WorkTile>> = flowOf(emptyList())

    /** "Draw" on a plan that waits: `struck` are ids of its cells, `words` is what was added to it. */
    suspend fun drawPlan(card: String, struck: Set<String>, words: String) = Unit

    /** The main tile of `plan`, drawn on this device from the program the plan holds; null for a built-in one. */
    suspend fun planDrawing(plan: CardPlan): SceneDrawing? = null

    suspend fun renameCard(card: String, name: String)

    suspend fun removeCard(card: String)

    object None : CustomCards {
        override val cards: StateFlow<List<CustomCard>> = MutableStateFlow(emptyList())
        override fun newCustomCard(): String = ""
        override suspend fun askForCard(card: String, text: String, makeup: CardMakeup, madeAt: Instant?) = Unit
        override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> = flowOf(emptyMap())
        override suspend fun renameCard(card: String, name: String) = Unit
        override suspend fun removeCard(card: String) = Unit
    }
}
