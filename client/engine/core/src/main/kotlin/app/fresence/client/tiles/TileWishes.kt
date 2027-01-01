package app.fresence.client.tiles

import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.heldVersions
import app.fresence.model.scene.TileWishView
import fresence.content.v1.CardPlan
import fresence.content.v1.TileWish
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishQuestion
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private val MAKING_FOR = 10.minutes
private val IMPROVING_FOR = 5.minutes
private const val TRIES = 3

internal enum class WishStage {
    WAITING,
    MAKING,

    /** A version is there and the agent may still replace it. */
    IMPROVING,

    /** The agent came back [TRIES] times without a version that starts. */
    FAILED,

    /** A plan waits for the person. */
    PLANNED,

    /** Questions wait for the person. */
    ASKED,
    MADE,
}

internal fun TileWish.heldUntil(): Instant? = taken_at?.toKotlinInstant()?.plus(if (version > 0) IMPROVING_FOR else MAKING_FOR)

internal fun TileWish.stage(now: Instant): WishStage {
    val held = heldUntil()?.let { it > now } == true
    return when {
        version > 0 -> if (held) WishStage.IMPROVING else WishStage.MADE
        waits_since != null -> if (plan != null) WishStage.PLANNED else WishStage.ASKED
        held -> WishStage.MAKING
        given_up >= TRIES -> WishStage.FAILED
        else -> WishStage.WAITING
    }
}

internal fun TileWish.madeAs(version: Int, now: Instant) = copy(version = version, taken_at = now.toJavaInstant(), problem = "", given_up = 0)

/** A version that is there stays good whatever the agent tries after it. */
internal fun TileWish.brokenBy(problem: String, now: Instant) = copy(problem = if (version > 0) "" else problem, taken_at = now.toJavaInstant())

internal fun TileWish.held(id: String, now: Instant) = TileWishHeld(
    id,
    text,
    problem,
    card.model(),
    open_ != null,
    remakes?.let { RemadeTile(it, it.lookSample(now)) },
    waits = waits_since != null,
    asked = asked,
    answers = answers,
    unread = taken_at == null && waits_since == null && (answers.isNotEmpty() || plan?.accepted_at != null),
)

/** The id the request typed under `asked` stands at now: a change moved it to its card. */
internal fun AccountContent.wishId(asked: String): String =
    if (asked in tile_wishes) asked else tile_wishes.entries.firstOrNull { it.value.asked_as == asked }?.key ?: asked

internal fun AccountContent.withWish(tile: String, wish: TileWish) = copy(tile_wishes = tile_wishes + (tile to wish))

internal fun TileWish.askingWith(questions: List<WishQuestion>, now: Instant) =
    copy(asked = questions, waits_since = now.toJavaInstant(), given_up = TRIES, taken_at = null, problem = "")

internal fun TileWish.answeredWith(given: Map<String, WishAnswer>) = copy(answers = given, waits_since = null, given_up = 0, taken_at = null)

/** `given_up` keeps away the agent of an app that does not know `waits_since`. */
internal fun TileWish.waitingWith(plan: CardPlan, now: Instant) =
    copy(plan = plan, waits_since = now.toJavaInstant(), given_up = TRIES, taken_at = null, problem = "")

internal fun TileWish.drawnAs(struck: Set<String>, words: String, now: Instant): TileWish {
    val held = plan ?: return this
    val cells = held.cells.map { it.copy(struck = it.id in struck) }
    return copy(plan = held.copy(cells = cells, words = words, accepted_at = now.toJavaInstant()), waits_since = null, given_up = 0)
}

/** The wish a program from the agent is for; one typed over a made tile and not taken yet is still to be done. */
internal fun TileWish.view(now: Instant): TileWishView? = when (stage(now)) {
    WishStage.WAITING -> TileWishView.Waiting(text, checkNotNull(made_at).toKotlinInstant())
    WishStage.MAKING -> TileWishView.Working(text)
    WishStage.IMPROVING -> TileWishView.Improving(text)
    WishStage.FAILED -> TileWishView.Failed(text)
    WishStage.PLANNED -> TileWishView.Planned(text, checkNotNull(waits_since).toKotlinInstant(), checkNotNull(plan))
    WishStage.ASKED -> TileWishView.Asked(text, checkNotNull(waits_since).toKotlinInstant(), asked)
    WishStage.MADE -> null
}

