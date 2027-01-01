package app.fresence.demo

import app.fresence.demo.tiles.ReadyIdea
import app.fresence.demo.tiles.ideaIn
import app.fresence.model.RoomId
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.TileTrouble
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.UnnamedRequest
import app.fresence.model.scene.declaresTile
import app.fresence.model.scene.sceneElement
import app.fresence.ui.onboarding.sample.ref
import app.fresence.ui.onboarding.sample.wire
import fresence.content.v1.AllowedHost
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString.Companion.decodeBase64
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal class SampleProgram(
    val key: String,
    val name: String,
    val request: String,
    val shell: String?,
    val knobs: List<TileKnob>,
    val moves: Boolean,
    val states: List<String>,
)

internal class SampleScene(val program: String, val cols: Int, val rows: Int, val state: String?, val knob: Pair<String, KnobValue>?, val wire: String)

internal const val AGENT_CLIENT = "Demo agent"
private const val AGENT_URL = "http://127.0.0.1:8790/mcp"
private const val AGENT_TOKEN = "demo-token-not-a-secret"
internal const val READY_TILE_NOTE = "This is the demo: a ready tile, not the one you asked for"
private const val AGENT_WORDS = "Reading the guide of the tiles."
private const val TERMINAL_AGENT = "claude"
private val AGENT_PROGRAMS = mapOf("opencode" to "OpenCode", "codex" to "Codex", TERMINAL_AGENT to "Claude Code")
private val TAKEN_AFTER = 2.seconds
private val WRITTEN_AFTER = 3.seconds

private class Held(val program: SampleProgram, val tile: CustomTile, val shown: String? = null, val unnamed: Boolean = false)

private class Tap(override val tile: String, val before: String?) : TileUndo

