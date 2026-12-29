package app.fresence.ui.factory

import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.scene.TileIdea
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing

enum class FactoryTool { DETAILS, TONE, SIZE, STATES }

sealed interface FactoryLine {
    data class Note(val text: String) : FactoryLine

    data object Working : FactoryLine

    /** The version with this `note` is on the page and the agent may still replace it. */
    data class Improving(val note: String, val looking: Boolean = false) : FactoryLine

    data object Waiting : FactoryLine

    data object Away : FactoryLine

    data object Failed : FactoryLine

    /** Nobody draws it until the user names an agent. */
    data object Unclaimed : FactoryLine

    /** The app runs `agent` for another tile, whose name is empty before its first version. */
    data class Busy(val agent: String, val tile: String, val card: Boolean = false) : FactoryLine

    /** The app runs `agent` for this tile; a `silent` one has not used a tool for a while. */
    data class Drawing(val agent: String, val silent: Boolean = false) : FactoryLine

    data class GaveUp(val agent: String, val outOfTime: Boolean, val signedOut: Boolean = false) : FactoryLine
}

enum class FactoryButton { PLACE, STOP, TAKE_BACK }

/** The request a new tile starts from. */
data class FirstWish(val text: String, val line: FactoryLine, val work: CardWork? = null)

/** The agents of this computer the app can start by a tap. */
data class Drawers(
    val found: List<TileAgentProgram> = emptyList(),
    val choosing: Boolean = false,
    /** The last words of an agent, while they are open. */
    val said: String? = null,
    /** What each of [found] offers, by its id; empty until a page asks. */
    val models: Map<String, TileAgentModels> = emptyMap(),
    /** False until the computer has been searched for agents. */
    val looked: Boolean = false,
) {
    /** Null before the first choice and when the chosen one is gone. */
    val picked: TileAgentProgram? get() = found.firstOrNull { it.picked && it.starts }

    /** Who a card is asked from, so that nobody is asked who draws it. */
    val chosen: TileAgentProgram? get() = found.firstOrNull { it.picked } ?: found.firstOrNull { it.starts } ?: found.firstOrNull()
}

sealed interface FactoryPage {
    /** Send passes the task to an AI app instead of asking an agent. */
    val handsOut: Boolean get() = false

    /** Null where the app starts no agent: on a phone, or while the user's own one listens. */
    val drawers: Drawers? get() = null

    /** Send opens the connection page, since nothing could take the request. */
    val needsAgent: Boolean get() = false

    /** A null `host` is a device that cannot serve an agent. */
    data class Connecting(
        val host: TileAgentState?,
        val examples: List<Scene> = emptyList(),
        val connected: Boolean = false,
        val program: AgentProgram = programOf(null),
        /** What the lines that start [program] name. */
        val models: TileAgentModels = TileAgentModels(),
    ) : FactoryPage

    /** With `begun` the request is already typed for the user, so no ready ideas are offered in its place. */
    data class FirstRequest(
        val away: Boolean,
        val begun: Boolean = false,
        val wish: FirstWish? = null,
        override val handsOut: Boolean = false,
        val ideas: List<TileIdea>? = null,
        override val drawers: Drawers? = null,
    ) : FactoryPage

    /** `problem` is what was wrong with the last answer, in the words for the chat; it stays while the next one is checked. */
    data class Chat(val problem: String?, val examples: List<Scene> = emptyList(), val checking: Boolean = false) : FactoryPage

    /** On a device that cannot serve an agent: the task goes to an AI app by hand, `handed` once it went, and the answer comes back by the clipboard. */
    data class Handoff(val examples: List<Scene> = emptyList(), val handed: Boolean = false, val refusal: Refusal? = null, val checking: Boolean = false) :
        FactoryPage {
        override val handsOut: Boolean get() = true
    }

