package app.fresence.ui.factory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.DeviceId
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import app.fresence.ui.viewmodel.UiViewModel
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val UNSEEN_AFTER = 15.seconds
private const val LONGER_THAN_ANY_RUN_MINUTES = 60
private val HELD_WITHIN = 5.seconds
private const val IDEA_CHARS = 2000
internal const val WISH_CHARS = 1000

class FactoryState(
    private val tiles: CustomTiles,
    tile: String?,
    size: TileSize,
    private val clock: Clock,
    draft: FactoryDraft? = null,
    private val cards: CustomCards = CustomCards.None,
) : UiViewModel() {
    val id: String = tile ?: tiles.newCustomTile()
    private val kept = draft?.takeIf { it.tile == id || it.subject == id }
    private val openedOnCard = kept?.card?.id == id || cards.cards.value.any { it.id == id }
    private val recalled = kept?.recalled ?: isHeld(id, tiles.view.value, cards.cards.value)

    /** The page of a new tile can turn into that of a new card. */
    val switches: Boolean = cards !== CustomCards.None && !openedOnCard
    private var newCard: String? = kept?.card?.id

    /** What the requests, the runs and "Stop" are about. */
    private val subject: String get() = choices.value.card ?: id

    private var idea by mutableStateOf(kept?.text.orEmpty().take(IDEA_CHARS))
    var text: String
        get() = idea
        set(value) {
            idea = value.take(IDEA_CHARS)
        }
    private var removed by mutableStateOf(false)

    private val choices = MutableStateFlow(
        FactoryChoices(
            size,
            handed = kept?.handed == true,
            refusal = kept?.refusal,
            card = kept?.card?.id ?: id.takeIf { openedOnCard },
            makeup = kept?.card?.makeup ?: CardMakeup.MIX,
        ),
    )
    private val examples = MutableStateFlow(emptyList<Scene>())
    private val found = MutableStateFlow(emptyList<TileAgentProgram>())
    private val host = tiles.tileAgentHost
    private val models = MutableStateFlow(emptyMap<String, TileAgentModels>())
    private var drawing: Job? = null
    val serves: Boolean = host != null

    val tour = tiles.tour

    val name: String get() = cards.cards.value.firstOrNull { it.id == subject }?.title ?: tiles.view.value.tiles.firstOrNull { it.id == id }?.name.orEmpty()

    val page: StateFlow<FactoryPage> = combine(world(), drawing(), choices, examples) { world, drawing, choices, examples ->
        factoryPage(id, world, drawing, choices, examples)
    }.stateIn(
        work,
        SharingStarted.Eagerly,
        factoryPage(
            id,
            FactoryWorld(tiles.view.value, host?.state?.value, false, host?.let { OwnAgents(run = it.run.value) }, cards.cards.value),
            FactoryDrawing(),
            choices.value,
            emptyList(),
        ),
    )

    private var sends = 0

    /** The whole text of the request the account has not answered; it takes no more than [WISH_CHARS] of it. */
    private var sending by mutableStateOf<String?>(null)

    /** The request the account holds with nothing drawn from it, until the user asks for something else or takes it back. */
    private var undrawn: FactoryDraft? = null
    private var following: Job? = null

    init {
        kept?.takeIf { !it.handed && (it.onTheWay || requestOf(it) == RequestState.STANDS) }?.let(::follow)
        work.launch { examples.value = tiles.exampleTiles() }
        work.launch { findAgents() }
        work.launch { arrivals().collect { choose { it.copy(connecting = false, choosing = false) } } }
    }

    private fun arrivals(): Flow<DeviceId?> = tiles.view
        .map { view -> view.agent?.takeIf { it.here != TileAgentStatus.AWAY }?.device }
        .distinctUntilChanged()
        .filter { it != null }

    private fun world(): Flow<FactoryWorld> = combine(tiles.view, host?.state ?: flowOf(null), overdue(), own(), cards.cards, ::FactoryWorld)

    private fun requestOf(draft: FactoryDraft) = draft.request(tiles.view.value, cards.cards.value)

    private fun follow(left: FactoryDraft) {
        unfollow()
        undrawn = left
        settle(left.text, requestOf(left))
        following = work.launch {
            var last = requestOf(left)
            combine(tiles.view, cards.cards, ::Pair).collect { (view, all) ->
                val held = undrawn ?: return@collect
                val request = held.request(view, all)
                undrawn = held.followed(view, all)
                if (request != last) settle(held.text, request)
                last = request
            }
        }
    }

    private fun unfollow() {
        following?.cancel()
        undrawn = null
    }

    /** The words show beside no request that says the same, and return once the account has dropped it undrawn. */
    private fun settle(words: String, request: RequestState) = when (request) {
        RequestState.ABSENT -> if (text.isBlank()) text = words else Unit
        RequestState.STANDS, RequestState.DRAWN -> if (text == words) text = "" else Unit
    }

    private fun wish(): TileWishView? = wishOf(subject, tiles.view.value, cards.cards.value)

    private fun own(): Flow<OwnAgents?> {
        val run = host?.run ?: return flowOf(null)
        val drawing = run.map { it as? TileRun.Drawing }
        val own = combine(found, run, drawing.map { it?.calledAt ?: it?.startedAt }.minutes(), drawing.map { it?.startedAt }.minutes(), ::OwnAgents)
        return combine(own, models) { agents, offered -> agents.offering(offered) }
    }

    fun loadModels() {
        work.launch { findModels() }
    }

    /** A pick is remembered on this computer and taken by the next run. */
    fun pick(agent: TileAgentProgram, model: String?, effort: String?) {
        work.launch {
            host?.pick(agent.id, model, effort)
            findAgents()
            findModels()
        }
    }

    private suspend fun findModels() {
        for (agent in found.value) host?.let { asked -> models.update { it + (agent.id to asked.models(agent.id)) } }
    }

    fun drawTypedByHand(agent: TileAgentProgram?) {
        if (text.isNotBlank()) sendTyped()
        startByHand(agent)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Flow<Instant?>.minutes(): Flow<Int> = distinctUntilChanged().transformLatest { since ->
        var told = if (since == null) 0 else (clock.now() - since).inWholeMinutes.toInt().coerceAtLeast(0)
        emit(told)
        while (since != null && told < LONGER_THAN_ANY_RUN_MINUTES) {
            told++
            delay(since + told.minutes - clock.now())
            emit(told)
        }
    }

    private suspend fun findAgents() {
        found.value = host?.agents().orEmpty()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun overdue(): Flow<Boolean> = combine(tiles.view, cards.cards, choices) { _, _, _ -> (wish() as? TileWishView.Waiting)?.since }
        .distinctUntilChanged()
        .transformLatest { since -> passed(since, UNSEEN_AFTER) }

    private suspend fun FlowCollector<Boolean>.passed(since: Instant?, time: Duration) {
        emit(false)
        if (since == null) return
        delay(since + time - clock.now())
        emit(true)
    }

    /** The look of the version `offset` pages from the shown one. */
    private fun looks(offset: Int): Flow<TileLook?> = combine(tiles.view, choices) { view, choices ->
        val tile = view.tiles.firstOrNull { it.id == id }
        val shown = lookOf(id, tile, choices)
        val versions = tile?.versions.orEmpty()
        val beside = versions.getOrNull(versions.indexOfFirst { it.number == shown?.version } + offset)
        shown?.takeIf { beside != null }?.copy(version = beside?.number)
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun shown(): Flow<Pair<Int?, TilePreview>> {
        val looks = looks(0).filterNotNull()
        return looks.map { it.version }
            .distinctUntilChanged()
            .flatMapLatest { version -> tiles.tilePreview(looks.filter { it.version == version }).map { version to it } }
            .onStart { emit(null to TilePreview()) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun beside(offset: Int): Flow<Map<Int, Scene>> = looks(offset).flatMapLatest { look ->
        val version = look?.version ?: return@flatMapLatest flowOf(emptyMap())
        tiles.tilePreview(flowOf(look))
            .mapNotNull { preview -> preview.scene?.let { mapOf(version to it) } }
            .onStart { emit(emptyMap()) }
    }

    private fun tones(): Flow<Map<TileTone, Scene>> = tiles.toneScenes(looks(0).filterNotNull()).onStart { emit(emptyMap()) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun cardTiles(): Flow<Map<String, Map<String, SceneDrawing>>> =
        combine(cards.cards, choices) { all, held -> held.card?.let { cardsShown(it, all) }.orEmpty() }
            .distinctUntilChanged()
            .flatMapLatest { shown ->
                if (shown.isEmpty()) return@flatMapLatest flowOf(emptyMap())
                combine(shown.map { card -> cards.cardDrawings(card).onStart { emit(emptyMap()) }.map { card to it } }) { it.toMap() }
            }
            .onStart { emit(emptyMap()) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun inWork(): Flow<List<WorkTile>> = choices.map { it.card }
        .distinctUntilChanged()
        .flatMapLatest { card -> if (card == null) flowOf(emptyList()) else cards.cardInWork(card).onStart { emit(emptyList()) } }

    private fun drawing(): Flow<FactoryDrawing> = combine(drawn(), inWork()) { drawn, work -> drawn.copy(work = work) }
        .runningFold(FactoryDrawing()) { last, next -> next.after(last) }

    private fun drawn(): Flow<FactoryDrawing> =
        combine(shown(), beside(-1), beside(1), tones(), cardTiles()) { (version, preview), before, after, tones, drawnCards ->
            val drawn = version?.let { number -> preview.scene?.let { mapOf(number to it) } }.orEmpty()
            FactoryDrawing(preview, before + after + drawn, tones, drawnCards)
        }

    private fun choose(change: (FactoryChoices) -> FactoryChoices) = choices.update(change)

    fun connect() {
        choose { it.copy(connecting = true) }
        work.launch { host?.connect() }
    }

    fun cancelConnecting() = choose { it.copy(connecting = false) }

    fun disconnect() {
        cancelConnecting()
        work.launch { host?.disconnect() }
    }

    fun choose(program: AgentProgram) = choose { it.copy(program = program) }

    /** The typed words stay. */
    fun makeCard(card: Boolean) {
        if (!switches) return
        val target = if (card) newCard ?: cards.newCustomCard().also { newCard = it } else null
        choose { it.copy(card = target) }
    }

    fun choose(makeup: CardMakeup) = choose { it.copy(makeup = makeup) }

    /** Null while the sheet asks about a set that was used or corrected; the next call, from the sheet, throws it away. */
    fun throwAway(): Deferred<Unit>? {
        val card = cards.cards.value.firstOrNull { it.id == subject } ?: return null
        if (card.usedOrCorrected && !choices.value.throwing) {
            choose { it.copy(throwing = true) }
            return null
        }
        choose { it.copy(throwing = false) }
        markRemoved()
        drawing?.cancel()
        return work.async { cards.removeCard(card.id) }
    }

    fun keepCard() = choose { it.copy(throwing = false) }

    fun openChat() = choose { it.copy(chat = true, refusal = null) }

    fun closeChat() = choose { it.copy(chat = false, handed = false, refusal = null) }

    /** Passes the task about the typed idea to `send`, then waits for the answer. */
    suspend fun handOut(send: (String) -> Unit) {
        if (text.isBlank()) return
        send(task())
        choose { it.copy(handed = true, refusal = null) }
    }

    /** A new chat knows nothing, so a refused answer goes back with the whole task. */
    suspend fun sendProblem(send: (String) -> Unit) {
        val refused = choices.value.refusal?.standing ?: return
        val answer = refused.answer?.let { listOf("## The answer that was refused", it) }.orEmpty()
        send((listOf(task()) + answer + "## What was wrong with it" + refused.words).joinToString("\n\n"))
    }

    /** The words a user would lose by leaving, a request the account has not answered included. Empty when there are none. */
    fun draft(): FactoryDraft {
        if (removed) return draftOf("")
        val standing = standing()?.takeIf { text.isBlank() }
        if (standing != null) return standing.copy(onTheWay = true)
        val sent = sending
        return when {
            sent != null && (text.isBlank() || text.trim() == sent) -> draftOf(sent, onTheWay = true)
            else -> draftOf(text)
        }
    }

    private fun draftOf(words: String, onTheWay: Boolean = false): FactoryDraft {
        val held = choices.value
        val handed = held.handed && !removed
        return FactoryDraft(
            tile = id,
            text = words,
            handed = handed,
            refusal = held.refusal?.takeIf { handed }?.kept(),
            card = held.card?.let { CardDraft(it, held.makeup) },
            onTheWay = onTheWay,
            recalled = recalled,
            madeAt = madeAt(subject, tiles.view.value, cards.cards.value),
        )
    }

    /** The page outlives the removed tile while it leaves, and would offer its unsent text as a new one. */
    fun markRemoved() {
        removed = true
    }

    /** What the system back does on `page` before it leaves the Factory. */
    fun backWithin(page: FactoryPage): (() -> Unit)? = when (page) {
        is FactoryPage.Chat -> ::closeChat
        is FactoryPage.Connecting -> ::cancelConnecting
        is FactoryPage.Handoff -> (::closeChat).takeIf { page.handed }
        is FactoryPage.FirstRequest, is FactoryPage.Stage, is FactoryPage.CardAsk, is FactoryPage.CardDone -> null
    }

    fun turnTo(version: Int) = choose { held ->
        val newest = tiles.view.value.tiles.firstOrNull { it.id == id }?.versions?.lastOrNull()?.number
        held.copy(turned = version.takeIf { it != newest })
    }

    /** A second tap on the open tool closes it. */
    fun open(tool: FactoryTool) = choose { it.copy(tool = tool.takeIf { _ -> it.tool != tool }) }

    fun resize(size: TileSize) = choose { it.copy(size = size) }

    fun show(state: String?) = choose { it.copy(state = state) }

    fun turn(knob: String, value: KnobValue) = choose { it.copy(knobs = it.knobs + (knob to value)) }

    fun paint(tone: TileTone) = choose { it.copy(tone = tone) }

    fun move(living: Boolean) = choose { it.copy(living = living) }

    /**
     * Fails when the account refuses the request, with the words back in the field. A correction of a finished card starts the
     * chosen agent; elsewhere it starts none, and with none chosen yet it asks who draws.
     */
    fun ask(): Deferred<Unit>? {
        if (page.value.needsAgent) {
            connect()
            return null
        }
        val drawers = page.value.drawers
        val remembered = drawers?.picked?.takeIf { page.value is FactoryPage.CardDone }
        val sending = sendTyped() ?: return null
        if (drawers != null && drawers.picked == null) openChoice()
        return if (remembered != null) drawWith(remembered, sending) else sending
    }

    fun openChoice() {
        choose { it.copy(choosing = true) }
        work.launch { findAgents() }
    }

    fun closeChoice() = choose { it.copy(choosing = false) }

    /** Only for a tap on a control that names `agent`; a request still in the field or on its way is sent first. */
    fun drawWith(agent: TileAgentProgram, sent: Deferred<Unit>? = null): Deferred<Unit>? {
        if (choices.value.starting != null) return sent
        choose { it.copy(choosing = false, starting = agent.name) }
        val wanted = subject
        return work.async {
            try {
                if (sent != null || text.isNotBlank() || wish() == null) {
                    (sent ?: sendTyped())?.await()
                    awaitHeld()
                }
                val started = host?.start(wanted, agent.id) == true
                if (!started && host?.state?.value is TileAgentState.PortTaken) choose { it.copy(connecting = true) }
            } finally {
                choose { it.copy(starting = null) }
            }
            findAgents()
        }.also { drawing = it }
    }

    /** The request stays and waits for another tap. */
    fun halt() {
        work.launch {
            drawing?.cancelAndJoin()
            host?.stop()
        }
    }

    private suspend fun awaitHeld() = withTimeoutOrNull(HELD_WITHIN) { combine(tiles.view, cards.cards) { _, _ -> wish() }.first { it != null } }

    private suspend fun awaitShown(sent: FactoryDraft) =
        withTimeoutOrNull(HELD_WITHIN) { combine(tiles.view, cards.cards, sent::request).first { it != RequestState.ABSENT } }

    /** A null `agent` is one the app does not know. */
    fun startByHand(agent: TileAgentProgram?) {
        choose { it.copy(choosing = false, program = AGENTS.firstOrNull { known -> known.name == agent?.name } ?: AGENTS.last()) }
        loadModels()
        connect()
    }

    /** The request comes back to the field, since a chat answers there and not through the account. */
    fun drawByChat() {
        closeChoice()
        stop()
        openChat()
    }

    fun openSaid() = choose { it.copy(said = host?.said()) }

    fun closeSaid() = choose { it.copy(said = null) }

    private fun sendTyped(): Deferred<Unit>? {
        val wish = text.trim()
        val first = page.value.let { it is FactoryPage.FirstRequest || it is FactoryPage.CardAsk }
        if (wish.isEmpty() || first && choices.value.sent != null) return null
        if (!first) text = ""
        val sending = send(wish)
        val sent = sends
        val emptying = if (first) work.launch { emptyOnceSent() } else null
        sending.invokeOnCompletion { refusal ->
            if (refusal == null) return@invokeOnCompletion
            emptying?.cancel()
            if (sent == sends && text.isBlank()) text = wish
        }
        return sending
    }

    /** The field keeps the text until the page takes it over, so no frame shows an empty field. */
    private suspend fun emptyOnceSent() {
        page.first {
            when (it) {
                is FactoryPage.FirstRequest -> it.wish != null
                is FactoryPage.CardAsk -> it.wish != null
                is FactoryPage.CardDone, is FactoryPage.Chat, is FactoryPage.Connecting, is FactoryPage.Handoff, is FactoryPage.Stage -> true
            }
        }
        text = ""
    }

    /** Asks once more for what the agent could not make. */
    fun retry(): Deferred<Unit>? = wish()?.let { send(standing()?.text ?: it.text) }

    private fun standing(): FactoryDraft? = undrawn?.takeIf { requestOf(it) == RequestState.STANDS }

    private fun send(wish: String): Deferred<Unit> {
        val request = wish.take(WISH_CHARS)
        val card = choices.value.card
        val makeup = choices.value.makeup
        sending = wish
        unfollow()
        choose { it.copy(sent = request) }
        val sent = ++sends
        val left = draftOf(wish, onTheWay = true)
        return work.async {
            try {
                if (card != null) cards.askForCard(card, request, makeup) else tiles.askForTile(id, request)
                awaitShown(left)
                if (sent == sends && sending != null) follow(left)
            } finally {
                if (sent == sends) {
                    sending = null
                    choose { it.copy(sent = null) }
                }
            }
        }
    }

    /** A request taken back returns to the field. */
    fun stop() {
        val taking = sending ?: standing()?.text ?: choices.value.sent ?: wish()?.text
        sending = null
        unfollow()
        if (taking != null && text.isBlank()) text = taking
        choose { it.copy(sent = null) }
        drawing?.cancel()
        val taken = subject
        work.launch { tiles.stopAsking(taken) }
    }

    suspend fun task(): String = tiles.tileTask(id, text.trim())

    fun paste(answer: String) {
        if (choices.value.checking) return
        choose { it.copy(checking = true) }
        work.launch {
            try {
                if (choices.value.handed) recordRequest()
                when (val result = tiles.pasteTile(id, answer)) {
                    is TilePasted.Added -> {
                        text = ""
                        choose { it.copy(chat = false, handed = false, refusal = null, turned = null, added = result) }
                    }

                    is TilePasted.Problem -> choose {
                        val refusal = when {
                            !result.quotesTask -> Refusal.Answer.of(result.text, answer)
                            it.handed -> Refusal.Task(it.refusal?.standing)
                            else -> Refusal.Answer.of(result.text, "")
                        }
                        it.copy(refusal = refusal, chat = it.chat || !it.handed)
                    }
                }
            } finally {
                choose { it.copy(checking = false) }
            }
        }
    }

    /** The engine names a pasted version after the last task it built, and a new process has built none. */
    private suspend fun recordRequest() {
        task()
    }

    /** Asks about the unapproved shell lines first, one by one; a call from the sheet allows the line on it, the last passes them on. */
    fun place(onPlace: (MadeTile, List<String>) -> Unit) {
        val stage = page.value as? FactoryPage.Stage ?: return
        val look = lookOf(id, tiles.view.value.tiles.firstOrNull { it.id == id }, choices.value) ?: return
        val lines = stage.preview.unapproved
        val read = choices.value.approving?.takeIf { it in lines }
        val allowed = if (read == null) emptyList() else choices.value.allowed + read
        val unread = lines.firstOrNull { it !in allowed }
        if (unread != null) {
            choose { it.copy(approving = unread, allowed = allowed) }
            return
        }
        dismissApproval()
        onPlace(MadeTile("", look, stage.preview.scene?.let { mapOf(look.size to it) }.orEmpty()), allowed.filter { it in lines })
    }

    fun dismissApproval() = choose { it.copy(approving = null, allowed = emptyList()) }
}