/** `running` are the ids a live run holds: their wishes stay in work however old the last version is. */
internal fun AccountContent.wishInWork(tile: String, now: Instant, running: Set<String>): TileWish? {
    val wish = tile_wishes[tile] ?: return null
    return when (wish.stage(now)) {
        WishStage.MADE -> wish.takeIf { tile in running }
        WishStage.WAITING -> wish.takeIf { if (it.card.model() == null) heldVersions(tile).isEmpty() else saved_cards[tile]?.made_at != it.made_at }
        WishStage.MAKING, WishStage.IMPROVING, WishStage.FAILED, WishStage.PLANNED, WishStage.ASKED -> wish
    }
}

/** The agent that took `tiles` asks for the next thing: a made version is final, a refused program is handed out again. */
internal fun AccountContent.settled(tiles: Collection<String>) = changeWishes(tiles) { wish ->
    when {
        wish.version > 0 -> null
        wish.taken_at != null && wish.problem.isNotEmpty() -> wish.copy(taken_at = null, given_up = wish.given_up + 1)
        else -> wish
    }
}

internal fun AccountContent.givenBack(tiles: Collection<String>) = changeWishes(tiles) { wish -> if (wish.version > 0) null else wish.copy(taken_at = null) }

internal fun AccountContent.withoutMade(now: Instant, running: Set<String>) =
    changeWishes(tile_wishes.keys - running) { wish -> wish.takeIf { it.stage(now) != WishStage.MADE } }

private fun AccountContent.changeWishes(tiles: Collection<String>, change: (TileWish) -> TileWish?): AccountContent {
    val kept = tile_wishes.mapNotNull { (tile, wish) -> (if (tile in tiles) change(wish) else wish)?.let { tile to it } }.toMap()
    return if (kept == tile_wishes) this else copy(tile_wishes = kept)
}

/** The questions an agent puts to the person about one request, a tile or a card, and the answers to them. */
class QuestionBench internal constructor(
    private val bench: TileBench,
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val edit: suspend ((AccountContent) -> AccountContent) -> Unit,
) {
    /** The request `id` stands at now, null when there is none. */
    fun wish(id: String): TileWish? = content.value?.let { it.tile_wishes[it.wishId(id)] }

    /** Nothing is made for `id` while this is true. */
    fun waits(id: String): Boolean = wish(id)?.let { it.waits_since != null && it.plan == null } == true

    /** Puts the questions at the request and holds it from every agent; false when it is not asked any more. */
    suspend fun ask(id: String, questions: List<WishQuestion>, session: String? = null, taken: TileTaken? = null): Boolean {
        val wish = bench.wishInWork(id) ?: return false
        if (!bench.stillAsked(id, session, taken)) return false
        bench.worked(id, session, wish, answered = false)
        var kept = false
        edit { held ->
            val asked = held.tile_wishes[id]?.takeIf { it.made_at == wish.made_at } ?: return@edit held
            kept = true
            held.withWish(id, asked.askingWith(questions, env.clock.now()))
        }
        return kept
    }

    /**
     * Stores the answers, by question id, and the request waits for an agent again. False, with nothing stored, when it
     * does not wait for answers any more or one of its questions has none.
     */
    suspend fun answer(id: String, answers: Map<String, WishAnswer>): Boolean {
        var stored = false
        edit { held ->
            val at = held.wishId(id)
            val wish = held.tile_wishes[at]?.takeIf { it.waits_since != null && it.plan == null }
            val given = wish?.fitting(answers)
            stored = given != null
            if (wish == null || given == null) held else held.withWish(at, wish.answeredWith(given))
        }
        return stored
    }

    /** Returns once the request does not wait for the person: answered, or gone. */
    suspend fun awaitAnswers(id: String) {
        content.first { it?.tile_wishes?.get(id)?.waits_since == null }
    }

    /** The agent that asked goes on with the answers, so the request is held for it again. */
    suspend fun resume(id: String, session: String?) {
        val wish = bench.wishInWork(id) ?: return
        if (!bench.stillAsked(id, session, null)) return
        bench.worked(id, session, wish, answered = false)
        edit { held ->
            val asked = held.tile_wishes[id]?.takeIf { it.made_at == wish.made_at } ?: return@edit held
            held.withWish(id, asked.copy(taken_at = env.clock.now().toJavaInstant()))
        }
    }
}

private fun TileWish.fitting(answers: Map<String, WishAnswer>): Map<String, WishAnswer>? {
    val given = asked.mapNotNull { question ->
        val answer = answers[question.id] ?: return@mapNotNull null
        val words = answer.words?.trim()
        val fits = when {
            words != null -> words.isNotEmpty()
            answer.option != null -> question.options.any { it.id == answer.option }
            else -> answer.decide == true
        }
        (question.id to if (words == null) answer else WishAnswer(words = words)).takeIf { fits }
    }.toMap()
    return given.takeIf { it.size == asked.size }
}
