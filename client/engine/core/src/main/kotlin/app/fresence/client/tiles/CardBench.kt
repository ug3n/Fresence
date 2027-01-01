package app.fresence.client.tiles

import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.StoredTile
import app.fresence.model.customTiles
import app.fresence.model.keepingHandMade
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.asOwnTile
import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programRef
import app.fresence.model.scene.programTile
import app.fresence.model.scene.withProgramRef
import app.fresence.model.storedTiles
import app.fresence.model.withStoredTiles
import app.fresence.protocol.SAVED_CARDS_MAX
import fresence.content.v1.CardPlan
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.TileArt
import fresence.content.v1.TileProgram
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import okio.ByteString
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import fresence.content.v1.CardMakeup as WireMakeup

/** A custom tile as it was last put for a card that is not stored yet; `programName` is as in [CustomTiles.programName]. */
data class CardTile(val program: TileProgram, val size: TileSize, val scene: Scene? = null, val drawer: ByteString? = null, val programName: String? = null)

/** What is known of a card: the set that is saved and the request that stands for it, either of them may be missing. */
data class CardRequest(val card: String, val makeup: CardMakeup, val theme: String, val wish: TileWishHeld?, val saved: SavedCard?, val plan: CardPlan?)

sealed interface CardStored {
    /** `before` is the set as it was when the correction now stored was asked, null for a new card. */
    data class Stored(val saved: SavedCard, val before: SavedCard?) : CardStored

    data class Refused(val reason: String, val takenBack: Boolean = false) : CardStored
}

data class CardTileLook(val moves: Boolean, val faint: List<TileLook.LowContrast>)