    data class Stage(
        /** Oldest first, never empty. */
        val versions: List<TileVersion>,
        val shown: Int?,
        val line: FactoryLine,
        val preview: TilePreview,
        /** What each version shows, by number; the last one while a new one is computed. */
        val scenes: Map<Int, Scene>,
        val size: TileSize,
        val state: String?,
        val tone: TileTone?,
        /** The tile in each tone, empty until they are drawn. */
        val tones: Map<TileTone, Scene> = emptyMap(),
        val living: Boolean?,
        val knobs: List<TileKnob>,
        val tools: List<FactoryTool>,
        /** Null while no tool is open. */
        val tool: FactoryTool?,
        val working: Boolean,
        val button: FactoryButton,
        val linked: Boolean,
        /** The shell line the sheet asks about. */
        val approving: String?,
        override val handsOut: Boolean = false,
        /** What the check found in the pasted version shown, in words for the chat. */
        val problem: String? = null,
        val checking: Boolean = false,
        override val drawers: Drawers? = null,
    ) : FactoryPage {
        /** `working` locks the page until a version comes; an agent that improves the one shown leaves it open. */
        val atWork: Boolean get() = working || line is FactoryLine.Improving
    }

    /** A whole card that is about to be asked for; with a `wish` it waits, draws, has failed or was stopped. */
    data class CardAsk(
        val makeup: CardMakeup,
        val away: Boolean,
        val wish: FirstWish? = null,
        /** No computer has an agent linked, and a card has no way through a chat. */
        override val needsAgent: Boolean = false,
        val made: List<MadeCard> = emptyList(),
        override val drawers: Drawers? = null,
    ) : FactoryPage

    /** A laid out card, to use, to correct in words or to throw away. */
    data class CardDone(
        val card: CustomCard,
        val drawings: Map<String, SceneDrawing>,
        /** The correction being sent or held by the account, null when nothing was asked. */
        val wish: FirstWish?,
        val working: Boolean,
        val button: FactoryButton,
        override val needsAgent: Boolean = false,
        /** The name of the set the sheet asks about before it is thrown away. */
        val throwing: String? = null,
        override val drawers: Drawers? = null,
    ) : FactoryPage
}

/** What the user did on the page; everything else is derived. */
internal data class FactoryChoices(
    val size: TileSize,
    /** Null follows the newest version. */
    val turned: Int? = null,
    val tool: FactoryTool? = null,
    val state: String? = null,
    val knobs: Map<String, KnobValue> = emptyMap(),
    val tone: TileTone? = null,
    val living: Boolean? = null,
    /** The first request between the tap and the account that holds it. */
    val sent: String? = null,
    val connecting: Boolean = false,
    /** Null follows the agent that was connected last. */
    val program: AgentProgram? = null,
    val chat: Boolean = false,
    val handed: Boolean = false,
    val refusal: Refusal? = null,
    val checking: Boolean = false,
    /** The last pasted version, kept for what the check found in it. */
    val added: TilePasted.Added? = null,
    val approving: String? = null,
    /** The lines allowed on the sheets before the one on show. */
    val allowed: List<String> = emptyList(),
    val choosing: Boolean = false,
    /** The agent named by a tap, until its run is on. */
    val starting: String? = null,
    val said: String? = null,
    /** The id of the whole card the page is about, null while it is about a tile. */
    val card: String? = null,
    val makeup: CardMakeup = CardMakeup.MIX,
    val throwing: Boolean = false,
)

internal data class FactoryDrawing(
    val preview: TilePreview = TilePreview(),
    val scenes: Map<Int, Scene> = emptyMap(),
    val tones: Map<TileTone, Scene> = emptyMap(),
    /** The custom tiles of the cards on the page, by card id. */
    val cards: Map<String, Map<String, SceneDrawing>> = emptyMap(),
    val work: List<WorkTile> = emptyList(),
    /** The last tiles in work, until the stored card is drawn. */
    val held: Map<String, SceneDrawing> = emptyMap(),
) {
    fun after(last: FactoryDrawing): FactoryDrawing = copy(
        scenes = last.scenes + scenes,
        held = when {
            work.isNotEmpty() -> work.associate { it.id to it.drawing }
            cards != last.cards && cards.values.any { it.isNotEmpty() } -> emptyMap()
            else -> last.held
        },
    )
}

/** Full minutes: `silent` since the last call of the run, `minutes` since its start. */
internal class OwnAgents(
    val found: List<TileAgentProgram> = emptyList(),
    val run: TileRun? = null,
    val silent: Int = 0,
    val minutes: Int = 0,
    val models: Map<String, TileAgentModels> = emptyMap(),
) {
    fun offering(offered: Map<String, TileAgentModels>) = OwnAgents(found, run, silent, minutes, offered)

    fun modelsOf(program: AgentProgram): TileAgentModels = found.firstOrNull { it.name == program.name }?.let { models[it.id] } ?: TileAgentModels()
}

