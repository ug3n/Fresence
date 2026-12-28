package app.fresence.ui.factory

import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.declaresTile

private const val SAVED_FIELDS = 11

/** A saved instance state has about half a megabyte for the whole app, and the clipboard can hold more than that. */
private const val KEPT_ANSWER_CHARS = 20_000

/** Why the last paste was not taken. */
sealed interface Refusal {
    /** The last refused answer, still to be sent back. */
    val standing: Answer?

    fun kept(): Refusal

    /** The app's own task came back in place of the answer. */
    data class Task(override val standing: Answer? = null) : Refusal {
        override fun kept(): Task = Task(standing?.kept())
    }

    /** `words` say what was wrong, for the chat. A paste with no tile program has a null `answer`: it may be anything private. */
    @ConsistentCopyVisibility
    data class Answer private constructor(val words: String, val answer: String?) : Refusal {
        override val standing: Answer get() = this

        override fun kept(): Answer = of(words, answer.orEmpty().take(KEPT_ANSWER_CHARS))

        companion object {
            fun of(words: String, pasted: String): Answer = Answer(words, pasted.takeIf(::declaresTile))
        }
    }
}

data class CardDraft(val id: String, val makeup: CardMakeup)

/** What is typed or sent out on the Factory's page of `tile`; it outlives the page and the process. */
data class FactoryDraft(
    val tile: String,
    val text: String,
    val handed: Boolean = false,
    val refusal: Refusal? = null,
    val card: CardDraft? = null,
    /** The text is a request the account has not answered yet. */
    val onTheWay: Boolean = false,
    /** The account knew the subject before its page was opened. */
    val recalled: Boolean = false,
    /** When the drawing the text is about was made, null with none. */
    val madeAt: Long? = null,
) {
    val subject: String get() = card?.id ?: tile
    val isEmpty: Boolean get() = text.isBlank() && !handed

    internal fun request(view: CustomTilesView, cards: List<CustomCard>): RequestState {
        val made = madeAt(subject, view, cards)
        val wish = wishOf(subject, view, cards)?.takeIf { it.text == text.trim().take(WISH_CHARS) }
        val changed = made != null && made != madeAt
        val answered = wish == null || wish is TileWishView.Improving
        return when {
            changed && answered -> RequestState.DRAWN
            wish != null -> RequestState.STANDS
            else -> RequestState.ABSENT
        }
    }

    /**
     * What is left of the draft once the account shows this. A drawing beside a request nobody has taken is of an earlier one;
     * the version and the wish of another own device arrive one after the other, so beside a taken request it may be its own.
     */
    internal fun followed(view: CustomTilesView, cards: List<CustomCard>): FactoryDraft? = when (request(view, cards)) {
        RequestState.STANDS -> if (wishOf(subject, view, cards) is TileWishView.Waiting) copy(madeAt = madeAt(subject, view, cards) ?: madeAt) else this
        RequestState.DRAWN -> null
        RequestState.ABSENT -> this
    }

    fun saved(withAnswer: Boolean): List<String?> {
        val refused = refusal?.standing
        return listOf(
            tile,
            text,
            handed.toString(),
            (refusal is Refusal.Task).toString(),
            refused?.words,
            refused?.answer?.takeIf { withAnswer },
            card?.id,
            card?.makeup?.name,
            onTheWay.toString(),
            recalled.toString(),
            madeAt?.toString(),
        )
    }

    companion object {
        fun restored(saved: List<String?>): List<FactoryDraft> = saved.chunked(SAVED_FIELDS).filter { it.size == SAVED_FIELDS }.mapNotNull(::one)

        private fun one(saved: List<String?>): FactoryDraft? {
            val (tile, text, handed, pastedTask, words) = saved
            val (answer, card, makeup, onTheWay, recalled) = saved.drop(5)
            val standing = words?.let { Refusal.Answer.of(it, answer.orEmpty()) }
            return FactoryDraft(
                tile = tile ?: return null,
                text = text.orEmpty(),
                handed = handed.toBoolean(),
                refusal = if (pastedTask.toBoolean()) Refusal.Task(standing) else standing,
                card = card?.let { id -> CardDraft(id, CardMakeup.entries.find { it.name == makeup } ?: CardMakeup.MIX) },
                onTheWay = onTheWay.toBoolean(),
                recalled = recalled.toBoolean(),
                madeAt = saved.last()?.toLongOrNull(),
            )
        }
    }
}

/** What the account tells about the request a draft holds. A queued request stands there before the server has taken it. */
internal enum class RequestState { STANDS, DRAWN, ABSENT }

internal fun wishOf(subject: String, view: CustomTilesView, cards: List<CustomCard>): TileWishView? =
    cards.firstOrNull { it.id == subject }?.wish ?: view.tiles.firstOrNull { it.id == subject }?.wish

internal fun isHeld(subject: String, view: CustomTilesView, cards: List<CustomCard>): Boolean =
    cards.any { it.id == subject } || view.tiles.any { it.id == subject }

internal fun madeAt(subject: String, view: CustomTilesView, cards: List<CustomCard>): Long? {
    val card = cards.firstOrNull { it.id == subject }
    val made = if (card != null) {
        card.layout?.let { card.madeAt?.toEpochMilliseconds() ?: 0 }
    } else {
        view.tiles.firstOrNull { it.id == subject }?.versions?.lastOrNull()?.putAt?.toEpochMilliseconds()
    }
    return made
}