/** The custom tiles of the demo: no engine, so every scene is one of the ready ones. */
abstract class SampleTiles internal constructor(
    private val tileClock: Clock,
    private val agentScope: CoroutineScope,
    servesAgent: Boolean,
    private val connected: TileAgentView? = null,
) : CustomTiles {
    private val held = MutableStateFlow(finishedTiles())
    private val shownView = MutableStateFlow(CustomTilesView(tilesOf(held.value), connected))
    private val approved = MutableStateFlow(emptyMap<String, String>())
    private val wishes = mutableMapOf<String, Job>()
    private val agentRun = MutableStateFlow<TileRun?>(null)
    private var made = 0

    override val view: StateFlow<CustomTilesView> = shownView

    override val tileAgentHost: TileAgentHost? = if (servesAgent) SampleHost() else null

    init {
        if (connected != null) {
            agentScope.launch {
                val ideas = ReadyIdea.entries.map { it.words() }
                shownView.update { it.copy(ideas = ideas) }
            }
        }
    }

    private inner class SampleHost : TileAgentHost {
        override val state = MutableStateFlow<TileAgentState>(TileAgentState.Off)

        override suspend fun connect() {
            state.value = TileAgentState.Serving(AGENT_URL, AGENT_TOKEN)
            shownView.update { it.copy(agent = agentView(TileAgentStatus.LISTENING)) }
        }

        override suspend fun disconnect() {
            stop()
            state.value = TileAgentState.Off
            shownView.update { it.copy(agent = null) }
        }

        override val run: StateFlow<TileRun?> = agentRun
        private val picked = MutableStateFlow<String?>(null)

        override suspend fun agents() = AGENT_PROGRAMS.map { (id, name) ->
            TileAgentProgram(id, name, starts = id != TERMINAL_AGENT, picked = id == picked.value)
        }

        override suspend fun start(tile: String, agent: String): Boolean {
            val asked = held.value[tile] ?: return false
            val wish = asked.tile.wish as? TileWishView.Waiting ?: return false
            if (agentRun.value is TileRun.Drawing || agent == TERMINAL_AGENT) return false
            val name = AGENT_PROGRAMS[agent] ?: return false
            picked.value = agent
            connect()
            wishes.remove(tile)?.cancel()
            agentRun.value = TileRun.Drawing(tile, name, tileClock.now())
            change(tile, asked.program, unnamed = false) { it.copy(wish = TileWishView.Working(wish.text)) }
            wishes[tile] = agentScope.launch {
                delay(WRITTEN_AFTER)
                addVersion(tile, asked.program, READY_TILE_NOTE)
                agentRun.value = null
            }
            return true
        }

        override suspend fun stop() {
            val tile = agentRun.value?.tile ?: return
            wishes.remove(tile)?.cancel()
            agentRun.value = null
            val asked = held.value[tile] ?: return
            change(tile, asked.program) { drawn -> drawn.copy(wish = drawn.wish?.let { TileWishView.Waiting(it.text, tileClock.now()) }) }
        }

        override fun said() = AGENT_WORDS
    }

    internal abstract fun agentView(status: TileAgentStatus): TileAgentView

    internal abstract fun keepTile(tile: String, name: String?)

    internal abstract fun showTile(tile: String, element: Element?)

    internal fun placedCoffee(): ElementRef {
        val tile = held.value.getValue("coffee")
        change(tile.tile.id, tile.program) { it.copy(setup = TileSetup()) }
        keepTile(tile.tile.id, tile.tile.name)
        draw(tile.tile.id)
        return ref(TILE_PREFIX + tile.tile.id)
    }

    override suspend fun exampleTiles(): List<Scene> = listOf("coffee", "water", "review").map { key ->
        readyScene(SAMPLE_PROGRAMS.first { it.key == key }, TileSize(2, 2), null, emptyMap())
    }

    override fun newCustomTile(): String = "new${++made}"

    override suspend fun askForTile(tile: String, text: String, madeAt: Instant?) = answer(tile, text, open = false)

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) =
        answer(request, text, open = true)

    /** The sample agent has ready tiles only, so it names every open request a tile. */
    private suspend fun answer(tile: String, text: String, open: Boolean) {
        wishes.remove(tile)?.cancel()
        val old = held.value[tile]?.program
        val idea = if (connected != null && old == null) ideaIn(text) else null
        val program = old ?: SAMPLE_PROGRAMS.firstOrNull { it.key == idea?.program } ?: unusedProgram()
        change(tile, program, unnamed = open) { it.copy(wish = TileWishView.Waiting(text, tileClock.now())) }
        wishes[tile] = agentScope.launch {
            delay(TAKEN_AFTER)
            change(tile, program, unnamed = false) { it.copy(wish = TileWishView.Working(text)) }
            listening(TileAgentStatus.WORKING)
            delay(WRITTEN_AFTER)
            addVersion(tile, program, idea?.note ?: READY_TILE_NOTE)
            listening(TileAgentStatus.LISTENING)
        }
    }

    override suspend fun stopAsking(tile: String) {
        wishes.remove(tile)?.cancel()
        agentRun.update { run -> run.takeUnless { it?.tile == tile } }
        listening(TileAgentStatus.LISTENING)
        val program = held.value[tile]?.program ?: return
        change(tile, program, unnamed = false) { it.copy(wish = null) }
        if (held.value[tile]?.tile?.versions?.isEmpty() == true) forget(tile)
    }

    override fun tilePreview(looks: Flow<TileLook>): Flow<TilePreview> = combine(looks, held, approved, ::preview).distinctUntilChanged()

    override fun tilePreviews(looks: Flow<TileLook>): Flow<Map<TileSize, TilePreview>> = combine(looks, held, approved) { look, held, approved ->
        TILE_SIZES.associateWith { preview(look.copy(size = it), held, approved) }
    }.distinctUntilChanged()

    private fun preview(look: TileLook, held: Map<String, Held>, approved: Map<String, String>): TilePreview {
        val tile = held[look.tile]
        if (tile == null || look.version != null && tile.tile.versions.none { it.number == look.version }) {
            return TilePreview(problem = "there is no such version")
        }
        val program = tile.program
        return TilePreview(
            scene = readyScene(program, look.size, look.state, look.setup.knobs),
            knobs = program.knobs.map { it.at(look.setup.knobs[it.id]) },
            states = program.states,
            moves = program.moves,
            unapproved = listOfNotNull(program.line?.takeIf { it != approved[look.tile] }),
        )
    }

    override suspend fun tileRef(look: TileLook): ElementRef = ref(TILE_PREFIX + look.tile)

    override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
        val tile = checkNotNull(held.value[look.tile]) { "no tile ${look.tile}" }
        tile.program.shell?.takeIf { it in approvedLines }?.let { line -> approved.update { it + (look.tile to line) } }
        change(look.tile, tile.program) { it.copy(setup = look.setup, onCard = look.version ?: it.onCard) }
        keepTile(look.tile, tile.tile.name)
        draw(look.tile)
        return tileRef(look)
    }

    override suspend fun setTileSetting(tile: String, name: String, value: FieldValue?) = Unit

    override suspend fun setTileTapAdds(tile: String, amount: Double?) = Unit

    override suspend fun setTileDayStart(tile: String, minutes: Int) = Unit

    override suspend fun allowTileHosts(tile: String, hosts: List<AllowedHost>) = Unit

    override suspend fun tuneTile(look: TileLook) {
        val tile = held.value[look.tile]?.takeIf { it.tile.setup != null } ?: return
        change(look.tile, tile.program) { it.copy(setup = look.setup) }
        draw(look.tile)
    }

    override suspend fun approveTileLine(tile: String, line: String) {
        val program = held.value[tile]?.program?.takeIf { it.shell == line } ?: return
        approved.update { it + (tile to line) }
        change(tile, program) { it }
        draw(tile)
    }

    override suspend fun removeCustomTile(tile: String) {
        wishes.remove(tile)?.cancel()
        approved.update { it - tile }
        forget(tile)
        keepTile(tile, null)
        showTile(tile, null)
    }

    override suspend fun tileTask(tile: String, text: String): String =
        "Write a Fresence tile.\n\n## The task\n\n$text\n\nAnswer with the whole program in one code block."

    override suspend fun pasteTile(tile: String, answer: String): TilePasted {
        if (!declaresTile(answer)) {
            val words = "There is no tile({ ... }) program in the answer. Send the whole program in one code block."
            return TilePasted.Problem(words, quotesTask = "## The task" in answer)
        }
        val program = held.value[tile]?.program ?: unusedProgram()
        return TilePasted.Added(addVersion(tile, program, READY_TILE_NOTE))
    }

    override suspend fun actOnTile(tile: String, act: String, value: KnobValue?, room: RoomId?): TileActed? {
        val shown = held.value[tile]?.takeIf { it.tile.setup != null } ?: return null
        val states = listOf(null) + shown.program.states.drop(1) + shown.program.states.take(1)
        show(tile, states[(states.indexOf(shown.shown) + 1) % states.size])
        return TileActed.Taken(Tap(tile, shown.shown))
    }

    override suspend fun touchTile(of: FriendTile, act: String, value: KnobValue?): TileTouched? = null

    override suspend fun keepTileOpen(of: FriendTile): Nothing = awaitCancellation()

    override fun undoTile(undo: TileUndo) {
        if (undo is Tap) show(undo.tile, undo.before)
    }

    private fun show(tile: String, state: String?) {
        held.update { all -> all[tile]?.let { all + (tile to Held(it.program, it.tile, state, it.unnamed)) } ?: all }
        draw(tile)
    }

    /** The shell line to approve; a page that runs nothing asks for no approval. */
    private val SampleProgram.line: String? get() = shell.takeIf { connected == null }

    private fun listening(status: TileAgentStatus) = shownView.update { it.copy(agent = it.agent?.copy(here = status)) }

    private fun unusedProgram(): SampleProgram {
        val used = held.value.values.map { it.program.key }.toSet()
        return SAMPLE_PROGRAMS.firstOrNull { it.key !in used } ?: SAMPLE_PROGRAMS.last()
    }

    private fun addVersion(tile: String, program: SampleProgram, note: String): Int {
        val number = (held.value[tile]?.tile?.versions?.lastOrNull()?.number ?: 0) + 1
        change(tile, program) { it.copy(versions = it.versions + TileVersion(number, note, tileClock.now()), wish = null) }
        draw(tile)
        return number
    }

    private fun change(tile: String, program: SampleProgram, unnamed: Boolean? = null, edit: (CustomTile) -> CustomTile) {
        held.update { all ->
            val old = all[tile] ?: Held(program, CustomTile(tile, program.name, null, emptyList(), null, null))
            val edited = edit(old.tile)
            val awaits = program.line?.takeIf { edited.setup != null && it != approved.value[tile] }
            val onCard = edited.setup?.let { edited.onCard ?: edited.versions.lastOrNull()?.number }
            val shown = edited.copy(trouble = awaits?.let { TileTrouble.AwaitsApproval(listOf(it)) }, onCard = onCard)
            all + (tile to Held(program, shown, old.shown, unnamed ?: old.unnamed))
        }
        publish()
    }

    private fun forget(tile: String) {
        held.update { it - tile }
        publish()
    }

    private fun publish() = shownView.update { it.copy(tiles = tilesOf(held.value), unnamed = unnamedOf(held.value)) }

    private fun draw(tile: String) {
        val drawn = held.value[tile]?.takeIf { it.tile.setup != null } ?: return
        val setup = checkNotNull(drawn.tile.setup)
        val at = wire(tileClock.now())
        val drawings = TILE_SIZES.map {
            SceneDrawing(cols = it.cols, rows = it.rows, scene = readyScene(drawn.program, it, drawn.shown, setup.knobs), observed_at = at)
        }
        showTile(tile, sceneElement(tile, drawings).takeIf { drawn.tile.trouble == null })
    }

    private fun finishedTiles(): Map<String, Held> {
        val now = tileClock.now()
        fun finished(key: String, vararg versions: TileVersion): Pair<String, Held> {
            val program = SAMPLE_PROGRAMS.first { it.key == key }
            return key to Held(program, CustomTile(key, program.name, null, versions.toList(), null, null))
        }
        val coffee = finished("coffee", TileVersion(1, "A cup that counts", now - 3.days), TileVersion(2, "Shakes past the limit", now - 2.days))
        if (connected != null) return mapOf(coffee)
        return mapOf(
            coffee,
            finished("water", TileVersion(1, "A glass that fills up", now - 1.days)),
            finished("gpu", TileVersion(1, "A lava lamp of the load", now - 5.hours)),
        )
    }
}

