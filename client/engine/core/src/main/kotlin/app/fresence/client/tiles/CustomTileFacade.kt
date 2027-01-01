package app.fresence.client.tiles

import app.fresence.client.collect.Elements
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.backoffDelay
import app.fresence.client.runtime.derived
import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.InputReading
import app.fresence.model.RoomId
import app.fresence.model.StoredTile
import app.fresence.model.TileRebinding
import app.fresence.model.heldBySet
import app.fresence.model.heldVersions
import app.fresence.model.isOldTile
import app.fresence.model.isRemadeNotPlaced
import app.fresence.model.openCards
import app.fresence.model.ownerWords
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLineAsk
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileSourceState
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TileTrouble
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.UnnamedRequest
import app.fresence.model.scene.holdsAs
import app.fresence.model.storedTile
import app.fresence.model.tileIds
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAsk
import app.fresence.model.toInstant
import app.fresence.model.untuned
import app.fresence.model.versionsToChoose
import app.fresence.model.withStoredTile
import app.fresence.model.writtenToSets
import fresence.content.v1.AllowedHost
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.WishAnswer
import fresence.local.v1.Config
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okio.ByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toKotlinInstant
import fresence.content.v1.TileSetup as StoredSetup

private const val KEPT_PROGRAMS = 32
private const val KEPT_LOOKS = 32
private val KEPT_PREVIEWS = KEPT_LOOKS * TILE_SIZES.size
private val FIRST_RETRY = 1.seconds
private val LONGEST_RETRY = 1.minutes
private const val PREVIEW_RETRIES = 6
private const val ANSWER_FORM = "Answer with one sentence about the idea, in the language of the task, and then one code block with the whole program: " +
    "tile({ ... }); first and, when the tile has a source, source({ ... }); below it in the same block. " +
    "No other code, no HTML, no preview, no part of the program. When asked for a change, answer with the whole program again."
private val EXAMPLES = listOf("coffee", "water", "review")

private fun forTheChat(lines: List<String>): String = lines.distinct().joinToString("\n")

private fun String.anyhowSpaced() = trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }

/** The task as `tileTask` words it, wherever a paste carries it: the programs in it are not an answer. */
private val quotedTask by lazy {
    val guides = listOf(false, true).joinToString("|") { TileGuide.chatText(newApi = it).anyhowSpaced() }
    Regex("(?:$guides).*?${ANSWER_FORM.anyhowSpaced()}", RegexOption.DOT_MATCHES_ALL)
}

/** [turn] holds the state from before the first tap of a series, [records] everything the series added. */
private class OwnTaps(override val tile: String, val turn: TileTurn? = null, val records: List<ByteString> = emptyList()) : TileUndo {
    override fun then(later: TileUndo) = if (later is OwnTaps) OwnTaps(tile, turn ?: later.turn, records + later.records) else this
}

private class FriendTurn(val of: FriendTile, val n: Long) : TileUndo {
    override val tile = of.tile
}

/** What the placed tiles draw from on this device now. */
internal class LiveTiles(
    val data: Map<String, JsonObject> = emptyMap(),
    val states: Map<String, TileState> = emptyMap(),
    val inputs: Map<String, JsonObject> = emptyMap(),
    val readings: Map<InputKey, InputReading> = emptyMap(),
    val appReads: Map<String, Map<String, List<AppRead>>> = emptyMap(),
)

private data class Live(
    val data: JsonObject?,
    val inputs: JsonObject,
    val remembered: TileState?,
    val placed: TileProgram,
    val readings: Map<String, InputReading>,
    val appReads: Map<String, List<AppRead>>,
)

private data class Held(val content: AccountContent?, val status: TileAgentStatus, val troubles: Map<String, TileTrouble>, val asks: TileLineAsk?)

private data class Asked(val look: TileLook, val program: TileProgram?, val approved: Set<String>, val settings: Map<String, FieldValue>) {
    fun at(size: TileSize) = copy(look = look.copy(size = size))

    fun drawsAs(other: Asked?) = other != null && other.at(look.size) == this
}

private class Loaded(val runner: TileRunner, val program: TileResult<Program>, val shared: Live?, val sources: List<TileSourceState>)

private class Sketch(val preview: TilePreview, val late: Boolean = false)

private class Late(val from: Any, val retried: Int)