/** Where the agent and the screen meet the whole cards: the requests for them, the tiles of one and the stored set. */
class CardBench internal constructor(
    private val bench: TileBench,
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val approvedLines: (tile: String) -> Set<String>,
    private val edit: suspend ((AccountContent) -> AccountContent) -> Unit,
    private val engine: CoroutineDispatcher,
) {
    private data class Request(val card: String, val madeAt: Instant?)

    private data class Put(val request: Request, val session: String?)

    private val put = MutableStateFlow<Map<Put, Map<String, CardTile>>>(emptyMap())
    private val corrected = MutableStateFlow<Map<Request, SavedCard>>(emptyMap())

    fun newCardId(): String = "c" + SecureRandomSource().bytes(5).joinToString("") { "%02x".format(it) }

    /** A new card on a theme, or a change of a saved one, whose makeup stays. */
    suspend fun ask(card: String, text: String, makeup: CardMakeup, madeAt: Instant? = null) {
        edit { held ->
            val saved = held.saved_cards[card]
            if (saved == null && held.saved_cards.size >= SAVED_CARDS_MAX) throw cardsFull()
            if (held.keepingHandMade(card, newCardId(), env.clock.now()).saved_cards.size > SAVED_CARDS_MAX) throw cardsFull()
            val wish = TileWish(text = text, made_at = (madeAt ?: env.clock.now()).toJavaInstant(), card = saved?.makeup.model()?.wire() ?: makeup.wire())
            with(bench) { held.withoutDone() }.withWish(card, wish)
        }
    }

    fun request(card: String): CardRequest? {
        val held = content.value ?: return null
        val saved = held.saved_cards[card]
        val wish = held.tile_wishes[card]?.takeIf { it.card.model() != null }
        if (saved == null && wish == null) return null
        return CardRequest(
            card = card,
            makeup = wish?.card.model() ?: saved?.makeup.model() ?: CardMakeup.MIX,
            theme = saved?.theme?.ifEmpty { null } ?: wish?.text.orEmpty(),
            wish = wish?.held(card, now()),
            saved = saved,
            plan = wish?.plan,
        )
    }

    /** Puts the plan before the person and holds the wish from every agent; false when it is not asked any more. */
    suspend fun plan(card: String, plan: CardPlan, session: String? = null, taken: TileTaken? = null): Boolean {
        val wish = bench.wishInWork(card) ?: return false
        if (!bench.stillAsked(card, session, taken)) return false
        bench.worked(card, session, wish, answered = false)
        val shown = plan.copy(program = tiles(card, session)[plan.main]?.program)
        var kept = false
        edit { held ->
            val asked = held.tile_wishes[card]?.takeIf { it.made_at == wish.made_at } ?: return@edit held
            kept = true
            held.withWish(card, asked.waitingWith(shown, env.clock.now()))
        }
        return kept
    }

    /** "Draw": the plan as the person left it, and the wish waits for an agent again. */
    suspend fun draw(card: String, struck: Set<String> = emptySet(), words: String = "") = edit { held ->
        val wish = held.tile_wishes[card]?.takeIf { it.waits_since != null } ?: return@edit held
        held.withWish(card, wish.drawnAs(struck, words, env.clock.now()))
    }

    /** Returns once the card does not wait for the person: drawn, or the request is gone. */
    suspend fun awaitDraw(card: String) {
        content.first { it?.tile_wishes?.get(card)?.waits_since == null }
    }

    /** What `session` or the run of `taken` works on is not asked any more. */
    fun withdrawn(card: String, session: String?, taken: TileTaken? = null): Boolean = !bench.stillAsked(card, session, taken)

    /** The tiles `session` put for the card and has not stored, by the id each has in the account. */
    fun tiles(card: String, session: String?): Map<String, CardTile> {
        val request = requestNow(card)
        val own = put.value[Put(request, session)].orEmpty()
        val plan = content.value?.tile_wishes?.get(card)?.plan ?: return own
        // The main tile of a plan was put by a run that may have ended since, in this process or on another device.
        val earlier = put.value.filterKeys { it.request == request }.values.fold(emptyMap<String, CardTile>()) { all, tiles -> all + tiles }
        return plan.mainTile() + earlier + own
    }

    private fun CardPlan.mainTile(): Map<String, CardTile> {
        val program = program ?: return emptyMap()
        val place = cells.firstOrNull { it.id == main }?.place ?: return emptyMap()
        return mapOf(main to CardTile(program, TileSize(place.cols, place.rows)))
    }

    /** The tiles whoever works on the card now has put and not stored, in the order they were first put. */
    fun inWork(card: String): Flow<Map<String, CardTile>> = combine(put, content, bench.holders) { put, content, holders ->
        if (card !in holders) return@combine emptyMap()
        val planned = content?.tile_wishes?.get(card)?.plan?.mainTile().orEmpty()
        planned + put[Put(requestNow(card), holders[card])].orEmpty()
    }.distinctUntilChanged()

    fun now(): Instant = env.clock.now()

    /** By custom tile of `layout`, the program it would be stored with; null for one that was neither put nor saved. */
    fun programs(card: String, layout: Layout, session: String? = null): Map<String, TileProgram?> =
        programsOf(layout, content.value?.saved_cards?.get(card), tiles(card, session))

    /** By id, the custom tiles of `layout` drawn in their places with sample readings; one that does not draw is left out. */
    suspend fun drawings(layout: Layout, programs: Map<String, TileProgram>, now: Instant = now()): Map<String, SceneDrawing> =
        placed(layout, programs, now).mapNotNull { placed -> placed.drawing(now)?.let { placed.tile to it } }.toMap()

    /** The main tile of `plan`, null when it is a built-in one. */
    suspend fun drawing(plan: CardPlan, now: Instant = now()): SceneDrawing? =
        plan.mainTile().entries.singleOrNull()?.let { (tile, held) -> placed(tile, held.size, held.program, now).drawing(now) }

    /** [drawings] with what the programs drew on their canvases, which a [SceneDrawing] has no place for. */
    suspend fun canvases(layout: Layout, programs: Map<String, TileProgram>, now: Instant = now()): Map<CanvasSlot, TileArt> =
        placed(layout, programs, now).mapNotNull { (tile, size, runner, input) ->
            (runner.draw(input) as? TileResult.Ok)?.value?.let { CanvasSlot(tile, size) to it }
        }.toMap()

    private data class Placed(val tile: String, val size: TileSize, val runner: TileRunner, val input: TileInput)

    private fun placed(layout: Layout, programs: Map<String, TileProgram>, now: Instant): List<Placed> = (layout.row + layout.detail)
        .mapNotNull { widget ->
            val tile = widget.programTile ?: return@mapNotNull null
            val program = programs[tile] ?: return@mapNotNull null
            placed(tile, TileSize(widget.place?.cols ?: 1, widget.place?.rows ?: 1), program, now)
        }

    private fun placed(tile: String, size: TileSize, program: TileProgram, now: Instant): Placed {
        val input = TileInput(
            cols = size.cols,
            rows = size.rows,
            now = now.toEpochMilliseconds(),
            knobs = program.knobs.toJson(),
            living = program.living,
            tone = program.tone,
        )
        return Placed(tile, size, TileRunner(tile, program.code, program.source, engine), input)
    }

    private suspend fun Placed.drawing(now: Instant): SceneDrawing? = (runner.render(input) as? TileResult.Ok)?.value
        ?.let { SceneDrawing(tile = tile, scene = it, observed_at = wireOf(now), cols = size.cols, rows = size.rows) }

    /** Whether a tile moves by itself, and where in its size a text is under `text`:1 to one of `schemes`. */
    suspend fun look(tile: String, program: TileProgram, size: TileSize, schemes: Map<String, TilePalette>, text: Float): CardTileLook {
        val runner = TileRunner(tile, program.code, program.source, engine)
        val now = now().toEpochMilliseconds()
        val declared = runner.describe(now) as? TileResult.Ok ?: return CardTileLook(moves = false, faint = emptyList())
        val faint = bench.check(runner, declared.value, now, sizes = listOf(size)).drawings.flatMap { drawing ->
            schemes.flatMap { (name, palette) -> lookAtColours(drawing.scene, name, palette, text) }
        }
        return CardTileLook(declared.value.moves, faint.filterIsInstance<TileLook.LowContrast>())
    }

    /** The program of the tile `name` of a card, checked and drawn in the one size its place has and kept in memory. */
    suspend fun putTile(
        card: String,
        name: String,
        size: TileSize,
        code: String,
        source: String = "",
        title: String? = null,
        printed: String? = null,
        schemes: Map<String, TilePalette> = emptyMap(),
        session: String? = null,
        taken: TileTaken? = null,
    ): TilePut {
        val tile = "$card-$name"
        fun refused(reason: String, findings: List<TileFinding> = emptyList()) = TilePut.Refused(tile, findings, reason)
        if (withdrawn(card, session, taken)) return takenBack(tile)
        val request = request(card) ?: return refused(bench.unnamed(card) ?: "there is no card $card")
        unfit(tile, code, source)?.let { return refused(it) }
        val runner = TileRunner(tile, code, source, engine)
        val now = env.clock.now().toEpochMilliseconds()
        val declared = when (val described = with(bench) { runner.describeNew(now) }) {
            is TileResult.Failed -> return refused("the program does not start", listOf(TileFinding(described.problem, emptyList())))
            is TileResult.Ok -> described.value
        }
        val check = bench.check(runner, declared, now, schemes, listOf(size))
        val unfit = sizeRefusal(code, source, declared.api)
        refusalOf(tile, declared, check, size, unfit)?.let { return refused(it, check.findings) }
        val wish = bench.wishInWork(card)
        if (!bench.stillAsked(card, session, taken)) return takenBack(tile)
        val account = content.value ?: return takenBack(tile)
        val unbound = TileProgram(name = title ?: declared.name, request = wish?.text ?: request.theme, code = code, source = declared.kept(source))
        val (program, drawer) = boundHere(account, declared, unbound, card, tile)
        val key = Put(requestNow(card), session)
        val made = CardTile(program, size, check.drawings.first().scene, drawer, declared.programName(program))
        put.update { held -> held + (key to held[key].orEmpty() + (tile to made)) }
        if (wish != null) renew(card, wish, session)
        val unapproved = declared.lines - approvedLines(tile)
        val read = readOf(runner, declared, printed, now)
        return TilePut.Added(tile, 0, check.findings, unapproved, read, check.drawings, declared.lines, program, check.friendsSee)
    }

    private suspend fun readOf(runner: TileRunner, declared: TileDeclaration, printed: String?, now: Long) =
        printed?.let { runner.readPrinted(it, declared, now) }

    /** `program` with its device choices, and the device that draws it. */
    private fun boundHere(
        account: AccountContent,
        declared: TileDeclaration,
        program: TileProgram,
        card: String,
        tile: String,
    ): Pair<TileProgram, ByteString?> {
        val binding = bench.device()?.let { here -> declared.boundIn(account, here, bench.hasShell) } ?: return program to null
        val before = account.saved_cards[card]?.storedTiles?.get(tile)?.program()?.choices.orEmpty()
        return program.copy(choices = binding.choicesIn(account, before)) to binding.drawer
    }

    private fun unfit(tile: String, code: String, source: String): String? =
        "a tile id is 1-40 of a-z, 0-9, _ and - together with the card id".takeIf { !tile.matches(TileBench.tileId) }
            ?: sizeRefusal(code, source, NEW_API)

    private fun refusalOf(tile: String, declared: TileDeclaration, check: TileBench.Check, size: TileSize, unfit: String?): String? = unfit
        ?: content.value?.formatRefusal(tile, declared, bench.newOnly())
        ?: "the program does not draw in ${size.cols}x${size.rows}".takeIf { check.drawings.isEmpty() }

    /** The agent is at work on the card: its request is held for as long again. */
    suspend fun renew(card: String, session: String?) {
        val wish = bench.wishInWork(card) ?: return
        if (bench.stillAsked(card, session, null)) renew(card, wish, session)
    }

    private suspend fun renew(card: String, wish: TileWish, session: String?) {
        bench.worked(card, session, wish, answered = wish.version > 0)
        edit { held ->
            val asked = held.tile_wishes[card]?.takeIf { it.made_at == wish.made_at } ?: return@edit held
            held.withWish(card, asked.copy(taken_at = env.clock.now().toJavaInstant(), problem = ""))
        }
    }

    /** Why the last layout of the card was not stored, kept with its request. */
    suspend fun refused(card: String, problem: String, session: String?) {
        val wish = bench.wishInWork(card) ?: return
        if (!bench.stillAsked(card, session, null)) return
        bench.worked(card, session, wish, answered = wish.version > 0)
        edit { held ->
            val asked = held.tile_wishes[card]?.takeIf { it.made_at == wish.made_at } ?: return@edit held
            held.withWish(card, asked.brokenBy(problem, env.clock.now()))
        }
    }

    /** Stores the set whole; the custom tiles of `layout` that were not put again come from the saved card. */
    suspend fun store(card: String, name: String, plan: String, layout: Layout, session: String? = null, taken: TileTaken? = null): CardStored {
        val held = content.value ?: return CardStored.Refused("no account is signed in on this device")
        if (withdrawn(card, session, taken)) return cardTakenBack()
        if (request(card) == null) return CardStored.Refused(bench.unnamed(card) ?: "there is no card $card")
        val wish = with(bench) { held.inWork(card) }
        val saved = held.saved_cards[card]
        val made = tiles(card, session).filterKeys { it in layout.customTiles }.mapValues { (tile, one) -> storedForm(tile, one.program) }
        val programs = storedOf(layout, held, card, made)
        programs.entries.firstOrNull { it.value == null }?.let { return CardStored.Refused(whyMissing(it.key, made.keys)) }
        val request = requestNow(card)
        // A set made for this request carries its time, so any other time is a set from before it.
        val correction = saved != null && (wish == null || saved.made_at != wish.made_at)
        val before = if (correction) saved else corrected.value[request]
        val bound = layout.drawnBy(tiles(card, session), saved?.layout)
        val draft = SavedCard(name = name, plan = plan, layout = bound)
        val set = try {
            keep(card, draft, wish, correction) { account -> storedOf(layout, account, card, made).orAsIn(programs) }
        } catch (e: ClientError.Limit) {
            return CardStored.Refused("the account refuses the card: ${e.message}")
        } ?: return cardTakenBack()
        val used = Put(request, session)
        put.update { byRequest -> byRequest + (used to byRequest[used].orEmpty() - layout.customTiles) }
        if (before != null) corrected.update { it + (request to before) }
        if (wish != null) bench.worked(card, session, wish, answered = true)
        return CardStored.Stored(set, before)
    }

    /** By tile of the layout: what was put for it, else what the saved card has; null for one that neither has. */
    private fun programsOf(layout: Layout, saved: SavedCard?, put: Map<String, CardTile>) = layout.customTiles.associateWith { tile ->
        val kept = saved?.storedTiles?.get(tile)?.program()
        val new = put[tile]?.program
        if (new == null || kept == null) new ?: kept else new.tunedAs(kept)
    }

    private fun TileProgram.tunedAs(kept: TileProgram) = copy(knobs = kept.knobs, living = kept.living, tone = kept.tone)

    /** Null for a program that does not start; what its plan holds does not tell the format. */
    private suspend fun storedForm(tile: String, program: TileProgram): StoredTile? {
        val described = TileRunner(tile, program.code, program.source, engine).describe(now().toEpochMilliseconds())
        return (described as? TileResult.Ok)?.let { program.storedAs(it.value.api) }
    }

    private fun whyMissing(tile: String, made: Set<String>) =
        if (tile in made) "the program of $tile does not start, put it again" else "$tile is on the card and was not put"

    /** [programsOf] as the account stores them; a tile that was not put again stays as the saved card has it. */
    private fun storedOf(layout: Layout, account: AccountContent, card: String, put: Map<String, StoredTile?>): Map<String, StoredTile?> {
        val saved = account.saved_cards[card]?.storedTiles.orEmpty()
        return layout.customTiles.associateWith { tile ->
            val kept = saved[tile]
            val new = put[tile]?.keepingOrigin(account, tile)
            when {
                new == null -> kept.takeIf { tile !in put }
                kept == null -> new
                else -> new.setLike(new.program().tunedAs(kept.program()), kept.ownSetup)
            }
        }
    }

    private fun Map<String, StoredTile?>.orAsIn(before: Map<String, StoredTile?>) = mapValues { (tile, stored) ->
        checkNotNull(stored ?: before[tile])
    }

    /** Null when the request the draft was made for is gone. */
    private suspend fun keep(
        card: String,
        draft: SavedCard,
        wish: TileWish?,
        correction: Boolean,
        programs: (AccountContent) -> Map<String, StoredTile>,
    ): SavedCard? {
        var stored: SavedCard? = null
        val keptId = newCardId()
        edit { account ->
            if (wish != null && account.tile_wishes[card]?.made_at != wish.made_at) return@edit account
            val set = draft.withStoredTiles(programs(account)).over(account.saved_cards[card], wish, correction)
            stored = set
            val kept = if (correction) account.keepingHandMade(card, keptId, env.clock.now()) else account
            if (kept.saved_cards.size > account.saved_cards.size && kept.saved_cards.size > SAVED_CARDS_MAX) throw cardsFull()
            val after = kept.copy(saved_cards = kept.saved_cards + (card to set))
            val answered = account.tile_wishes[card]?.takeIf { wish != null }?.madeAs(1, env.clock.now())
            if (answered == null) after else after.withWish(card, answered)
        }
        return stored
    }

    private fun SavedCard.over(current: SavedCard?, wish: TileWish?, correction: Boolean) = copy(
        name = current?.name ?: name,
        made_at = wish?.made_at ?: current?.made_at ?: env.clock.now().toJavaInstant(),
        makeup = wish?.card ?: current?.makeup ?: WireMakeup.CARD_MAKEUP_UNSPECIFIED,
        used = current?.used,
        theme = if (current == null) wish?.text.orEmpty() else current.theme,
        corrected = current?.corrected == true || correction,
    )

    private fun requestNow(card: String) =
        content.value.let { held -> Request(card, (held?.tile_wishes?.get(card)?.made_at ?: held?.saved_cards?.get(card)?.made_at)?.toKotlinInstant()) }

    private fun takenBack(tile: String) = TilePut.Refused(tile, emptyList(), "the request was taken back", takenBack = true)

    private fun cardTakenBack() = CardStored.Refused("the request was taken back", takenBack = true)
}