/** A null `own` is a device that cannot serve an agent. */
internal class FactoryWorld(
    val view: CustomTilesView,
    val host: TileAgentState?,
    val overdue: Boolean,
    val own: OwnAgents?,
    val cards: List<CustomCard> = emptyList(),
) {
    /** With no agent linked to this device either. */
    val handsOut: Boolean get() = host == null && view.agent == null

    /** The user's own agent is connected; the one the app runs takes no other wish. */
    val listened: Boolean
        get() = own?.run !is TileRun.Drawing && view.agent?.here.let { it == TileAgentStatus.LISTENING || it == TileAgentStatus.WORKING }

    fun drawers(choices: FactoryChoices): Drawers? = own?.takeUnless { listened }?.let { Drawers(it.found, choices.choosing, choices.said, it.models) }

    fun nameOf(wish: String): String = view.tiles.firstOrNull { it.id == wish }?.name ?: cards.firstOrNull { it.id == wish }?.title.orEmpty()
}

internal fun lookOf(id: String, tile: CustomTile?, choices: FactoryChoices): TileLook? {
    val version = tile?.shownVersion(choices) ?: return null
    val card = tile.setup
    return TileLook(
        tile = id,
        version = version,
        size = choices.size,
        state = choices.state,
        setup = TileSetup(
            knobs = card?.knobs.orEmpty() + choices.knobs,
            tone = choices.tone ?: card?.tone,
            living = choices.living ?: card?.living,
        ),
    )
}

private fun CustomTile.shownVersion(choices: FactoryChoices): Int? =
    choices.turned?.takeIf { turned -> versions.any { it.number == turned } } ?: versions.lastOrNull()?.number

internal fun factoryPage(id: String, world: FactoryWorld, drawing: FactoryDrawing, choices: FactoryChoices, examples: List<Scene>): FactoryPage {
    val tile = world.view.tiles.firstOrNull { it.id == id }
    val agent = world.view.agent
    val unmade = tile?.versions.orEmpty().isEmpty()
    val program = choices.program ?: programOf(agent?.client)
    return when {
        choices.chat -> FactoryPage.Chat(choices.refusal?.standing?.words, examples.takeIf { unmade }.orEmpty(), choices.checking)
        choices.connecting -> FactoryPage.Connecting(world.host, examples, world.listened, program, world.own?.modelsOf(program) ?: TileAgentModels())
        choices.handed -> FactoryPage.Handoff(examples, true, choices.refusal, choices.checking)
        choices.card != null -> cardPage(choices.card, world, drawing, choices)
        unmade -> unmadePage(id, tile, world, choices, examples)
        else -> stage(id, tile, world, drawing, choices)
    }
}

private fun unmadePage(id: String, tile: CustomTile?, world: FactoryWorld, choices: FactoryChoices, examples: List<Scene>): FactoryPage {
    val asked = tile?.wish?.text ?: choices.sent
    val drawers = world.drawers(choices)
    val away = world.view.agent?.here == TileAgentStatus.AWAY && drawers == null
    if (asked != null) {
        val unsent = if (drawers == null) FactoryLine.Waiting else FactoryLine.Unclaimed
        val wish = FirstWish(asked, wishLine(id, tile?.wish, world, choices) ?: unsent)
        return FactoryPage.FirstRequest(away, wish = wish, handsOut = world.handsOut, ideas = world.view.ideas, drawers = drawers)
    }
    if (world.handsOut) return FactoryPage.Handoff(examples)
    return FactoryPage.FirstRequest(away, ideas = world.view.ideas, drawers = drawers)
}

