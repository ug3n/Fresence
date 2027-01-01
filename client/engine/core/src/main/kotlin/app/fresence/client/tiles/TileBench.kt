package app.fresence.client.tiles

import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.tiles.check.EndInput
import app.fresence.client.tiles.check.OptionEnd
import app.fresence.client.tiles.check.OwnInFacts
import app.fresence.client.tiles.check.TileAhead
import app.fresence.client.tiles.check.TileEnds
import app.fresence.client.tiles.check.addFault
import app.fresence.client.tiles.check.writtenSetting
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.NewVersion
import app.fresence.model.READ_BY
import app.fresence.model.StoredTile
import app.fresence.model.canvas.canvasCost
import app.fresence.model.drawingDevice
import app.fresence.model.heldVersions
import app.fresence.model.mixingDevice
import app.fresence.model.runsAs
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileDress
import app.fresence.model.scene.TileSize
import app.fresence.model.storedTile
import app.fresence.model.tileIds
import app.fresence.model.withStoredTile
import app.fresence.model.withVersion
import app.fresence.model.writtenToSets
import fresence.content.v1.DeviceKind
import fresence.content.v1.Scene
import fresence.content.v1.Tap
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileArt
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private val WORKING_FOR = 2.minutes
private val READY_FOR = 30.seconds
private val LINK_EVERY = 1.hours
private const val UNNAMED_AGENT = "agent"
private const val MAX_PROBLEM_CHARS = 300
private const val TIMEOUTS_TO_GIVE_UP = 3
private const val NEAR_MISSES_TOLD = 3
private const val PERCENT = 100
private const val STAMP_BYTES = 8

/** The state of the drawings made of what a shell line printed. */
const val PRINTED_STATE = "what the line printed"

/** Programs stored before a tile was two texts name their source inside `tile({ ... })`. */
private val oldSource = Regex("""\bsource\s*:\s*\{""")

enum class TileAgentStatus { AWAY, LISTENING, WORKING }

/**
 * `problem` is why the last program for this wish was refused, empty when there was none; `card` is set for a whole card,
 * `open` until the agent has named the kind of the request.
 */
data class TileWishHeld(
    val tile: String,
    val text: String,
    val problem: String = "",
    val card: CardMakeup? = null,
    val open: Boolean = false,
    val remakes: RemadeTile? = null,
    /** The person has not answered yet, no agent takes it. */
    val waits: Boolean = false,
    val asked: List<WishQuestion> = emptyList(),
    /** By question id. */
    val answers: Map<String, WishAnswer> = emptyMap(),
    /** The person answered or drew, and no agent has got that yet. */
    val unread: Boolean = false,
)

/** A request that is still to be made, under the id it has now; `free` once an agent can take it. */
data class WishStanding(val tile: String, val free: Boolean)

/** A built-in tile the user wants drawn another way; a null `look` is a kind that takes no look yet. */
data class RemadeTile(val tile: Widget, val look: LookSample?)

/** `name` is what `source({ look })` takes, `data` what its program gets, with as many rows as the tile shows. */
data class LookSample(val name: String, val data: JsonObject)

/** One wish taken for one run of an agent; it stands for nothing once the wish is stopped, asked anew or given back. */
class TileTaken internal constructor(val tile: String, val session: String, val madeAt: Instant?)

/** What was asked for a tile or a card; `madeAt` tells it from another request for the same one. */
data class TileRequest(val tile: String, val text: String, val madeAt: Instant?)

/** One drawing of the check; a null `state` is the sample. */
data class TilePlace(val size: TileSize, val living: Boolean, val state: String?)

/** A problem and every drawing it was seen in; none when the program fails before it draws. */
data class TileFinding(val problem: TileProblem, val seen: List<TilePlace>) {
    /** A note is weighed by the agent; everything else it has to fix. */
    val fault: Boolean get() = (problem as? TileLook)?.fault != false
}

/** A drawing the check made. */
data class TileDrawing(val place: TilePlace, val art: TileArt) {
    val scene: Scene get() = checkNotNull(art.sizes.single().scene)
}

private fun TileArt.look() = copy(facts = emptyList(), fact_sets = emptyList())

sealed interface TilePut {
    /**
     * `lines` are the shell lines of the program, `unapproved` those the user has not approved here;
     * `read` is what the program makes of the printed output; `friendsSee` are the labels of the record fields and settings
     * with no `friends` that a fact gives, for the owner to read before the tile is placed.
     */
    data class Added(
        val tile: String,
        val version: Int,
        val findings: List<TileFinding>,
        val unapproved: List<String>,
        val read: TileResult<JsonObject>?,
        val drawings: List<TileDrawing>,
        val lines: List<String> = emptyList(),
        val program: TileProgram? = null,
        val friendsSee: List<String> = emptyList(),
    ) : TilePut

    /** Nothing was stored. `takenBack` is a program for a request that is not asked any more. */
    data class Refused(
        val tile: String,
        val findings: List<TileFinding>,
        val reason: String,
        val drawings: List<TileDrawing> = emptyList(),
        val takenBack: Boolean = false,
    ) : TilePut
}

data class TileVersionSummary(val number: Int, val name: String, val note: String)

data class TileSummary(val tile: String, val name: String, val placed: Boolean, val versions: List<TileVersionSummary>)

/** What a request can still be about. `moved` is where a request typed under another id went; `loaded` once the account is read. */
data class RequestIds(
    val live: Set<String>,
    val moved: Map<String, String> = emptyMap(),
    val loaded: Boolean = false,
    val asked: Map<String, Asking> = emptyMap(),
)

/** The request that stands for an id; `answered` once a version of it is there. */
data class Asking(val madeAt: Instant, val answered: Boolean = false)

internal val AccountContent.versionedTiles: List<String> get() = (tile_drafts.keys + tile_versions.keys).map { it.substringBeforeLast('/') }

private fun AccountContent.requestIds() = RequestIds(
    live = tile_wishes.keys + tileIds + versionedTiles + saved_cards.keys,
    moved = tile_wishes.entries.filter { it.value.asked_as.isNotEmpty() }.associate { it.value.asked_as to it.key },
    loaded = main_card != null,
    asked = tile_wishes.entries.mapNotNull { (id, wish) -> wish.made_at?.let { id to Asking(it.toKotlinInstant(), answered = wish.version > 0) } }.toMap(),
)

