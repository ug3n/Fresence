package app.fresence.client.tiles

import app.fresence.client.runtime.Backoff
import app.fresence.model.InputReading
import app.fresence.model.mergeInputs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.TileInput as InputObject

// A delay does not count the time the machine slept.
private val WAKE_CHECK = 1.minutes
private val FIRST_READ_RETRY = 30.seconds
private val LONGEST_READ_RETRY = 30.minutes

internal data class InputKey(val tile: String, val input: String)

/**
 * One address or line of a tile as this device has it now. `asked` is `askedOf` its source part, approved line and
 * settings; `every` is its pace, the least one of its kind applied; `read` is null where this device may not read it, as
 * a line of another computer.
 */
internal class AskedInput(val key: InputKey, val asked: Long, val every: Duration, val address: Boolean, val read: (suspend () -> InputRead)?) {
    override fun equals(other: Any?) = other is AskedInput && key == other.key && asked == other.asked && every == other.every &&
        address == other.address && (read == null) == (other.read == null)

    override fun hashCode() = key.hashCode()
}

/**
 * Reads the addresses and lines of the owner's tiles on the device `id` when its turn comes and gives every input as all
 * devices read it. `objects` are those of all devices, the queued writes of this one included; `sends` fires when a
 * section is about to leave. `now` is server time. `write` puts the object of this device into the account group.
 */
internal class TileInputReader(
    private val id: ByteString,
    private val inputs: Flow<List<AskedInput>>,
    private val objects: StateFlow<List<InputObject>>,
    private val device: StateFlow<ReadingDevice>,
    private val incognito: StateFlow<Boolean>,
    private val sends: Flow<*>,
    private val now: () -> Instant,
    private val write: suspend (InputObject) -> Unit,
    private val random: Random = Random.Default,
) {
    private class Running(val input: AskedInput, random: Random) {
        val share = random.nextDouble()
        val backoff = Backoff(FIRST_READ_RETRY, LONGEST_READ_RETRY, random)
        val reading = Mutex()

        /** This device reads no sooner, whatever the objects say: a failure without a network leaves none. */
        val notBefore = MutableStateFlow(Instant.DISTANT_PAST)
    }

    private val running = MutableStateFlow(emptyMap<InputKey, Running>())

    /** The object of this device after its last read, which is not always one to write. */
    private val own = MutableStateFlow(emptyMap<InputKey, InputObject>())

    val readings: Flow<Map<InputKey, InputReading>> = combine(running, objects, own) { inputs, held, mine ->
        inputs.mapValues { (key, run) -> merged(key, run.input.asked, held, mine) }
    }.distinctUntilChanged()

    suspend fun run(): Unit = coroutineScope {
        launch { follow() }
        launch { incognito.collect { if (it) own.value = emptyMap() } }
        var lastBatch: Instant? = null
        sends.collect {
            if (batch(lastBatch)) lastBatch = now()
        }
    }

    private suspend fun follow(): Unit = coroutineScope {
        val jobs = mutableMapOf<InputKey, Job>()
        inputs.distinctUntilChanged().collect { next ->
            val wanted = next.associateBy { it.key }
            jobs.keys.toList().filter { wanted[it] != running.value[it]?.input }.forEach { key ->
                jobs.remove(key)?.cancel()
                running.update { it - key }
                own.update { it - key }
            }
            wanted.filterKeys { it !in jobs }.forEach { (key, input) ->
                val run = Running(input, random)
                running.update { it + (key to run) }
                jobs[key] = turns(run)
            }
        }
    }

    private fun CoroutineScope.turns(run: Running): Job = launch {
        if (run.input.read == null) return@launch
        val noticed = now()
        val others = combine(objects, own) { held, mine -> merged(run.input.key, run.input.asked, held, mine) }
        while (true) {
            combine(others, device, incognito, run.notBefore, ::Turn)
                .distinctUntilChanged()
                .transformLatest { turn ->
                    if (turn.incognito || turn.waitsForBatch(run.input)) return@transformLatest
                    val due = maxOf(turn.device.dueAt(turn.reading, run.input.every, run.share, noticed), turn.notBefore)
                    while (now() < due) delay(minOf(due - now(), WAKE_CHECK))
                    emit(Unit)
                }
                .first()
            read(run)
        }
    }

    private data class Turn(val reading: InputReading, val device: ReadingDevice, val incognito: Boolean, val notBefore: Instant) {
        fun waitsForBatch(input: AskedInput) = device.pocketed && input.address
    }

    /** All addresses of a phone in the pocket older than their pace, once one of them has waited out its delay. */
    private suspend fun batch(last: Instant?): Boolean {
        val phone = device.value
        if (!phone.pocketed || phone.batterySaver || incognito.value) return false
        val at = now()
        if (last != null && at - last < BATCH_GAP) return false
        val addresses = running.value.values.filter { it.input.address && it.input.read != null && it.notBefore.value <= at }
        val read = addresses.associateWith { merged(it.input.key, it.input.asked, objects.value, own.value).readAt }
        if (read.none { (run, readAt) -> readAt == null || at - readAt >= run.input.every * 2 }) return false
        val old = read.filter { (run, readAt) -> readAt == null || at - readAt >= run.input.every }.keys
        coroutineScope { old.map { async { read(it) } }.awaitAll() }
        return true
    }

    private suspend fun read(run: Running) = run.reading.withLock {
        val input = run.input
        val source = input.read ?: return@withLock
        val result = outsideIncognito(source) ?: return@withLock
        val at = now()
        val failed = result is InputRead.Failed
        if (!failed) run.backoff.reset()
        run.notBefore.value = at + if (failed) maxOf(input.every, run.backoff.next()) else input.every
        // Without a connection of its own the network is the suspect, not the site.
        if (failed && !device.value.online) return@withLock
        val written = objects.value.ownOf(input.key)
        val held = own.value[input.key] ?: written ?: InputObject(tile = input.key.tile, input = input.key.input, device = id)
        val next = held.after(result, input.asked, at)
        own.update { it + (input.key to next) }
        if (next.replaces(written, input.every, input.address, at)) write(next)
    }

    // Null when incognito began before the read ended; the read is cancelled then.
    private suspend fun <T : Any> outsideIncognito(block: suspend () -> T): T? = coroutineScope {
        if (incognito.value) return@coroutineScope null
        val work = async { block() }
        val watch = launch {
            incognito.first { it }
            work.cancel()
        }
        work.join()
        watch.cancel()
        if (work.isCancelled || incognito.value) null else work.await()
    }

    private fun List<InputObject>.ownOf(key: InputKey) = firstOrNull { it.device == id && it.tile == key.tile && it.input == key.input }

    private fun merged(key: InputKey, asked: Long, held: List<InputObject>, mine: Map<InputKey, InputObject>): InputReading {
        val unwritten = mine[key]
        val others = held.filter { it.tile == key.tile && it.input == key.input && (unwritten == null || it.device != id) }
        return mergeInputs(others + listOfNotNull(unwritten), asked)
    }
}
