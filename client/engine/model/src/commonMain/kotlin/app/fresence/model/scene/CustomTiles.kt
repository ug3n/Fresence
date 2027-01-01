package app.fresence.model.scene

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.TileRebinding
import app.fresence.model.openTiles
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAsk
import fresence.content.v1.AllowedHost
import fresence.content.v1.Card
import fresence.content.v1.CardPlan
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.InputFailure
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishQuestion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant

sealed interface KnobValue {
    data class Amount(val value: Double) : KnobValue

    data class Flag(val value: Boolean) : KnobValue

    data class Word(val value: String) : KnobValue
}

/** The own tiles the card gives a room, by the device that draws each. */
fun Card.placedTiles(): List<ElementRef> = openTiles.filterNot { it.hasLook }.mapNotNull { it.programRef }

/** The value an act of a scene is run with. */
val Tap.knob: KnobValue? get() = number?.let(KnobValue::Amount) ?: text?.let(KnobValue::Word)

sealed interface TileKnob {
    val id: String
    val label: String

    data class Slider(
        override val id: String,
        override val label: String,
        val value: Double,
        val min: Double,
        val max: Double,
        val step: Double,
        val unit: String,
    ) : TileKnob

    data class Choice(override val id: String, override val label: String, val value: String, val options: List<String>) : TileKnob

    data class Switch(override val id: String, override val label: String, val value: Boolean) : TileKnob
}

sealed interface TileTone {
    enum class Named : TileTone { PRIMARY, ORANGE, GREEN, BLUE, PINK }

    /** Any hue of the colour wheel, 0 to 359 degrees. */
    data class Hue(val degrees: Int) : TileTone
}

/**
 * A `reading` the program takes from the user's devices, from several of them with `many` and from their `accessories` too;
 * `label` is empty when it has none.
 */
data class DeviceInput(val id: String, val label: String, val reading: String, val many: Boolean, val accessories: Boolean = false)

/**
 * What the user set on a tile; a knob left out has the program's default, a null `tone` or `living` is the program's own.
 * `devices` are by the id of a [DeviceInput], one left out reads the device that draws the tile.
 */
data class TileSetup(
    val knobs: Map<String, KnobValue> = emptyMap(),
    val tone: TileTone? = null,
    val living: Boolean? = null,
    val devices: Map<String, List<ElementRef>> = emptyMap(),
)

data class TileVersion(val number: Int, val note: String, val putAt: Instant)

sealed interface TileWishView {
    val text: String

    data class Waiting(override val text: String, val since: Instant) : TileWishView

    data class Working(override val text: String) : TileWishView

    /** The version it asked for is there, the agent may still make it better. */
    data class Improving(override val text: String) : TileWishView

    data class Failed(override val text: String) : TileWishView

    /** The plan of a card waits for the person, since `since`. */
    data class Planned(override val text: String, val since: Instant, val plan: CardPlan) : TileWishView

    /** The questions of the agent wait for the person, since `since`; [CustomTiles.answerQuestions] answers them. */
    data class Asked(override val text: String, val since: Instant, val questions: List<WishQuestion>) : TileWishView
}

/** What stops a placed tile; one that another device draws is in trouble only until its first drawing comes. */
sealed interface TileTrouble {
    data class AwaitsApproval(val lines: List<String>) : TileTrouble

    /** Each host would get the settings it names, by the name of a [TileSettingField]. */
    data class AwaitsHosts(val hosts: List<AllowedHost>) : TileTrouble

    /** `reading` has not come yet from the devices named in `from`; those in `toUpdate` cannot send it before an update. */
    data class AwaitsReading(val reading: String, val from: List<String>, val toUpdate: List<String> = emptyList()) : TileTrouble

    /** `drawer`, another device of the user, draws the tile and no drawing of it has come. */
    data class AwaitsDrawing(val drawer: Device) : TileTrouble

    data class NoData(val message: String) : TileTrouble

    data class Failed(val message: String) : TileTrouble
}

data class CustomTile(
    val id: String,
    val name: String,
    /** Null while the tile is not on the card. */
    val setup: TileSetup?,
    val versions: List<TileVersion>,
    val wish: TileWishView?,
    val trouble: TileTrouble?,
    val onCard: Int? = null,
    /** The owner's words the tile is asked for again with; empty when none are kept. */
    val request: String = "",
    val old: Boolean = false,
    val remadeNotPlaced: Boolean = false,
)

/** A request of [CustomTiles.ask] whose kind the agent has not named: it may become a tile, a card or a change of one. */
data class UnnamedRequest(val id: String, val wish: TileWishView)

enum class TileAgentStatus { AWAY, LISTENING, WORKING }