private class Sketches(val tile: String?, val sizes: Set<TileSize>) {
    private val latest = mutableMapOf<TileSize, TilePreview>()
    private val current = mutableMapOf<TileSize, TilePreview>()
    private val late = mutableSetOf<TileSize>()
    private var of: Asked? = null
    private var drawnFrom: Any? = null
    var whole = false

    fun turnTo(asked: Asked) {
        if (!asked.drawsAs(of)) current.clear()
        of = asked
    }

    fun toDraw(from: Any, wanted: List<TileSize>): List<TileSize> {
        val again = from == drawnFrom
        drawnFrom = null
        return if (again) wanted.filter { it in late } else wanted
    }

    fun put(size: TileSize, sketch: Sketch) {
        latest[size] = sketch.preview
        current[size] = sketch.preview
        if (sketch.late) late += size else late -= size
    }

    fun lateAfter(from: Any, last: Late?): Late? {
        drawnFrom = from
        if (late.isEmpty()) return null
        return Late(from, if (last?.from == from) last.retried + 1 else 0)
    }

    fun lastAt(size: TileSize) = latest[size] ?: TilePreview()

    fun shown(): Map<TileSize, TilePreview> = current.toMap()
}

private class Program(val declared: TileDeclaration, val states: Map<String, JsonObject>, val toned: Boolean, val late: Boolean)

/** The name a card has `program` under as a program widget; null when it goes on the card as a scene or a look. */
internal fun TileDeclaration.programName(program: TileProgram): String? = program.name.ifBlank { name }.takeIf { api != null && lookOf == null }

private fun AccountContent?.shownLayouts(): List<Layout> = this?.openCards.orEmpty().mapNotNull { it.layout }

/** `program` is `stored` with what the owner set in the panel. */
private class Placement(val stored: StoredTile, val program: TileProgram, val declared: TileDeclaration?, val binding: TileBinding?, val ref: ElementRef) {
    val programName = declared?.programName(program)

    fun over(held: AccountContent, tile: String, lineOwner: ByteString?): StoredTile {
        val before = held.storedTile(tile)?.program()?.choices.orEmpty()
        val set = program.copy(choices = if (binding == null) before else binding.choicesIn(held, before, lineOwner))
        return stored.keepingOrigin(held, tile).setLike(set, held.setupOf(tile))
    }
}

