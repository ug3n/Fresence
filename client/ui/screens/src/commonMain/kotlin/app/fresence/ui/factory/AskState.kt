package app.fresence.ui.factory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.AccountEditing
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.PictureRefusal
import app.fresence.model.scene.REQUEST_PICTURES_MAX
import app.fresence.model.scene.REQUEST_PICTURE_MAX_BYTES
import app.fresence.model.scene.RequestPicture
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import app.fresence.model.shell.ShellHost
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.picture_unreadable
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import fresence.content.v1.CardPlan
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.WishAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

internal const val WISH_CHARS = 1000

/** [OPEN] while the agent has not named what it will be. */
enum class AskKind { OPEN, TILE, CARD }

/** With no `drawing` the request can be given to an agent again, unless one is `starting` on it. */
data class AskRequest(
    val id: String,
    val kind: AskKind,
    val wish: TileWishView,
    val drawing: TileRun.Drawing? = null,
    val gaveUp: TileRun.Failed? = null,
    val starting: Boolean = false,
    val fromPlan: Boolean = false,
)

sealed interface AskResult {
    val id: String

    data class Card(val card: CustomCard, val madeAt: Instant) : AskResult {
        override val id get() = card.id

        /** Changes with every new drawing, so an answer holds for one of them only. */
        val key get() = "$id@${madeAt.toEpochMilliseconds()}"
    }

    data class Tile(val tile: CustomTile) : AskResult {
        override val id get() = tile.id
    }

    data class Builtin(override val id: String, val lead: String) : AskResult
}

/** What the next request changes: the made card on show, else the tile chosen on the card. */
fun askSubject(middle: AskMiddle, chosen: CustomTile?, builtin: AskResult.Builtin? = null): AskResult? {
    val shown = when (middle) {
        is AskMiddle.Finished -> middle.result
        is AskMiddle.Opened -> middle.result
        is AskMiddle.Planned, is AskMiddle.Asked -> return null
        AskMiddle.Own, is AskMiddle.InWork -> null
    }
    return shown ?: chosen?.takeIf { it.setup != null || it.versions.isNotEmpty() }?.let(AskResult::Tile) ?: builtin
}

/** The field is wanted. */
class FieldCall

/** A drawn tile that answers a request made on the card. */
sealed interface Remade {
    val card: String
    val tile: String

    /** Asked from the built-in `widget`, whose place it takes. */
    data class Widget(override val card: String, override val tile: String, val widget: String, val lead: String = "") : Remade

    /** An own tile of the card with a version newer than `before`, the one asked about. */
    data class Version(override val card: String, override val tile: String, val before: Int) : Remade
}

fun List<Remade>.askedOn(card: String): List<Remade> = filter { it.card == card }

/** A draft on its way, with the link it makes once the account takes it. */
private class Outgoing(val text: String, val pictures: List<RequestPicture>) {
    var link: Remade? = null
}

/** Why a picture did not get into the field or did not go with a request. */
enum class PictureFault { TOO_MANY, TOO_LARGE, NOT_A_PICTURE, UNREADABLE, NOT_KEPT }

class PictureComplaint(val fault: PictureFault)

private class PictureOversize : Exception()

private fun PictureRefusal.fault() = when (this) {
    PictureRefusal.TOO_MANY -> PictureFault.TOO_MANY
    PictureRefusal.TOO_LARGE -> PictureFault.TOO_LARGE
    PictureRefusal.NOT_A_PICTURE -> PictureFault.NOT_A_PICTURE
}

/** A text on its way is stored until the account takes it, unless the field already holds another. */
private class AskWords(kept: Map<String, String>) {
    private var typed by mutableStateOf(kept)
    private var sent = emptyMap<String, Outgoing>()
    private var held by mutableStateOf(emptyMap<String, List<RequestPicture>>())
    private val all = MutableStateFlow(kept)
    val stored: StateFlow<Map<String, String>> = all.asStateFlow()

    operator fun get(card: String): String = typed[card].orEmpty()

    fun isSending(card: String) = card in sent

    fun type(card: String, text: String) = if (text.isEmpty()) keep(typed - card, sent) else keep(typed + (card to text.take(WISH_CHARS)), sent)

    fun pictures(card: String): List<RequestPicture> = held[card].orEmpty()

    fun add(card: String, picture: RequestPicture): Boolean {
        val before = pictures(card)
        if (before.size >= REQUEST_PICTURES_MAX) return false
        held = held + (card to before + picture)
        return true
    }

    fun remove(card: String, picture: RequestPicture) {
        val left = pictures(card) - picture
        held = if (left.isEmpty()) held - card else held + (card to left)
    }