private fun stage(id: String, tile: CustomTile?, world: FactoryWorld, drawing: FactoryDrawing, choices: FactoryChoices): FactoryPage.Stage {
    val agent = world.view.agent
    val preview = drawing.preview
    val look = lookOf(id, tile, choices)
    val knobs = preview.knobs.map { it.turnedTo(look?.setup?.knobs?.get(it.id)) }
    val tools = listOfNotNull(
        FactoryTool.DETAILS.takeIf { knobs.isNotEmpty() || preview.moves },
        FactoryTool.TONE.takeIf { preview.toned },
        FactoryTool.SIZE,
        FactoryTool.STATES.takeIf { preview.states.isNotEmpty() },
    )
    val wish = tile?.wish
    val line = line(id, tile, world, choices, look?.version)
    return FactoryPage.Stage(
        versions = tile?.versions.orEmpty(),
        shown = look?.version,
        line = line,
        preview = preview,
        scenes = drawing.scenes,
        size = choices.size,
        state = choices.state?.takeIf { it in preview.states },
        tone = look?.setup?.tone,
        tones = drawing.tones,
        living = look?.setup?.living,
        knobs = knobs,
        tools = tools,
        tool = choices.tool?.takeIf { it in tools },
        working = wish is TileWishView.Working,
        button = if (line is FactoryLine.Drawing) FactoryButton.STOP else buttonFor(wish),
        linked = agent != null,
        approving = choices.approving,
        handsOut = world.handsOut,
        problem = choices.added?.takeIf { it.version == look?.version }?.problem,
        checking = choices.checking,
        drawers = world.drawers(choices),
    )
}

internal fun buttonFor(wish: TileWishView?): FactoryButton = when (wish) {
    is TileWishView.Working -> FactoryButton.STOP
    is TileWishView.Waiting -> FactoryButton.TAKE_BACK
    null, is TileWishView.Improving, is TileWishView.Failed -> FactoryButton.PLACE
}

private fun line(id: String, tile: CustomTile?, world: FactoryWorld, choices: FactoryChoices, shown: Int?): FactoryLine {
    val note = tile?.versions?.firstOrNull { it.number == shown }?.note.orEmpty()
    return wishLine(id, tile?.wish, world, choices, note) ?: FactoryLine.Note(note)
}

internal fun wishLine(id: String, wish: TileWishView?, world: FactoryWorld, choices: FactoryChoices, note: String = ""): FactoryLine? =
    choices.starting?.let { FactoryLine.Drawing(it) } ?: ownLine(id, wish, world, note) ?: agentLine(wish, world.view.agent, world.overdue, note)

/** Null when the line is not up to an agent the app starts. */
private fun ownLine(id: String, wish: TileWishView?, world: FactoryWorld, note: String): FactoryLine? {
    val own = world.own ?: return null
    val run = own.run
    val drawing = (run as? TileRun.Drawing)?.takeIf { it.tile == id }
    return when (wish) {
        null -> null
        is TileWishView.Improving -> FactoryLine.Improving(note, looking = true).takeIf { drawing?.looking == true }
        is TileWishView.Working -> drawing?.let { FactoryLine.Drawing(it.agent, own.silent > 0) }
        is TileWishView.Failed -> gaveUp(id, run)
        is TileWishView.Waiting -> gaveUp(id, run) ?: waitingLine(id, run, world)
    }
}

private fun gaveUp(id: String, run: TileRun?): FactoryLine? =
    (run as? TileRun.Failed)?.takeIf { it.tile == id }?.let { FactoryLine.GaveUp(it.agent, it.outOfTime, it.signedOut) }

private fun waitingLine(id: String, run: TileRun?, world: FactoryWorld): FactoryLine? = when {
    world.listened -> null
    run !is TileRun.Drawing -> FactoryLine.Unclaimed
    run.tile == id -> FactoryLine.Drawing(run.agent)
    else -> FactoryLine.Busy(run.agent, world.nameOf(run.tile), world.cards.any { it.id == run.tile })
}

private fun agentLine(wish: TileWishView?, agent: TileAgentView?, overdue: Boolean, note: String): FactoryLine? {
    val away = agent?.here == TileAgentStatus.AWAY || agent?.here == null && overdue
    return when (wish) {
        is TileWishView.Working -> FactoryLine.Working
        is TileWishView.Improving -> FactoryLine.Improving(note)
        is TileWishView.Failed -> FactoryLine.Failed
        is TileWishView.Waiting -> if (away) FactoryLine.Away else FactoryLine.Waiting
        null -> null
    }
}

private fun TileKnob.turnedTo(value: KnobValue?): TileKnob = when (this) {
    is TileKnob.Slider -> copy(value = (value as? KnobValue.Amount)?.value ?: this.value)
    is TileKnob.Choice -> copy(value = (value as? KnobValue.Word)?.value ?: this.value)
    is TileKnob.Switch -> copy(value = (value as? KnobValue.Flag)?.value ?: this.value)
}
