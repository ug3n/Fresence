package app.fresence.client.refresh

import app.fresence.client.catalog.AirCell
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.flights.FlightTables
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AccountId
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.openTiles
import fresence.content.v1.Element
import fresence.content.v1.FlightTile
import fresence.content.v1.Refreshed
import fresence.content.v1.Widget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val FIRST_RETRY = 1.minutes
private val TICK = 1.minutes
private val MAX_DELAY = 30.seconds

internal val minutely: Flow<Unit> = flow {
    while (true) {
        emit(Unit)
        delay(TICK)
    }
}

class RefreshFetchers(val air: suspend (AirCell) -> Element, val flight: suspend (String) -> Element?)

// Cards as the viewer sees them: members per room, the raw cards and every element delivered, own included.
class RefreshWorld(
    val me: AccountId?,
    val members: Map<RoomId, Set<AccountId>>,
    val cards: Map<RoomId, Map<AccountId, MemberCard>>,
    val elements: RoomElements,
)

internal sealed interface RefreshInput {
    data class Cell(val cell: AirCell, val city: String) : RefreshInput

    data class Callsign(val callsign: String) : RefreshInput
}

internal class Group(val owner: AccountId, val source: RefreshSource, val elementId: String, val tile: Widget, val rooms: Set<RoomId>)

internal data class Task(
    val owner: AccountId,
    val source: RefreshSource,
    val elementId: String,
    val rooms: Set<RoomId>,
    val input: RefreshInput,
    val limit: Duration,
    val dueAt: Instant,
    val window: ClosedRange<Instant>?,
) {
    val key: Pair<AccountId, String> get() = owner to elementId
}

private enum class Outcome { Published, Nothing }

