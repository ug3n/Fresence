package app.fresence.ui.rooms

import app.fresence.card.tile.postId
import app.fresence.model.AccountId
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerId
import app.fresence.model.idOr
import app.fresence.model.toWire
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.firstHomeModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleMediaFile
import fresence.content.v1.Sticker
import fresence.media.v1.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val SAMPLE_FRIENDS = 3

private val SAMPLES_TICK = 1.seconds

private val SAMPLES_REFRESH = 10.seconds

private class SampleBuild(val timeline: SampleTimeline, val at: Duration)

class SampleHome(private val clock: Clock, elapsed: Duration, gone: Boolean) : LocalMedia {
    private val from = clock.now() - elapsed
    private var built = SampleBuild(SampleTimeline(elapsed), elapsed)
    private var base: List<RoomCardUi> = if (gone) emptyList() else sampleCards(clock.now(), elapsed)
    private var kinds = kindsOf(base)
    private val stickers = mutableMapOf<AccountId, List<StickerUi>>()
    private val flow = MutableStateFlow(withStickers())
    val cardsState: StateFlow<List<RoomCardUi>> = flow.asStateFlow()
    val cards: List<RoomCardUi> get() = flow.value

    override fun kindOf(post: MediaId): Kind? = kinds[post.bytes.hex()]

    override suspend fun file(post: MediaId, kind: Kind): String? = sampleMediaFile(post, kind)

    fun card(owner: AccountId): PersonUi? = cards.filterIsInstance<PersonUi>().firstOrNull { it.account == owner }

    suspend fun live(offered: Flow<Boolean>) {
        combine(offered, flow.subscriptionCount) { some, screens -> some && screens > 0 }.distinctUntilChanged().collectLatest { seen ->
            while (seen) {
                refresh()
                delay(SAMPLES_TICK)
            }
        }
    }

    fun stick(owner: AccountId, sticker: Sticker, by: String?): Boolean {
        val now = clock.now()
        val made = sticker.copy(id = sticker.idOr { Random.nextBytes(STICKER_ID_BYTES).toByteString() }, made_at = now.toWire())
        stickers[owner] = stickers[owner].orEmpty() + StickerUi(made, by, at = now, mine = true)
        publish()
        return true
    }

    fun tear(owner: AccountId, id: StickerId): Boolean {
        val kept = stickers[owner].orEmpty()
        if (kept.none { it.sticker.id == id.bytes }) return false
        stickers[owner] = kept.filterNot { it.sticker.id == id.bytes }
        publish()
        return true
    }

    fun forgetStickers() {
        stickers.clear()
        publish()
    }

    private fun refresh() {
        val now = clock.now()
        val elapsed = now - from
        val timeline = SampleTimeline(elapsed)
        if (timeline.changes == built.timeline.changes && elapsed - built.at < SAMPLES_REFRESH) return
        built = SampleBuild(timeline, elapsed)
        base = sampleCards(now, elapsed)
        kinds = kindsOf(base)
        publish()
    }

    private fun publish() {
        flow.value = withStickers()
    }

    private fun withStickers() = base.map { card -> if (card is PersonUi) card.withLocal(stickers[card.account].orEmpty()) else card }
}

private fun kindsOf(cards: List<RoomCardUi>): Map<String, Kind> = buildMap {
    for (post in cards.filterIsInstance<PersonUi>().flatMap { it.card.posts }) {
        put(post.postId, if (post.element.clip != null) Kind.KIND_CLIP else Kind.KIND_PHOTO)
    }
}

// The first-home cast as friends look at elapsed time into their timeline, for a home with no friend yet. A friend who
// went incognito is a hidden row.
internal fun sampleCards(now: Instant, elapsed: Duration = Duration.ZERO): List<RoomCardUi> =
    roomUi(firstHomeModel(now, SampleTimeline(elapsed)), Sample.friends, now)?.cards.orEmpty()
        .filterNot { it is PersonUi && it.me }
        .map { card ->
            when (card) {
                is PersonUi -> card.copy(example = true)
                is SealedUi -> card.copy(example = true)
            }
        }
        .take(SAMPLE_FRIENDS)

private fun PersonUi.withLocal(kept: List<StickerUi>) = if (kept.isEmpty()) this else copy(stickers = stickers + kept, canTear = true)

internal val SamplesRoom = RoomId("samples".encodeUtf8())
