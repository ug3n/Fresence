package app.fresence.client.tiles

import app.fresence.client.collect.Elements
import app.fresence.client.collect.INTERVAL_FACTOR
import app.fresence.client.delivery.publish.Life
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.tiles.drawings.DrawingOffers
import app.fresence.client.tiles.drawings.DrawnTile
import app.fresence.client.tiles.drawings.Moment
import app.fresence.client.tiles.drawings.timeline
import app.fresence.model.DeviceId
import app.fresence.model.InputReading
import app.fresence.model.RoomId
import app.fresence.model.askedOf
import app.fresence.model.roomRecords
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileDress
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.dressed
import app.fresence.model.scene.lookOf
import app.fresence.model.storedTiles
import app.fresence.model.tileOrigin
import app.fresence.model.toInstant
import fresence.content.v1.AllowedHost
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.InputProblem
import fresence.content.v1.LookRows
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileChoice
import fresence.content.v1.TileProgram
import fresence.content.v1.TileRecord
import fresence.content.v1.TileState
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val SHELL_TIMEOUT = 15.seconds
private val DEFAULT_EVERY = 5.minutes
private val LEAST_EVERY = 10.seconds
private val LEAST_FETCH = 30.seconds
private val AWAY_EVERY = 5.minutes
private val FIRST_RETRY = 1.minutes
private val LONGEST_RETRY = 1.hours
private val MIDNIGHT_CHECK = 10.minutes

// A delay does not count the time the machine slept.
private val MOMENT_CHECK = 1.minutes

// share() is one for a tile, so it is not told of any of the card's sizes; a tap is run at this one too.
private val SHARE_SIZE = TileSize(2, 2)
private val LEAST_LIFE = 30.minutes
private const val MISPLACED_LOOK = "source: a look of a built-in tile takes source({ look: ... }) and no other, and a tile of its own takes no look"

internal enum class TileAttention { PRESENT, AWAY, INCOGNITO }

/**
 * A program this device draws: in the sizes its cards have, with the shell lines the user approved here. A look has the
 * `rows` and `dress` of the first card with it, the main one before the others, and the sizes of the tiles with the same.
 */
internal data class OwnTile(
    val program: TileProgram,
    val sizes: Set<TileSize>,
    val approvedLines: Set<String>,
    val rows: List<ElementRef>? = null,
    val here: Device? = null,
    val devices: List<Device> = emptyList(),
    val senders: Set<String> = emptySet(),
    val dress: TileDress = TileDress(),
    val zone: String = "",
    /** The sizes on all cards, also those that name another device: what a program of the new api is drawn in. */
    val allSizes: Set<TileSize> = sizes,
    /** The device the cards name when it is not this one: only a program of the new api is drawn here then. */
    val namedDevice: DeviceId? = null,
    val settings: Map<String, FieldValue> = emptyMap(),
    /** Minutes after midnight. */
    val dayStarts: Int = 0,
    val decidedHosts: List<AllowedHost>? = null,
    val lineComputers: LineComputers = LineComputers(),
    /** Another account made the program. No default: a missed one would let it ask the home network. */
    val taken: Boolean,
) {
    val allowedHosts get() = decidedHosts.orEmpty()

    val inputs get() = TileInputs(here, program.choices, devices, senders)

    fun sizesFor(declared: TileDeclaration) = if (declared.readsAcrossDevices) allSizes else sizes

    /** An input nobody chose a device for is the reading of the named device, here as there. */
    fun inputsFor(declared: TileDeclaration): TileInputs {
        val named = namedDevice ?: return inputs
        val read = declared.app.associateWith { it } + declared.needs.mapNotNull { (name, need) -> need.app?.let { name to it } }
        return inputs.copy(choices = read.mapValues { TileChoice(from = listOf(ElementRef(element = it.value, device = named.bytes))) } + program.choices)
    }
}

internal fun IdentityState.Ready.activeDevices(): Set<ByteString> = chains[account]?.activeDevices().orEmpty().mapTo(HashSet()) { it.sign_key }

internal fun ownTiles(id: IdentityState, config: Config): Map<String, OwnTile> {
    val ready = id as? IdentityState.Ready ?: return emptyMap()
    val content = ready.content
    val active = ready.activeDevices()
    val placed = Elements.tilePlacements(content, ready.device)
    val here = content.devices.firstOrNull { it.device_id == ready.device.bytes }
    val senders = content.sends_readings.filterValues { it }.keys
    val onCards = Elements.tilesOfAllDevices(content)
    val zone = content.tile_zone?.zone.orEmpty()
    return content.storedTiles.filterKeys { it in placed || it in onCards }.mapValues { (tile, stored) ->
        val program = stored.program()
        val everywhere = onCards[tile].orEmpty()
        val allSizes = everywhere.mapTo(LinkedHashSet()) { it.second }
        val settings = content.tile_setups[tile]?.settings.orEmpty()
        val dayStarts = content.tile_setups[tile]?.day_starts ?: 0
        val lineComputers = content.lineComputers(tile, ready.device.bytes, active)
        val taken = listOf(tile, tile.tileOrigin).any { content.custom_tiles[it]?.origin != null }
        val ofThis = placed[tile] ?: return@mapValues OwnTile(
            program, allSizes, config.approvedLines(tile), null, here, content.devices, senders, zone = zone, namedDevice = everywhere.first().first,
            settings = settings, dayStarts = dayStarts, decidedHosts = content.decidedHosts(tile), lineComputers = lineComputers, taken = taken,
        )
        val (_, rows, dress) = ofThis.first()
        val sizes = ofThis.filter { it.rows == rows && it.dress == dress }.mapTo(LinkedHashSet()) { it.size }
        val drawnSizes = if (rows == null) sizes + allSizes else sizes
        val approved = config.approvedLines(tile)
        OwnTile(
            program, sizes, approved, rows, here, content.devices, senders, dress, zone, drawnSizes,
            settings = settings, dayStarts = dayStarts, decidedHosts = content.decidedHosts(tile), lineComputers = lineComputers, taken = taken,
        )
    }
}

sealed interface TileStatus {
    data object Drawn : TileStatus

    /** The program names shell lines the user has not approved on this device; its other inputs are drawn. */
    data class AwaitsApproval(val lines: List<String>) : TileStatus

    /** Another device of the account draws the tile: no value of its shell line has come from there yet, or friends act on it there. */
    data object Elsewhere : TileStatus

    /** A required reading has not come yet from the devices named in `from`; those in `toUpdate` cannot send it before an update. */
    data class AwaitsReading(val reading: String, val from: List<String>, val toUpdate: List<String> = emptyList()) : TileStatus