    fun send(card: String): Outgoing {
        val outgoing = Outgoing(typed.getValue(card), pictures(card))
        held = held - card
        keep(typed - card, sent + (card to outgoing))
        return outgoing
    }

    fun linkOnTheWay(tile: String): Remade? = sent.values.firstNotNullOfOrNull { outgoing -> outgoing.link?.takeIf { it.tile == tile } }

    fun unlink(tile: String) = sent.values.filter { it.link?.tile == tile }.forEach { it.link = null }

    fun taken(card: String) = keep(typed, sent - card)

    fun refused(card: String) {
        val outgoing = sent[card] ?: return
        giveBack(card, outgoing.text, outgoing.pictures, sent - card)
    }

    fun takenBack(card: String, text: String, pictures: List<RequestPicture>) = giveBack(card, text.take(WISH_CHARS), pictures, sent)

    private fun giveBack(card: String, words: String, pictures: List<RequestPicture>, sent: Map<String, Outgoing>) {
        val back = words.takeIf { get(card).isBlank() }
        if (back != null && card !in held && pictures.isNotEmpty()) held = held + (card to pictures)
        keep(if (back == null) typed else typed + (card to back), sent)
    }

    private fun keep(typed: Map<String, String>, sent: Map<String, Outgoing>) {
        this.typed = typed
        this.sent = sent
        all.value = sent.mapValues { it.value.text } + typed
    }
}

