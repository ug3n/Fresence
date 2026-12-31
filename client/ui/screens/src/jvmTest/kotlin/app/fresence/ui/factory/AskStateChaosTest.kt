package app.fresence.ui.factory

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.UnnamedRequest
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.Layout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val MADE = Instant.fromEpochSeconds(70)
private val OWN = CustomTile("own", "own", TileSetup(), listOf(TileVersion(1, "", MADE)), null, null, onCard = 1)
private val TYPED = listOf("", " ", "greener", "a clock ", "x".repeat(WISH_CHARS))
private val BUILTIN = AskResult.Builtin("widget", "like this one:")

private class AskedAccount(private val drawn: Drawn, private val refusing: Refusing, host: TileAgentHost) : CustomTiles by drawn {
    val answers = mutableMapOf<String, CompletableDeferred<ClientError?>>()
    val run = MutableStateFlow<TileRun?>(null)
    val drawing get() = run.value as? TileRun.Drawing
    var tiles = drawn.view.value.tiles
        private set
    val unnamed = mutableSetOf<String>()
    var stops by drawn::stops

    override val tileAgentHost = object : TileAgentHost by host {
        override val run = this@AskedAccount.run
        override suspend fun start(tile: String, agent: String): Boolean {
            val wish = tiles.firstOrNull { it.id == tile }?.wish ?: return false
            if (drawing != null) return false
            change(tile) { it.copy(wish = TileWishView.Working(wish.text)) }
            run.value = TileRun.Drawing(tile, agent, MADE)
            return true
        }
    }

    fun change(tile: String, to: (CustomTile) -> CustomTile?) {
        publish(tiles.mapNotNull { if (it.id == tile) to(it) else it })
        if (tiles.none { it.id == tile } && drawing?.tile == tile) run.value = null
    }

    private fun publish(all: List<CustomTile>) {
        tiles = all
        val (asked, named) = all.partition { it.id in unnamed }
        drawn.view.value = CustomTilesView(named, unnamed = asked.mapNotNull { one -> one.wish?.let { UnnamedRequest(one.id, it) } })
    }

    fun draws(tile: String, wish: TileWishView? = null) = change(tile) {
        unnamed -= tile
        val next = TileVersion((it.versions.lastOrNull()?.number ?: 0) + 1, "", MADE)
        it.copy(versions = it.versions + next, wish = wish ?: it.wish, setup = TileSetup())
    }

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) =
        take(request, text)

    override suspend fun askForTile(tile: String, text: String, madeAt: Instant?) = take(tile, text)

    private suspend fun take(id: String, text: String) {
        refusing.refusal = CompletableDeferred<ClientError?>().also { answers[id] = it }.await()
        answers -= id
        refusing.ask(id, text, null, "", CardMakeup.MIX)
        val wish = TileWishView.Waiting(text, MADE)
        if (tiles.none { it.id == id }) {
            unnamed += id
            publish(tiles + CustomTile(id, id, null, emptyList(), wish, null))
        }
        change(id) { it.copy(wish = wish) }
    }

    override suspend fun stopAsking(tile: String) {
        drawn.stopAsking(tile)
        unnamed -= tile
        change(tile) { it.copy(wish = null).takeIf { left -> left.versions.isNotEmpty() } }
        if (drawing?.tile == tile) run.value = null
    }
}

private class AskedFlight(val id: String, val text: String, var link: Remade?)

private class AskWalk(private val scope: TestScope, seed: Int) {
    private val random = Random(seed)
    private val agent = SampleAgent(DemoClock())
    private val account = AskedAccount(Drawn(agent.customTiles, OWN), Refusing(agent.customTiles), checkNotNull(agent.customTiles.tileAgentHost))
    private val state = closing(AskState(agent, account, agent.customCards, DemoClock()))
    private val steps = mutableListOf("seed $seed")
    private val fields = mutableMapOf("" to "", "0a" to "")
    private val sent = mutableMapOf<String, AskedFlight>()
    private val standing = mutableMapOf<String, Remade>()
    private var card = ""
    private var builtin: AskResult.Builtin? = null

    private fun over(tile: CustomTile) = tile.wish == null || tile.wish is TileWishView.Improving && account.drawing?.tile != tile.id

    private fun offered(): Set<Remade> = account.tiles.filter { it.id !in account.unnamed && over(it) }.mapNotNull { tile ->
        standing[tile.id]?.takeIf { it !is Remade.Version || tile.versions.any { v -> v.number > it.before } }?.takeIf { tile.versions.isNotEmpty() }
    }.toSet()

    private fun type(text: String) {
        state.type(card, text)
        fields[card] = text.take(WISH_CHARS)
    }

    private fun send(chosen: CustomTile?) {
        val subject = askSubject(state.middle.value, chosen, builtin.takeIf { chosen == null })
        val about = (subject as? AskResult.Tile)?.tile
        if (about != null && about.id in account.answers) return
        val text = fields.getValue(card)
        val asks = text.isNotBlank() && card !in sent
        val before = account.answers.keys.toSet()
        state.send(card, null, "Mine", CardMakeup.MIX, "agent".takeIf { random.nextBoolean() }, subject)
        scope.runCurrent()
        if (!asks) return
        val id = (account.answers.keys - before).single()
        val link = (subject as? AskResult.Builtin)?.let { Remade.Widget(card, id, it.id, it.lead) }
            ?: about?.takeIf { it.setup != null }?.let { Remade.Version(card, id, it.versions.lastOrNull()?.number ?: 0) }
        sent[card] = AskedFlight(id, text, link)
        fields[card] = ""
    }