    /** The source gives nothing; the last drawing stays. */
    data class NoData(val message: String) : TileStatus

    /** The program fails; the last drawing stays. */
    data class Failed(val problem: TileProblem) : TileStatus
}

private val TileStatus.logName get() = when (this) {
    TileStatus.Drawn -> "drawn"
    is TileStatus.AwaitsApproval -> "awaits_approval"
    TileStatus.Elsewhere -> "elsewhere"
    is TileStatus.AwaitsReading -> "awaits_reading"
    is TileStatus.NoData -> "no_data"
    is TileStatus.Failed -> "failed"
}

/** `data` and `inputs` as a program got them. */
internal data class DrawnFrom(val data: JsonObject, val inputs: JsonObject)

// Draws the owner's tiles that are on a card of this device, and for the rooms also those of the new api whose card names
// another one: runs a source at the program's pace, and draws again when
// the data, the program, a knob, the size, what the tile remembers or the day changes. With the user away a source runs
// at most once in five minutes and an address is not asked at all. In incognito no source runs and no reading comes in,
// so nothing seen then is in the drawing that goes out after it. A failure keeps the last drawing.
internal class TileRuntime(
    private val env: CoreEnv,
    private val tiles: Flow<Map<String, OwnTile>>,
    private val states: Flow<Map<String, TileState>>,
    private val readings: Flow<Map<String, Element>?>,
    private val attention: StateFlow<TileAttention>,
    private val shell: TileShell?,
    private val fetch: suspend (url: String, taken: Boolean) -> String,
    private val ask: suspend (address: TileAddress, taken: Boolean) -> String,
    private val draw: (tile: String, scenes: Map<TileSize, Scene>, settle: Duration, room: RoomId?, state: Long, look: LookRows?, life: Life?) -> Unit,
    private val random: Random = Random.Default,
    private val engine: CoroutineDispatcher = TileRunner.engineThread,
    private val sharing: TileSharing? = null,
    private val looks: (rows: List<ElementRef>) -> Flow<LookInput?> = { flowOf(null) },
    private val elsewhere: Flow<ReadingsByDevice> = flowOf(emptyMap()),
    private val inputStore: TileInputStore = TileInputStore(),
    private val serverNow: () -> Instant = env.clock::now,
    private val forRooms: DrawingOffers? = null,
    private val records: (tile: String) -> Flow<List<TileRecord>> = { flowOf(emptyList()) },
) {
    private val asked = MutableStateFlow(emptyMap<String, List<AskedInput>>())
    private val inputReadings = MutableStateFlow(emptyMap<InputKey, InputReading>())
    val inputsOfAllDevices: StateFlow<Map<InputKey, InputReading>> = inputReadings
    private val readsOfApp = MutableStateFlow(emptyMap<String, Map<String, List<AppRead>>>())

    /** The sources of each app input, by tile and input, also of a tile another device draws. */
    val appReads: StateFlow<Map<String, Map<String, List<AppRead>>>> = readsOfApp.asStateFlow()
    private val statuses = MutableStateFlow<Map<String, TileStatus>>(emptyMap())
    private val named = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val held = MutableStateFlow<Map<String, DrawnFrom>>(emptyMap())
    private val previewed = MutableStateFlow<List<Set<String>>>(emptyList())

    val status: StateFlow<Map<String, TileStatus>> = statuses.asStateFlow()

    private val hostsAsked = MutableStateFlow<Map<String, List<AllowedHost>>>(emptyMap())

    /** The hosts the owner has not allowed the running programs, by tile, with every setting each would get. */
    val awaitedHosts: StateFlow<Map<String, List<AllowedHost>>> = hostsAsked.asStateFlow()

    private val drawings = MutableStateFlow<Map<CanvasSlot, TileArt>>(emptyMap())

    /** The sizes of the running programs that hold a canvas. */
    val canvases: StateFlow<Map<CanvasSlot, TileArt>> = drawings.asStateFlow()

    /** The data the running programs drew last. */
    val data: StateFlow<Map<String, DrawnFrom>> = held.asStateFlow()

    /** The readings the programs ask for, and the accessories the user chose for them. */
    val reads: Flow<Set<String>> = combine(named, previewed, tiles) { placed, seen, own ->
        (placed.values + seen).flatten().toSet() + placed.keys.flatMap { own[it]?.inputs?.ownAccessories().orEmpty() }
    }.distinctUntilChanged()

    /** This device's readings for a program drawn off the card, collected for as long as someone looks. */
    fun readingsFor(names: Set<String>): Flow<Map<String, Element>> = flow {
        previewed.update { it.plusElement(names) }
        try {
            emitAll(readings.filterNotNull())
        } finally {
            previewed.update { it.minusElement(names) }
        }
    }

    suspend fun run(): Unit = coroutineScope {
        val running = mutableMapOf<String, Pair<Live, Job>>()
        launch { readAskedInputs() }
        tiles.distinctUntilChanged().collect { next ->
            running.filter { (id, live) -> next[id].let { it == null || it.namedDevice != live.first.tile.value.namedDevice } }.keys.forEach { id ->
                running.remove(id)?.second?.let { if (id in next) it.cancelAndJoin() else it.cancel() }
                statuses.update { it - id }
                hostsAsked.update { it - id }
                named.update { it - id }
                held.update { it - id }
                readsOfApp.update { it - id }
                drawings.update { all -> all.filterKeys { it.tile != id } }
                sharing?.drop(id)
                forRooms?.drop(id)
            }
            next.forEach { (id, tile) ->
                val live = running[id]?.first
                if (live != null) live.tile.value = tile else running[id] = Live(id, tile).let { it to launch { it.run() } }
            }
        }
    }

    private suspend fun readAskedInputs() = inputStore.device.distinctUntilChanged().collectLatest { device ->
        coroutineScope {
            val reader = TileInputReader(
                device,
                asked.map { it.values.flatten() },
                inputStore.objects.stateIn(this),
                combine(attention, inputStore.online, inputStore.power) { at, online, power ->
                    ReadingDevice(at == TileAttention.PRESENT, power.powered, inputStore.phone, power.batterySaver, online)
                }.stateIn(this),
                attention.map { it == TileAttention.INCOGNITO }.stateIn(this),
                inputStore.sends,
                serverNow,
                inputStore.write,
                random,
            )
            launch { reader.readings.collect { inputReadings.value = it } }
            reader.run()
        }
    }

    private fun zoneOf(declared: TileDeclaration, own: OwnTile): TimeZone {
        if (!declared.readsAcrossDevices || own.zone.isEmpty()) return env.zone()
        return try {
            TimeZone.of(own.zone)
        } catch (_: IllegalArgumentException) {
            env.zone()
        }
    }

    private class Look(
        val knobs: JsonObject,
        val living: Boolean?,
        val tone: String,
        val sizes: Set<TileSize>,
        val zone: TimeZone,
        val settings: JsonObject,
        val records: JsonArray?,
        val dayStarts: Int,
    )

    private data class Picture(
        val scenes: Map<TileSize, Scene>,
        val state: Long,
        val look: LookRows? = null,
        val life: Life? = null,
        val canvases: Map<TileSize, TileArt> = emptyMap(),
    ) {
        fun lifeAfter(made: Collection<TileResult<*>>, drawn: Life?) = if (made.any { it is TileResult.Ok }) drawn else life?.copy(renewed = false)

        fun scenesAfter(made: Map<TileSize, TileResult<TileArt>>): Map<TileSize, Scene> = made.mapNotNull { (size, result) ->
            ((result as? TileResult.Ok)?.value?.published() ?: scenes[size])?.let { size to it }
        }.toMap()

        fun canvasesAfter(made: Map<TileSize, TileResult<TileArt>>): Map<TileSize, TileArt> = made.mapNotNull { (size, result) ->
            val art = (result as? TileResult.Ok)?.value
            (if (art == null) canvases[size] else art.takeIf { it.keepsBack() })?.let { size to it }
        }.toMap()
    }

    /** `rooms` holds one entry per room of a shared tile, under no room that of any other tile. */
    private class Frame(val look: Look, val rooms: Map<RoomId?, RoomTile>, val inside: Reading?, val outside: Map<String?, Reading>)

    /** The data one source gave; two equal ones differ, since a render may read the clock. `look` is the rows it shows of a look. */
    private class Reading(
        val data: JsonObject,
        val failed: Boolean = false,
        val look: LookRows? = null,
        val age: JsonObject? = null,
        val absent: Boolean = false,
        /** Until when the value of an address or a line counts. */
        val end: Instant? = null,
        /** The app readings of a program of the new api that say when they were observed, by input. */
        val observed: Map<String, Observed> = emptyMap(),
    )

    /** `computer` is the one the line is about, null for a line any may run. */
    private data class LinePlace(val line: String, val computer: ByteString?, val runsHere: Boolean, val asksHere: Boolean) {
        val isElsewhere get() = !runsHere && !asksHere
    }

    private data class Observed(val at: Instant, val end: Instant)

    private fun Map<String?, Reading>.data(): Map<String, JsonElement> = entries.filterNot { it.value.absent }
        .fold(emptyMap()) { all, (need, reading) -> all + if (need == null) reading.data else mapOf(need to reading.data) }

    private inner class Live(private val id: String, first: OwnTile) {
        val tile = MutableStateFlow(first)
        private var drawn = emptyMap<RoomId?, Picture>()
        private var shown: Frame? = null
        private var sourceFailures = emptyMap<String?, String>()
        private var unapproved = emptyMap<String?, String>()
        private var linesAwaitedFromAnother = emptySet<String>()
        private var ungranted = emptyMap<String, AllowedHost>()
        private val awaited = MutableStateFlow<Map<Set<String>, TileStatus.AwaitsReading>>(emptyMap())
        private var fitting: JsonObject? = null
        private var nextStart: Instant? = null
        private var allowance: Duration? = null

        // Another device answers for the tile until the program here turns out to be of the new api.
        private var quiet = first.namedDevice != null

        /** The lines of a program of the old api, and of one friends act on, run on the device its card names. */
        private val ownsLines = shell != null && first.namedDevice == null

        private val texts get() = tile.map { it.program.code to it.program.source }.distinctUntilChanged()

        suspend fun run() = texts.collectLatest { (code, part) ->
            held.update { it - id }
            readsOfApp.update { it - id }
            forRooms?.drop(id)
            allowance = null
            markUngranted(emptyMap())
            stopRenewing()
            val ofAnother = tile.value.namedDevice != null
            quiet = ofAnother
            if (ofAnother) {
                statuses.update { it - id }
                named.update { it - id }
            }
            val runner = TileRunner(id, code, part, engine)
            when (val described = describe(runner)) {
                is TileResult.Failed -> failed(described.problem)

                is TileResult.Ok -> coroutineScope {
                    launch { publishAppReads(described.value) }
                    begin(runner, described.value, ofAnother)
                }
            }
        }

        private suspend fun begin(runner: TileRunner, declared: TileDeclaration, ofAnother: Boolean) {
            if (ofAnother && !declared.readsAcrossDevices) return
            quiet = false
            // Friends draw a tile they act on from its view and state, which the named device keeps.
            if (ofAnother && declared.isShared()) return report(TileStatus.Elsewhere)
            start(runner, declared)
        }

        private suspend fun publishAppReads(declared: TileDeclaration) {
            if (!declared.mixesDevices()) return
            combine(readings.filterNotNull(), inputs(declared)) { held, inputs ->
                declared.needs.appReads(held, env.clock.now().toEpochMilliseconds(), inputs)
            }.distinctUntilChanged().collect { reads -> readsOfApp.update { it + (id to reads) } }
        }

        private suspend fun describe(runner: TileRunner): TileResult<TileDeclaration> {
            val backoff = Backoff(FIRST_RETRY, LONGEST_RETRY, random)
            while (true) {
                val described = runner.describe(env.clock.now().toEpochMilliseconds())
                if (described != TileResult.Failed(TileProblem.Timeout)) return described
                failed(TileProblem.Timeout)
                delay(backoff.next())
            }
        }

        // The new program may never draw: it fails, waits for an approval or is drawn elsewhere.
        private fun stopRenewing() {
            drawn = drawn.mapValues { (room, last) ->
                last.copy(life = last.life?.copy(renewed = false)).also { if (it != last) it.submit(room, Duration.ZERO) }
            }
        }

        // The scenes of the old format are the named device's alone.
        private fun Picture.submit(room: RoomId?, settle: Duration) {
            if (tile.value.namedDevice == null) draw(id, scenes, settle, room, state, look, life)
        }

        private suspend fun start(runner: TileRunner, declared: TileDeclaration) {
            named.update { it + (id to declared.readings) }
            sourceFailures = emptyMap()
            unapproved = emptyMap()
            linesAwaitedFromAnother = emptySet()
            awaited.value = emptyMap()
            if (!declared.isShared()) sharing?.offer(id, null)
            val takesLines = declared.readsAcrossDevices && !declared.sendsData() && declared.shell == null
            if (!ownsLines && declared.lines.isNotEmpty() && !takesLines) return report(TileStatus.Elsewhere)
            statuses.update { it - id }
            play(runner, declared)
        }

        private fun sourceStatus(): TileStatus = when {
            unapproved.isNotEmpty() -> TileStatus.AwaitsApproval(unapproved.values.distinct())
            linesAwaitedFromAnother.isNotEmpty() -> TileStatus.Elsewhere
            else -> awaited.value.values.firstOrNull() ?: refusal()?.let(TileStatus::NoData) ?: TileStatus.Drawn
        }

        private fun refusal(): String? = ungranted.entries.firstOrNull()?.let { (input, sent) ->
            val settings = sent.settings.joinToString().ifEmpty { "no settings" }
            "$input: ${sent.host} waits for the owner's permission, it gets $settings"
        } ?: sourceFailures.values.firstOrNull()

        private fun markUngranted(sent: Map<String, AllowedHost>) {
            ungranted = sent
            hostsAsked.update { if (sent.isEmpty()) it - id else it + (id to emptyList<AllowedHost>().joined(sent.values)) }
        }

        private fun await(needs: Map<String, TileNeed>, missing: TileStatus.AwaitsReading?) {
            val names = needs.keys
            val before = awaited.getAndUpdate { all -> if (missing == null) all.filterKeys { it != names } else all + (names to missing) }
            if (before[names] == missing) return
            val now = sourceStatus()
            if (now == TileStatus.Drawn) statuses.update { it - id } else report(now)
        }

        private fun mayRun(source: Source) = source.line == null || source.line in tile.value.approvedLines

        private suspend fun awaitApproval(source: Source, outside: MutableStateFlow<Map<String?, Reading>>) {
            if (source.line == null || mayRun(source)) return
            unapproved += source.need to source.line
            report(sourceStatus())
            outside.update { it.failing(source.need) }
            tile.first { source.line in it.approvedLines }
            unapproved -= source.need
            if (unapproved.isEmpty()) statuses.update { it - id } else report(sourceStatus())
        }

        private suspend fun play(runner: TileRunner, declared: TileDeclaration) = coroutineScope {
            val outside = MutableStateFlow(emptyMap<String?, Reading>())
            val beat = MutableStateFlow(0)
            keepTime(declared, beat)
            val (shared, alone) = sourcesOf(declared).partition { declared.readsAcrossDevices && it.need != null }
            alone.forEach { source -> launch { follow(runner, declared, source, outside) } }
            if (shared.isNotEmpty()) launch { followAcrossDevices(runner, declared, shared, outside) }
            val dressed = tile.map { listOf(it.program.knobs, it.program.living, it.program.tone, it.zone, it.settings, it.dayStarts) to it }
                .distinctUntilChanged { old, new -> old.first == new.first && old.second.sizesFor(declared) == new.second.sizesFor(declared) }
            val looks = combine(dressed, entries(declared)) { (_, own), entries ->
                val settings = declared.drawnSettings(own.settings)
                val sizes = own.sizesFor(declared)
                Look(own.program.knobs.toJson(), own.program.living, own.program.tone, sizes, zoneOf(declared, own), settings, entries, own.dayStarts)
            }
            val inputs = tile.map { it.rows }.distinctUntilChanged().flatMapLatest { rows ->
                when {
                    rows?.lookOf != declared.lookOf -> flowOf(null).onStart { failed(TileProblem.Thrown(MISPLACED_LOOK, null)) }
                    rows == null -> insides(declared)
                    else -> lookInsides(rows)
                }
            }
            val backoff = Backoff(FIRST_RETRY, LONGEST_RETRY, random)
            var retry: Job? = null
            var replay: Job? = null
            combine(looks, memories(declared), inputs, outside, beat) { look, states, inside, outer, _ -> Frame(look, states, inside, outer) }
                .conflate()
                .collect { frame ->
                    retry?.cancel()
                    replay?.cancel()
                    nextStart = null
                    val timedOut = render(runner, declared, frame)
                    replay = nextStart?.let { at ->
                        launch {
                            while (serverNow() < at) delay(minOf(at - serverNow(), MOMENT_CHECK))
                            beat.update(Int::inc)
                        }
                    }
                    if (timedOut) {
                        retry = launch {
                            delay(backoff.next())
                            beat.update(Int::inc)
                        }
                    } else {
                        backoff.reset()
                    }
                }
        }

        // Friends run a program that sends its data, so it gets no records here either.
        private fun entries(declared: TileDeclaration): Flow<JsonArray?> {
            if (declared.record.isEmpty() || declared.sendsData()) return flowOf(null)
            return records(id).map(declared::recordEntries).distinctUntilChanged()
        }

        private fun memories(declared: TileDeclaration): Flow<Map<RoomId?, RoomTile>> {
            val own = states.map { RoomTile(it[id]) }.distinctUntilChanged()
            val rooms = sharing?.takeIf { declared.isShared() }?.states(id) ?: return own.map { mapOf(null to it) }
            return combine(own, rooms) { mine, held -> buildMap<RoomId?, RoomTile> { if (held.isEmpty()) put(null, mine) else putAll(held) } }
                .distinctUntilChanged()
        }

        private fun CoroutineScope.keepTime(declared: TileDeclaration, beat: MutableStateFlow<Int>) {
            launch { attention.drop(1).collect { if (it == TileAttention.PRESENT) beat.update(Int::inc) } }
            val days = tile.map { zoneOf(declared, it) to it.dayStarts }.distinctUntilChanged()
            launch { days.flatMapLatest { (zone, starts) -> dayChanges(zone, starts) }.drop(1).collect { beat.update(Int::inc) } }
            if (declared.every == null || sourcesOf(declared).isNotEmpty()) return
            launch {
                while (true) {
                    pause(paceOf(declared.every, LEAST_EVERY), env.clock.now())
                    beat.update(Int::inc)
                }
            }
        }

        private fun insides(declared: TileDeclaration): Flow<Reading?> {
            if (declared.readings.isEmpty()) return flowOf(null)
            if (declared.needs.isEmpty()) {
                val needs = declared.app.associateWith { TileNeed(app = it) }
                return paced(declared, needs, declared.every) { held, now, inputs -> tileData(declared, held, now, inputs) }
            }
            val parts = declared.needs.filterValues { it.app != null }.map { (name, need) ->
                paced(declared, mapOf(name to need), need.every) { held, now, inputs -> needData(name, need, held, now, inputs) }
            }
            return combine(parts) { got ->
                if (got.any { it == null }) return@combine null
                val all = got.filterNotNull()
                val data = JsonObject(all.flatMap { it.data.entries }.associate { it.key to it.value })
                Reading(data, observed = all.fold(emptyMap()) { observed, part -> observed + part.observed })
            }
        }

        private fun lookInsides(rows: List<ElementRef>): Flow<Reading?> {
            val settings = tile.map { it.devices to it.dress }.distinctUntilChanged()
            return combine(this@TileRuntime.looks(rows), settings) { input, (known, dress) -> input?.let { it.data(known, dress) to it.rows.dressed(dress) } }
                .distinctUntilChanged()
                .map { it?.let { (data, drawnFrom) -> Reading(data, look = drawnFrom) } }
        }

        /** Null until the first data; `every` is in seconds, null passes each change on as it comes. */
        private fun paced(
            declared: TileDeclaration,
            needs: Map<String, TileNeed>,
            every: Long?,
            dataOf: (Map<String, Element>, Long, TileInputs) -> JsonObject?,
        ): Flow<Reading?> {
            var came = false
            return combine(readings.filterNotNull(), inputs(declared), ::Pair)
                .mapNotNull { (held, inputs) ->
                    val now = env.clock.now().toEpochMilliseconds()
                    val data = dataOf(held, now, inputs)
                    came = came || data != null
                    await(needs, if (came) null else needs.awaitedIn(held, now, inputs))
                    data?.let { it to if (declared.readsAcrossDevices) observedIn(needs, held, inputs) else emptyMap() }
                }
                .distinctUntilChanged()
                .conflate()
                .transform<Pair<JsonObject, Map<String, Observed>>, Reading?> { (data, observed) ->
                    emit(Reading(data, observed = observed))
                    if (every != null && data.isNotEmpty()) pause(paceOf(every, LEAST_EVERY), env.clock.now())
                }
                .onStart { emit(null) }
        }

        private fun observedIn(needs: Map<String, TileNeed>, held: Map<String, Element>, inputs: TileInputs) = buildMap {
            for ((name, need) in needs) {
                val reading = need.app ?: continue
                val at = inputs.observedAt(name, reading, held) ?: continue
                put(name, Observed(at, at + (Elements.validFor(reading, Config()) ?: continue)))
            }
        }

        // The data of a shared tile goes to its rooms.
        private fun inputs(declared: TileDeclaration): Flow<TileInputs> {
            val chosen = tile.map { it.inputsFor(declared) }.distinctUntilChanged()
            return if (declared.sendsData()) chosen.map { it.ownOnly() } else combine(chosen, elsewhere) { inputs, held -> inputs.copy(elsewhere = held) }
        }

        private suspend fun follow(runner: TileRunner, declared: TileDeclaration, source: Source, outside: MutableStateFlow<Map<String?, Reading>>) {
            val backoff = Backoff(FIRST_RETRY, LONGEST_RETRY, random)
            while (true) {
                awaitApproval(source, outside)
                awaitGrant(runner, declared, source, outside)
                attention.first { source.runsAt(it) }
                if (!mayRun(source)) continue
                val since = env.clock.now()
                val read = outsideIncognito {
                    catchNonCancel({ e -> TileResult.Failed(TileProblem.Thrown(e.message ?: e::class.simpleName.orEmpty(), null)) }) {
                        val at = since.toEpochMilliseconds()
                        runner.read(printed(runner, declared, source, at), declared.keysOf(source.need), at, source.need)
                    }
                } ?: continue
                val pace = paceOf(source.every, source.least)
                when (read) {
                    is TileResult.Ok -> {
                        sourceFailures -= source.need
                        outside.update { it + (source.need to Reading(read.value)) }
                        backoff.reset()
                        pause(pace, since, source)
                    }

                    is TileResult.Failed -> {
                        val why = (read.problem as? TileProblem.Thrown)?.message ?: read.problem.toString()
                        val message = if (source.need == null) why else "${source.need}: $why"
                        sourceFailures += source.need to message
                        report(sourceStatus())
                        outside.update { it.failing(source.need) }
                        pause(maxOf(pace, backoff.next()), since, source)
                    }
                }
            }
        }

        private var readers = emptyMap<String, suspend () -> InputRead>()
        private val readFaults = mutableMapOf<String, String>()

        private suspend fun followAcrossDevices(
            runner: TileRunner,
            declared: TileDeclaration,
            sources: List<Source>,
            outside: MutableStateFlow<Map<String?, Reading>>,
        ) {
            val hosts = when (val found = runner.fixedHosts(declared, env.clock.now().toEpochMilliseconds())) {
                is TileResult.Failed -> return failed(found.problem)
                is TileResult.Ok -> found.value
            }
            val paces = sources.associate { InputKey(id, checkNotNull(it.need)) to paceOf(it.every, it.least) }
            try {
                coroutineScope {
                    launch {
                        tile.distinctUntilChangedBy { Triple(placesOf(declared, it), it.settings, it.allowedHosts) }.collect { own ->
                            val refused = hosts.mapValues { (name, host) -> AllowedHost(host = host, settings = declared.needs.getValue(name).uses) }
                                .filterValues { !own.allowedHosts.allows(it) }
                            val places = placesOf(declared, own)
                            markUnapproved(places, refused, outside)
                            readers = sources.associate { checkNotNull(it.need) to readerOf(runner, declared, it, hosts) }
                            asked.update { all -> all + (id to sources.map { askedInput(declared, it, places[it.need]) }) }
                        }
                    }
                    inputReadings.againWhenStale(paces::get, serverNow).collect { held -> take(held, paces, placesOf(declared, tile.value), outside) }
                }
            } finally {
                asked.update { it - id }
            }
        }

        private fun readerOf(runner: TileRunner, declared: TileDeclaration, source: Source, hosts: Map<String, String>): suspend () -> InputRead {
            val name = checkNotNull(source.need)
            if (name !in hosts) return { readOnce(runner, declared, name) { source.read(tile.value.taken) } }
            val values = declared.settingValues(tile.value.settings)
            val send: suspend (TileAddress) -> String = { ask(it, tile.value.taken) }
            return { readOnce(runner, declared, name) { at -> runner.answerOf(declared, name, values, tile.value.allowedHosts, at, send) } }
        }

        private fun placesOf(declared: TileDeclaration, own: OwnTile): Map<String, LinePlace> = buildMap {
            for ((name, need) in declared.needs) {
                val line = need.shell ?: continue
                val choice = own.program.choices[name]
                val owner = own.lineComputers.owner(choice)
                val isHere = owner == own.lineComputers.own
                val runsHere = shell != null && line in own.approvedLines && (isHere || need.any)
                val asksHere = shell != null && !runsHere && (isHere || owner == null)
                put(name, LinePlace(line, own.lineComputers.named(choice).takeUnless { need.any }, runsHere, asksHere))
            }
        }

        private fun askedInput(declared: TileDeclaration, source: Source, place: LinePlace?): AskedInput {
            val name = checkNotNull(source.need)
            val used = declared.usedSettings(declared.needs.getValue(name), tile.value.settings)
            val hash = askedOf(tile.value.program.source, source.line.orEmpty(), used, place?.computer)
            val mayRead = place?.runsHere ?: (name !in ungranted)
            // The reader keeps a running input over a change of the view, so it must not hold the reader of the first one.
            val read: (suspend () -> InputRead)? = if (mayRead) ({ readers.getValue(name).invoke() }) else null
            return AskedInput(InputKey(id, name), hash, paceOf(source.every, source.least), address = source.line == null, read = read)
        }

        private suspend fun readOnce(runner: TileRunner, declared: TileDeclaration, name: String, printed: suspend (Long) -> String): InputRead =
            catchNonCancel({ e ->
                readFaults[name] = e.message ?: e::class.simpleName.orEmpty()
                val failure = e as? TileSourceFailure
                InputRead.Failed(failure?.problem() ?: InputProblem.INPUT_PROBLEM_UNREACHABLE, failure?.status ?: 0)
            }) {
                val at = env.clock.now().toEpochMilliseconds()
                when (val read = runner.read(printed(at), declared.keysOf(name), at, name)) {
                    is TileResult.Ok -> InputRead.Value(read.value.toStruct())
                    is TileResult.Failed -> {
                        readFaults[name] = read.problem.describe()
                        InputRead.Failed(InputProblem.INPUT_PROBLEM_UNREADABLE)
                    }
                }
            }

        private fun markUnapproved(places: Map<String, LinePlace>, refused: Map<String, AllowedHost>, outside: MutableStateFlow<Map<String?, Reading>>) {
            val before = unapproved.keys + ungranted.keys
            val statusBefore = sourceStatus()
            markUngranted(refused)
            places.forEach { (name, place) ->
                if (place.asksHere) unapproved += name to place.line else unapproved -= name
                if (outside.value[name]?.absent != false) awaitLine(name, place)
            }
            val waiting = unapproved.keys + ungranted.keys
            // What another device read stays: only a read here needs the permission.
            outside.update { held ->
                val blank = (before + waiting).filter { held[it]?.absent != false }
                held - blank.toSet() + blank.filter { it in waiting }.associateWith { neverRead() }
            }
            val now = sourceStatus()
            if (waiting.isNotEmpty()) {
                report(now)
            } else if (now != statusBefore) {
                if (now == TileStatus.Drawn) statuses.update { it - id } else report(now)
            }
        }

        private fun awaitLine(name: String, place: LinePlace) {
            if (place.isElsewhere) linesAwaitedFromAnother += name else linesAwaitedFromAnother -= name
        }

        private fun neverRead() =
            Reading(JsonObject(emptyMap()), failed = true, age = InputReading().age(Duration.ZERO, serverNow()), absent = true, end = Instant.DISTANT_PAST)

        private fun takeNothing(name: String, place: LinePlace?, outside: MutableStateFlow<Map<String?, Reading>>) {
            sourceFailures -= name
            // Without an entry the last drawing would stay, with the value of the computer the line was on before.
            val readByFormerComputer = place != null && name in outside.value
            val waits = readByFormerComputer || name in unapproved || name in ungranted
            outside.update {
                when {
                    !waits -> it - name
                    it[name]?.absent == true -> it
                    else -> it + (name to neverRead())
                }
            }
            if (place?.isElsewhere == true && name !in linesAwaitedFromAnother) {
                awaitLine(name, place)
                report(sourceStatus())
            }
        }

        private fun take(
            held: Map<InputKey, InputReading>,
            paces: Map<InputKey, Duration>,
            places: Map<String, LinePlace>,
            outside: MutableStateFlow<Map<String?, Reading>>,
        ) {
            val now = serverNow()
            paces.forEach { (key, every) ->
                val name = key.input
                val reading = held[key]?.takeIf { it.value != null || it.failed }
                if (reading == null) {
                    takeNothing(name, places[name], outside)
                    return@forEach
                }
                linesAwaitedFromAnother -= name
                if (reading.failed) {
                    val message = "$name: ${readFaults[name] ?: "failed with status ${reading.failure?.status}"}"
                    if (sourceFailures[name] != message) {
                        sourceFailures += name to message
                        report(sourceStatus())
                    }
                } else {
                    sourceFailures -= name
                }
                val value = reading.value
                val next = Reading(
                    (value?.data_ as? Map<*, *>).orEmpty().mapKeys { it.key.toString() }.toJson(),
                    failed = reading.failed,
                    age = reading.age(every, now),
                    absent = value == null,
                    end = value?.at?.toInstant()?.plus(validityOf(every)) ?: Instant.DISTANT_PAST,
                )
                val last = outside.value[name]
                if (last == null || last.data != next.data || last.age != next.age || last.end != next.end) outside.update { it + (name to next) }
            }
        }

        private suspend fun printed(runner: TileRunner, declared: TileDeclaration, source: Source, now: Long): String {
            val name = source.need?.takeIf { declared.sendsSettings(it) } ?: return source.read(tile.value.taken)
            val host = when (val hosts = runner.fixedHosts(declared, now)) {
                is TileResult.Failed -> throw TileSourceFailure(hosts.problem.describe())
                is TileResult.Ok -> hosts.value.getValue(name)
            }
            val ownHost = listOf(AllowedHost(host = host, settings = declared.needs.getValue(name).uses))
            val values = declared.settingValues(tile.value.settings)
            return runner.answerOf(declared, name, values, tile.value.decidedHosts ?: ownHost, now) { ask(it, tile.value.taken) }
        }

        private fun TileDeclaration.sendsSettings(name: String) = needs[name]?.let { it.url != null && (it.asks || it.uses.isNotEmpty()) } == true

        private suspend fun awaitGrant(runner: TileRunner, declared: TileDeclaration, source: Source, outside: MutableStateFlow<Map<String?, Reading>>) {
            val name = source.need?.takeIf { declared.sendsSettings(it) } ?: return
            val hosts = (runner.fixedHosts(declared, env.clock.now().toEpochMilliseconds()) as? TileResult.Ok)?.value ?: return
            val sent = AllowedHost(host = hosts.getValue(name), settings = declared.needs.getValue(name).uses)
            fun mayGo(own: OwnTile) = own.decidedHosts?.allows(sent) ?: true
            if (mayGo(tile.value)) return
            markUngranted(ungranted + (name to sent))
            report(sourceStatus())
            outside.update { it.failing(name) }
            tile.first(::mayGo)
            markUngranted(ungranted - name)
            val now = sourceStatus()
            if (now == TileStatus.Drawn) statuses.update { it - id } else report(now)
        }

        // A program without named inputs is not told of the failure, and is not drawn before its first data.
        private fun Map<String?, Reading>.failing(need: String?): Map<String?, Reading> {
            val last = this[need]
            val data = if (need == null) last?.data ?: return this else failedInput(last?.data ?: JsonObject(emptyMap()))
            return if (last?.failed == true) this else this + (need to Reading(data, failed = true))
        }

        private fun Frame.hasNewData(declared: TileDeclaration): Boolean {
            if (outside[null]?.failed == true) return false
            return declared.readings.isNotEmpty() || outside.values.any { !it.failed }
        }

        private suspend fun render(runner: TileRunner, declared: TileDeclaration, frame: Frame): Boolean {
            val sources = sourcesOf(declared)
            if (!frame.isComplete(declared, sources)) return false
            var data = if (sources.isNotEmpty() || frame.inside != null) JsonObject(frame.inside?.data.orEmpty() + frame.outside.data()) else null
            val share = sharing?.takeIf { declared.isShared() }
            if (data != null && declared.sendsData()) data = fitting(data) ?: return false
            val now = if (declared.readsAcrossDevices) serverNow() else env.clock.now()
            val ends = frame.ends()
            val inputs = declared.inputStates(frame.ages().staleAt(ends, now))
            if (data != null) held.update { it + (id to DrawnFrom(data, inputs)) }
            val zone = zoneMinutes(now, frame.look.zone)
            val roomShare = if (share != null && declared.shares) roomShare(id, runner, declared, frame, data, inputs) else null
            val sent = data.takeUnless { declared.shares }
            share?.offer(id, SharedProgram(runner.code, frame.look.knobs, sent, frame.look.living, frame.look.tone, zone, roomShare))
            val framed = if (roomShare == null) frame else frame.sharedBy(roomShare)
            val spentFrom = runner.used
            fun inputOf(size: TileSize, room: RoomTile, at: Instant, states: JsonObject) = input(declared, size, frame.look, data, states, at, room)
            val results = framed.rooms.values.distinct().associateWith { room ->
                frame.look.sizes.associateWith { size -> runner.draw(inputOf(size, room, now, inputs)) }
            }
            val life = lifeOf(declared)?.let { Life(it, renewed = frame.hasNewData(declared)) }
            show(framed, results, shared = share != null, life = life)
            if (mayOffer(declared, frame)) {
                offerAhead(runner, framed, results, ends, now, spentFrom) { size, room, moment ->
                    inputOf(size, room, moment.at, inputs.staleAt(ends.filterKeys { it in moment.stale }, moment.at))
                }
            }
            return results.values.any { TileResult.Failed(TileProblem.Timeout) in it.values }
        }

        private fun Frame.isComplete(declared: TileDeclaration, sources: List<Source>): Boolean {
            val readsInside = declared.readings.isNotEmpty() || declared.lookOf != null || tile.value.rows != null
            return sources.all { it.need in outside } && (!readsInside || inside != null)
        }

        // A device that has not read an input yet must not replace the drawing of the one that has.
        private fun mayOffer(declared: TileDeclaration, frame: Frame) = declared.readsAcrossDevices && declared.lookOf == null &&
            (tile.value.namedDevice == null || frame.outside.values.none { it.absent })

        private suspend fun offerAhead(
            runner: TileRunner,
            frame: Frame,
            results: Map<RoomTile, Map<TileSize, TileResult<TileArt>>>,
            ends: Map<String, Instant>,
            now: Instant,
            spentFrom: Duration,
            inputOf: (TileSize, RoomTile, Moment) -> TileInput,
        ) {
            val lines = frame.rooms.mapValues { (_, room) ->
                val changes: suspend (Moment) -> List<Instant> = { moment ->
                    frame.look.sizes.flatMap { (runner.moments(inputOf(it, room, moment)) as? TileResult.Ok)?.value.orEmpty() }
                        .map(Instant::fromEpochMilliseconds)
                }
                timeline(now, frame.look.zone, ends, changes, frame.look.dayStarts) { moment ->
                    val made = when {
                        moment.at == now -> results.getValue(room)
                        runner.used - spentFrom > allowance(runner, now) -> return@timeline null
                        else -> frame.look.sizes.associateWith { runner.draw(inputOf(it, room, moment)) }
                    }
                    frame.look.sizes.map { ((made[it] as? TileResult.Ok) ?: return@timeline null).value.forFriends() }
                } ?: return
            }
            nextStart = lines.values.mapNotNull { line -> line.starts.getOrNull(1) ?: line.until.takeIf { it > now } }.minOrNull()
            forRooms?.offer(id, DrawnTile(lines))
        }

        private suspend fun allowance(runner: TileRunner, now: Instant): Duration =
            allowance ?: runner.budget(now.toEpochMilliseconds()).use { it.allowance() }.also { allowance = it }

        // Data over the bound of a shared state is not drawn; the last that fit stays.
        private fun fitting(data: JsonObject): JsonObject? {
            if (dataFits(data)) fitting = data else env.log.warn("tile_data_too_large", "tile" to id)
            return fitting
        }

        private fun Frame.ages(): JsonObject {
            val app = inside?.observed.orEmpty().mapValues { (_, observed) ->
                buildJsonObject {
                    put("at", observed.at.toEpochMilliseconds())
                    put("stale", false)
                }
            }
            return JsonObject(app + outside.entries.mapNotNull { (need, reading) -> reading.age?.let { checkNotNull(need) to it } })
        }

        private fun Frame.ends(): Map<String, Instant> = inside?.observed.orEmpty().mapValues { it.value.end } +
            outside.entries.mapNotNull { (need, reading) -> reading.end?.let { checkNotNull(need) to it } }

        /** An input never read stays as it is. */
        private fun JsonObject.staleAt(ends: Map<String, Instant>, at: Instant) = JsonObject(
            mapValues { (name, state) ->
                val end = ends[name]
                if (end == null || end == Instant.DISTANT_PAST || end > at) state else JsonObject(state.jsonObject + ("stale" to JsonPrimitive(true)))
            },
        )

        private fun show(frame: Frame, results: Map<RoomTile, Map<TileSize, TileResult<TileArt>>>, shared: Boolean, life: Life?) {
            val whole = reportAll(results.values.flatMap { it.values })
            val look = frame.inside?.look
            // One hash speaks for every size, so a look goes out whole or not at all.
            if (look != null && !whole) return
            val last = shown
            shown = frame
            drawn = frame.rooms.mapValues { (room, tile) ->
                val before = drawn[room] ?: Picture(emptyMap(), 0)
                val made = results.getValue(tile)
                val scenes = before.scenesAfter(made)
                // A size that failed keeps its old scene, which this state did not render.
                val state = if (shared && made.values.all { it is TileResult.Ok }) (tile.state ?: TileState()).stateHash() else 0L
                val next = Picture(scenes, state, look, before.lifeAfter(made.values, life), before.canvasesAfter(made))
                if (scenes.isEmpty() || next == before) return@mapValues before
                val byHand = last != null && (last.look !== frame.look || room in last.rooms && last.rooms[room]?.state != tile.state)
                next.submit(room, if (byHand) TAPS_SETTLE else Duration.ZERO)
                next
            }
            if (tile.value.namedDevice != null) return
            val slots = drawn.flatMap { (room, picture) -> picture.canvases.map { (size, art) -> CanvasSlot(id, size, room) to art } }
            drawings.update { all -> all.filterKeys { it.tile != id } + slots }
        }

        private fun reportAll(results: List<TileResult<*>>): Boolean {
            val problem = results.firstNotNullOfOrNull { (it as? TileResult.Failed)?.problem }
            if (problem == null) report(sourceStatus()) else failed(problem)
            return problem == null
        }

        private fun failed(problem: TileProblem) = report(TileStatus.Failed(problem))

        private fun report(status: TileStatus) {
            if (quiet || statuses.value[id] == status) return
            statuses.update { it + (id to status) }
            if (status != TileStatus.Drawn) env.log.info("tile_not_drawn", "tile" to id, "status" to status.logName)
        }
    }

    private fun input(
        declared: TileDeclaration,
        size: TileSize,
        look: Look,
        data: JsonObject?,
        inputs: JsonObject,
        now: Instant,
        room: RoomTile,
        records: JsonArray? = look.records,
    ) = TileInput(
        cols = size.cols,
        rows = size.rows,
        now = now.toEpochMilliseconds(),
        nextDay = if (declared.readsAcrossDevices) nextDayStart(now, look.zone, look.dayStarts).toEpochMilliseconds() else null,
        dayStart = if (declared.readsAcrossDevices) dayStart(now, look.zone, look.dayStarts).toEpochMilliseconds() else null,
        records = records,
        shared = room.shared,
        data = data,
        knobs = look.knobs,
        settings = look.settings,
        zoneMinutes = zoneMinutes(now, look.zone),
        inputs = inputs,
        living = look.living,
        tone = look.tone,
        remembered = if (declared.stateful) room.state ?: TileState() else null,
        people = room.people,
    )

    private fun roomShare(id: String, runner: TileRunner, declared: TileDeclaration, frame: Frame, data: JsonObject?, inputs: JsonObject): RoomShare {
        val made = MutableStateFlow(emptyMap<RoomId, Pair<JsonArray, JsonObject>>())
        return RoomShare { room ->
            val entries = declared.recordEntries(roomRecords(records(id).first(), room.bytes))
            made.value[room]?.takeIf { it.first == entries }?.second ?: run {
                val tile = frame.rooms[room] ?: RoomTile()
                val told = runner.share(input(declared, SHARE_SIZE, frame.look, data, inputs, serverNow(), tile, entries))
                val shared = (told as? TileResult.Ok)?.value?.takeIf(::sharedFits)
                if (shared == null) env.log.warn("tile_not_shared", "tile" to id) else made.update { it + (room to (entries to shared)) }
                shared
            }
        }
    }

    private suspend fun Frame.sharedBy(share: RoomShare) =
        Frame(look, rooms.mapValues { (room, tile) -> if (room == null) tile else tile.copy(shared = share.of(room)) }, inside, outside)

    /** `need` is the input it fills, null for the one source of a program without named inputs; `every` is in seconds. */
    private class Source(
        val need: String?,
        val line: String?,
        val every: Long?,
        val least: Duration,
        val asksNetwork: Boolean,
        val read: suspend (taken: Boolean) -> String,
    ) {
        fun runsAt(attention: TileAttention) = when (attention) {
            TileAttention.PRESENT -> true
            TileAttention.AWAY -> !asksNetwork
            TileAttention.INCOGNITO -> false
        }
    }

    private fun sourcesOf(declared: TileDeclaration): List<Source> {
        if (declared.needs.isEmpty()) return listOfNotNull(sourceOf(null, declared.shell, declared.url, declared.every))
        return declared.needs.mapNotNull { (name, need) -> sourceOf(name, need.shell, need.url, need.every) }
    }

    private fun sourceOf(need: String?, line: String?, url: String?, every: Long?): Source? = when {
        line != null -> Source(need, line, every, LEAST_EVERY, asksNetwork = false) { shell?.run(line, SHELL_TIMEOUT) ?: awaitCancellation() }
        url != null -> Source(need, null, every, LEAST_FETCH, asksNetwork = true) { fetch(url, it) }
        else -> null
    }

    // Null when incognito began before the block ended; the block is cancelled then.
    private suspend fun <T : Any> outsideIncognito(block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        val watch = launch {
            attention.first { it == TileAttention.INCOGNITO }
            work.cancel()
        }
        work.join()
        watch.cancel()
        if (work.isCancelled || attention.value == TileAttention.INCOGNITO) null else work.await()
    }

    // The day start ahead, each once. A delay does not count the time the machine slept, hence the short steps.
    private fun dayChanges(zone: TimeZone, starts: Int): Flow<Instant> = flow {
        while (true) {
            val now = env.clock.now()
            val ahead = nextDayStart(now, zone, starts)
            emit(ahead)
            delay(minOf(ahead - now, MIDNIGHT_CHECK))
        }
    }.distinctUntilChanged()

    // Null for a tile whose drawing does not age: one with no input, and a look, which a viewer checks against the readings.
    private fun lifeOf(declared: TileDeclaration): Duration? {
        if (declared.lookOf != null) return null
        val inputs = declared.readings.mapNotNull { Elements.validFor(it, Config()) } +
            sourcesOf(declared).map { paceOf(it.every, it.least) * INTERVAL_FACTOR }
        return inputs.minOrNull()?.coerceAtLeast(LEAST_LIFE)
    }

    private fun paceOf(every: Long?, least: Duration): Duration = maxOf(every?.seconds ?: DEFAULT_EVERY, least)

    private suspend fun pause(gap: Duration, since: Instant, source: Source? = null) {
        attention.transformLatest { at ->
            val runs = source?.runsAt(at) ?: (at != TileAttention.INCOGNITO)
            if (!runs) awaitCancellation()
            delay(since + (if (at == TileAttention.AWAY) maxOf(gap, AWAY_EVERY) else gap) - env.clock.now())
            emit(Unit)
        }.first()
    }
}

internal fun zoneMinutes(at: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): Int = zone.offsetAt(at).totalSeconds.seconds.inWholeMinutes.toInt()

internal fun nextMidnight(after: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): Instant =
    after.toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