/** The custom tiles as the screens see them, over the bench, the programs this device draws and the account. */
internal class CustomTileFacade(
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val config: StateFlow<Config>,
    private val device: () -> ByteString?,
    private val activeDevices: () -> Set<ByteString>,
    private val hasShell: Boolean,
    private val bench: TileBench,
    statuses: StateFlow<Map<String, TileStatus>>,
    awaitedDrawings: Flow<Map<String, Device>>,
    private val live: Flow<LiveTiles>,
    private val readings: (Set<String>) -> Flow<Map<String, Element>>,
    private val act: suspend (String, String, JsonPrimitive?, RoomId?) -> OwnAct?,
    private val undo: (String, TileTurn) -> Unit,
    private val takeBack: (String, List<ByteString>) -> Unit,
    private val friends: FriendTiles?,
    private val editAccount: suspend ((AccountContent) -> AccountContent) -> Unit,
    private val editConfig: suspend ((Config) -> Config) -> Unit,
    private val engine: kotlinx.coroutines.CoroutineDispatcher = TileRunner.engineThread,
    override val cards: CustomCards? = null,
    private val loadBudget: Duration = LOAD_BUDGET,
    ownCanvases: StateFlow<Map<CanvasSlot, TileArt>> = MutableStateFlow(emptyMap()),
    private val asks: TileAsks? = null,
    awaitedHosts: StateFlow<Map<String, List<AllowedHost>>> = MutableStateFlow(emptyMap()),
    private val newApi: () -> Boolean = TileApi::open,
) : CustomTiles {
    override val canvases: StateFlow<Map<CanvasSlot, TileArt>> = friends?.canvases?.let { theirs ->
        env.derived(ownCanvases, theirs) { ownCanvases.value + theirs.value }
    } ?: ownCanvases

    private val programs = MutableStateFlow<Map<Pair<String, String>, Program>>(emptyMap())
    private val drawn = MutableStateFlow<Map<Asked, TilePreview>>(emptyMap())
    private val asked = MutableStateFlow<Map<String, String>>(emptyMap())
    private val rebindings = mutableMapOf<String, TileRebinding>()

    private val troubles = combine(statuses, awaitedHosts, awaitedDrawings) { statuses, hosts, drawings ->
        val stopped = statuses.mapNotNull { (tile, status) -> status.trouble()?.let { tile to it } }.toMap()
        val waiting = hosts.filterKeys { stopped[it] !is TileTrouble.AwaitsApproval }.mapValues { TileTrouble.AwaitsHosts(it.value) }
        drawings.mapValues { TileTrouble.AwaitsDrawing(it.value) } + stopped + waiting
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val view: StateFlow<CustomTilesView> =
        combine(content, bench.status, troubles, bench.lines.asked, ::Held)
            .transformLatest { (content, status, troubles, asks) ->
                while (true) {
                    emit(view(content, status, troubles).copy(asks = asks))
                    val now = env.clock.now()
                    val next = content?.tile_wishes?.values.orEmpty().mapNotNull { it.heldUntil() }.filter { it > now }.minOrNull() ?: break
                    delay(next - now)
                }
            }
            .stateIn(env.scope, SharingStarted.Eagerly, CustomTilesView())

    override var tileAgentHost: TileAgentHost? = null

    override val tour: TileTour = LocalTileTour(env.clock, engine)

    private var examples: List<Scene>? = null

    private fun view(content: AccountContent?, status: TileAgentStatus, troubles: Map<String, TileTrouble>): CustomTilesView {
        if (content == null) return CustomTilesView()
        val (unnamed, named) = content.tile_wishes.filterValues { it.card.model() == null }.entries.partition { it.value.open_ != null }
        val tiles = (content.tileIds + content.versionedTiles + named.map { it.key }).distinct().sorted().map { id ->
            val versions = content.heldVersions(id)
            val placed = content.storedTile(id)
            val offered = if (newApi()) content.versionsToChoose(id) else versions
            CustomTile(
                id = id,
                name = placed?.name ?: versions.lastOrNull()?.stored?.name.orEmpty(),
                setup = placed?.program()?.setup(),
                versions = offered.map { TileVersion(it.number, it.note, it.putAt?.toKotlinInstant() ?: Instant.DISTANT_PAST) },
                wish = content.tile_wishes[id]?.view(env.clock.now()),
                trouble = placed?.let { troubles[id] },
                onCard = placed?.let { on -> versions.lastOrNull { it.stored.untuned() == on.untuned() }?.number },
                request = content.ownerWords(id),
                old = newApi() && content.isOldTile(id),
                remadeNotPlaced = newApi() && content.isRemadeNotPlaced(id),
            )
        }
        val agent = content.tile_agent?.let {
            TileAgentView(it.client, DeviceId(it.device), status.takeIf { _ -> it.device == device() })
        }
        val requests = unnamed.sortedBy { it.key }.mapNotNull { (id, wish) -> wish.view(env.clock.now())?.let { UnnamedRequest(id, it) } }
        return CustomTilesView(tiles, agent, unnamed = requests)
    }

    private fun TileStatus.trouble(): TileTrouble? = when (this) {
        TileStatus.Drawn, TileStatus.Elsewhere -> null
        is TileStatus.AwaitsApproval -> TileTrouble.AwaitsApproval(lines)
        is TileStatus.AwaitsReading -> TileTrouble.AwaitsReading(reading, from, toUpdate)
        is TileStatus.NoData -> TileTrouble.NoData(message)
        is TileStatus.Failed -> TileTrouble.Failed(problem.describe())
    }

    override suspend fun exampleTiles(): List<Scene> = examples ?: drawExamples().also { examples = it }

    private suspend fun drawExamples(): List<Scene> = EXAMPLES.mapNotNull { name ->
        val code = checkNotNull(TileGuide.example(name))
        val input = TileInput(cols = 2, rows = 2, now = env.clock.now().toEpochMilliseconds())
        (TileRunner(name, code, thread = engine).render(input) as? TileResult.Ok)?.value
    }

    override fun newCustomTile(): String = bench.newTileId()

    override suspend fun askForTile(tile: String, text: String, madeAt: Instant?) = bench.wish(tile, text, madeAt)

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) =
        bench.open.ask(request, text, over, keepAs, makeup, madeAt, remakes)

    override suspend fun stopAsking(tile: String) = bench.stop(tile)

    override suspend fun answerQuestions(request: String, answers: Map<String, WishAnswer>) = bench.questions.answer(request, answers)

    override fun tilePreview(looks: Flow<TileLook>): Flow<TilePreview> = sketches(looks, ::listOf).map { it.values.single() }

    override fun tilePreviews(looks: Flow<TileLook>): Flow<Map<TileSize, TilePreview>> = sketches(looks) { (listOf(it) + TILE_SIZES).distinct() }

    /** Draws the newest look at `sizes` of its size, the first of them ahead of the rest. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun sketches(looks: Flow<TileLook>, sizes: (TileSize) -> List<TileSize>): Flow<Map<TileSize, TilePreview>> = flow {
        var held = Sketches(null, emptySet())
        val newest = MutableStateFlow<Asked?>(null)
        val drawing = MutableStateFlow<TileDeclaration?>(null)
        val late = MutableStateFlow<Late?>(null)
        val inputs = combine(looks, content, config, live, drawing.flatMapLatest(::readNow)) { look, content, config, live, read ->
            val settings = content?.tile_setups?.get(look.tile)?.settings.orEmpty()
            val asked = Asked(look, content.program(look.tile, look.version), config.approvedLines(look.tile), settings)
            Triple(asked, live.of(look, content.program(look.tile, null)), read)
        }.distinctUntilChanged()
        combine(inputs, late.retries()) { input, _ -> input }
            .onEach { (asked) -> newest.value = asked }
            .conflate()
            .collect { input ->
                val (asked, live, read) = input
                val wanted = sizes(asked.look.size)
                if (held.tile != asked.look.tile || held.sizes != wanted.toSet()) {
                    held = Sketches(asked.look.tile, wanted.toSet())
                    val kept = wanted.mapNotNull { size -> drawn.value[asked.at(size)]?.let { size to it } }
                    if (kept.size == wanted.size) {
                        held.turnTo(asked)
                        kept.forEach { (size, preview) -> held.put(size, Sketch(preview)) }
                        held.whole = true
                        emit(held.shown())
                    }
                }
                held.turnTo(asked)
                val loaded = loaded(asked, live)
                drawing.value = (loaded?.program as? TileResult.Ok)?.value?.declared
                val missing = held.toDraw(input, wanted)
                for ((index, size) in missing.withIndex()) {
                    // A first map is finished even when stale, or a dragged knob would never let one out.
                    if (index > 0 && held.whole && !asked.drawsAs(newest.value)) return@collect
                    val one = asked.at(size)
                    val sketch = preview(one, loaded, live, read, held.lastAt(size))
                    if (sketch.preview.problem == null) keep(one, sketch.preview)
                    held.put(size, sketch)
                    if (held.whole && (index == 0 || index == missing.lastIndex)) emit(held.shown())
                }
                if (!held.whole) {
                    held.whole = true
                    emit(held.shown())
                }
                late.update { held.lateAfter(input, it) }
            }
    }.conflate()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Flow<Late?>.retries(): Flow<Unit> = transformLatest { late ->
        if (late == null || late.retried >= PREVIEW_RETRIES) return@transformLatest
        delay(backoffDelay(late.retried, FIRST_RETRY, LONGEST_RETRY))
        emit(Unit)
    }.onStart { emit(Unit) }

    private fun LiveTiles.of(look: TileLook, placed: TileProgram?): Live? {
        if (placed == null || look.state != null) return null
        val read = readings.filterKeys { it.tile == look.tile }.mapKeys { it.key.input }
        val drawnFor = inputs[look.tile].orEmpty().let(::JsonObject)
        return Live(data[look.tile], drawnFor, states[look.tile], placed, read, appReads[look.tile].orEmpty())
    }

    /** Null for a broken program; throws when this device was too slow to tell what the program declares. */
    private suspend fun declared(tile: String, program: TileProgram): TileDeclaration? = when (val result = load(runner(tile, program), program)) {
        is TileResult.Ok -> result.value.declared
        is TileResult.Failed -> if (result.problem == TileProblem.Timeout) error("the program of $tile did not load in time") else null
    }

    private fun runner(tile: String, program: TileProgram) = TileRunner(tile, program.code, program.source, engine, loadBudget)

    /** Null shows the sample: a program with named inputs is not drawn from a part of them. */
    private fun readNow(declared: TileDeclaration?): Flow<JsonObject?> {
        if (declared == null || declared.readings.isEmpty() || declared.outsideNeeds.isNotEmpty()) return flowOf(null)
        val inputs = TileInputs(content.value?.devices?.firstOrNull { it.device_id == device() })
        return readings(declared.readings).map { tileData(declared, it, env.clock.now().toEpochMilliseconds(), inputs) }.distinctUntilChanged()
    }

    private fun keep(asked: Asked, preview: TilePreview) = drawn.update { held ->
        val next = held - asked + (asked to preview)
        if (next.size > KEPT_PREVIEWS) next - next.keys.first() else next
    }

    /** What every size of `asked` shares; null when there is no such program. */
    private suspend fun loaded(asked: Asked, live: Live?): Loaded? {
        val program = asked.program ?: return null
        val runner = runner(asked.look.tile, program)
        val result = load(runner, program)
        val declared = (result as? TileResult.Ok)?.value?.declared
        val shared = live?.takeIf { declared != null && it.placed.readsLike(declared, asked.look.tile) }
        val sources = if (shared != null && declared?.mixesDevices() == true) declared.sourceStates(asked.look.tile, runner, shared) else emptyList()
        return Loaded(runner, result, shared, sources)
    }

    private suspend fun TileDeclaration.sourceStates(tile: String, runner: TileRunner, live: Live): List<TileSourceState> {
        val hosts = (runner.fixedHosts(this, env.clock.now().toEpochMilliseconds()) as? TileResult.Ok)?.value.orEmpty()
        val account = content.value
        val drawer = account?.let { Elements.tilesOfAllDevices(it)[tile]?.firstOrNull()?.first?.bytes } ?: device()
        fun known(id: ByteString?) = account?.devices?.firstOrNull { it.device_id == id }
        // An address or a line of an older program is read where neither its time nor its failure is kept.
        return needs.filterValues { it.app != null || readsAcrossDevices }.flatMap { (name, need) ->
            if (need.app != null) {
                val input = TileSourceState(need.label.orEmpty(), need.app)
                val rows = live.appReads[name].orEmpty().mapNotNull { read ->
                    known(read.device)?.let { input.copy(device = it, accessory = read.accessory, at = read.at) }
                }
                return@flatMap rows.ifEmpty { listOf(input) }
            }
            val read = live.readings[name]
            val reader = if (read?.failed == true) read.failureDevice else read?.valueDevice
            val source = TileSourceState(
                need.label ?: hosts[name] ?: name,
                line = need.shell != null,
                device = known(reader ?: drawer),
                at = read?.value?.at?.toInstant(),
                failure = read?.takeIf { it.failed }?.failure,
            )
            listOf(source)
        }
    }

    private suspend fun TileProgram.readsLike(declared: TileDeclaration, tile: String) =
        (load(runner(tile, this), this) as? TileResult.Ok)?.value?.declared?.readsLike(declared) == true

    private suspend fun preview(asked: Asked, loaded: Loaded?, live: Live?, read: JsonObject?, last: TilePreview): Sketch {
        val (look, _, approved) = asked
        if (loaded == null) return Sketch(last.copy(problem = "there is no such version"))
        val now = env.clock.now()
        val known = when (val result = loaded.program) {
            is TileResult.Failed -> return Sketch(last.copy(problem = result.problem.describe()), result.problem == TileProblem.Timeout)
            is TileResult.Ok -> result.value
        }
        val named = look.state?.let(known.states::get)
        val placed = loaded.shared?.takeIf { named == null && it.data != null }
        val data = named ?: placed?.data ?: read
        val inputs = placed?.let { known.declared.inputStates(it.inputs) } ?: known.declared.inputsReadAt(now.toEpochMilliseconds(), data)
        val remembered = live?.takeIf { known.declared.stateful }?.let { it.remembered ?: TileState() }
        val rendered = loaded.runner.draw(
            TileInput(
                cols = look.size.cols,
                rows = look.size.rows,
                now = now.toEpochMilliseconds(),
                data = data,
                knobs = look.setup.knobs.toJson(),
                zoneMinutes = zoneMinutes(now),
                living = look.setup.living,
                remembered = remembered,
                tone = look.setup.tone.wire(),
                inputs = inputs,
                settings = known.declared.drawnSettings(asked.settings),
            ),
        )
        if (rendered is TileResult.Failed) {
            env.log.warn("tile_preview_failed", "tile" to look.tile, "size" to "${look.size.cols}x${look.size.rows}", "reason" to rendered.problem.logName)
        }
        val problem = (rendered as? TileResult.Failed)?.problem
        val art = (rendered as? TileResult.Ok)?.value
        val preview = TilePreview(
            scene = art?.published() ?: last.scene,
            art = if (art == null) last.art else art.takeIf { it.keepsBack() },
            knobs = knobs(known.declared.knobs, look.setup.knobs),
            settings = known.declared.settingsShown(asked.settings),
            states = known.states.keys.toList(),
            toned = known.toned,
            moves = known.declared.moves,
            unapproved = known.declared.lines - approved,
            problem = problem?.describe(),
            lookOf = known.declared.lookOf,
            inputs = known.declared.deviceInputs(),
            sources = loaded.sources,
        )
        return Sketch(preview, known.late || problem == TileProblem.Timeout)
    }

    private suspend fun load(runner: TileRunner, of: TileProgram): TileResult<Program> {
        val key = of.code to of.source
        programs.value[key]?.let { return TileResult.Ok(it) }
        val now = env.clock.now().toEpochMilliseconds()
        val declared = when (val result = runner.describe(now)) {
            is TileResult.Failed -> {
                env.log.warn("tile_program_not_loaded", "tile" to runner.tileId, "reason" to result.problem.logName)
                return result
            }

            is TileResult.Ok -> result.value
        }
        val states = runner.states(now)
        val toned = runner.toned(now)
        val late = TileResult.Failed(TileProblem.Timeout).let { it == states || it == toned }
        val program = Program(declared, (states as? TileResult.Ok)?.value.orEmpty(), (toned as? TileResult.Ok)?.value == true, late)
        if (!late) programs.update { if (it.size < KEPT_PROGRAMS) it + (key to program) else mapOf(key to program) }
        return TileResult.Ok(program)
    }

    override suspend fun tileRef(look: TileLook): ElementRef = placement(look).ref

    override suspend fun lookOf(look: TileLook): String? = placement(look).declared?.lookOf

    override suspend fun programName(look: TileLook): String? = placement(look).programName

    override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
        val placement = placement(look)
        val before = content.value?.storedTile(look.tile)?.program()
        val rebinding = before?.let { rebinding(look.tile, it, placement) }
        if (rebinding != null) rebindings[look.tile] = rebinding
        val here = checkNotNull(device()) { "no account" }
        editAccount { held ->
            val lineOwner = held.lineComputers(look.tile, here, activeDevices()).owner(null)
            val next = held.onCard(look.tile, placement.over(held, look.tile, lineOwner))
            val old = held.storedTile(look.tile)?.program()
            if (rebinding != null && old?.code == before.code && old.source == before.source) rebinding.onEveryCard(next) else next
        }
        if (hasShell) placement.declared?.lines.orEmpty().filter { it in approvedLines }.forEach { approveTileLine(look.tile, it) }
        return placement.ref
    }

    private suspend fun placement(look: TileLook): Placement {
        val stored = checkNotNull(content.value?.storedTile(look.tile, look.version)) { "no version ${look.version} of ${look.tile}" }
        val program = stored.program().with(look.setup)
        val declared = declared(look.tile, program)
        val here = checkNotNull(device()) { "no account" }
        val binding = declared?.boundIn(checkNotNull(content.value) { "no account" }, here, hasShell)
        return Placement(stored, program, declared, binding, ElementRef(element = TILE_PREFIX + look.tile, device = binding?.drawer ?: ByteString.EMPTY))
    }

    private suspend fun rebinding(tile: String, before: TileProgram, placement: Placement): TileRebinding? {
        val after = placement.program
        val sameKind = content.value.shownLayouts().all { it.holdsAs(tile, placement.programName) }
        if (sameKind && before.code == after.code && before.source == after.source) return null
        val old = declared(tile, before) ?: return null
        val new = declared(tile, after) ?: return null
        val reads = new.reads()
        if (sameKind && reads == old.reads() && new.app == old.app && new.mixesDevices() == old.mixesDevices()) return null
        val here = checkNotNull(device()) { "no account" }
        val app = content.value?.devices.orEmpty().readAtDrawer(new, here)
        return TileRebinding(tile, placement.stored, reads, here, placement.binding?.drawer, app, placement.programName)
    }

    override fun rebinding(tile: String): TileRebinding? = rebindings[tile]

    override suspend fun tuneTile(look: TileLook) = editAccount { held ->
        val placed = held.storedTile(look.tile) ?: return@editAccount held
        held.onCard(look.tile, placed.setLike(placed.program().with(look.setup), held.setupOf(look.tile)))
    }

    override suspend fun setTileSetting(tile: String, name: String, value: FieldValue?) = editSetup(tile) { setup ->
        val settings = if (value == null) setup.settings - name else setup.settings + (name to value)
        setup.copy(settings = settings)
    }

    override suspend fun setTileTapAdds(tile: String, amount: Double?) = editSetup(tile) { it.copy(tap_adds = amount) }

    override suspend fun setTileDayStart(tile: String, minutes: Int) = editSetup(tile) { it.copy(day_starts = minutes) }

    private suspend fun editSetup(tile: String, edit: (StoredSetup) -> StoredSetup) = editAccount { held ->
        held.copy(tile_setups = held.tile_setups + (tile to edit(held.tile_setups[tile] ?: StoredSetup())))
    }

    override suspend fun allowTileHosts(tile: String, hosts: List<AllowedHost>) = editAccount { it.allowing(tile, hosts) }

    override suspend fun approveTileLine(tile: String, line: String) {
        if (hasShell) takeLine(tile, line)
        editConfig { it.approving(tile, line) }
        bench.lines.answer(tile, line, allowed = true)
    }

    private suspend fun takeLine(tile: String, line: String) {
        val here = device() ?: return
        val program = content.value?.storedTile(tile) ?: return
        val inputs = declared(tile, program.program())?.needs.orEmpty().filterValues { it.shell == line }.keys
        if (inputs.isEmpty()) return
        editAccount { held -> held.withLinesTaken(tile, program, inputs, held.lineComputers(tile, here, activeDevices())) }
    }

    override fun leaveTileLine(tile: String, line: String) = bench.lines.answer(tile, line, allowed = false)

    override suspend fun removeCustomTile(tile: String) {
        editAccount { held ->
            held.copy(
                tiles = held.tiles - tile,
                custom_tiles = held.custom_tiles - tile,
                tile_versions = held.tile_versions.filterKeys { it.substringBeforeLast('/') != tile },
                tile_states = if (held.heldBySet(tile)) held.tile_states else held.tile_states - tile,
                tile_setups = if (held.heldBySet(tile)) held.tile_setups else held.tile_setups - tile,
                tile_drafts = held.tile_drafts.filterKeys { it.substringBeforeLast('/') != tile },
                tile_wishes = held.tile_wishes - tile,
            )
        }
        editConfig { it.forgettingLines(tile) }
    }

    override suspend fun tileTask(tile: String, text: String): String {
        asked.update { it + (tile to text) }
        val program = bench.program(tile)
        return buildString {
            appendLine(TileGuide.chatText())
            appendLine()
            appendLine("## The task")
            appendLine()
            appendLine(text)
            if (program != null) {
                appendLine()
                appendLine("The tile's program now:")
                for ((file, text) in listOf("tile.js" to program.code, "source.js" to program.source)) {
                    if (text.isEmpty()) continue
                    appendLine()
                    appendLine("$file:")
                    appendLine("```js")
                    appendLine(text.trimEnd())
                    appendLine("```")
                }
            }
            appendLine()
            append(ANSWER_FORM)
        }
    }

    override suspend fun pasteTile(tile: String, answer: String): TilePasted {
        val reply = answer.replace(quotedTask, "")
        val quotes = reply != answer
        val program = TileAnswer.of(reply)
            ?: return TilePasted.Problem("There is no tile({ ... }) program in the answer. Send the whole program in one code block.", quotes)
        return when (val put = bench.paste(tile, program.code, request = asked.value[tile], source = program.source)) {
            is TilePut.Added -> TilePasted.Added(put.version, forTheChat(put.findings.filter { it.fault }.map { it.problem.describe() }).ifEmpty { null })

            is TilePut.Refused -> TilePasted.Problem(
                forTheChat(listOf(put.reason) + put.findings.map { it.problem.describe() }),
                quotes,
            )
        }
    }

    override suspend fun actOnTile(tile: String, act: String, value: KnobValue?, room: RoomId?): TileActed? =
        when (val done = act(tile, act, value?.json(), room)) {
            is OwnAct.Turned -> TileActed.Taken(OwnTaps(tile, turn = done.turn))
            is OwnAct.Added -> TileActed.Taken(OwnTaps(tile, records = listOf(done.record)))
            is OwnAct.Refused -> TileActed.Refused(done.why)
            OwnAct.Failed, null -> null
        }

    override suspend fun tileAsk(tile: String, act: String): TileAsk? = asks?.ask(tile, act)

    override suspend fun answerTileAsk(tile: String, act: String, typed: FieldValue, value: KnobValue?, added: (TileUndo) -> Unit): TileAnswered =
        asks?.answer(tile, act, typed, value?.json()) { added(OwnTaps(tile, records = listOf(it))) } ?: TileAnswered.Unavailable

    override suspend fun touchTile(of: FriendTile, act: String, value: KnobValue?): TileTouched? = when (val touched = friends?.touch(of, act, value?.json())) {
        is FriendTouch.Taken -> TileTouched.Taken(FriendTurn(of, touched.n))
        FriendTouch.NotForFriends -> TileTouched.NotForFriends
        FriendTouch.WaitsForOwner -> TileTouched.WaitsForOwner
        null -> null
    }

    override suspend fun keepTileOpen(of: FriendTile): Nothing = friends?.keepOpen(of) ?: awaitCancellation()

    override fun undoTile(undo: TileUndo) {
        when (undo) {
            is OwnTaps -> {
                undo.turn?.let { undo(undo.tile, it) }
                takeBack(undo.tile, undo.records)
            }

            is FriendTurn -> friends?.undo(undo.of, undo.n) ?: Unit
        }
    }
}

