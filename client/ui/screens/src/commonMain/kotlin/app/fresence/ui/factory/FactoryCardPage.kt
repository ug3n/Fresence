package app.fresence.ui.factory

import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import fresence.content.v1.SceneDrawing

private const val MADE_SHOWN = 3

/** A finished card of the user with what its own tiles show. */
data class MadeCard(val card: CustomCard, val drawings: Map<String, SceneDrawing>)

sealed interface CardStage {
    data object Started : CardStage

    data object Reading : CardStage

    data class Drawing(val done: Int) : CardStage

    data class Silent(val agent: String, val minutes: Int) : CardStage
}

/** What the calls of the agent that works on a card tell; `minutes` is 0 before the first full one and where the start is not known. */
data class CardWork(val stage: CardStage, val minutes: Int = 0, val tiles: List<WorkTile> = emptyList())

private fun cardWork(card: String, line: FactoryLine, world: FactoryWorld, tiles: List<WorkTile>): CardWork? {
    val own = world.own
    val run = (own?.run as? TileRun.Drawing)?.takeIf { it.tile == card && line is FactoryLine.Drawing }
    val drawn = CardStage.Drawing(tiles.size).takeIf { tiles.isNotEmpty() }
    if (own == null || run == null) return drawn?.takeIf { line == FactoryLine.Working }?.let { CardWork(it, tiles = tiles) }
    val stage = when {
        own.silent > 0 -> CardStage.Silent(run.agent, own.silent)
        drawn != null -> drawn
        run.calledAt != null -> CardStage.Reading
        else -> CardStage.Started
    }
    return CardWork(stage, own.minutes, tiles)
}

/** What a card is called where its name may still be missing. */
internal val CustomCard.title: String get() = name.ifEmpty { theme }

/** The finished cards whose tiles the page of `card` shows: itself once laid out, else a few to show what comes out. */
internal fun cardsShown(card: String, all: List<CustomCard>): List<String> {
    val made = all.filter { it.layout != null }.map { it.id }
    return if (card in made) listOf(card) else made.take(MADE_SHOWN)
}

/** While a correction is being sent the account may still hold an older one, which says nothing about it. */
private fun donePage(card: CustomCard, world: FactoryWorld, drawing: FactoryDrawing, choices: FactoryChoices, unsent: FactoryLine): FactoryPage.CardDone {
    val sent = choices.sent
    val held = card.wish?.takeIf { sent == null || it.text == sent }
    val line = wishLine(card.id, held, world, choices) ?: unsent.takeIf { sent != null }
    return FactoryPage.CardDone(
        card = card,
        drawings = drawing.cards[card.id].orEmpty() + drawing.held,
        wish = line?.let { FirstWish(sent ?: card.wish?.text.orEmpty(), it, cardWork(card.id, it, world, drawing.work)) },
        working = card.wish is TileWishView.Working,
        button = if (line is FactoryLine.Drawing) {
            FactoryButton.STOP
        } else if (sent != null) {
            buttonFor(held).takeUnless { it == FactoryButton.PLACE } ?: FactoryButton.TAKE_BACK
        } else {
            buttonFor(card.wish)
        },
        needsAgent = world.handsOut,
        throwing = card.title.takeIf { choices.throwing },
        drawers = world.drawers(choices),
    )
}

internal fun cardPage(id: String, world: FactoryWorld, drawing: FactoryDrawing, choices: FactoryChoices): FactoryPage {
    val card = world.cards.firstOrNull { it.id == id }
    val drawers = world.drawers(choices)
    val unsent = if (drawers == null) FactoryLine.Waiting else FactoryLine.Unclaimed
    if (card?.layout != null) return donePage(card, world, drawing, choices, unsent)
    val asked = card?.wish?.text ?: choices.sent
    return FactoryPage.CardAsk(
        makeup = card?.makeup ?: choices.makeup,
        away = world.view.agent?.here == TileAgentStatus.AWAY && drawers == null,
        wish = asked?.let {
            val line = wishLine(id, card?.wish, world, choices) ?: unsent
            FirstWish(it, line, cardWork(id, line, world, drawing.work))
        },
        needsAgent = world.handsOut,
        made = cardsShown(id, world.cards).mapNotNull { made -> world.cards.firstOrNull { it.id == made } }
            .map { MadeCard(it, drawing.cards[it.id].orEmpty()) },
        drawers = drawers,
    )
}