/** `here` is null unless the agent is connected to this computer. */
data class TileAgentView(val client: String, val device: DeviceId, val here: TileAgentStatus?)

/** A request the agent is known to answer well, offered under a short name. */
data class TileIdea(val name: String, val request: String)

/** A shell line an agent at work waits for the user to allow or leave. */
data class TileLineAsk(val tile: String, val line: String)

/** Null `ideas` leaves the choice of requests to offer to the page. */
data class CustomTilesView(
    val tiles: List<CustomTile> = emptyList(),
    val agent: TileAgentView? = null,
    val ideas: List<TileIdea>? = null,
    val asks: TileLineAsk? = null,
    val unnamed: List<UnnamedRequest> = emptyList(),
) {
    /**
     * A tap on the user's own `tile` is taken: it is set up and nothing stops it here. Another device's missing drawing
     * does not: the trouble is per tile, and another card may hold the one this device draws.
     */
    fun takesActs(tile: String) = tiles.any { it.id == tile && it.setup != null && (it.trouble == null || it.trouble is TileTrouble.AwaitsDrawing) }
}

/** A null `version` is the program on the card; a null `state` is what the card shows now, else what this device reads, else the sample. */
data class TileLook(val tile: String, val version: Int?, val size: TileSize, val state: String?, val setup: TileSetup)

/**
 * A setting of a program with the `value` it is drawn with, null while there is none. `unit`, `min` and `max` are of a
 * number; `choices` are titles by the stored key.
 */
data class TileSettingField(
    val name: String,
    val type: String,
    val label: String,
    val value: FieldValue?,
    val hint: String = "",
    val unit: String = "",
    val min: Double? = null,
    val max: Double? = null,
    val choices: Map<String, String> = emptyMap(),
) {
    // The value may be a key, which is in no log.
    override fun toString() = "TileSettingField($name, $type)"
}

data class TilePreview(
    val scene: Scene? = null,
    val knobs: List<TileKnob> = emptyList(),
    val settings: List<TileSettingField> = emptyList(),
    val inputs: List<DeviceInput> = emptyList(),
    val states: List<String> = emptyList(),
    val toned: Boolean = false,
    /** The program moves by itself, so there is a Motion switch. */
    val moves: Boolean = false,
    /** The shell lines the user has not approved on this device. */
    val unapproved: List<String> = emptyList(),
    val problem: String? = null,
    /** As in [CustomTiles.lookOf]. */
    val lookOf: String? = null,
    /** The whole drawing of the size, where [scene] lacks its canvases or closed links; drawn in place of [scene]. */
    val art: TileArt? = null,
    val sources: List<TileSourceState> = emptyList(),
)

/**
 * `reading` is set for a reading of the app, of the named `accessory` of `device` or of the device itself; `at` is of the
 * value the tile has from there, null while none came, `failure` of a try that came after it.
 */
data class TileSourceState(
    val name: String,
    val reading: String? = null,
    val line: Boolean = false,
    val device: Device? = null,
    val accessory: String? = null,
    val at: Instant? = null,
    val failure: InputFailure? = null,
)

sealed interface TilePasted {
    /** `problem` is what the check found in the added version, in words for the chat. */
    data class Added(val version: Int, val problem: String? = null) : TilePasted

    /** Words that can be sent back to the chat; a paste that `quotesTask` carries our own words, not only the chat's. */
    data class Problem(val text: String, val quotesTask: Boolean = false) : TilePasted
}

private val tileDeclaration = Regex("""\btile\s*\(\s*\{""")

fun declaresTile(text: String): Boolean = tileDeclaration.containsMatchIn(text)

interface TileUndo {
    val tile: String

    /** Takes back this tap and the [later] one of the same series. */
    fun then(later: TileUndo): TileUndo = this
}

/** What became of the owner's tap on their own tile. */
sealed interface TileActed {
    data class Taken(val undo: TileUndo) : TileActed

    data class Refused(val why: JournalRefusal) : TileActed
}

/** One tile of one member in one room. */
data class FriendTile(val room: RoomId, val owner: AccountId, val tile: String)

/** One size of a tile drawn on this device: an own one has no `owner`, and no `room` when it is drawn once for all rooms. */
data class CanvasSlot(val tile: String, val size: TileSize, val room: RoomId? = null, val owner: AccountId? = null)

/** What became of a touch on a member's tile. */
sealed interface TileTouched {
    data class Taken(val undo: TileUndo) : TileTouched

    data object NotForFriends : TileTouched

    /** No more touches fit until the owner folds those that wait. */
    data object WaitsForOwner : TileTouched
}