// Refreshes another member's tile while their card is on screen (or the desktop app sits in the tray) and the freshest
// value is past the source's limit. Each task waits for its due time and a random delay, and is replaced as soon as
// a newer value changes its due time, so with several viewers one fetch usually goes out per cycle.
class RefreshScheduler internal constructor(
    private val env: CoreEnv,
    private val serverClock: ServerClock,
    private val keys: IntegrationKeys,
    private val sight: StateFlow<RefreshSight>,
    private val world: StateFlow<RefreshWorld>,
    private val privacy: StateFlow<Privacy>,
    private val fetchers: RefreshFetchers,
    private val outbox: RefreshOutbox,
    private val tables: FlightTables,
    private val memory: RefreshMemory,
    private val reconnect: Reconnect,
    private val random: Random,
) {
    private val attempts = MutableStateFlow<Map<Pair<AccountId, String>, Instant>>(emptyMap())

    fun start() {
        env.scope.launch(env.dispatchers.default) { runTasks() }
        env.scope.launch(env.dispatchers.default) { runAudience() }
    }

    private suspend fun runAudience() {
        combine(world, outbox.held, minutely) { now, _, _ -> track(now) }.filterNotNull().collect { outbox.retarget(it) }
    }

    private suspend fun runTasks() {
        val running = HashMap<Pair<AccountId, String>, Pair<Task, Job>>()
        combine(world, sight, privacy, minutely) { now, view, hides, _ ->
            if (hides.incognito) emptyList() else tasks(now, view, serverClock.now())
        }.collect { wanted ->
            val byKey = wanted.associateBy { it.key }
            val stale = running.filter { (key, run) -> byKey[key] != run.first || !run.second.isActive }.keys
            stale.forEach { running.remove(it)?.second?.cancel() }
            for (task in wanted) {
                if (task.key !in running) running[task.key] = task to env.scope.launch(env.dispatchers.default) { execute(task) }
            }
        }
    }

    // Runs whether or not a card is on screen: remembers the cells and landings seen in the stream, forgets those of
    // tiles that are gone, and returns the rooms for each refreshed element. Null while no card is loaded: nothing can be
    // judged by that, and elements restored after a restart must not be dropped.
    private suspend fun track(world: RefreshWorld): Map<String, Set<RoomId>>? {
        val me = world.me ?: return null
        if (world.cards.isEmpty()) return null
        val now = serverClock.now()
        val groups = groups(world, me)
        val live = HashMap<Pair<AccountId, String>, FlightTile?>()
        for (group in groups) {
            val observed = observe(group, world, now)
            val flight = if (group.source.element == RefreshSources.FLIGHT) group.tile.flight else null
            if (flight != null) flightTask(group, observed.best, now, group.source.openLimit, Instant.DISTANT_PAST)
            live[group.owner to group.elementId] = flight
        }
        memory.retain(live, { owner -> judgeable(world, me, owner) }, now)
        return groups.associate { refreshedId(it.owner, it.elementId) to it.rooms }
    }

    private fun judgeable(world: RefreshWorld, me: AccountId, owner: AccountId): Boolean {
        if (world.members.isEmpty()) return false
        val shared = world.members.filter { (_, members) -> me in members && owner in members }.keys
        return shared.all { world.cards[it]?.get(owner)?.sealed == false }
    }

    private suspend fun tasks(world: RefreshWorld, view: RefreshSight, now: Instant): List<Task> {
        val me = world.me ?: return emptyList()
        if (view.host == RefreshHost.Background) return emptyList()
        return groups(world, me).mapNotNull { group ->
            val shown = view.host == RefreshHost.Tray || group.rooms.any { CardKey(it, group.owner) in view.cards }
            if (shown) taskOf(group, world, view.host, now) else null
        }
    }

    private class Observed(val best: Choice?, val air: RefreshInput.Cell?)

    private suspend fun observe(group: Group, world: RefreshWorld, now: Instant): Observed {
        val source = group.source
        val selections = group.rooms.map { room ->
            val delivered = world.elements[room].orEmpty()
            val owned = delivered[group.owner]?.let { ownerValue(it, source, group.elementId) }
            select(source, group.tile, group.elementId, owned, refreshesOf(delivered, group.owner, group.elementId), now)
        }
        val best = selections.mapNotNull { it.choice }.maxByOrNull { it.at }
        if (source.element != RefreshSources.AIR) return Observed(best, null)
        val streamed = selections.mapNotNull { it.input }.maxByOrNull { it.observed_at?.let(::instantOf) ?: Instant.DISTANT_PAST }?.air
            ?.let { RefreshInput.Cell(AirCell(it.lat_e1, it.lon_e1), it.city) }
        streamed?.let { memory.rememberCell(group.owner, group.elementId, it.cell) }
        return Observed(best, streamed ?: memory.cell(group.owner, group.elementId)?.let { RefreshInput.Cell(it, "") })
    }

    private suspend fun taskOf(group: Group, world: RefreshWorld, host: RefreshHost, now: Instant): Task? {
        val source = group.source
        if (source.provider != null && !keys.has(source.provider)) return null
        val observed = observe(group, world, now)
        val limit = if (host == RefreshHost.Tray) source.trayLimit else source.openLimit
        val dueAt = observed.best?.at?.plus(limit) ?: Instant.DISTANT_PAST
        return when (source.element) {
            RefreshSources.AIR -> observed.air?.let { Task(group.owner, source, group.elementId, group.rooms, it, limit, dueAt, null) }
            else -> flightTask(group, observed.best, now, limit, dueAt)
        }
    }

    private suspend fun flightTask(group: Group, best: Choice?, now: Instant, limit: Duration, dueAt: Instant): Task? {
        val tile = group.tile.flight ?: return null
        val date = tile.date ?: return null
        val origin = tables.airport(tile.origin) ?: return null
        if (tables.airport(tile.destination) == null || tile.callsign.isBlank()) return null
        val start = FlightTimeline.dateStart(date, origin) ?: return null
        val sighting = best?.element?.flight?.let { Sighting(it, best.at) }
        if (!FlightPolling(tables, memory.latch(group.owner, group.elementId)).active(tile, sighting, now)) return null
        return Task(group.owner, group.source, group.elementId, group.rooms, RefreshInput.Callsign(tile.callsign), limit, dueAt, FlightTimeline.window(start))
    }

    private suspend fun execute(task: Task) {
        val backoff = Backoff(FIRST_RETRY, task.limit, random)
        while (true) {
            val now = serverClock.now()
            val last = attempts.value[task.key]?.plus(task.limit) ?: Instant.DISTANT_PAST
            val ready = maxOf(task.dueAt, task.window?.start ?: Instant.DISTANT_PAST, last)
            if (now < ready) {
                delay(ready - now)
                continue
            }
            if (task.window != null && now > task.window.endInclusive) return
            delay(MAX_DELAY * random.nextDouble())
            if (privacy.value.incognito || (task.source.provider != null && !keys.has(task.source.provider))) return
            var outcome: Outcome? = null
            val reconnects = reconnect.count.value
            val failure = catchNonCancel({ it }) {
                outcome = attempt(task)
                null
            }
            when {
                failure != null -> waitOut(task, failure, backoff, reconnects)
                else -> {
                    attempts.update { it + (task.key to serverClock.now()) }
                    if (outcome == Outcome.Published) return
                }
            }
        }
    }

    private suspend fun waitOut(task: Task, failure: Exception, backoff: Backoff, reconnects: Int) {
        val wait = (failure as? ClientError.Limit)?.retryAfter ?: backoff.next()
        logFailure(task, failure, wait)
        when {
            failure !is ClientError.Offline -> delay(wait)
            reconnect.wait(wait, reconnects) -> backoff.reset()
        }
    }

    private suspend fun attempt(task: Task): Outcome {
        val body = when (val input = task.input) {
            is RefreshInput.Cell -> fetchers.air(input.cell).let { it.copy(air = it.air?.copy(city = input.city)) }
            is RefreshInput.Callsign -> fetchers.flight(input.callsign)
        } ?: return Outcome.Nothing
        val fetchedAt = serverClock.now()
        val refreshed = Refreshed(
            owner_account = task.owner.bytes,
            element = task.elementId,
            fetched_at = wireOf(fetchedAt),
            air = body.air,
            flight = body.flight,
        )
        val element = Element(
            id = refreshedId(task.owner, task.elementId),
            observed_at = wireOf(fetchedAt),
            valid_for = wireDuration(task.source.validFor),
            refreshed = refreshed,
        )
        outbox.put(element, task.rooms)
        env.log.debug("refresh_published", "source" to task.source.element)
        return Outcome.Published
    }

    private fun logFailure(task: Task, failure: Exception, wait: Duration) {
        val soft = failure is ClientError.Offline || failure is ClientError.Limit
        val fields = arrayOf("source" to task.source.element, "retry_in" to wait)
        if (soft) env.log.info("refresh_fetch_failed", *fields, cause = failure) else env.log.warn("refresh_fetch_failed", *fields, cause = failure)
    }
}

internal fun groups(world: RefreshWorld, me: AccountId): List<Group> {
    val found = LinkedHashMap<Pair<AccountId, String>, Group>()
    for ((room, cards) in world.cards) {
        val members = world.members[room] ?: continue
        if (me !in members) continue
        for ((owner, card) in cards) {
            if (owner == me || owner !in members || card.sealed) continue
            for (widget in card.card.openTiles) {
                for (source in RefreshSources.all) {
                    val ref = source.tileOf(widget) ?: continue
                    val elementId = ref.element.ifEmpty { source.element }
                    val key = owner to elementId
                    val previous = found[key]
                    found[key] = Group(owner, source, elementId, previous?.tile ?: widget, (previous?.rooms ?: emptySet()) + room)
                }
            }
        }
    }
    return found.values.toList()
}