private val TileProblem.logName get() = when (this) {
    is TileProblem.Syntax -> "syntax"
    is TileProblem.Thrown -> "thrown"
    TileProblem.Timeout -> "timeout"
    TileProblem.Memory -> "memory"
    is TileProblem.Crashed -> "crashed"
    else -> "other"
}

private fun AccountContent?.program(tile: String, version: Int?): TileProgram? = this?.storedTile(tile, version)?.program()

private fun AccountContent.onCard(tile: String, stored: StoredTile) = writtenToSets(tile, storedTile(tile), stored).withStoredTile(tile, stored)

private fun TileProgram.with(setup: TileSetup) =
    copy(knobs = setup.knobs.toJson().toStruct(), living = setup.living, tone = setup.tone.wire(), choices = choicesBy(setup.devices))

private const val HUE = "hue"

private fun TileTone?.wire() = when (this) {
    null -> ""
    is TileTone.Named -> name.lowercase()
    is TileTone.Hue -> "$HUE$degrees"
}

private fun toneOf(wire: String): TileTone? = TileTone.Named.entries.firstOrNull { it.wire() == wire }
    ?: wire.takeIf { it.startsWith(HUE) }?.drop(HUE.length)?.toIntOrNull()?.takeIf { it in 0..359 }?.let(TileTone::Hue)