sealed interface TileAgentState {
    data object Off : TileAgentState

    /** `client` is the user's own program that connected with the token, never the one the app runs itself. */
    data class Serving(val url: String, val token: String, val client: String? = null) : TileAgentState {
        override fun toString() = "Serving(url=$url, client=$client)"
    }

    data class PortTaken(val port: Int) : TileAgentState
}

/** An agent program found on this computer. One that does not start from the app is started by the user in a terminal. */
data class TileAgentProgram(val id: String, val name: String, val starts: Boolean, val picked: Boolean)

/** The agent this computer runs for one wish, or how the last one ended. `agent` is the name of the program. */
sealed interface TileRun {
    val tile: String
    val agent: String

    /** `calledAt` is when the agent last used a tool, null while it has not; `looking` is while somebody new looks over what it stored. */
    data class Drawing(
        override val tile: String,
        override val agent: String,
        val startedAt: Instant,
        val calledAt: Instant? = null,
        val looking: Boolean = false,
    ) : TileRun

    /** `line` says why the stored tile reads nothing yet, null when it does. */
    data class Made(override val tile: String, override val agent: String, val card: Boolean, val line: TileLineLeft? = null) : TileRun

    data class Failed(override val tile: String, override val agent: String, val outOfTime: Boolean, val signedOut: Boolean = false) : TileRun

    /** It ended with the plan of a card still waiting for the person. */
    data class Waits(override val tile: String, override val agent: String) : TileRun
}

enum class TileLineLeft { UNALLOWED, BROKEN }

/** `more` keeps a model off the short list. */
data class TileAgentModel(val id: String, val name: String, val efforts: List<String>, val more: Boolean = false)

/** What one agent offers and what its next run takes; no models means the program picks its own. */
data class TileAgentModels(val models: List<TileAgentModel> = emptyList(), val model: String? = null, val effort: String? = null)

const val REQUEST_PICTURES_MAX = 3

/** A larger file is refused unread. */
const val REQUEST_PICTURE_MAX_BYTES = 20 * 1024 * 1024

/** A picture that goes with a request: scaled down, re-encoded as WebP, without metadata. */
class RequestPicture(val bytes: ByteArray)

enum class PictureRefusal { TOO_MANY, TOO_LARGE, NOT_A_PICTURE }

sealed interface PictureRead {
    data class Taken(val picture: RequestPicture) : PictureRead

    data class Refused(val why: PictureRefusal) : PictureRead
}

/** Reference pictures of requests. They stay on this computer for as long as the tile or card they were given for. */
interface RequestPictures {
    /** Nothing is stored yet; `held` is how many pictures the request already has in hand. */
    suspend fun read(bytes: ByteArray, held: Int): PictureRead

    /** Call before the request made at `at` is asked. The tile or card takes them once it is answered. False when not stored. */
    suspend fun keep(request: String, at: Instant, pictures: List<RequestPicture>): Boolean

    suspend fun forget(request: String)

    /** For the agent: what came with the request that stands, else what the tile or card has. */
    suspend fun of(request: String): List<RequestPicture>

    /** Only what came with the request that stands. */
    suspend fun attached(request: String): List<RequestPicture>
}

/** The agent programs of this computer and the one the user picked, shared by every place that starts one. */
interface AgentCatalog {
    /** Looks on the disk each time and runs nothing. */
    suspend fun agents(): List<TileAgentProgram>

    /** May run the program to read its catalog. */
    suspend fun models(agent: String): TileAgentModels = TileAgentModels()

    /** Remembered on this computer and taken by the next run; a null model or effort stays as it was. */
    suspend fun pick(agent: String, model: String?, effort: String?) {}
}

/** The endpoint on this computer through which the user's own agent connects, and the one agent the app runs itself. */
interface TileAgentHost : AgentCatalog {
    val state: StateFlow<TileAgentState>
    val run: StateFlow<TileRun?>

    /** The token and the port are made once and kept, so a line already given to an agent keeps working. */
    suspend fun connect()

    suspend fun disconnect()

    /** Null where no picture can go with a request. */
    val pictures: RequestPictures? get() = null

    /** Ends the key the user's own agent was given; a run of the app goes on. */
    suspend fun revoke() = disconnect()

    /** Only for a tap that names the agent. False when nothing started: a run is on, or the wish, the program or the endpoint is not there. */
    suspend fun start(tile: String, agent: String): Boolean

    suspend fun stop()

    /** The last words the agent of the current or the failed run printed. */
    fun said(): String
}

interface CustomTiles {
    val view: StateFlow<CustomTilesView>

    /** Null where this device cannot serve an agent. */
    val tileAgentHost: TileAgentHost?

