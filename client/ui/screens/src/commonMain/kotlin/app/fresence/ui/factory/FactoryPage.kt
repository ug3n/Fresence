package app.fresence.ui.factory

import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.scene.TileIdea
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import fresence.content.v1.Scene

enum class FactoryTool { DETAILS, TONE, SIZE, STATES }

sealed interface FactoryLine {
    data class Note(val text: String) : FactoryLine

    data object Working : FactoryLine

    /** The version with this `note` is on the page and the agent may still replace it. */
    data class Improving(val note: String) : FactoryLine

    data object Waiting : FactoryLine

    data object Away : FactoryLine

    data object Failed : FactoryLine
}

enum class FactoryButton { PLACE, STOP }

/** The request a new tile starts from; `host` serves the agent on this device. */
data class FirstWish(val text: String, val line: FactoryLine, val host: TileAgentState.Serving? = null, val program: AgentProgram = programOf(null))

sealed interface FactoryPage {
    /** Send passes the task to an AI app instead of asking an agent. */
    val handsOut: Boolean get() = false

    data class Intro(val examples: List<Scene>) : FactoryPage

    /** A null `host` is a device that cannot serve an agent. */
    data class Connecting(
        val host: TileAgentState?,
        val examples: List<Scene> = emptyList(),
        val connected: Boolean = false,
        val program: AgentProgram = programOf(null),
    ) : FactoryPage

    /** With `begun` the request is already typed for the user, so no ready ideas are offered in its place. */
    data class FirstRequest(
        val away: Boolean,
        val begun: Boolean = false,
        val wish: FirstWish? = null,
        override val handsOut: Boolean = false,
        val ideas: List<TileIdea>? = null,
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
    ) : FactoryPage {
        /** `working` locks the page until a version comes; an agent that improves the one shown leaves it open. */
        val atWork: Boolean get() = working || line is FactoryLine.Improving
    }
}

/** What the user did on the page; everything else is derived. */
internal data class FactoryChoices(
    val size: TileSize,
    val begun: Boolean = false,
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
)

internal data class FactoryDrawing(
    val preview: TilePreview = TilePreview(),
    val scenes: Map<Int, Scene> = emptyMap(),
    val tones: Map<TileTone, Scene> = emptyMap(),
)

internal class FactoryWorld(val view: CustomTilesView, val host: TileAgentState?, val overdue: Boolean) {
    /** A device that cannot serve an agent, with no agent linked to it either. */
    val handsOut: Boolean get() = host == null && view.agent == null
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
    val asked = tile?.wish?.text ?: choices.sent
    val program = choices.program ?: programOf(agent?.client)
    val here = agent?.here == TileAgentStatus.LISTENING || agent?.here == TileAgentStatus.WORKING
    return when {
        choices.chat -> FactoryPage.Chat(choices.refusal?.standing?.words, examples.takeIf { unmade }.orEmpty(), choices.checking)
        choices.connecting -> FactoryPage.Connecting(world.host, examples, here, program)
        choices.handed -> FactoryPage.Handoff(examples, true, choices.refusal, choices.checking)

        unmade && asked != null -> {
            val line = wishLine(tile?.wish, agent, world.overdue) ?: FactoryLine.Waiting
            val wish = FirstWish(asked, line, world.host as? TileAgentState.Serving, program)
            FactoryPage.FirstRequest(agent?.here == TileAgentStatus.AWAY, choices.begun, wish, world.handsOut, world.view.ideas)
        }

        unmade && agent == null -> untried(world.host, examples)
        unmade -> FactoryPage.FirstRequest(agent?.here == TileAgentStatus.AWAY, choices.begun, ideas = world.view.ideas)
        else -> stage(id, tile, world, drawing, choices)
    }
}

private fun untried(host: TileAgentState?, examples: List<Scene>): FactoryPage =
    if (host == null) FactoryPage.Handoff(examples) else FactoryPage.Intro(examples)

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
    return FactoryPage.Stage(
        versions = tile?.versions.orEmpty(),
        shown = look?.version,
        line = line(tile, agent, world.overdue, look?.version),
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
        button = if (wish is TileWishView.Working || wish is TileWishView.Waiting) FactoryButton.STOP else FactoryButton.PLACE,
        linked = agent != null,
        approving = choices.approving,
        handsOut = world.handsOut,
        problem = choices.added?.takeIf { it.version == look?.version }?.problem,
        checking = choices.checking,
    )
}

private fun line(tile: CustomTile?, agent: TileAgentView?, overdue: Boolean, shown: Int?): FactoryLine {
    val note = tile?.versions?.firstOrNull { it.number == shown }?.note.orEmpty()
    return wishLine(tile?.wish, agent, overdue, note) ?: FactoryLine.Note(note)
}

private fun wishLine(wish: TileWishView?, agent: TileAgentView?, overdue: Boolean, note: String = ""): FactoryLine? {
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