/** The field where the user asks the agent for anything. A card is the room id as hex, empty for the main card. */
class AskState(private val store: AccountEditing, val tiles: CustomTiles, private val cards: CustomCards, private val clock: Clock, shell: ShellHost? = null) :
    UiViewModel() {
    private val config get() = store.model.value.config
    private val words = AskWords(config.ask_drafts)
    private val host = tiles.tileAgentHost
    internal val waits = TileWaitState(tiles, cards, work)
    internal val signs = AgentSignState(waits, tiles, cards, shell, work)
    val hostsAgent get() = host != null
    val agents = AskAgents(host, work)

    private val opened = MutableStateFlow<String?>(null)

    /** By request on its way to an agent, whether it left from its plan. */
    private val starting = MutableStateFlow(emptyMap<String, Boolean>())

    /** By planned request, the cells the person struck out. */
    var struck by mutableStateOf(emptyMap<String, Set<String>>())
        private set

    var call by mutableStateOf<FieldCall?>(null)
        private set

    val takesPictures = host?.pictures != null

    var complaint by mutableStateOf<PictureComplaint?>(null)
        private set

    private val reading = mutableMapOf<String, Job>()
    private val waitingToSend = mutableMapOf<String, Job>()
    private var lastMadeAt = 0L

    private val asked = MutableStateFlow(emptyMap<String, Remade>())

    val remade: Flow<List<Remade>> = combine(asked, tiles.view, host?.run ?: flowOf(null)) { links, view, run ->
        val drawing = run as? TileRun.Drawing
        view.tiles.filter { it.wish.isOver(it.id, drawing) }
            .mapNotNull { tile -> links[tile.id]?.takeIf { it.isAnsweredBy(tile) } }
    }

    val middle: StateFlow<AskMiddle> = combine(
        tiles.view,
        cards.cards,
        host?.run ?: flowOf(null),
        combine(store.model.map { it.config.answered_asks to it.config.asks_since_ms }.distinctUntilChanged(), opened, ::Pair),
        starting,
    ) { view, all, run, (asks, set), starts -> middleOf(view, all, run, asks.first, asks.second, set).startingOn(starts) }
        .stateIn(work, SharingStarted.Eagerly, middleOf(tiles.view.value, cards.cards.value, host?.run?.value, config.answered_asks, since()))

    val pending: StateFlow<AskMiddle> = combine(tiles.view, cards.cards, host?.run ?: flowOf(null), starting) { view, all, run, starts ->
        askPending(view, all, run).startingOn(starts)
    }.stateIn(work, SharingStarted.Eagerly, askPending(tiles.view.value, cards.cards.value, host?.run?.value))

    private fun AskMiddle.startingOn(starts: Map<String, Boolean>): AskMiddle {
        fun AskRequest.started() = starts[id]?.let { copy(starting = true, fromPlan = it) } ?: this
        return when (this) {
            is AskMiddle.InWork -> AskMiddle.InWork(request.started())
            is AskMiddle.Planned -> copy(request = request.started())
            is AskMiddle.Asked -> copy(request = request.started())
            AskMiddle.Own, is AskMiddle.Finished, is AskMiddle.Opened -> this
        }
    }

    private fun writeWhatIsTyped() = work.launch {
        words.stored.collect { drafts -> attempt { store.editConfig { it.copy(ask_drafts = drafts) } } }
    }

    init {
        work.launch { store.editConfig { if (it.asks_since_ms == 0L) it.copy(asks_since_ms = clock.now().toEpochMilliseconds()) else it } }
        writeWhatIsTyped()
    }

    private fun since(): Long = config.asks_since_ms.takeIf { it != 0L } ?: clock.now().toEpochMilliseconds()

    private fun middleOf(view: CustomTilesView, cards: List<CustomCard>, run: TileRun?, answered: List<String>, since: Long, set: String? = null) =
        askMiddle(view, cards, run, answered.toSet(), Instant.fromEpochMilliseconds(since.takeIf { it != 0L } ?: since()), set)

    /** Stands a set in the middle; `correcting` also asks for the words. */
    fun openSet(card: String, correcting: Boolean) {
        opened.value = card
        if (correcting) call = FieldCall()
    }

    private var detached by mutableStateOf<String?>(null)

    fun detach(widget: String) {
        detached = widget
    }

    /** A tile taken off the field comes back to it when it is chosen again. */
    fun chose(widget: String?) {
        if (widget != detached) detached = null
    }

    fun isDetached(widget: String) = detached == widget

    fun called(done: FieldCall) {
        if (call === done) call = null
    }

    var toChoose by mutableStateOf<String?>(null)
        private set

    fun chosenForField(tile: String) {
        if (toChoose == tile) toChoose = null
    }

    suspend fun makeAgain(card: String, tile: CustomTile, agent: String?) {
        if (tile.isAsked(host?.run?.value)) return
        if (tile.request.isBlank()) {
            toChoose = tile.id
            call = FieldCall()
            return
        }
        val link = AskResult.Tile(tile).correction(card)
        if (agent != null) starting.update { it + (tile.id to false) }
        val sent = attempt { tiles.askForTile(tile.id, tile.request, nextMadeAt()) }.isSuccess
        if (sent) {
            if (link != null) asked.update { it + (tile.id to link) }
            if (agent != null) attempt { host?.start(tile.id, agent) }
        }
        starting.update { it - tile.id }
    }

    private fun Remade.isAnsweredBy(tile: CustomTile) = when (this) {
        is Remade.Widget -> tile.versions.isNotEmpty()
        is Remade.Version -> tile.versions.any { it.number > before }
    }

    fun placed(remade: Remade) = asked.update { if (it[remade.tile] == remade) it - remade.tile else it }

    fun draft(card: String): String = words[card]

    fun type(card: String, text: String) = words.type(card, text)

    fun pictures(card: String): List<RequestPicture> = words.pictures(card)

    /** Each of `files` is loaded only when the ones before it are read; null is a file that could not be loaded. */
    fun addPictures(card: String, files: List<suspend () -> ByteArray?>) {
        val store = host?.pictures ?: return
        val before = reading[card]
        reading[card] = work.launch {
            before?.join()
            var fault: PictureFault? = null
            for (file in files) {
                val loaded = attempt { file()?.let { store.read(it, words.pictures(card).size) } }
                val refused = when (val read = loaded.getOrNull()) {
                    is PictureRead.Taken -> PictureFault.TOO_MANY.takeUnless { words.add(card, read.picture) }
                    is PictureRead.Refused -> read.why.fault()
                    null -> if (loaded.exceptionOrNull() is PictureOversize) PictureFault.TOO_LARGE else PictureFault.NOT_A_PICTURE
                }
                fault = fault ?: refused
            }
            fault?.let { refuse(card, it) }
        }
    }

    /** The picker stays open after the editor closes, and what it brings still belongs to the draft of `card`. */
    fun choosePicture(card: String, picker: MediaPicker) {
        work.launch {
            attempt { picker.pick()?.let { takeMedia(card, it, picker) } }.onFailure { refuse(card, PictureFault.NOT_A_PICTURE) }
        }
    }

    fun takeMedia(card: String, media: TakenMedia, picker: MediaPicker) {
        if (media !is TakenMedia.Photo) {
            val unreadable = media is TakenMedia.Rejected && media.notice == Res.string.picture_unreadable
            return refuse(card, if (unreadable) PictureFault.UNREADABLE else PictureFault.NOT_A_PICTURE)
        }
        addPictures(card, listOf(suspend { picker.readPicture(media.path, REQUEST_PICTURE_MAX_BYTES) ?: throw PictureOversize() }))
    }

    fun pasteMedia(card: String, picker: MediaPicker): Boolean {
        val brought = CompletableDeferred<Unit>()
        val takes = picker.paste { media ->
            takeMedia(card, media, picker)
            brought.complete(Unit)
        }
        if (takes) {
            val before = reading[card]
            reading[card] = work.launch {
                before?.join()
                brought.await()
            }
        }
        return takes
    }

    fun removePicture(card: String, picture: RequestPicture) = words.remove(card, picture)

    private fun refuse(card: String, fault: PictureFault) {
        waitingToSend.remove(card)?.cancel()
        complain(fault)
    }

    fun complain(fault: PictureFault) {
        complaint = PictureComplaint(fault)
    }

    fun heard(done: PictureComplaint) {
        if (complaint === done) complaint = null
    }

    val storedCards get() = cards.cards

    fun drawings(card: String) = cards.cardDrawings(card)

    /** Null until the card is stored and its tiles are drawn, which takes longer than the storing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun drawnCard(card: String): Flow<Map<String, SceneDrawing>?> = cards.cards
        .map { all -> all.any { it.id == card && it.layout != null } }
        .distinctUntilChanged()
        .flatMapLatest { stored -> if (stored) cards.cardDrawings(card) else flowOf(null) }

    fun inWork(card: String) = cards.cardInWork(card)

    /** `over` is the card on show, `keepAs` its name if a change has to save it; a non-null `agent` is started on the request. */
    fun send(
        card: String,
        over: Layout?,
        keepAs: String,
        makeup: CardMakeup,
        agent: String? = null,
        subject: AskResult? = null,
        shown: AskMiddle = middle.value,
    ) {
        if (shown is AskMiddle.Asked) return answerQuestion(shown, agent)
        if (draft(card).isBlank() || words.isSending(card) || card in waitingToSend) return
        (shown as? AskMiddle.Planned)?.let { return draw(card, it, agent) }
        onceRead(card) { sendRead(card, over, keepAs, makeup, agent, subject) }
    }

    fun strike(request: String, cell: String) {
        val held = struck[request].orEmpty()
        struck = struck + (request to if (cell in held) held - cell else held + cell)
    }

    suspend fun planDrawing(plan: CardPlan): SceneDrawing? = cards.planDrawing(plan)

    /** What is typed in the field of `card` goes with the plan. */
    fun draw(card: String, planned: AskMiddle.Planned, agent: String?) {
        val id = planned.request.id
        if (id in starting.value) return
        val added = draft(card).trim()
        type(card, "")
        starting.update { it + (id to (agent != null)) }
        work.launch {
            val accepted = attempt { cards.drawPlan(id, struck[id].orEmpty(), added) }.isSuccess
            if (!accepted) {
                words.takenBack(card, added, emptyList())
            } else if (agent != null) {
                attempt { host?.start(id, agent) }
            }
            starting.update { it - id }
        }
    }

    private fun onceRead(card: String, then: () -> Unit) {
        if (reading[card]?.isActive != true) return then()
        waitingToSend[card] = work.launch {
            while (reading[card]?.isActive == true) reading[card]?.join()
            waitingToSend -= card
            then()
        }
    }

    private fun sendRead(card: String, over: Layout?, keepAs: String, makeup: CardMakeup, agent: String?, subject: AskResult?) {
        val text = draft(card)
        if (text.isBlank()) return
        val outgoing = words.send(card)
        val builtin = subject as? AskResult.Builtin
        val about = subject.takeUnless { it is AskResult.Builtin }
        val asks = listOfNotNull(builtin?.lead, text.trim()).joinToString(" ").take(WISH_CHARS)
        if (about != null && about.id == opened.value) opened.value = null
        work.launch {
            val id = about?.id ?: tiles.newCustomTile()
            outgoing.link = builtin?.let { Remade.Widget(card, id, it.id, it.lead) } ?: (about as? AskResult.Tile)?.correction(card)
            val at = nextMadeAt()
            if (agent != null) starting.update { it + (id to false) }
            val kept = keep(id, at, outgoing.pictures)
            val sent = kept && attempt { post(subject, id, asks, over, keepAs, makeup, at) }.isSuccess
            if (sent) {
                val link = outgoing.link
                asked.update { if (link == null) it - id else it + (id to link) }
                words.taken(card)
            } else {
                if (!kept) {
                    complain(PictureFault.NOT_KEPT)
                } else if (about == null) {
                    forget(id, outgoing.pictures)
                }
                words.refused(card)
            }
            if (sent && agent != null) attempt { host?.start(id, agent) }
            starting.update { it - id }
        }
    }

    private suspend fun forget(request: String, pictures: List<RequestPicture>) {
        if (pictures.isNotEmpty()) attempt { host?.pictures?.forget(request) }
    }

    private fun nextMadeAt(): Instant {
        lastMadeAt = maxOf(clock.now().toEpochMilliseconds(), lastMadeAt + 1)
        return Instant.fromEpochMilliseconds(lastMadeAt)
    }

    private suspend fun keep(request: String, at: Instant, pictures: List<RequestPicture>) =
        pictures.isEmpty() || attempt { host?.pictures?.keep(request, at, pictures) == true }.getOrDefault(false)

    private fun AskResult.Tile.correction(card: String) = Remade.Version(card, id, tile.versions.lastOrNull()?.number ?: 0).takeIf { tile.setup != null }

    private suspend fun post(subject: AskResult?, id: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, at: Instant) = when (subject) {
        null -> tiles.ask(id, text, over, keepAs, makeup, at)
        is AskResult.Builtin -> tiles.ask(id, text, over, keepAs, makeup, at, remakes = subject.id)
        is AskResult.Card -> cards.askForCard(id, text, subject.card.makeup ?: makeup, at)
        is AskResult.Tile -> tiles.askForTile(id, text, at)
    }

    /** The user used the result, kept their own or threw it away. */
    fun answer(result: AskResult.Card) {
        if (opened.value == result.id) opened.value = null
        val there = drawn(cards.cards.value).map { it.key }.toSet()
        work.launch {
            store.editConfig { config -> config.copy(answered_asks = config.answered_asks.filter { it in there && it != result.key } + result.key) }
        }
    }

    var versionsOf by mutableStateOf<String?>(null)

    /** By one asking: a later asking of the same request may name the same questions. */
    private var answering by mutableStateOf(emptyMap<Pair<String, Instant?>, Answering>())

    private val AskRequest.asking get() = id to (wish as? TileWishView.Asked)?.since

    fun answering(asked: AskMiddle.Asked): Answering = answering[asked.request.asking] ?: Answering(asked.questions)

    fun reply(asked: AskMiddle.Asked, reply: QuestionReply) = keep(asked, answering(asked).replied(reply))

    fun previousQuestion(asked: AskMiddle.Asked) = keep(asked, answering(asked).previous())

    private fun keep(asked: AskMiddle.Asked, now: Answering) {
        if (asked.request.id !in starting.value) answering = answering + (asked.request.asking to now)
    }

    /** The field holds the own answer to the question on show, else the draft of `card`. */
    fun fieldText(card: String, middle: AskMiddle) = if (middle is AskMiddle.Asked) answering(middle).reply.typed else draft(card)

    fun typeInField(card: String, middle: AskMiddle, text: String) =
        if (middle is AskMiddle.Asked) reply(middle, QuestionReply(words = text.take(WISH_CHARS))) else type(card, text)

    /** Past the last question the answers go to the agent. */
    fun answerQuestion(asked: AskMiddle.Asked, agent: String?) {
        val now = answering(asked)
        when {
            !now.isAnswered -> Unit
            now.isLast -> answerQuestions(asked.request.id, now.given, agent)
            else -> keep(asked, now.next())
        }
    }

    private fun answerQuestions(id: String, given: Map<String, WishAnswer>, agent: String?) {
        if (id in starting.value) return
        starting.update { it + (id to false) }
        work.launch {
            val stored = attempt { tiles.answerQuestions(id, given) }.getOrDefault(false)
            if (stored && agent != null) attempt { host?.start(id, agent) }
            starting.update { it - id }
        }
    }

    fun goOn(request: String, agent: String) {
        starting.update { it + (request to false) }
        work.launch {
            attempt { host?.start(request, agent) }
            starting.update { it - request }
        }
    }

    /** The words of a request taken back return to the field of `card`. */
    fun stop(card: String, request: AskRequest) {
        val accepted = asked.value[request.id]
        val link = words.linkOnTheWay(request.id) ?: accepted
        asked.update { it - request.id }
        work.launch {
            val returns = request.wish !is TileWishView.Improving
            val pictures = if (returns) attempt { host?.pictures?.attached(request.id) }.getOrNull().orEmpty() else emptyList()
            val stopped = attempt { tiles.stopAsking(request.id) }.isSuccess
            if (stopped) {
                asked.update { it - request.id }
                words.unlink(request.id)
            } else if (accepted != null) {
                asked.update { mapOf(request.id to accepted) + it }
            }
            if (stopped && returns) {
                val lead = (link as? Remade.Widget)?.lead
                words.takenBack(card, lead?.let { request.wish.text.removePrefix("$it ") } ?: request.wish.text, pictures)
            }
        }
    }
}