    /** Null where this device cannot run tile programs. */
    val tour: TileTour? get() = null

    /**
     * The tiles drawn here that hold a canvas, each with its whole scene and the outlines its commands name. The scene of a
     * slot is drawn in place of the one in the tile's element, which has no canvas.
     */
    val canvases: StateFlow<Map<CanvasSlot, TileArt>> get() = MutableStateFlow(emptyMap())

    /** Null where this device cannot draw the custom tiles of a card. */
    val cards: CustomCards? get() = null

    /** The 2x2 scenes of a few example tiles, with sample data. */
    suspend fun exampleTiles(): List<Scene>

    fun newCustomTile(): String

    suspend fun askForTile(tile: String, text: String, madeAt: Instant? = null)

    /**
     * Asks under an id of [newCustomTile] for whatever the words are about, the agent names the kind: a tile or a card under
     * the same id, or a change of `over`, the card on show, seen as [CustomCard.askedAs]. A change of a card that is no saved
     * one keeps it under the name `keepAs` first. `makeup` is for a new card. `remakes` is the id of a built-in tile of `over`
     * the words are about: the agent gets its kind and settings.
     */
    suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant? = null, remakes: String? = null)

    /** Takes back what was asked under `tile`, also after the agent made it a change of a card. */
    suspend fun stopAsking(tile: String)

    /**
     * Answers all the questions of a request, by question id, for a tile or a card. The request waits for an agent again:
     * where one runs, [TileAgentHost.start] follows. False when nothing was stored.
     */
    suspend fun answerQuestions(request: String, answers: Map<String, WishAnswer>): Boolean = false

    /** Draws the newest of `looks` on this device while collected; the last good scene stays. */
    fun tilePreview(looks: Flow<TileLook>): Flow<TilePreview>

    /**
     * [tilePreview] at every size a tile takes, the look's own drawn first. A map holds one program and look, except that a size
     * that fails keeps its last good scene; after a change it may lack the sizes not drawn yet.
     */
    fun tilePreviews(looks: Flow<TileLook>): Flow<Map<TileSize, TilePreview>>

    /** The ref [placeTile] of the same look returns, without writing anything. */
    suspend fun tileRef(look: TileLook): ElementRef

    /** The built-in tile the program of `look` is drawn over, by its name in the program; null for a tile of its own. */
    suspend fun lookOf(look: TileLook): String? = null

    /** The name a card has the tile under as a program widget; null for a tile that goes on a card as a scene or a look. */
    suspend fun programName(look: TileLook): String? = null

    /** `approvedLines` approves here only the lines among them that are the program's. */
    suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef

    /** How the last [placeTile] here that changed what `tile` reads moved its widgets, for layouts held outside the account. */
    fun rebinding(tile: String): TileRebinding? = null

    suspend fun tuneTile(look: TileLook)

    /** A null `value` goes back to the program's own. */
    suspend fun setTileSetting(tile: String, name: String, value: FieldValue?)

    /** The first number of a tapped record; null goes back to the program's own. */
    suspend fun setTileTapAdds(tile: String, amount: Double?)

    /** `minutes` after midnight. */
    suspend fun setTileDayStart(tile: String, minutes: Int)

    /** `hosts` are those the user was shown, not what the program asks by now. */
    suspend fun allowTileHosts(tile: String, hosts: List<AllowedHost>)

    suspend fun approveTileLine(tile: String, line: String)

    /** The user will not allow the line now; an agent waiting for it goes on without. */
    fun leaveTileLine(tile: String, line: String) {}

    suspend fun removeCustomTile(tile: String)

    suspend fun tileTask(tile: String, text: String): String

    suspend fun pasteTile(tile: String, answer: String): TilePasted

    /** `room` is where the tap was made; without one a shared tile takes the room acted on last. */
    suspend fun actOnTile(tile: String, act: String, value: KnobValue? = null, room: RoomId? = null): TileActed?

    /** Null when the tap goes to [actOnTile]. */
    suspend fun tileAsk(tile: String, act: String): TileAsk? = null

    /** [added] gets the way to take the entry back, once the answer has made one. */
    suspend fun answerTileAsk(tile: String, act: String, typed: FieldValue, value: KnobValue? = null, added: (TileUndo) -> Unit = {}): TileAnswered =
        TileAnswered.Unavailable

    /** A touch on a member's tile; null when nothing was done. */
    suspend fun touchTile(of: FriendTile, act: String, value: KnobValue? = null): TileTouched?

    /** Keeps a member's tile ready for touches until cancelled. */
    suspend fun keepTileOpen(of: FriendTile): Nothing

    fun undoTile(undo: TileUndo)
}
