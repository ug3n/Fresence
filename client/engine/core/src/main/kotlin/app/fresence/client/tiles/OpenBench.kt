package app.fresence.client.tiles

import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.KeptCard
import app.fresence.model.freeCardName
import app.fresence.model.keeping
import app.fresence.model.keepingHandMade
import app.fresence.model.savedAs
import app.fresence.model.scene.CardMakeup
import app.fresence.protocol.SAVED_CARDS_MAX
import fresence.content.v1.Layout
import fresence.content.v1.OpenAsk
import fresence.content.v1.TileWish
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import fresence.content.v1.CardMakeup as WireMakeup

enum class RequestKind { TILE, CARD, CHANGE }

sealed interface KindNamed {
    /** `wish` stands under the id the agent works with from now on. */
    data class Named(val wish: TileWishHeld) : KindNamed

    data class Refused(val reason: String, val takenBack: Boolean = false) : KindNamed
}

/** Requests typed with no kind, until the agent names what each of them is for. */
class OpenBench internal constructor(
    private val bench: TileBench,
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val edit: suspend ((AccountContent) -> AccountContent) -> Unit,
) {
    /**
     * `over` is the card on show the request is typed over, kept as a set named `keepAs` when a change of it is asked and it is of
     * no set. `remakes` is the id of the built-in tile of `over` the request is about.
     */
    suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant? = null, remakes: String? = null) {
        val wish = TileWish(
            text = text,
            made_at = (madeAt ?: env.clock.now()).toJavaInstant(),
            open_ = OpenAsk(over = over, makeup = makeup.wire(), keep_as = keepAs),
            remakes = remakes?.let { id -> (over?.row.orEmpty() + over?.detail.orEmpty()).firstOrNull { it.id == id } },
        )
        edit { with(bench) { it.withoutDone() }.withWish(request, wish) }
    }

    /** Turns the request into one of its kind, once. A change moves to the id of the set it is for. */
    suspend fun name(request: String, kind: RequestKind, session: String?, taken: TileTaken? = null): KindNamed {
        if (!bench.stillAsked(request, session, taken)) return takenBack()
        val held = content.value ?: return KindNamed.Refused("no account is signed in on this device")
        val asked = held.tile_wishes[held.wishId(request)] ?: return KindNamed.Refused("there is no request $request")
        if (asked.open_ == null) return KindNamed.Refused("the kind of $request is named already")
        val keptId = bench.cards.newCardId()
        var turned: Turned? = null
        var done = false
        try {
            edit { account ->
                turned = null
                val wish = account.tile_wishes[request]?.takeIf { it.made_at == asked.made_at && it.open_ != null } ?: return@edit account
                account.turned(request, wish, kind, keptId, env.clock.now()).also {
                    turned = it
                    // Before the edit is seen, or the run that waits on its wish would find it held by nobody.
                    bench.hold(listOf(it.id), session)
                }.content
            }
            done = true
        } catch (e: ClientError.Limit) {
            return KindNamed.Refused("the account refuses it: ${e.message}")
        } catch (e: NotNamed) {
            return KindNamed.Refused(e.reason)
        } finally {
            if (!done) turned?.id?.takeIf { it != request }?.let(bench::letGo)
        }
        val named = turned ?: return takenBack()
        bench.moved(request, named.id, session, named.wish)
        return KindNamed.Named(named.wish.held(named.id, env.clock.now()))
    }

    private fun takenBack() = KindNamed.Refused("the request was taken back", takenBack = true)
}

private class NotNamed(val reason: String) : Exception(reason)

private class Turned(val content: AccountContent, val id: String, val wish: TileWish)

private fun AccountContent.turned(request: String, wish: TileWish, kind: RequestKind, keptId: String, now: Instant): Turned {
    val open = checkNotNull(wish.open_)
    val named = wish.copy(open_ = null, taken_at = now.toJavaInstant(), problem = "", given_up = 0)
    return when (kind) {
        RequestKind.TILE -> put(request, named)

        RequestKind.CARD -> {
            if (saved_cards.size >= SAVED_CARDS_MAX) throw cardsFull()
            put(request, named.copy(card = open.makeup.orMix(), remakes = null))
        }

        RequestKind.CHANGE -> {
            val over = open.over?.takeIf { it.row.isNotEmpty() || it.detail.isNotEmpty() } ?: throw NotNamed("$request was typed over no card to change")
            val known = savedAs(over)
            val card = known ?: keptId
            val kept = if (known == null) keeping(KeptCard(keptId, freeCardName(open.keep_as)), over, now) else this
            if (kept.keepingHandMade(card, "$keptId-old", now).saved_cards.size > SAVED_CARDS_MAX) throw cardsFull()
            if (tile_wishes[card]?.stage(now) in listOf(WishStage.WAITING, WishStage.MAKING)) {
                throw NotNamed("another request for card $card is not done yet, and this one would replace it. It waits until that one is stored")
            }
            val makeup = kept.saved_cards.getValue(card).makeup.takeIf { it.model() != null } ?: open.makeup.orMix()
            kept.copy(tile_wishes = kept.tile_wishes - request).put(card, named.copy(card = makeup, asked_as = request, remakes = null))
        }
    }
}

private fun AccountContent.put(id: String, wish: TileWish) = Turned(withWish(id, wish), id, wish)

private fun WireMakeup.orMix() = takeIf { it.model() != null } ?: WireMakeup.CARD_MAKEUP_MIX
