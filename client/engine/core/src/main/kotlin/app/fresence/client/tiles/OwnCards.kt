package app.fresence.client.tiles

import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.WorkTile
import app.fresence.model.storedTiles
import app.fresence.model.withCardRenamed
import app.fresence.model.withoutSavedCard
import fresence.content.v1.CardPlan
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

/** The whole cards as the screens see them, over the bench and the account. */
internal class OwnCards(
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val bench: CardBench,
    private val editAccount: suspend ((AccountContent) -> AccountContent) -> Unit,
) : CustomCards {
    @OptIn(ExperimentalCoroutinesApi::class)
    override val cards: StateFlow<List<CustomCard>> = content
        .transformLatest { content ->
            while (true) {
                emit(cards(content))
                val now = env.clock.now()
                val next = content?.tile_wishes?.values.orEmpty().mapNotNull { it.heldUntil() }.filter { it > now }.minOrNull() ?: break
                delay(next - now)
            }
        }
        .stateIn(env.scope, SharingStarted.Eagerly, emptyList())

    private fun cards(content: AccountContent?): List<CustomCard> {
        if (content == null) return emptyList()
        val now = env.clock.now()
        val asked = content.tile_wishes.filter { (id, wish) -> wish.card.model() != null && id !in content.saved_cards }.map { (id, wish) ->
            val madeAt = wish.made_at?.toKotlinInstant()
            CustomCard(id, "", null, wish.card.model(), madeAt, wish.view(now), theme = wish.text)
        }
        val saved = content.saved_cards.map { (id, card) ->
            val wish = content.tile_wishes[id]
            card.view(id, wish?.view(now)).copy(askedAs = wish?.asked_as?.ifEmpty { null })
        }
        return asked.sortedByDescending { it.madeAt } + saved.sortedByDescending { it.madeAt }
    }

    private fun SavedCard.view(id: String, wish: app.fresence.model.scene.TileWishView?) = CustomCard(
        id = id,
        name = name,
        layout = layout,
        makeup = makeup.model(),
        madeAt = made_at?.toKotlinInstant(),
        wish = wish,
        theme = theme,
        usedOrCorrected = used != null || corrected,
    )

    override fun newCustomCard(): String = bench.newCardId()

    override suspend fun askForCard(card: String, text: String, makeup: CardMakeup, madeAt: Instant?) = bench.ask(card, text, makeup, madeAt)

    override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> = content.map { it?.saved_cards?.get(card) }
        .distinctUntilChanged()
        .map { saved -> saved?.layout?.let { bench.drawings(it, saved.storedTiles.mapValues { (_, held) -> held.program() }) }.orEmpty() }

    override fun cardInWork(card: String): Flow<List<WorkTile>> = bench.inWork(card).map { tiles ->
        tiles.mapNotNull { (id, tile) ->
            val scene = tile.scene ?: return@mapNotNull null
            val size = tile.size
            WorkTile(id, size, SceneDrawing(tile = id, scene = scene, observed_at = wireOf(bench.now()), cols = size.cols, rows = size.rows))
        }
    }

    override suspend fun drawPlan(card: String, struck: Set<String>, words: String) = bench.draw(card, struck, words)

    override suspend fun planDrawing(plan: CardPlan): SceneDrawing? = bench.drawing(plan)

    override suspend fun renameCard(card: String, name: String) = editAccount { it.withCardRenamed(card, name) }

    override suspend fun removeCard(card: String) = editAccount { it.withoutSavedCard(card) }
}
