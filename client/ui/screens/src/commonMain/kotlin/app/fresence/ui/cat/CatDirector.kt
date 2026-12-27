package app.fresence.ui.cat

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import app.fresence.card.cat.CatCard
import app.fresence.card.cat.CatHost
import app.fresence.card.cat.CatOffer
import app.fresence.card.cat.CatPace
import app.fresence.card.cat.CatReason
import app.fresence.model.Agent
import app.fresence.model.Connection
import app.fresence.uikit.attempt
import fresence.local.v1.RoomCat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val FirstContent = 3.seconds
private val AnswerWithin = 10.seconds
private const val PARTICULAR_WEIGHT = 3

internal interface CatPage {
    val room: String
    val watched: Boolean
    val attended: Boolean
    val busy: Boolean
    val calm: Boolean
    val presses: Int
    val pressedAt: Offset
}

private val CatPage.lets: Boolean get() = watched && calm && !busy

class CatDirector(private val agent: Agent, private val clock: Clock, private val random: Random = Random) {
    private val door = Mutex()

    @OptIn(FlowPreview::class)
    internal suspend fun follow(cat: CatHost, page: CatPage, pace: CatPace = CatPace.Rare) = coroutineScope {
        val allowed = allowed()
        launch { allowed.filter { !it }.collect { cat.sendAway() } }
        launch { snapshotFlow { page.presses - cat.headPresses }.drop(1).collect { cat.notice(page.pressedAt) } }
        launch { snapshotFlow { page.busy }.filter { it }.collect { cat.disturb() } }
        launch {
            combine(allowed, snapshotFlow { page.attended }) { on, attended -> on && attended }
                .distinctUntilChanged()
                .collectLatest { if (it) visitNowAndThen(cat, page, pace) }
        }
        launch {
            val connected = agent.model.map { it.connection == Connection.Connected }
            combine(allowed, connected, snapshotFlow { page.room.takeIf { page.watched } }) { on, online, room -> room.takeIf { on && online } }
                .distinctUntilChanged()
                .debounce { room -> if (room != null) FirstContent else Duration.ZERO }
                .collectLatest { if (it != null) answerChanges(cat, page, pace) }
        }
    }

    // The wait is memoryless, so starting it over when the person comes back is the same as adding up the time they watch.
    private suspend fun visitNowAndThen(cat: CatHost, page: CatPage, pace: CatPace) {
        while (true) {
            delay(pace.watch(random))
            snapshotFlow { page.lets }.first { it }
            come(CatReason.QUIET, cat, page, pace)
        }
    }

    private suspend fun allowed(): Flow<Boolean> {
        val motion = currentCoroutineContext()[MotionDurationScale]
        return combine(agent.model.map { it.config.room_cat?.off != true }, snapshotFlow { motion?.scaleFactor != 0f }) { on, moves -> on && moves }
            .distinctUntilChanged()
    }

    private suspend fun answerChanges(cat: CatHost, page: CatPage, pace: CatPace) = coroutineScope {
        var before = cat.friends.associateWith { it.online }
        snapshotFlow { cat.friends.associateWith { it.online } }.collect { now ->
            now.keys.filter { before[it] == false && now[it] == true }.forEach { friend ->
                if (random.answersChange()) answer(friend, cat, page, pace)
            }
            before = now
        }
    }

    private fun CoroutineScope.answer(friend: CatCard, cat: CatHost, page: CatPage, pace: CatPace) = launch {
        withTimeoutOrNull(AnswerWithin) { snapshotFlow { page.lets }.first { it } } ?: return@launch
        if (friend.online) come(CatReason.CAME_ONLINE, cat, page, pace, friend)
    }

    private suspend fun come(reason: CatReason, cat: CatHost, page: CatPage, pace: CatPace, to: CatCard? = null) = door.withLock {
        val now = clock.now()
        val kept = agent.model.value.config.room_cat ?: RoomCat()
        if (cat.out || !kept.lets(reason, now, pace)) return@withLock
        val last = kept.lastScene(now)
        val offer = random.pick(cat.offers(to).filter { it.reason == reason && it.act.id != last }) ?: return@withLock
        val written = attempt { agent.editConfig { it.copy(room_cat = (it.room_cat ?: RoomCat()).visited(offer.act.id, now)) } }
        if (written.isSuccess && page.lets) offer.play()
    }
}

private fun Random.pick(offers: List<CatOffer>): CatOffer? =
    offers.flatMap { offer -> List(if (offer.particular) PARTICULAR_WEIGHT else 1) { offer } }.randomOrNull(this)
