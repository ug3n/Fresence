package app.fresence.client.tiles

import app.fresence.model.AccountContent
import app.fresence.model.scene.TileWishView
import app.fresence.model.tileVersions
import fresence.content.v1.CardPlan
import fresence.content.v1.TileWish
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
    MADE,
}

internal fun TileWish.heldUntil(): Instant? = taken_at?.toKotlinInstant()?.plus(if (version > 0) IMPROVING_FOR else MAKING_FOR)

internal fun TileWish.stage(now: Instant): WishStage {
    val held = heldUntil()?.let { it > now } == true
    return when {
        version > 0 -> if (held) WishStage.IMPROVING else WishStage.MADE
        waits_since != null && plan != null -> WishStage.PLANNED
        held -> WishStage.MAKING
        given_up >= TRIES -> WishStage.FAILED
        else -> WishStage.WAITING
    }
}

internal fun TileWish.madeAs(version: Int, now: Instant) = copy(version = version, taken_at = now.toJavaInstant(), problem = "", given_up = 0)

/** A version that is there stays good whatever the agent tries after it. */
internal fun TileWish.brokenBy(problem: String, now: Instant) = copy(problem = if (version > 0) "" else problem, taken_at = now.toJavaInstant())

internal fun TileWish.held(id: String, now: Instant) =
    TileWishHeld(id, text, problem, card.model(), open_ != null, remakes?.let { RemadeTile(it, it.lookSample(now)) }, waits = waits_since != null)

/** The id the request typed under `asked` stands at now: a change moved it to its card. */
internal fun AccountContent.wishId(asked: String): String =
    if (asked in tile_wishes) asked else tile_wishes.entries.firstOrNull { it.value.asked_as == asked }?.key ?: asked

internal fun AccountContent.withWish(tile: String, wish: TileWish) = copy(tile_wishes = tile_wishes + (tile to wish))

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
    WishStage.MADE -> null
}

/** `running` are the ids a live run holds: their wishes stay in work however old the last version is. */
internal fun AccountContent.wishInWork(tile: String, now: Instant, running: Set<String>): TileWish? {
    val wish = tile_wishes[tile] ?: return null
    return when (wish.stage(now)) {
        WishStage.MADE -> wish.takeIf { tile in running }
        WishStage.WAITING -> wish.takeIf { if (it.card.model() == null) tileVersions(tile).isEmpty() else saved_cards[tile]?.made_at != it.made_at }
        WishStage.MAKING, WishStage.IMPROVING, WishStage.FAILED, WishStage.PLANNED -> wish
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