/** Where the user's agent and the screen meet the custom tiles of the account: wishes, versions and the check of one. */
class TileBench(
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val approvedLines: (tile: String) -> Set<String>,
    internal val device: () -> ByteString?,
    private val edit: suspend ((AccountContent) -> AccountContent) -> Unit,
    private val engine: CoroutineDispatcher = TileRunner.engineThread,
    private val shell: TileShell? = null,
    internal val newOnly: () -> Boolean = { false },
) {
    internal val hasShell get() = shell != null

    val mainCardStyle: String? get() = content.value?.main_card?.layout?.style

    val lines = TileLines()

    /** The end of a call; an `idle` one was a wait that brought nothing, so the agent asks again or stops. */
    private class Call(val at: Instant, val idle: Boolean = false)

    /** The request a session was last given or answered for a tile, by the time it was made. */
    private data class Asked(val madeAt: Instant?, val answered: Boolean = false, val told: Boolean = false) {
        fun stands(wish: TileWish?) = if (wish == null) answered else wish.made_at?.toKotlinInstant() == madeAt
    }

    private data class Calls(
        val listening: Int = 0,
        val last: Map<String?, Call> = emptyMap(),
        val takenBy: Map<String, String?> = emptyMap(),
        val asked: Map<Pair<String?, String>, Asked> = emptyMap(),
        val runs: Set<String> = emptySet(),
    ) {
        val running: Set<String> get() = takenBy.filterValues { it in runs }.keys
    }

    private val calls = MutableStateFlow(Calls())

    /** By tile or card in work, the session that works on it. */
    internal val holders: Flow<Map<String, String?>> = calls.map { it.takenBy }.distinctUntilChanged()

    val status: StateFlow<TileAgentStatus> = combine(calls, content) { calls, content -> calls to content }
        .transformLatest { (calls, content) ->
            if (calls.listening > 0) {
                emit(TileAgentStatus.LISTENING)
                return@transformLatest
            }
            val taken = content?.tile_wishes?.values.orEmpty().mapNotNull { it.heldUntil() }
            val (idle, busy) = calls.last.values.partition { it.idle }
            val works = (taken + busy.map { it.at + WORKING_FOR }).maxOrNull()
            val ready = idle.maxOfOrNull { it.at + READY_FOR }
            for ((status, until) in listOf(TileAgentStatus.WORKING to works, TileAgentStatus.LISTENING to ready)) {
                val left = until?.minus(env.clock.now())?.takeIf { it.isPositive() } ?: continue
                emit(status)
                delay(left)
            }
            emit(TileAgentStatus.AWAY)
        }
        .stateIn(env.scope, SharingStarted.Eagerly, TileAgentStatus.AWAY)

    val requestIds: Flow<RequestIds?> = content.map { it?.requestIds() }.distinctUntilChanged()

    fun requestIdsNow(): RequestIds? = content.value?.requestIds()

    /** Emits as the requests of the account change, once they are read. */
    val wishChanges: Flow<Unit> = content.mapNotNull { it?.tile_wishes }.distinctUntilChanged().map { }

    /** The request made at [madeAt] and last seen under [tile]; null once it is made or taken back. */
    fun standing(tile: String, madeAt: Instant?): WishStanding? {
        val held = content.value ?: return null
        val id = held.wishId(tile)
        val wish = held.tile_wishes[id]?.takeIf { it.made_at?.toKotlinInstant() == madeAt && it.version == 0 } ?: return null
        return WishStanding(id, free = wish.stage(env.clock.now()) == WishStage.WAITING)
    }

    fun newTileId(): String = "t" + SecureRandomSource().bytes(5).joinToString("") { "%02x".format(it) }

    val cards = CardBench(this, env, content, approvedLines, edit, engine)

    val questions = QuestionBench(this, env, content, edit)

    suspend fun wish(tile: String, text: String, madeAt: Instant? = null) = edit {
        it.withoutDone().withWish(tile, TileWish(text = text, made_at = madeAt?.toJavaInstant() ?: now()))
    }

    val open = OpenBench(this, env, content, edit)

    suspend fun stop(tile: String) = edit { it.copy(tile_wishes = it.tile_wishes - it.wishId(tile)) }

    /** A call of the agent; `client` names the program when it is known, `session` tells one run of it from another. */
    suspend fun called(client: String? = null, session: String? = null) {
        calls.update { it.copy(last = it.last + (session to Call(env.clock.now()))) }
        val here = device() ?: return
        val held = content.value ?: return
        val link = held.tile_agent
        val name = client ?: link?.client ?: UNNAMED_AGENT
        val fresh = link != null && link.client == name && link.device == here &&
            link.seen_at?.toKotlinInstant()?.let { env.clock.now() - it < LINK_EVERY } == true
        if (!fresh) edit { it.copy(tile_agent = TileAgentLink(client = name, device = here, seen_at = now())) }
    }

    /** The program behind `session` is gone: it works on nothing, and the wishes it left without a version wait again. */
    suspend fun left(session: String) {
        val took = release(session)
        calls.update { it.copy(last = it.last - session, runs = it.runs - session) }
        putBack(took)
    }

    internal fun hold(tiles: Collection<String>, session: String?) = calls.update { it.copy(takenBy = it.takenBy + tiles.associateWith { session }) }

    internal fun AccountContent.inWork(id: String): TileWish? = wishInWork(id, env.clock.now(), calls.value.running)

    internal fun wishInWork(id: String): TileWish? = content.value?.inWork(id)

    internal fun AccountContent.withoutDone(): AccountContent = withoutMade(env.clock.now(), calls.value.running)

    internal fun letGo(tile: String) = calls.update { it.copy(takenBy = it.takenBy - tile) }

    /** The request `session` works on as `asked` stands under `id` from now on. */
    internal fun moved(asked: String, id: String, session: String?, wish: TileWish) {
        worked(id, session, wish, answered = false)
        if (id == asked) return
        calls.update { it.copy(takenBy = it.takenBy - asked, asked = it.asked - (session to asked)) }
    }

    private fun release(session: String?): Set<String> {
        val took = calls.value.takenBy.filterValues { it == session }.keys
        calls.update { it.copy(takenBy = it.takenBy - took) }
        return took
    }

    /** Takes the wish for `tile` alone, also one the agents gave up on; null when there is none to take. */
    suspend fun take(tile: String, session: String): TileTaken? {
        if (content.value == null) return null
        var taken: TileTaken? = null
        edit { held ->
            val wish = held.tile_wishes[tile]?.takeIf {
                it.waits_since == null && it.stage(env.clock.now()) in listOf(WishStage.WAITING, WishStage.FAILED)
            }
            taken = wish?.let { TileTaken(tile, session, it.made_at?.toKotlinInstant()) }
            if (wish == null) held else held.withWish(tile, wish.copy(taken_at = now(), given_up = 0))
        }
        if (taken != null) calls.update { it.copy(takenBy = it.takenBy + (tile to session), runs = it.runs + session) }
        return taken
    }

    /** What is still asked of the run that took it, null once nothing is. */
    fun asked(taken: TileTaken): TileWishHeld? = content.value?.let { held -> held.wishOf(taken)?.held(held.wishId(taken.tile), env.clock.now()) }

    private fun AccountContent.wishOf(taken: TileTaken): TileWish? {
        val id = wishId(taken.tile)
        return tile_wishes[id]?.takeIf { it.made_at?.toKotlinInstant() == taken.madeAt && calls.value.takenBy[id] == taken.session }
    }

    /** The request the next program or card under `id` answers. */
    fun requestFor(id: String): TileRequest? {
        val wish = wishInWork(id) ?: return null
        return TileRequest(id, wish.text, wish.made_at?.toKotlinInstant())
    }

    /** Why nothing is stored for `id` yet, null once its request has a kind. */
    fun unnamed(id: String): String? = "the kind of $id is not named yet: call request_kind first".takeIf {
        content.value?.tile_wishes?.get(id)?.open_ != null
    }

    /** False once the request that `session`, or the run that took `taken`, works on is not asked any more. */
    internal fun stillAsked(tile: String, session: String?, taken: TileTaken?): Boolean {
        val held = content.value ?: return true
        if (taken != null) return held.wishOf(taken) != null
        val asked = calls.value.asked[session to tile]
            ?: held.inWork(tile)?.let { Asked(it.made_at?.toKotlinInstant(), answered = it.version > 0) }
        return asked?.stands(held.tile_wishes[tile]) != false
    }

    /** `session` works on `wish`, so the wish is its own until it asks for the next one. */
    internal fun worked(tile: String, session: String?, wish: TileWish, answered: Boolean) {
        hold(listOf(tile), session)
        remember(session, mapOf(tile to Asked(wish.made_at?.toKotlinInstant(), answered)))
    }

    /** Gives back a wish that a run of an earlier start of the app left taken. */
    suspend fun putBackOnceLoaded(tile: String) {
        val held = content.first { it != null }
        putBack(listOf(checkNotNull(held).wishId(tile)))
    }

    /** When the request of `tile` was made, null when there is none. */
    suspend fun madeAtOnceLoaded(tile: String): Instant? {
        val held = checkNotNull(content.first { it != null })
        return held.tile_wishes[held.wishId(tile)]?.made_at?.toKotlinInstant()
    }

    /** Forgets the agent of this computer; one linked to another computer stays. */
    suspend fun unlink() {
        val here = device() ?: return
        if (content.value?.tile_agent?.device == here) edit { it.copy(tile_agent = null) }
    }

    /** The tiles whose request `session` still holds although it is not asked any more, each named once. */
    fun takenBack(session: String?): List<String> {
        val wishes = content.value?.tile_wishes.orEmpty()
        val gone = calls.value.asked.filter { (key, asked) -> key.first == session && !asked.told && !asked.stands(wishes[key.second]) }
        calls.update { it.copy(asked = it.asked + gone.mapValues { (_, asked) -> asked.copy(told = true) }) }
        return gone.keys.map { it.second }
    }

    private fun remember(session: String?, asked: Map<String, Asked>) =
        calls.update { held -> held.copy(asked = held.asked + asked.mapKeys { session to it.key }) }

    /** The waiting wishes, now marked taken; with none it waits up to `wait` for one. */
    suspend fun wishes(wait: Duration, session: String? = null): List<TileWishHeld> {
        called(session = session)
        val worked = release(session)
        change { it.settled(worked) }
        calls.update { held ->
            held.copy(listening = held.listening + 1, asked = held.asked.filterNot { (key, asked) -> key.first == session && asked.answered })
        }
        var ended: Call? = null
        try {
            val deadline = env.clock.monotonic() + wait
            while (true) {
                val taken = take()
                val left = deadline - env.clock.monotonic()
                if (taken.isNotEmpty() || !left.isPositive()) {
                    hold(taken.map { it.tile }, session)
                    val given = content.value?.tile_wishes.orEmpty()
                    remember(session, taken.associate { it.tile to Asked(given[it.tile]?.made_at?.toKotlinInstant()) })
                    ended = Call(env.clock.now(), idle = taken.isEmpty() && wait.isPositive())
                    return taken
                }
                val lapse = content.value?.tile_wishes?.values.orEmpty()
                    .filter { it.stage(env.clock.now()) == WishStage.MAKING }
                    .mapNotNull { it.heldUntil() }
                    .minOfOrNull { it - env.clock.now() }
                withTimeoutOrNull(minOf(left, lapse ?: left)) { content.first { held -> held?.tile_wishes?.values.orEmpty().any(::waits) } }
            }
        } finally {
            calls.update { it.copy(listening = it.listening - 1, last = ended?.let { end -> it.last + (session to end) } ?: (it.last - session)) }
        }
    }

    private fun waits(wish: TileWish): Boolean = wish.stage(env.clock.now()) == WishStage.WAITING

    private suspend fun change(edited: (AccountContent) -> AccountContent) {
        val held = content.value ?: return
        if (edited(held) != held) edit(edited)
    }

    /** Returns taken wishes to waiting, for an answer that never reached the agent. */
    suspend fun putBack(tiles: Collection<String>) = change { it.givenBack(tiles) }

    private suspend fun take(): List<TileWishHeld> {
        if (content.value?.tile_wishes?.values.orEmpty().none(::waits)) return emptyList()
        var taken = emptyList<TileWishHeld>()
        try {
            edit { held ->
                val waiting = held.tile_wishes.filterValues(::waits)
                taken = waiting.entries.sortedBy { it.value.made_at }
                    .map { it.value.held(it.key, env.clock.now()) }
                held.copy(tile_wishes = held.tile_wishes + waiting.mapValues { it.value.copy(taken_at = now()) })
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { putBack(taken.map { it.tile }) }
            throw e
        }
        return taken
    }

    fun list(): List<TileSummary> {
        val held = content.value ?: return emptyList()
        return (held.tileIds + held.versionedTiles).sorted().map { tile ->
            val versions = held.heldVersions(tile).map { TileVersionSummary(it.number, it.stored.name, it.note) }
            val placed = held.storedTile(tile)
            TileSummary(tile, placed?.name ?: versions.lastOrNull()?.name.orEmpty(), placed != null, versions)
        }
    }

    /** The program of one version, or of the one on the card when no number is given. */
    fun program(tile: String, version: Int? = null): TileProgram? {
        val held = content.value ?: return null
        val stored = held.storedTile(tile, version) ?: held.heldVersions(tile).lastOrNull()?.stored.takeIf { version == null }
        return stored?.program()
    }

    suspend fun drawings(tile: String, version: Int? = null): List<TileDrawing> {
        val program = program(tile, version) ?: return emptyList()
        val runner = TileRunner(tile, program.code, program.source, engine)
        val now = env.clock.now().toEpochMilliseconds()
        val declared = runner.describe(now) as? TileResult.Ok ?: return emptyList()
        return check(runner, declared.value, now).drawings
    }

    /** Whether the tile is drawn for each room with the names of its members. A program that cannot be read counts as one. */
    suspend fun drawsPerRoom(tile: String): Boolean {
        val program = program(tile) ?: return true
        val runner = TileRunner(tile, program.code, program.source, engine)
        val declared = runner.describe(env.clock.now().toEpochMilliseconds()) as? TileResult.Ok ?: return true
        return declared.value.isShared()
    }

    /** A program from the agent. It answers the wish in work, and the agent may put a better one in its place until it asks for the next wish. */
    suspend fun put(
        tile: String,
        code: String,
        name: String? = null,
        note: String = "",
        printed: String? = null,
        schemes: Map<String, TilePalette> = emptyMap(),
        session: String? = null,
        source: String? = null,
    ): TilePut {
        refusedPlain(tile)?.let { return it }
        val wish = wishInWork(tile)
        val asked = calls.value.asked[session to tile] ?: wish?.let { Asked(it.made_at?.toKotlinInstant(), answered = it.version > 0) }
        val offer = Offer(tile, code, source, name, note, printed, schemes, wish?.text, wish?.version?.takeIf { it > 0 })
        if (content.value?.let { asked?.stands(it.tile_wishes[tile]) } == false) return takenBack(tile)
        val put = answer(wish, offer) { asked?.stands(tile_wishes[tile]) != false }
        if (wish == null || put is TilePut.Refused && put.takenBack) return put
        hold(listOf(tile), session)
        remember(session, mapOf(tile to Asked(wish.made_at?.toKotlinInstant(), answered = put is TilePut.Added || wish.version > 0)))
        return put
    }

    /** A program from the run that took the wish; nothing is stored once that wish is no longer its own. */
    suspend fun put(
        taken: TileTaken,
        code: String,
        name: String? = null,
        note: String = "",
        printed: String? = null,
        schemes: Map<String, TilePalette> = emptyMap(),
        source: String? = null,
    ): TilePut {
        refusedPlain(content.value?.wishId(taken.tile) ?: taken.tile)?.let { return it }
        val wish = content.value?.wishOf(taken) ?: return takenBack(taken.tile)
        val offer = Offer(taken.tile, code, source, name, note, printed, schemes, wish.text, wish.version.takeIf { it > 0 })
        return answer(wish, offer) { wishOf(taken) != null }
    }

    private suspend fun answer(wish: TileWish?, offer: Offer, stands: AccountContent.() -> Boolean): TilePut {
        val tile = offer.tile
        val put = store(offer, stands) { version ->
            if (wish != null && tile_wishes[tile] == wish) withWish(tile, wish.madeAs(version, env.clock.now())) else this
        }
        if (wish != null && put is TilePut.Refused && !put.takenBack) {
            val broken = wish.brokenBy(put.problem(), env.clock.now())
            change { if (it.tile_wishes[tile] == wish) it.withWish(tile, broken) else it }
        }
        return put
    }

    /** A program the user brought from a chat; `request` is what they asked there. */
    suspend fun paste(tile: String, code: String, request: String?, source: String? = null): TilePut {
        refusedPlain(tile)?.let { return it }
        val wish = content.value?.tile_wishes?.get(tile)
        val offer = Offer(tile, code, source, request = request ?: wish?.text)
        return store(offer) { if (tile_wishes[tile] == wish) copy(tile_wishes = tile_wishes - tile) else this }
    }

    private fun isCard(id: String): Boolean = content.value?.let { id in it.saved_cards || it.tile_wishes[id]?.card.model() != null } == true

    /** A program with no card is for a tile only. */
    private fun refusedPlain(id: String): TilePut.Refused? {
        val why = unnamed(id) ?: "$id is a card: put each of its tiles with the card and the size of its place".takeIf { isCard(id) }
        return why?.let { TilePut.Refused(id, emptyList(), it) }
    }

    private class Offer(
        val tile: String,
        val code: String,
        /** Null when it was left out, empty to have none. */
        val source: String?,
        val name: String? = null,
        val note: String = "",
        val printed: String? = null,
        val schemes: Map<String, TilePalette> = emptyMap(),
        val request: String? = null,
        val replaces: Int? = null,
    )

    private suspend fun store(offer: Offer, stands: AccountContent.() -> Boolean = { true }, answer: AccountContent.(Int) -> AccountContent): TilePut {
        val tile = offer.tile
        fun refused(reason: String, findings: List<TileFinding> = emptyList(), drawings: List<TileDrawing> = emptyList()) =
            TilePut.Refused(tile, findings, reason, drawings)
        val held = content.value ?: return refused("no account is signed in on this device")
        if (!tileId.matches(tile)) return refused("a tile id is 1-40 of a-z, 0-9, _ and -")
        held.textsRefusal(offer)?.let { return refused(it) }
        val source = offer.source.orEmpty()
        val runner = TileRunner(tile, offer.code, source, engine)
        val now = env.clock.now().toEpochMilliseconds()
        val declared = when (val described = runner.describeNew(now)) {
            is TileResult.Failed -> return refused("the program does not start", listOf(TileFinding(described.problem, emptyList())))
            is TileResult.Ok -> described.value
        }
        held.declaredRefusal(offer, declared)?.let { return refused(it) }
        val check = check(runner, declared, now, offer.schemes)
        if (check.drawings.isEmpty()) return refused("the program draws in no size", check.findings)
        val program = TileProgram(name = offer.name ?: declared.name, request = held.requestOf(offer), code = offer.code, source = declared.kept(source))
        val added = NewVersion(program.storedAs(declared.api), offer.note, now(), stamp = SecureRandomSource().bytes(STAMP_BYTES).toByteString().hex())
        val before = offer.replaces?.let { held.storedTile(tile, it) }?.takeIf { sameSource(tile, it.program(), declared, now) }
        val hosts = (runner.fixedHosts(declared, now) as? TileResult.Ok)?.value?.let(declared::sentTo)
        val version = try {
            addVersion(tile, added, offer.replaces, before, stands) { allowingFirst(tile, declared, hosts).answer(it) }
        } catch (e: ClientError.Limit) {
            return refused("the account refuses the version: ${e.message}", check.findings, check.drawings)
        } ?: return takenBack(tile)
        val unapproved = declared.lines - approvedLines(tile)
        val read = offer.printed?.let { runner.readPrinted(it, declared, now) }
        return TilePut.Added(tile, version, check.findings, unapproved, read, check.drawings, declared.lines, program, check.friendsSee)
    }

    /**
     * Runs each shell line of a put program that the user lets the agent see the output of, waiting up to `patience` for
     * the answers, and checks the tile on what they print. Null when the program has no line or this device runs none.
     */
    suspend fun tryLines(
        put: TilePut.Added,
        patience: Duration,
        schemes: Map<String, TilePalette> = emptyMap(),
        sizes: List<TileSize> = TILE_SIZES,
    ): LinesTried? {
        if (put.lines.isEmpty()) return null
        val program = put.program ?: return null
        val runs = shell ?: return null
        val runner = TileRunner(put.tile, program.code, program.source, engine)
        val now = env.clock.now().toEpochMilliseconds()
        val declared = when (val described = runner.describe(now)) {
            is TileResult.Failed -> return LinesTried(put.lines.associateWith { LineTry.Broke(described.problem.describe()) })
            is TileResult.Ok -> described.value
        }
        val allowed = lines.ask(put.tile, put.lines, patience)
        val each = put.lines.associateWith { line ->
            when (allowed[line]) {
                null -> LineTry.Unanswered
                false -> LineTry.Left
                true -> runs.tried(line, runner, declared)
            }
        }
        val ran = each.values.filterIsInstance<LineTry.Ran>()
        if (ran.isEmpty()) return LinesTried(each)
        val sample = if (declared.needs.isEmpty()) JsonObject(emptyMap()) else JsonObject(sampleOf(runner, now))
        val missed = declared.needs.filterValues { it.shell != null }.keys.fold(sample) { data, name -> declared.withoutInput(data, name) }
        val whole = JsonObject(ran.fold(missed.toMap()) { data, one -> data + one.data })
        val drawings = Drawings(env.clock.now().toEpochMilliseconds(), runner, declared, schemes, sizes)
        for (place in places(PRINTED_STATE, drawings.sizes)) {
            drawings.draw(place, data = whole)?.let { drawings.look(place, it, declared.own) }
        }
        return LinesTried(each, drawings.found.list(), drawings.drawn)
    }

    private suspend fun TileShell.tried(line: String, runner: TileRunner, declared: TileDeclaration): LineTry {
        val printed = catchNonCancel({ return LineTry.Broke(it.message.orEmpty()) }) { run(line, SHELL_TIMEOUT) }
        return when (val read = runner.readLine(printed, line, declared, env.clock.now().toEpochMilliseconds())) {
            is TileResult.Failed -> LineTry.Broke(read.problem.describe())
            is TileResult.Ok -> LineTry.Ran(read.value)
        }
    }

    /** Null when nothing was added: the request the draft was made for no longer stands. */
    private suspend fun addVersion(
        tile: String,
        added: NewVersion,
        replaces: Int?,
        before: StoredTile?,
        stands: AccountContent.() -> Boolean,
        answer: AccountContent.(Int) -> AccountContent,
    ): Int? {
        var version: Int? = null
        edit { account ->
            if (!account.stands()) return@edit account
            val stored = added.stored.keepingOrigin(account, tile)
            val put = NewVersion(stored, added.note, added.putAt, added.stamp)
            val after = account.withoutDone().withVersion(tile, put, replaces).replacedOnCard(tile, before, stored)
            val number = replaces?.takeIf { after.storedTile(tile, it) == stored } ?: after.heldVersions(tile).last().number
            version = number
            after.answer(number)
        }
        return version
    }

    internal suspend fun TileRunner.describeNew(now: Long): TileResult<TileDeclaration> {
        val described = describe(now)
        val declared = (described as? TileResult.Ok)?.value ?: return described
        val why = when {
            declared.holdsRequest -> "request: the user's words are not part of a program, the whole room can read tile.js; leave it out"

            declared.api != null && !declared.shares && declared.acts.values.any { it.friends } ->
                "friends: an act with friends: true takes share(t) beside it, friends' devices get what it returns and nothing else"

            else -> return described
        }
        return TileResult.Failed(TileProblem.Thrown(why, null))
    }

    private fun takenBack(tile: String) = TilePut.Refused(tile, emptyList(), "the request was taken back", takenBack = true)

    private fun AccountContent.requestOf(offer: Offer): String =
        offer.request ?: (heldVersions(offer.tile).lastOrNull()?.stored ?: storedTile(offer.tile))?.request.orEmpty()

    private fun AccountContent.textsRefusal(offer: Offer): String? {
        val known = listOfNotNull(storedTile(offer.tile), heldVersions(offer.tile).lastOrNull()?.stored).map { it.program() }
        val written = writtenSetting(tile_setups[offer.tile]?.settings.orEmpty(), listOfNotNull(offer.code, offer.source))
        return when {
            written != null ->
                "the program holds what the user filled in the setting `$written`, and the whole room can read " +
                    "the program: take it out, the program gets it as a setting"
            offer.source == null && known.any { it.source.isNotEmpty() || oldSource.containsMatchIn(it.code) } ->
                "the tile has a source and this version came without source.js: send it too, or `source({})` to drop the source"
            else -> sizeRefusal(offer.code, offer.source.orEmpty(), NEW_API)
        }
    }

    private fun AccountContent.declaredRefusal(offer: Offer, declared: TileDeclaration): String? =
        sizeRefusal(offer.code, offer.source.orEmpty(), declared.api) ?: formatRefusal(offer.tile, declared, newOnly()) ?: noDeviceFor(declared)

    private fun AccountContent.noDeviceFor(declared: TileDeclaration): String? {
        val here = device() ?: return null
        if (declared.app.isEmpty() || devices.drawerOf(declared, here) != null) return null
        if (declared.sendsData() && devices.mixingDevice(here, declared.lines.isNotEmpty(), declared.app) != null) {
            return "a tile friends can tap takes readings of the device that draws it only, its data goes to the room, " +
                "and no device of the user has all of ${declared.app.joinToString { "`$it`" }}" +
                (if (declared.lines.isNotEmpty()) " and runs the shell line" else "") + ": leave out `friends` or the reading"
        }
        val missing = declared.app.filter { devices.drawingDevice(here, false, listOf(it)) == null }
        val named = missing.ifEmpty { declared.app.filter { it in READ_BY } }
        val where = named.joinToString { "`$it` is read by ${READ_BY[it].orEmpty().words()}" }
        val line = if (declared.lines.isNotEmpty()) ", and the shell line runs on a computer only" else ""
        val together = if (missing.isEmpty()) " at once" else ""
        return "no device of the user reads ${named.joinToString { "`$it`" }}$together: $where$line"
    }

    private fun Set<DeviceKind>.words() = sortedBy { it.value }.joinToString(" or ") { "a " + it.name.removePrefix("DEVICE_KIND_").lowercase() }

    private suspend fun sameSource(tile: String, program: TileProgram, declared: TileDeclaration, now: Long): Boolean {
        val before = (TileRunner(tile, program.code, program.source, engine).describe(now) as? TileResult.Ok)?.value
        return before?.readsLike(declared) == true
    }

    private suspend fun sampleOf(runner: TileRunner, now: Long): Map<String, JsonElement> = (runner.sample(now) as? TileResult.Ok)?.value.orEmpty()

    /** Draws the tile with each input that may be missing gone or old, for the programs that do not expect it. */
    private suspend fun drawGaps(drawings: Drawings, declared: TileDeclaration, now: Long) {
        val sample = JsonObject(sampleOf(drawings.runner, now))
        for ((name, need) in declared.needs) {
            if (need.app == null || need.optional) {
                val gap = declared.withoutInput(sample, name)
                places("without $name", drawings.sizes).forEach { place ->
                    drawings.draw(place, data = gap)?.let { drawings.weighCanvas(place, it) }
                }
            }
            if (!declared.readsAcrossDevices || declared.sendsData()) continue
            val at = Instant.fromEpochMilliseconds(now)
            val aged = if (need.app == null) oldInput(at) else oldReading(at)
            val old = JsonObject(declared.inputsReadAt(now, sample) + (name to aged))
            places("$name is old", drawings.sizes).forEach { place ->
                drawings.draw(place, data = sample, inputs = old)?.let { drawings.weighCanvas(place, it) }
            }
        }
    }

    private suspend fun checkAhead(drawings: Drawings, declared: TileDeclaration, states: Map<String, JsonObject>, now: Long) {
        val sample = sampleOf(drawings.runner, now).takeIf { it.isNotEmpty() }?.let(::JsonObject)
        val ahead = TileAhead(drawings.runner, declared, now, drawings.found::add, drawings::weighPrinted)
        for (state in listOf(null) + states.keys) {
            for (size in drawings.sizes) {
                if (drawings.givenUp) return
                ahead.check(TilePlace(size, living = false, state), state?.let(states::get) ?: sample)
            }
        }
    }

    private fun TileDeclaration.withoutInput(data: JsonObject, name: String) =
        JsonObject(if (needs.getValue(name).app != null || readsAcrossDevices) data - name else data + (name to failedInput()))

    private suspend fun LookSamples.sizesOfSample(runner: TileRunner, now: Long): List<TileSize> =
        sizes((sampleOf(runner, now)[LOOK_ROWS] as? JsonArray)?.size ?: 0)

    /** Draws a look with every set of rows in the sizes the built-in tile has for it. */
    private suspend fun LookSamples.drawRows(drawings: Drawings, own: Boolean, millis: Long) {
        val now = Instant.fromEpochMilliseconds(millis)
        val drawnFor = setsLike((sampleOf(drawings.runner, millis)[LOOK_ROWS] as? JsonArray).orEmpty().filterIsInstance<JsonObject>())
        if (drawnFor.isEmpty()) drawings.found.add(TileProblem.Thrown("sample: rows is one row with a kind, one of ${sets.keys.joinToString()}", null))
        for ((name, rows) in drawnFor) {
            for (size in sizes(rows.size)) {
                for (dress in SampleDresses) {
                    val state = if (dress.colorName == null) "rows: $name" else "labelled ${dress.colorName}: $name"
                    val shown = dress.colorName == null || dress == SampleDresses[1] && name == drawnFor.keys.last()
                    val place = TilePlace(size, living = false, state)
                    drawSet(drawings, place, rows, name, dress, own, shown, now)
                }
            }
        }
    }

    private suspend fun drawSet(
        drawings: Drawings,
        place: TilePlace,
        rows: List<SampleRow>,
        name: String,
        dress: TileDress,
        own: Boolean,
        shown: Boolean,
        now: Instant,
    ) {
        fun data(of: List<JsonObject>) = lookData(of, dress)
        val whole = drawings.draw(place, data = data(rows.map { it.data(now) })) ?: return
        drawings.look(place, whole, own, shown)
        val off = place.copy(state = "${place.state}, the last one off")
        drawings.draw(off, data = data(rows.dropLast(1).map { it.data(now) } + rows.last().off(now)))
            ?.let { drawings.look(off, it, own, shown) }
        for (row in rows.filter { it.probed }) {
            val stays = PROBED_LEVELS.any { level ->
                drawings.draw(place, data = data(rows.map { if (it == row) it.data(now, level) else it.data(now) }))?.look() == whole.look()
            }
            if (stays) drawings.found.add(TileLook.RowMissing("row ${rows.indexOf(row) + 1} of $name"), place)
        }
    }

    internal class Check(val findings: List<TileFinding>, val drawings: List<TileDrawing>, val friendsSee: List<String>)

    private class Drawings(
        private val now: Long,
        val runner: TileRunner,
        private val declared: TileDeclaration,
        private val schemes: Map<String, TilePalette>,
        val sizes: List<TileSize>,
    ) {
        val found = Findings()
        val drawn = mutableListOf<TileDrawing>()
        private val costs = mutableListOf<TileBudget.Drawn<TilePlace>>()
        private var timeouts = 0

        val givenUp get() = timeouts >= TIMEOUTS_TO_GIVE_UP

        suspend fun weigh() {
            if (givenUp) return
            runner.budget(now).use { it.over(costs) }.forEach { (place, cost) -> found.add(TileProblem.OverBudget(cost), place) }
        }

        suspend fun draw(
            place: TilePlace,
            data: JsonObject? = null,
            remembered: TileState? = null,
            inputs: JsonObject = declared.inputsReadAt(now, data),
        ): TileArt? {
            val input = TileInput(place.size.cols, place.size.rows, now, data = data, living = place.living, remembered = remembered, inputs = inputs)
            return draw(place, input)
        }

        suspend fun draw(place: TilePlace, at: EndInput): TileArt? {
            val input = TileInput(
                place.size.cols,
                place.size.rows,
                now,
                data = at.data,
                knobs = at.end?.knobs ?: JsonObject(emptyMap()),
                living = at.living,
                inputs = declared.inputsReadAt(now, at.data),
                settings = at.end?.settings ?: JsonObject(emptyMap()),
            )
            return draw(place, input)
        }

        private suspend fun draw(place: TilePlace, input: TileInput): TileArt? {
            val before = runner.used
            return drawUnweighed(place, input)?.also { costs += TileBudget.Drawn(place, input, runner.used - before) }
        }

        suspend fun drawUnweighed(place: TilePlace, input: TileInput): TileArt? {
            if (givenUp) return null
            return when (val result = runner.draw(input)) {
                is TileResult.Ok -> result.value

                is TileResult.Failed -> {
                    found.add(result.problem, place)
                    if (result.problem == TileProblem.Timeout) timeouts++
                    null
                }
            }
        }

        fun look(place: TilePlace, art: TileArt, own: Boolean, shown: Boolean = true) {
            val drawing = TileDrawing(place, art)
            if (shown) drawn += drawing
            val scene = drawing.scene
            val colours = schemes.flatMap { (name, palette) -> lookAtColours(scene, name, palette) }
            (lookAtScene(scene, place.size == TileSize(1, 1), own) + colours).forEach { found.add(it, place) }
            weighCanvas(place, art)
        }

        fun weighCanvas(place: TilePlace, art: TileArt) {
            val cost = canvasCost(TileDrawing(place, art).scene, art.outlines, glyphs = art.glyphs)
            cost.refusal?.let { found.add(TileLook.CostlyCanvas(it), place) }
        }

        fun weighPrinted(place: TilePlace, printed: JsonObject) {
            when (val art = tileArt(printed.toString(), place.size.cols, place.size.rows)) {
                is TileResult.Ok -> weighCanvas(place, art.value)
                is TileResult.Failed -> found.add(art.problem, place)
            }
        }
    }

    internal suspend fun check(
        runner: TileRunner,
        declared: TileDeclaration,
        now: Long,
        schemes: Map<String, TilePalette> = emptyMap(),
        sizes: List<TileSize> = TILE_SIZES,
    ): Check {
        val samples = declared.lookSamples
        val drawings = Drawings(now, runner, declared, schemes, samples?.sizesOfSample(runner, now) ?: sizes)
        val states = when (val named = runner.states(now)) {
            is TileResult.Ok -> named.value
            is TileResult.Failed -> emptyMap<String, JsonObject>().also { drawings.found.add(named.problem) }
        }
        for (state in listOf(null) + states.keys) {
            for (place in places(state, drawings.sizes)) {
                drawings.draw(place, data = state?.let(states::get))?.let { drawings.look(place, it, declared.own) }
            }
        }
        drawGaps(drawings, declared, now)
        checkAhead(drawings, declared, states, now)
        (runner.fixedHosts(declared, now) as? TileResult.Failed)?.let { drawings.found.add(it.problem) }
        samples?.drawRows(drawings, declared.own, now)
        val taps = drawings.drawn.filter { it.place.state == null }.flatMap { it.scene.taps() }
        drawEnds(drawings, declared, states.values, taps, now)
        drawings.weigh()
        runner.actEngine().use { kept ->
            for (act in declared.acts) {
                if (drawings.givenUp) break
                tryAct(drawings, kept, declared, act.toPair(), taps.firstOrNull { it.act == act.key }, now)
            }
        }
        if (!declared.own) weak(drawings)
        declared.lines.flatMap(::readByTools).distinct().forEach { drawings.found.add(it) }
        val friendsSee = ownInFacts(drawings, declared, states.values, now)
        return Check(drawings.found.list(), drawings.drawn, friendsSee)
    }

    private suspend fun ownInFacts(drawings: Drawings, declared: TileDeclaration, states: Collection<JsonObject>, now: Long): List<String> {
        if (drawings.drawn.none { it.art.facts.isNotEmpty() }) return emptyList()
        fun records(data: Map<String, JsonElement>) = (data["records"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val sample = null to records(sampleOf(drawings.runner, now))
        return OwnInFacts(drawings.runner, declared, drawings.sizes, now, drawings::drawUnweighed)
            .labels(listOf(sample) + states.map { it to records(it) })
            .onEach { drawings.found.add(TileLook.FriendsSee(it)) }
    }

    private suspend fun drawEnds(drawings: Drawings, declared: TileDeclaration, states: Collection<JsonObject>, taps: List<Tap>, now: Long) {
        val adds = declared.acts.filterValues { it.add }.keys
        drawings.runner.actEngine().use { engine ->
            suspend fun added(end: OptionEnd?) = adds.map { act ->
                val none = JsonObject(emptyMap())
                val value = taps.firstOrNull { it.act == act }?.value()
                val tap = TileAct(act, now, value, settings = end?.settings ?: none, knobs = end?.knobs ?: none)
                (engine.added(TileState(), tap) as? TileResult.Ok)?.value
            }
            TileEnds(
                declared,
                drawings.sizes,
                states,
                draw = { place, at -> drawings.draw(place, at) },
                look = { place, art -> drawings.look(place, art, declared.own, shown = false) },
                added = ::added,
            ).unchanged().forEach { drawings.found.add(it) }
        }
    }

    private fun Tap.value() = number?.let(::JsonPrimitive) ?: text?.let(::JsonPrimitive)

    private fun places(state: String?, sizes: List<TileSize>) = sizes.flatMap { size -> listOf(true, false).map { living -> TilePlace(size, living, state) } }

    private suspend fun tryRecord(drawings: Drawings, kept: TileEngine, declared: TileDeclaration, act: TileAct, asked: String?) {
        when (val added = kept.added(TileState(), act)) {
            is TileResult.Ok -> declared.addFault(act.name, added.value, asked)?.let { drawings.found.add(it) }
            is TileResult.Failed -> drawings.found.add(added.problem)
        }
    }

    private suspend fun tryAct(drawings: Drawings, kept: TileEngine, declared: TileDeclaration, labelled: Pair<String, TileActLabel>, tap: Tap?, now: Long) {
        val (act, label) = labelled
        val sample = TileAct(act, now, tap?.value())
        if (label.add) return tryRecord(drawings, kept, declared, sample, label.ask)
        val turn = when (val result = agreedTurn(act, { drawings.runner.act(TileState(), sample) }, { kept.act(TileState(), sample) })) {
            is TileResult.Ok -> result.value
            is TileResult.Failed -> return drawings.found.add(result.problem)
        }
        var changed = false
        var compared = false
        for (place in places("after $act", drawings.sizes)) {
            val after = drawings.draw(place, remembered = turn.after) ?: continue
            drawings.look(place, after, declared.own)
            val before = drawings.draw(place, remembered = turn.before) ?: continue
            compared = true
            if (before.look() != after.look()) changed = true
        }
        if (compared && !changed) drawings.found.add(TileLook.UnchangedByAct(act))
    }

    private fun weak(drawings: Drawings) {
        val tallest = drawings.drawn.groupBy { it.place.size }.mapValues { (_, drawn) -> drawn.maxOf { largestForm(it.scene) } }
        for ((size, share) in tallest) {
            val note = noBigForm(share) ?: continue
            drawings.drawn.filter { it.place.size == size }.forEach { drawings.found.add(note, it.place) }
        }
    }

    private class Findings {
        private val held = LinkedHashMap<Any, Pair<TileProblem, LinkedHashSet<TilePlace>>>()

        /** One finding for a node however many drawings show it, worded after the worst of them. */
        fun add(problem: TileProblem, place: TilePlace? = null) {
            val key = if (problem is TileLook) {
                listOf(problem.javaClass, problem.node, (problem as? TileLook.TextOverText)?.other)
            } else {
                problem
            }
            val known = held[key]
            val kept = known?.first
            val worse = kept == null || (problem is TileLook && kept is TileLook && problem.amount > kept.amount)
            val seen = known?.second ?: LinkedHashSet()
            place?.let(seen::add)
            val told = if (worse) problem else kept
            held[key] = (inBothSchemes(problem, kept) ?: told) to seen
        }

        /** A text that runs off its ground is told once, with every scheme it happens in. */
        private fun inBothSchemes(one: TileProblem, other: TileProblem?): TileLook.LowContrast? {
            val told = listOfNotNull(one, other).filterIsInstance<TileLook.LowContrast>()
            val off = told.filter { it.off != null }
            if (off.isEmpty() || told.size < 2) return null
            val schemes = off.reversed().flatMap { it.scheme.split(" and ") }.distinct()
            return off.minBy { it.ratio }.copy(scheme = schemes.joinToString(" and "))
        }

        fun list(): List<TileFinding> = held.values.map { (problem, seen) -> TileFinding(problem, seen.toList()) }
            .sortedBy { !it.fault }
            .let { all -> all - all.filter { it.problem is TileLook.NearMiss }.drop(NEAR_MISSES_TOLD).toSet() }
    }

    private fun now() = env.clock.now().toJavaInstant()

    internal companion object {
        val tileId = Regex("[a-z0-9_-]{1,40}")
    }
}

/** The turn of a new engine, unless one that has already run the act gives another state. */
internal suspend fun agreedTurn(act: String, fresh: suspend () -> TileResult<TileTurn>, kept: suspend () -> TileResult<TileTurn>): TileResult<TileTurn> {
    val first = fresh()
    if (first !is TileResult.Ok) return first
    kept()
    return when (val again = kept()) {
        is TileResult.Failed -> again

        is TileResult.Ok ->
            if (again.value.before == first.value.before && again.value.after == first.value.after) {
                first
            } else {
                TileResult.Failed(TileProblem.Unrepeatable(act))
            }
    }
}

private fun TilePut.Refused.problem(): String = (findings.firstOrNull { it.fault }?.problem?.describe() ?: reason).take(MAX_PROBLEM_CHARS)

/** The card shows the version that was put in place of `before`, with the settings the user gave it there. */
private fun AccountContent.replacedOnCard(tile: String, before: StoredTile?, stored: StoredTile): AccountContent {
    val placed = storedTile(tile)
    if (before == null || placed == null || !placed.runsAs(before)) return this
    val replaced = stored.setLike(placed.program(), setupOf(tile))
    return withStoredTile(tile, replaced).writtenToSets(tile, placed, replaced)
}

/** One line for the screen and the agent. */
fun TileProblem.describe(): String = when (this) {
    is TileProblem.Syntax -> message + at(file, line)
    is TileProblem.Thrown -> message + at(file, line)
    TileProblem.Timeout -> "a call ran out of time"
    TileProblem.Memory -> "out of memory"
    is TileProblem.Crashed -> "the engine stopped, look for calls that go too deep: $message"
    TileProblem.StateTooLarge -> "the state is too large"
    TileProblem.DataTooLarge -> "the data is too large"
    is TileProblem.OverBound -> "the scene is over a bound" + bound?.let { ": $it" }.orEmpty()
    is TileProblem.OverBudget ->
        "a drawing takes ${ceil(cost / DRAWING_BUDGET * PERCENT).toInt()}% of the work a tile may do: " +
            "keep fewer nodes and compute less inside render"
    is TileProblem.Unrepeatable ->
        "act \"$act\" gives another state when it runs again, so friends would not see yours: " +
            "make the new state from the state, the event, Math.random and Date only"
    is TileLook -> line()
}

private fun at(file: String, line: Int?) = line?.let { " ($file line $it)" }.orEmpty()
