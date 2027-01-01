package app.fresence.ui.factory

import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import fresence.content.v1.CardPlan
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishQuestion
import kotlin.time.Instant

/** What the middle of the card editor shows. */
sealed interface AskMiddle {
    data object Own : AskMiddle

    data class InWork(val request: AskRequest) : AskMiddle

    data class Planned(val request: AskRequest, val plan: CardPlan) : AskMiddle

    /** The agent waits for the answers to its questions. */
    data class Asked(val request: AskRequest, val questions: List<WishQuestion>) : AskMiddle

    /** A drawn card waits for an answer; a drawn tile waits in the gallery and needs none. */
    data class Finished(val result: AskResult.Card) : AskMiddle

    /** A set the user opened to look at or to change. */
    data class Opened(val result: AskResult.Card) : AskMiddle
}

/** The request in hand, which the gallery does not repeat. */
val AskMiddle.atWork: AskRequest? get() = when (this) {
    is AskMiddle.InWork -> request
    is AskMiddle.Asked -> request
    AskMiddle.Own, is AskMiddle.Planned, is AskMiddle.Finished, is AskMiddle.Opened -> null
}

/** The request the ask field shows in place of the words being typed. */
internal val AskMiddle.inField: AskRequest? get() = (this as? AskMiddle.InWork)?.request

/** What stands at one question: the pick among its options, or the words typed in the field. A pick holds the words for when it is taken back. */
data class QuestionReply(val picked: WishAnswer? = null, private val words: String = "") {
    val typed: String get() = if (picked == null) words else ""
    val answer: WishAnswer? get() = picked ?: words.trim().takeIf { it.isNotEmpty() }?.let { WishAnswer(words = it) }

    fun pressed(answer: WishAnswer) = copy(picked = answer.takeIf { it != picked })
}

/** The questions are gone through one at a time, `at` is the one on show. */
data class Answering(private val questions: List<WishQuestion>, val at: Int = 0, private val replies: Map<String, QuestionReply> = emptyMap()) {
    val question: WishQuestion? get() = questions.getOrNull(at)
    val reply: QuestionReply get() = replies[question?.id] ?: QuestionReply()
    val isAnswered: Boolean get() = question == null || reply.answer != null
    val isLast: Boolean get() = at >= questions.lastIndex
    val given: Map<String, WishAnswer>
        get() = replies.mapNotNull { (id, reply) -> reply.answer?.let { id to it } }.toMap()

    fun replied(reply: QuestionReply) = question?.let { copy(replies = replies + (it.id to reply)) } ?: this
    fun next() = copy(at = at + 1)
    fun previous() = copy(at = (at - 1).coerceAtLeast(0))
}

/** A request the agent runs comes first, then the newest of results not answered, plans and questions, then the newest request that waits. */
fun askMiddle(view: CustomTilesView, cards: List<CustomCard>, run: TileRun?, answered: Set<String>, since: Instant, opened: String? = null): AskMiddle {
    val drawing = run as? TileRun.Drawing
    val requests = requests(view, cards, run)
    requests.firstOrNull { it.drawing != null }?.let { return it.middle() }
    cards.firstOrNull { it.id == opened && it.layout != null }?.let {
        return AskMiddle.Opened(AskResult.Card(it, it.madeAt ?: Instant.DISTANT_PAST))
    }
    val finished = drawn(cards)
        .filter { it.card.wish.isOver(it.id, drawing) && it.madeAt >= since && it.key !in answered }
        .maxByOrNull { it.madeAt }
    val held = requests.newestHeld()
    if (finished != null && (held == null || finished.madeAt >= held.second)) return AskMiddle.Finished(finished)
    return (held?.first ?: requests.firstOrNull())?.middle() ?: AskMiddle.Own
}

/** For a screen that cannot answer a result: one picked there would never leave and would hide every request under it. */
fun askPending(view: CustomTilesView, cards: List<CustomCard>, run: TileRun?): AskMiddle {
    val requests = requests(view, cards, run)
    return (requests.newestHeld()?.first ?: requests.firstOrNull())?.middle() ?: AskMiddle.Own
}

private fun List<AskRequest>.newestHeld(): Pair<AskRequest, Instant>? =
    mapNotNull { request -> request.wish.heldSince()?.let { request to it } }.maxByOrNull { it.second }

/** Null while the request waits for nothing from the person. */
private fun TileWishView.heldSince(): Instant? = when (this) {
    is TileWishView.Planned -> since
    is TileWishView.Asked -> since
    is TileWishView.Waiting, is TileWishView.Working, is TileWishView.Improving, is TileWishView.Failed -> null
}

private fun AskRequest.middle(): AskMiddle = when (wish) {
    is TileWishView.Planned -> AskMiddle.Planned(this, wish.plan)
    is TileWishView.Asked -> AskMiddle.Asked(this, wish.questions)
    is TileWishView.Waiting, is TileWishView.Working, is TileWishView.Improving, is TileWishView.Failed -> AskMiddle.InWork(this)
}

internal fun drawn(cards: List<CustomCard>): List<AskResult.Card> =
    cards.mapNotNull { card -> card.madeAt?.takeIf { card.layout != null && card.makeup != null }?.let { AskResult.Card(card, it) } }

internal fun TileWishView?.isOver(id: String, drawing: TileRun.Drawing?) = this == null || this is TileWishView.Improving && drawing?.tile != id

/** Newest first as far as the account tells the time. */
private fun requests(view: CustomTilesView, cards: List<CustomCard>, run: TileRun?): List<AskRequest> {
    val drawing = run as? TileRun.Drawing
    fun request(id: String, kind: AskKind, wish: TileWishView?) = wish?.takeUnless { it.isOver(id, drawing) }?.let {
        AskRequest(id, kind, it, drawing?.takeIf { run -> run.tile == id }, (run as? TileRun.Failed)?.takeIf { run -> run.tile == id })
    }
    val asked = cards.mapNotNull { card -> request(card.id, AskKind.CARD, card.wish)?.let { it to card.madeAt } } +
        (view.tiles.map { Triple(it.id, AskKind.TILE, it.wish) } + view.unnamed.map { Triple(it.id, AskKind.OPEN, it.wish) })
            .mapNotNull { (id, kind, wish) -> request(id, kind, wish)?.let { it to (wish as? TileWishView.Waiting)?.since } }
    return asked.sortedByDescending { it.second ?: Instant.DISTANT_PAST }.map { it.first }
}
