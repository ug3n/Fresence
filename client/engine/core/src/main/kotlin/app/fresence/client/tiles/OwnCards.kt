package app.fresence.client.tiles

import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.withCardRenamed
import app.fresence.model.withoutSavedCard
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.toKotlinInstant

/** The whole cards as the screens see them, over the bench and the account. */
internal class OwnCards(
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val bench: CardBench,
    private val editAccount: suspend ((AccountContent) -> AccountContent) -> Unit,
    private val engine: CoroutineDispatcher = TileRunner.engineThread,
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
        val saved = content.saved_cards.map { (id, card) -> card.view(id, content.tile_wishes[id]?.view(now)) }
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

    override suspend fun askForCard(card: String, text: String, makeup: CardMakeup) = bench.ask(card, text, makeup)

    override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> =
        content.map { it?.saved_cards?.get(card) }.distinctUntilChanged().map { it?.let { saved -> draw(saved) }.orEmpty() }

    private suspend fun draw(card: SavedCard): Map<String, SceneDrawing> {
        val places = card.layout?.let { it.row + it.detail }.orEmpty()
        val now = env.clock.now()
        return places.mapNotNull { widget ->
            val tile = widget.scene?.ref?.element?.takeIf { it.startsWith(TILE_PREFIX) }?.removePrefix(TILE_PREFIX) ?: return@mapNotNull null
            val program = card.tiles[tile] ?: return@mapNotNull null
            val size = TileSize(widget.place?.cols ?: 1, widget.place?.rows ?: 1)
            val input = TileInput(
                cols = size.cols,
                rows = size.rows,
                now = now.toEpochMilliseconds(),
                knobs = program.knobs.toJson(),
                living = program.living,
                tone = program.tone,
            )
            val scene = (TileRunner(tile, program.code, program.source, engine).render(input) as? TileResult.Ok)?.value
            scene?.let { tile to SceneDrawing(tile = tile, scene = it, observed_at = wireOf(now), cols = size.cols, rows = size.rows) }
        }.toMap()
    }

    override suspend fun renameCard(card: String, name: String) = editAccount { it.withCardRenamed(card, name) }

    override suspend fun removeCard(card: String) = editAccount { it.withoutSavedCard(card) }
}