    private fun takes() {
        val (from, flight) = sent.entries.randomOrNull(random) ?: return
        sent -= from
        val link = flight.link
        if (link == null) standing -= flight.id else standing[flight.id] = link
        account.answers.getValue(flight.id).complete(null)
    }

    private fun refuses() {
        val (from, flight) = sent.entries.randomOrNull(random) ?: return
        sent -= from
        if (fields.getValue(from).isBlank()) fields[from] = flight.text
        account.answers.getValue(flight.id).complete(ClientError.Offline)
    }

    private fun stop(refused: Boolean) {
        val request = state.middle.value.atWork ?: return
        val link = sent.values.firstNotNullOfOrNull { it.link?.takeIf { link -> link.tile == request.id } } ?: standing[request.id]
        if (!refused) {
            standing -= request.id
            sent.values.filter { it.id == request.id }.forEach { it.link = null }
            if (request.wish !is TileWishView.Improving && fields.getValue(card).isBlank()) {
                val lead = (link as? Remade.Widget)?.lead
                fields[card] = lead?.let { request.wish.text.removePrefix("$it ") } ?: request.wish.text
            }
        }
        account.stops = !refused
        state.stop(card, request)
        scope.runCurrent()
        account.stops = true
    }

    private suspend fun place() {
        val one = state.remade.first().randomOrNull(random) ?: return
        state.placed(one)
        standing -= one.tile
    }

    private fun retry() {
        val request = state.middle.value.atWork ?: return
        if (request.drawing == null) state.goOn(request.id, "agent")
    }

    private fun agentMoves(move: Int) {
        val run = account.drawing ?: return
        val wish = account.tiles.first { it.id == run.tile }.wish ?: return
        val drafted = wish is TileWishView.Improving
        when {
            move == 0 -> account.draws(run.tile, TileWishView.Improving(wish.text))
            move == 1 && drafted -> account.change(run.tile) { it.copy(wish = null) }
            move == 2 && !drafted -> account.change(run.tile) { it.copy(wish = TileWishView.Waiting(wish.text, MADE)) }
            move == 3 && !drafted -> account.change(run.tile) { it.copy(wish = TileWishView.Failed(wish.text)) }
        }
        if (move == 1 && drafted || move == 2) account.run.value = null
        if (move == 3) account.run.value = TileRun.Failed(run.tile, run.agent, outOfTime = false)
    }

    private fun idle() = account.tiles.filter { it.wish == null && it.id !in standing && it.id !in account.answers }.map { it.id }

    private fun told() = steps.joinToString()

    suspend fun step() {
        val tile = account.tiles.randomOrNull(random)
        val asking = state.middle.value.atWork == null
        val name = when (random.nextInt(17)) {
            0, 1, 2 -> "type".also { type(TYPED.random(random).let { if (it.isBlank()) it else "${steps.size} $it".take(WISH_CHARS) }) }
            3 -> "ask new".also { if (asking) send(null) }
            4, 5 -> "ask change of ${tile?.id}".also { if (asking) send(tile) }
            6 -> "choose a built-in tile".also { builtin = if (builtin == null) BUILTIN else null }
            7 -> "switch".also { card = if (card == "") "0a" else "" }
            8 -> "stop".also { stop(refused = false) }
            9 -> "stop refused".also { stop(refused = true) }
            10 -> "account takes".also { takes() }
            11 -> "account refuses".also { refuses() }
            12 -> "place".also { place() }
            13 -> "try again".also { retry() }
            14 -> "version from elsewhere".also { idle().randomOrNull(random)?.let { account.draws(it) } }
            15 -> "remove".also {
                if (tile != null && tile.id !in account.answers) {
                    account.change(tile.id) { null }
                    standing -= tile.id
                }
            }
            else -> random.nextInt(4).let { move -> "agent $move".also { agentMoves(move) } }
        }
        steps += "$name@$card"
        check()
    }

    private suspend fun check() {
        scope.runCurrent()
        fields.forEach { (card, text) -> assertEquals(text, state.draft(card), told()) }
        assertEquals(offered(), state.remade.first().toSet(), told())
        val kept = sent.mapValues { it.value.text } + fields.filterValues { it.isNotEmpty() }
        assertEquals(kept, agent.model.value.config.ask_drafts, told())
    }

    suspend fun finish() {
        steps += "finish"
        while (sent.isNotEmpty()) {
            takes()
            check()
        }
        while (true) {
            val waiting = account.drawing?.tile ?: account.tiles.firstOrNull { it.wish != null && !over(it) }?.id ?: break
            if (account.drawing == null) account.tileAgentHost.start(waiting, "agent")
            agentMoves(0)
            agentMoves(1)
            check()
        }
        while (state.remade.first().isNotEmpty()) {
            place()
            check()
        }
        assertEquals(AskMiddle.Own, state.middle.value, told())
        account.tiles.forEach { account.draws(it.id) }
        assertEquals(emptyList(), state.remade.first(), told())
    }
}

class AskStateChaosTest : MainClockTest() {
    @Test
    fun noRandomWalkLosesWordsALinkOrATurn() = runTestOnMain {
        repeat(250) { seed ->
            val walk = AskWalk(this, seed)
            repeat(60) { walk.step() }
            walk.finish()
        }
    }
}