private fun tilesOf(held: Map<String, Held>): List<CustomTile> = held.values.filterNot { it.unnamed }.map { it.tile }.sortedBy { it.id }

private fun unnamedOf(held: Map<String, Held>): List<UnnamedRequest> =
    held.values.filter { it.unnamed }.mapNotNull { one -> one.tile.wish?.let { UnnamedRequest(one.tile.id, it) } }.sortedBy { it.id }

private fun readyScene(program: SampleProgram, size: TileSize, state: String?, knobs: Map<String, KnobValue>): Scene {
    fun distance(scene: SampleScene) = program.knobs.sumOf { knob ->
        val wanted = knobs[knob.id] ?: knob.default()
        val ready = scene.knob?.takeIf { it.first == knob.id }?.second ?: knob.default()
        if (knob is TileKnob.Slider && wanted is KnobValue.Amount && ready is KnobValue.Amount) {
            abs(wanted.value - ready.value) / (knob.max - knob.min)
        } else {
            if (wanted == ready) 0.0 else 1.0
        }
    }
    val nearest = SAMPLE_SCENES.filter { it.program == program.key }.minWith(
        compareBy<SampleScene>({ abs(it.cols - size.cols) }, { abs(it.rows - size.rows) }, { it.state != state }).thenBy(::distance),
    )
    return Scene.ADAPTER.decode(checkNotNull(nearest.wire.decodeBase64()))
}

private fun TileKnob.default(): KnobValue = when (this) {
    is TileKnob.Slider -> KnobValue.Amount(value)
    is TileKnob.Choice -> KnobValue.Word(value)
    is TileKnob.Switch -> KnobValue.Flag(value)
}

private fun TileKnob.at(set: KnobValue?): TileKnob = when (this) {
    is TileKnob.Slider -> copy(value = (set as? KnobValue.Amount)?.value ?: value)
    is TileKnob.Choice -> copy(value = (set as? KnobValue.Word)?.value ?: value)
    is TileKnob.Switch -> copy(value = (set as? KnobValue.Flag)?.value ?: value)
}