private fun TileProgram.setup() = TileSetup(
    knobs = knobs.toJson().mapNotNull { (id, value) -> (value as? JsonPrimitive)?.knobValue()?.let { id to it } }.toMap(),
    tone = toneOf(tone),
    living = living,
    devices = choices.filterValues { !it.isOfLine }.mapValues { (_, choice) -> choice.from },
)

private fun JsonPrimitive.knobValue(): KnobValue? = when {
    isString -> KnobValue.Word(content)
    booleanOrNull != null -> KnobValue.Flag(booleanOrNull == true)
    else -> doubleOrNull?.let(KnobValue::Amount)
}

internal fun KnobValue.json(): JsonPrimitive = when (this) {
    is KnobValue.Amount -> JsonPrimitive(value)
    is KnobValue.Flag -> JsonPrimitive(value)
    is KnobValue.Word -> JsonPrimitive(value)
}

internal fun Map<String, KnobValue>.toJson() = JsonObject(mapValues { (_, value) -> value.json() })

private fun knobs(declared: JsonObject, set: Map<String, KnobValue>): List<TileKnob> = declared.mapNotNull { (id, spec) ->
    val fields = spec as? JsonObject ?: return@mapNotNull null
    fun primitive(name: String) = fields[name] as? JsonPrimitive
    val label = primitive("label")?.contentOrNull ?: id
    val value = set[id] ?: primitive("value")?.knobValue() ?: return@mapNotNull null
    val options = (fields["choice"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    when {
        options != null -> TileKnob.Choice(id, label, (value as? KnobValue.Word)?.value.orEmpty(), options)
        value is KnobValue.Flag -> TileKnob.Switch(id, label, value.value)
        value is KnobValue.Amount -> TileKnob.Slider(
            id = id,
            label = label,
            value = value.value,
            min = primitive("min")?.doubleOrNull ?: 0.0,
            max = primitive("max")?.doubleOrNull ?: value.value,
            step = primitive("step")?.doubleOrNull ?: 1.0,
            unit = primitive("unit")?.contentOrNull.orEmpty(),
        )
        else -> null
    }
}