/** The layout with each tile as the kind of widget it is and on the device that draws it: as it was put, else as the saved card has it. */
private fun Layout.drawnBy(put: Map<String, CardTile>, saved: Layout?): Layout {
    val before = saved?.let { it.row + it.detail }.orEmpty().associateBy { it.programTile }
    fun Widget.bound(): Widget {
        val tile = programTile ?: return this
        val made = put[tile]
        val drawer = if (made != null) made.drawer else before[tile]?.programRef?.device
        val bound = if (drawer == null) this else withProgramRef { it.copy(device = drawer) }
        val own = bound.ownTileRef ?: return bound
        val kept = before[tile]?.takeIf { it.program != null }?.label
        return bound.asOwnTile(own, if (made != null) made.programName else kept)
    }
    return copy(row = row.map { it.bound() }, detail = detail.map { it.bound() })
}

internal fun cardsFull() = ClientError.Limit("cards_full", null)

internal fun WireMakeup?.model(): CardMakeup? = when (this) {
    WireMakeup.CARD_MAKEUP_MIX -> CardMakeup.MIX
    WireMakeup.CARD_MAKEUP_OWN -> CardMakeup.OWN
    WireMakeup.CARD_MAKEUP_UNSPECIFIED, null -> null
}

internal fun CardMakeup.wire(): WireMakeup = when (this) {
    CardMakeup.MIX -> WireMakeup.CARD_MAKEUP_MIX
    CardMakeup.OWN -> WireMakeup.CARD_MAKEUP_OWN
}
