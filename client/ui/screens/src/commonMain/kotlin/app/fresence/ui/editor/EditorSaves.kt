package app.fresence.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.source
import app.fresence.card.tile.withGridPlace
import app.fresence.media.RecentCache
import app.fresence.model.AccountContent
import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.KeptCard
import app.fresence.model.TileRebinding
import app.fresence.model.customTiles
import app.fresence.model.freeCardName
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programRef
import app.fresence.model.tileIds
import app.fresence.model.tileRefusal
import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.ui.editor.sets.AccountChange
import app.fresence.ui.editor.sets.AccountChanges
import app.fresence.ui.editor.sets.CardUse
import app.fresence.ui.editor.sets.EarlierCard
import app.fresence.ui.editor.sets.SetToShow
import app.fresence.ui.editor.sets.SetUse
import app.fresence.ui.editor.sets.ShownCard
import app.fresence.ui.editor.sets.keepsTilesAndSets
import app.fresence.ui.editor.sets.readerFor
import app.fresence.ui.editor.sets.showsSameTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.PersonSettings
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString
import kotlin.time.Instant

internal const val EDITOR_SAVE_DELAY_MS = 700L

internal sealed interface SlotState {
    data object Open : SlotState

    data object Writing : SlotState

    data class Refused(val error: ClientError) : SlotState
}

private data class Draft<T>(val base: T, val permitted: T = base, val latest: T = base, val state: SlotState = SlotState.Open) {
    val dirty: Boolean get() = latest != base
    val refusal: ClientError? get() = (state as? SlotState.Refused)?.error

    fun typed(value: T, valid: Boolean) = copy(
        permitted = if (valid) value else permitted,
        latest = value,
        state = if (state == SlotState.Writing) state else SlotState.Open,
    )

    fun writing() = copy(state = SlotState.Writing)

    fun refused(error: ClientError, sent: T): Draft<T> {
        val unreachable = error == ClientError.Offline || error == ClientError.NotSent
        return copy(state = if (unreachable || permitted == sent) SlotState.Refused(error) else SlotState.Open)
    }

    fun written(sent: T): Draft<T>? = if (latest == sent) null else copy(base = sent, state = SlotState.Open)
}

private class AccountSetting<T>(val read: (PersonSettings?) -> T, val write: PersonSettings.(T) -> PersonSettings) {
    var draft by mutableStateOf<Draft<T>?>(null)

    fun dropRefused(): Boolean {
        if (draft?.refusal == null) return false
        draft = null
        return true
    }
}

private class Drops(val log: LayoutLog, val permitted: Card?) {
    var away: Boolean? = null
}

class EditorSaves(private val agent: AccountEditing) : UiViewModel() {
    private class LayoutSave(
        val scope: EditorScope,
        draft: Draft<Card?>,
        val inherited: Card,
        baseline: Map<String, Widget>,
        val permittedTiles: MutableMap<String, Widget>,
    ) {
        var draft by mutableStateOf(draft)
        var baseline by mutableStateOf(baseline)
        var drops by mutableStateOf<Drops?>(null)
        var changes by mutableStateOf(emptyList<AccountChange>())

        fun next(layout: Layout): Card = (draft.latest ?: inherited).copy(layout = layout)
    }

    private val layouts = mutableStateMapOf<EditorScope, LayoutSave>()
    private val identities = RecentCache<Layout, Layout>(IDENTIFIED_LAYOUTS)
    private val shownLayouts = mutableMapOf<EditorScope, Layout>()
    private var commandDraft by mutableStateOf<Draft<List<Command>>?>(null)
    private val permittedCommands = mutableMapOf<String, Command>()
    private val chessSetting = AccountSetting({ it?.chess_user.orEmpty() }) { copy(chess_user = it) }
    private val citySetting = AccountSetting({ it?.weather_place }) { copy(weather_place = it) }
    private val placeFailures = mutableStateMapOf<EditorScope, ClientError>()
    private val dead = mutableSetOf<String>()
    private val removedElements = mutableSetOf<String>()
    private val unconfirmedRemovals = mutableSetOf<String>()
    private var timer: Job? = null
    private val accountLock = Mutex()
    private val configLock = Mutex()
    internal val opening = MutableStateFlow<EditorScope?>(null)
    internal var rebinding: (tile: String) -> TileRebinding? = { null }
    private var onScreen: EditorScope? = null
    var events by mutableStateOf(emptyList<EditorEvent>())
        private set

    private var seen by mutableStateOf(agent.model.value)
    internal val model: AppModel get() = seen
    private val content: AccountContent? get() = seen.me?.content
    val commands: List<Command> get() = commandDraft?.latest ?: seen.config.commands
    val chessUser: String get() = chessSetting.draft?.latest ?: chessSetting.read(content?.settings)
    val weatherPlace: WeatherPlace? get() = citySetting.draft.let { if (it != null) it.latest else citySetting.read(content?.settings) }

    fun pickPlace(place: WeatherPlace?) {
        if (place == weatherPlace) return
        citySetting.draft = (citySetting.draft ?: Draft(citySetting.read(content?.settings))).typed(place, valid = true)
        schedule()
    }
    internal fun see() {
        agent.model.value.takeIf { it.me != null }?.let { seen = it }
        forgetReturned()
    }

    private fun forgetReturned() {
        val held = (content ?: return).tileIds.mapTo(HashSet()) { TILE_PREFIX + it }
        unconfirmedRemovals.retainAll(held)
        removedElements.removeAll { it in held && it !in unconfirmedRemovals }
    }
    val working: Boolean get() = layouts.values.any { it.draft.dirty || it.changes.isNotEmpty() } ||
        commandDraft?.dirty == true || chessSetting.draft?.dirty == true || citySetting.draft?.dirty == true

    init {
        work.launch {
            agent.model.collect { model ->
                val shown = model.me?.content ?: return@collect
                see()
                for ((scope, held) in layouts.toMap()) {
                    if (held.draft.state == SlotState.Open && shown.slot(scope) != held.draft.base) flush(scope)
                }
                if (chessSetting.draft?.let { it.state != SlotState.Writing && it.base != chessSetting.read(shown.settings) } == true) flushChess()
                if (citySetting.draft?.let { it.state != SlotState.Writing && it.base != citySetting.read(shown.settings) } == true) flushPlace()
            }
        }
    }

    fun layout(scope: EditorScope): Layout = identified(
        scope,
        layouts[scope]?.let {
            it.draft.latest?.layout ?: it.inherited.layout
        } ?: content?.layoutOf(scope) ?: Layout(),
    ).also { shownLayouts[scope] = it }

    private fun identified(scope: EditorScope, raw: Layout): Layout {
        val keyed = raw.withTileIds(shownLayouts[scope])
        if (keyed === raw) return raw
        return identities[raw] ?: keyed.also { identities[raw] = it }
    }

    fun refusal(scope: EditorScope): ClientError? = layouts[scope]?.draft?.refusal ?: placeFailures[scope]?.takeUnless(::roomMade)
        ?: commandDraft?.refusal ?: chessSetting.draft?.refusal ?: citySetting.draft?.refusal

    private fun roomMade(failure: ClientError) = failure.cardsFull && content.let { it == null || it.saved_cards.size < SAVED_CARDS_MAX }

    fun placing(scope: EditorScope): List<MadeTile> = layouts[scope]?.drops?.log?.placing.orEmpty()

    fun problems(scope: EditorScope): List<TileProblem> {
        val held = layouts[scope]
        val tiles = if (held == null) emptyList() else gate(held, layout(scope)).filter { it.problem.shown }
        val values = Layout().problems(commands, chessUser, keyed = true).filter { problem ->
            when (problem.problem) {
                Problem.CHESS_USER -> chessSetting.draft?.dirty == true
                else -> commandDraft?.let { p -> commands.firstOrNull { it.id == problem.commandId } !in p.base } == true
            }
        }
        val linked = GridKind.entries.flatMap { grid ->
            layout(scope).widgets(grid).flatMapIndexed { index, tile ->
                values.filter { problem ->
                    if (problem.problem == Problem.CHESS_USER) tile.chess != null else problem.commandId == tile.source?.let(::commandOf)
                }.map { it.copy(grid = grid, index = index, key = tile.id) }
            }
        }
        return tiles + values + linked
    }

    fun edit(scope: EditorScope, layout: Layout) {
        val shown = content ?: return
        val held = reopened(scope, shown)
        held.show(held.next(surviving(layout.withTileIds())))
        edited(held)
    }

    /** Takes the user's own `tile` off the main card and every room's own one; true when the card of `open` had it. */
    internal fun dropTile(tile: String, open: EditorScope): Boolean {
        see()
        val element = TILE_PREFIX + tile
        val held = layout(open).let { it.row + it.detail }.any { it.ownTileRef?.element == element }
        removedElements += element
        if (tile in content?.tileIds.orEmpty()) unconfirmedRemovals += element
        for (scope in listOf(EditorScope.Main) + seen.rooms.map { EditorScope.Room(it.id) }) {
            layouts[scope]?.forget(element)
            val ownCard = layouts[scope]?.let { it.draft.latest != null } ?: (content?.slot(scope) != null)
            if (ownCard && element in layout(scope).elements()) edit(scope, layout(scope).withoutElement(element))
            if (layouts.containsKey(scope)) flush(scope)
        }
        return held
    }

    private fun LayoutSave.forget(element: String) {
        draft = draft.copy(permitted = draft.permitted?.withoutElement(element))
    }

    internal fun tileWritten(tile: String) {
        removedElements -= TILE_PREFIX + tile
        unconfirmedRemovals -= TILE_PREFIX + tile
    }

    private fun surviving(layout: Layout): Layout {
        val left = removedElements.fold(layout.without(dead)) { left, element -> left.withoutElement(element) }
        return content?.let { rebound(it, left) } ?: left
    }

    private fun rebound(account: AccountContent, layout: Layout): Layout =
        layout.customTiles.fold(layout) { moved, tile -> rebinding(tile)?.on(account, moved) ?: moved }

    internal fun place(scope: EditorScope, addition: Addition, variant: TileVariant, at: TileDrop, made: MadeTile, write: suspend () -> Unit): DropPlan? {
        val shown = content ?: return null
        val before = layout(scope)
        val dropped = before.dropping(addition, variant, at, made, commands, agent.model.value.me?.device?.bytes) ?: return null
        dead -= dropped.step.ids
        val held = reopened(scope, shown)
        val drops = held.drops ?: Drops(LayoutLog(before, held.draft.latest), held.draft.permitted).also { held.drops = it }
        drops.log.add(dropped.step)
        held.draft = held.draft.copy(latest = held.next(dropped.layout))
        edited(held)
        work.launch { settle(scope, drops, dropped.step, attempt(write).exceptionOrNull()?.asClientError()) }
        return dropped.plan
    }

    fun enter(scope: EditorScope) {
        onScreen = scope
        layouts[scope]?.drops?.away = null
    }

    fun follow(scope: EditorScope) {
        if (onScreen != null) onScreen = scope
    }

    private fun leaving(scope: EditorScope, inEditor: Boolean) {
        timer?.cancel()
        if (!inEditor) onScreen = null
        layouts[scope]?.drops?.away = inEditor
        if (!inEditor) layouts.values.mapNotNull { it.drops }.filter { it.away != null }.forEach { it.away = false }
    }

    private fun reopened(scope: EditorScope, shown: AccountContent): LayoutSave {
        placeFailures.remove(scope)
        val held = layouts.getOrPut(scope) {
            val before = identified(scope, shown.layoutOf(scope))
            LayoutSave(
                scope,
                Draft(shown.slot(scope)),
                shown.slot(scope) ?: shown.inherited(scope),
                before.byId(),
                before.byId().toMutableMap(),
            )
        }
        if (held.draft.refusal != null) held.draft = held.draft.copy(state = SlotState.Open)
        return held
    }

    private fun edited(held: LayoutSave) {
        permit(held)
        schedule()
    }

    private fun LayoutSave.layoutShown(card: Card?): Layout = identified(scope, card?.layout ?: inherited.layout ?: Layout())

    private fun LayoutSave.show(latest: Card?, permitted: Card? = draft.permitted) {
        drops?.log?.add(
            if (latest == null) {
                LayoutLog.Step.Reset(null, layoutShown(null))
            } else {
                LayoutLog.Step.Edit(layoutShown(draft.latest), layoutShown(latest))
            },
        )
        draft = draft.copy(permitted = permitted, latest = latest)
    }

    private fun settle(scope: EditorScope, drops: Drops, step: LayoutLog.Step.Drop, failure: ClientError?) {
        val held = layouts[scope]?.takeIf { it.drops === drops }
        if (failure == null) {
            drops.log.done(step)
        } else {
            val replayed = drops.log.fail(step)
            dead += drops.log.dead
            if (held != null) {
                rollBack(held, drops, replayed)
                val away = drops.away
                if (away == null) placeFailures[scope] = failure else reverted(scope, away)
            }
        }
        if (!drops.log.pending) held?.drops = null
        if (held != null) flush(scope)
    }

    private fun rollBack(held: LayoutSave, drops: Drops, replayed: Layout) {
        fun kept(card: Card?) = card?.let { it.copy(layout = it.layout?.let(::surviving)) }
        fun card(layout: Layout) = drops.log.card(layout, held::next)
        val clean = drops.log.states().lastOrNull { gate(held, it).isEmpty() }
        held.draft = held.draft.copy(permitted = kept(if (clean == null) drops.permitted else card(clean)), latest = kept(card(replayed)))
        permit(held)
    }

    fun editSources(commands: List<Command>, chessUser: String) {
        if (commands != this.commands) {
            val draft = commandDraft ?: Draft(agent.model.value.config.commands).also { fresh ->
                permittedCommands.clear()
                fresh.base.forEach { permittedCommands[it.id] = it }
            }
            commands.filter { validCommand(it, draft.base) }.forEach { permittedCommands[it.id] = it }
            commandDraft = draft.typed(commands, commands.all { validCommand(it, draft.base) })
            layouts.values.filter { it.draft.refusal != null && needsCommands(it.draft.permitted?.layout ?: Layout()) }
                .forEach { it.draft = it.draft.copy(state = SlotState.Open) }
        }
        if (chessUser != this.chessUser) {
            val draft = chessSetting.draft ?: Draft(content?.settings?.chess_user.orEmpty())
            chessSetting.draft = draft.typed(chessUser, chessUser.isEmpty() || isChessUser(chessUser) || chessUser == draft.base)
        }
        for (held in layouts.values) permit(held)
        schedule()
    }

    fun permittedSlot(scope: EditorScope): Card? = if (layouts.containsKey(scope)) layouts.getValue(scope).draft.permitted else content?.slot(scope)

    /** Puts `set` on show, the card it replaces kept as `keepAs` when it is in no set; null when it was refused. */
    internal fun use(scope: EditorScope, set: SetToShow, readySets: List<Layout>, keepAs: String, now: Instant): SetUse? {
        see()
        val me = seen.me ?: return null
        val account = me.content
        if (set is SetToShow.Saved && account.saved_cards[set.card]?.layout == null) return null
        val held = layouts[scope]
        val permitted = permittedSlot(scope)
        val shown = ShownCard(permitted?.layout?.let(::surviving), edited = held != null && permitted != held.draft.base)
        val ahead = AccountChanges(held?.changes.orEmpty()).on(account, null).content
        val kept = KeptCard(newTileId(), ahead.freeCardName(keepAs))
        val use = CardUse(set, readySets, scope, shown, kept, now) { account.readerFor(it, me.device.bytes) }
        val brought = use.plan(ahead)
        if (permitted != null && layout(scope).showsSameTiles(brought.layout) && brought.keepsTilesAndSets(ahead)) {
            if (held?.draft?.refusal != null) {
                reopened(scope, account)
                flush(scope)
            }
            return SetUse.AlreadyShown(brought.layout)
        }
        tileRefusal(account, brought.content)?.let {
            placeFailures[scope] = ClientError.Limit(it, null)
            return null
        }
        brought.layout.customTiles.forEach(::tileWritten)
        replace(scope, account.withLayout(scope, brought.layout).slot(scope), use) { it + use }
        return SetUse.Changed(use)
    }

    internal fun permittedLayout(scope: EditorScope): Layout {
        val held = layouts[scope]
        val own = if (held == null) content?.layoutOf(scope) else held.draft.permitted?.layout ?: held.inherited.layout
        return identified(scope, own ?: Layout())
    }

    private fun ownCard(scope: EditorScope): Card? = layouts[scope]?.let { it.draft.latest } ?: content?.slot(scope)

    /** The card `scope` gets when `layout` goes back on it; `earlier` is the card it had before, null when it had none. */
    internal fun cardBack(scope: EditorScope, earlier: Card?, before: Layout, layout: Layout): Card? {
        val account = content ?: return earlier
        fun Layout.hasTilesOf(other: Layout) = fitted().let { mine -> other.fitted().let { mine.row == it.row && mine.detail == it.detail } }
        val inherited = identified(scope, account.inherited(scope).layout ?: Layout())
        if (earlier == null && (layout.hasTilesOf(before) || layout.hasTilesOf(inherited))) return null
        return (ownCard(scope) ?: earlier ?: account.inherited(scope)).copy(layout = layout)
    }

    internal fun changes(scope: EditorScope, card: Card?, use: CardUse?): Boolean {
        val account = content ?: return false
        if ((card == null) != (ownCard(scope) == null)) return true
        if (card != null && card.layout?.fitted() != layout(scope).fitted()) return true
        return use?.takesBackTiles(account, card) == true
    }

    internal fun undo(scope: EditorScope, card: Card?, use: CardUse?) {
        val back = use?.takenBack { content ->
            content.copy(
                tiles = content.tiles.filterKeys { TILE_PREFIX + it !in removedElements },
                custom_tiles = content.custom_tiles.filterKeys { TILE_PREFIX + it !in removedElements },
            )
        } ?: EarlierCard
        replace(scope, card, back) { changes -> (if (use == null) changes else changes - use) + back }
    }

    fun replace(scope: EditorScope, slot: Card?) = replace(scope, slot, null) { it }

    private fun replace(scope: EditorScope, slot: Card?, change: AccountChange?, changes: (List<AccountChange>) -> List<AccountChange>) {
        timer?.cancel()
        val shown = content ?: return
        placeFailures.remove(scope)
        val before = if (layouts.containsKey(scope)) layouts.getValue(scope).draft.base else shown.slot(scope)
        val inherited = shown.inherited(scope)
        val previous = layouts[scope]
        val next = slot?.let { it.copy(layout = it.layout?.let(::surviving)) }
        val baseLayout = identified(scope, previous?.draft?.permitted?.layout ?: shown.layoutOf(scope))
        val nextLayout = identified(scope, next?.layout ?: inherited.layout ?: Layout())
        val baseline = nextLayout.byId().filterValues { tile ->
            next == null || change != null && (!change.takesBack || tile.problems().isEmpty()) || tile in (baseLayout.row + baseLayout.detail)
        }
        val held = LayoutSave(
            scope,
            Draft(before, previous?.draft?.permitted ?: shown.slot(scope), previous?.draft?.latest),
            inherited,
            baseline,
            baseLayout.byId().toMutableMap(),
        )
        held.drops = previous?.drops
        held.changes = changes(previous?.changes.orEmpty())
        held.show(next)
        if (gate(held, nextLayout).isEmpty()) {
            held.draft = Draft(before, next, next)
        }
        layouts[scope] = held
        flush(scope)
        schedule()
    }

    fun leave(scope: EditorScope, inEditor: Boolean) {
        leaving(scope, inEditor)
        var undone = false
        if (commandDraft?.refusal != null) {
            commandDraft = null
            undone = true
        }
        if (chessSetting.dropRefused()) undone = true
        if (citySetting.dropRefused()) undone = true
        commandDraft?.let { p ->
            if (p.latest != p.permitted) {
                val latest = p.latest.mapNotNull { permittedCommands[it.id] }
                val repaired = latest + p.permitted.filter { old -> latest.none { it.id == old.id } }
                commandDraft = p.copy(permitted = repaired, latest = repaired)
                undone = true
            }
        }
        chessSetting.draft?.let { p ->
            if (p.latest != p.permitted) {
                chessSetting.draft = p.copy(latest = p.permitted)
                undone = true
            }
        }
        layouts[scope]?.let { held ->
            val layout = layout(scope)
            val faults = gate(held, layout)
            val faulty = faults.mapNotNull { it.key }.toSet()
            val unstarted = faulty - faults.filter { it.problem.shown }.mapNotNull { it.key }.toSet()
            if (faulty.isNotEmpty()) {
                var repaired = layout
                for (grid in GridKind.entries) {
                    val kept = layout.widgets(grid).mapNotNull { tile ->
                        when (tile.id) {
                            in unstarted -> tile.copy(background = held.permittedTiles[tile.id]?.background)
                            in faulty -> held.permittedTiles[tile.id]?.takeIf { commandAvailable(held, it) }?.withGridPlace(tile.gridPlace)
                            else -> tile
                        }
                    }
                    repaired = repaired.withWidgets(grid, kept)
                }
                val quiet = if (gate(held, repaired).isEmpty() && repaired.fitted() == repaired) {
                    val permitted = held.draft.permitted
                    val next = if (repaired == (permitted?.layout ?: held.inherited.layout)) {
                        permitted
                    } else {
                        (held.draft.latest ?: held.inherited).copy(layout = repaired)
                    }
                    held.show(next, next)
                    unstarted == faulty
                } else {
                    held.show(held.draft.permitted)
                    false
                }
                if (!quiet) undone = true
            }
            if (held.draft.refusal != null) {
                layouts.remove(scope)
                undone = true
            }
        }
        if (undone) reverted(scope, inEditor)
        flush(scope)
        work.launch { flushCommands() }
        flushChess()
        flushPlace()
    }

    fun reopen(scope: EditorScope) {
        opening.value = scope
    }

    fun consumed(event: EditorEvent) {
        events = events - event
    }

    private fun reverted(scope: EditorScope, inEditor: Boolean) {
        events = events.filterNot { it is EditorEvent.Reverted } + EditorEvent.Reverted(scope, inEditor)
    }

    internal fun tuneRefused(error: Throwable) {
        events = events + EditorEvent.TuneRefused(error)
    }

    private fun gate(held: LayoutSave, layout: Layout): List<TileProblem> {
        val tiles = layout.problems(emptyList(), "", keyed = true).filter { it.problem !in held.baseline[it.key]?.problems().orEmpty() }
        val sources = GridKind.entries.flatMap { grid ->
            layout.widgets(grid).mapIndexedNotNull { index, tile ->
                if (commandAvailable(held, tile)) null else TileProblem(grid, index, Problem.COMMAND, tile.id, tile.source?.let(::commandOf))
            }
        }
        return tiles + sources
    }

    private fun permit(held: LayoutSave) {
        val layout = held.layoutShown(held.draft.latest)
        val faulty = gate(held, layout).mapNotNull { it.key }.toSet()
        layout.byId().filterKeys { it !in faulty }.forEach { (key, tile) -> held.permittedTiles[key] = tile }
        if (faulty.isEmpty()) {
            held.draft = held.draft.copy(permitted = held.draft.latest)
        }
    }

    private fun commandAvailable(held: LayoutSave, tile: Widget): Boolean {
        val id = tile.source?.let(::commandOf) ?: return true
        if (held.baseline[tile.id]?.source?.let(::commandOf) == id) return true
        return commands.any { it.id == id }
    }

    private fun validCommand(command: Command, base: List<Command>): Boolean = command in base || (isValueId(command.id) && command.interval_s >= 1)

    private fun schedule() {
        timer?.cancel()
        timer = work.launch {
            delay(EDITOR_SAVE_DELAY_MS)
            for (scope in layouts.keys.toList()) flush(scope)
            work.launch { flushCommands() }
            flushChess()
            flushPlace()
        }
    }

    private suspend fun flushCommands(): Boolean = configLock.withLock {
        val pending = commandDraft ?: return@withLock true
        if (pending.refusal != null) return@withLock false
        if (pending.permitted == pending.base) {
            if (!pending.dirty) commandDraft = null
            return@withLock !pending.dirty
        }
        val result = attempt { agent.editConfig { it.copy(commands = pending.permitted) } }
        see()
        result.fold(
            { commandDraft = commandDraft?.written(pending.permitted) },
            { commandDraft = commandDraft?.refused(it.asClientError(), pending.permitted) },
        )
        result.isSuccess
    }

    private fun flush(scope: EditorScope) {
        work.launch {
            if (layouts[scope]?.let { needsCommands(it.draft.permitted?.layout ?: Layout()) } == true && !flushCommands()) {
                val held = layouts[scope]?.takeIf { needsCommands(it.draft.permitted?.layout ?: Layout()) }
                if (held != null) commandDraft?.refusal?.let { refuse(scope, held, it, held.draft.permitted) }
                return@launch
            }
            accountLock.withLock {
                val held = layouts[scope] ?: return@withLock
                val pending = held.draft
                if (pending.refusal != null || held.drops != null) return@withLock
                if (pending.permitted == pending.base && held.changes.isEmpty()) {
                    if (!pending.dirty) layouts.remove(scope)
                    return@withLock
                }
                if (gate(held, identified(scope, pending.permitted?.layout ?: held.inherited.layout ?: Layout())).isNotEmpty()) return@withLock
                if (needsCommands(pending.permitted?.layout ?: Layout())) return@withLock
                val basedOn = content?.withSlot(scope, pending.base) ?: return@withLock
                held.draft = pending.writing()
                val writing = held.changes
                val result = attempt { write(scope, basedOn, pending.permitted, writing) }
                see()
                result.fold(
                    { written ->
                        held.draft = held.draft.copy(state = SlotState.Open)
                        landed(scope, pending.permitted, written, writing)
                    },
                    { refuse(scope, held, it.asClientError(), pending.permitted) },
                )
            }
        }
    }

    private suspend fun write(scope: EditorScope, basedOn: AccountContent, slot: Card?, writing: List<AccountChange>): Card? {
        val changes = AccountChanges(writing)
        var written = slot
        agent.editAccount(basedOn) { content ->
            val changed = changes.on(content, slot)
            val drawable = changed.slot?.let { card -> card.copy(layout = card.layout?.let { rebound(changed.content, it) }) }
            written = drawable
            changed.content.withSlot(scope, drawable)
        }
        changes.written()
        return written
    }

    private fun landed(scope: EditorScope, sent: Card?, written: Card?, changes: List<AccountChange>) {
        val now = layouts[scope] ?: return
        now.changes -= changes.toSet()
        if (now.draft.latest == sent && now.drops == null && now.changes.isEmpty()) {
            layouts.remove(scope)
        } else {
            now.draft = now.draft.copy(base = written)
            now.baseline = identified(scope, written?.layout ?: now.inherited.layout ?: Layout()).byId()
        }
    }

    private fun refuse(scope: EditorScope, held: LayoutSave, error: ClientError, sent: Card?) {
        val unannounced = held.draft.refusal == null
        held.draft = held.draft.refused(error, sent)
        if (unannounced && held.draft.refusal != null && scope != onScreen && layouts[scope] === held) reverted(scope, onScreen != null)
    }

    private fun needsCommands(layout: Layout): Boolean {
        val pending = commandDraft ?: return false
        val stored = pending.base.associateBy { it.id }
        return (layout.row + layout.detail).any { tile ->
            tile.source?.let(::commandOf)?.let { id -> commands.any { it.id == id } && id !in stored } == true
        }
    }

    private fun flushChess() = flush(chessSetting)

    private fun flushPlace() = flush(citySetting)

    private fun <T> flush(setting: AccountSetting<T>) {
        work.launch {
            accountLock.withLock {
                val pending = setting.draft ?: return@withLock
                if (pending.refusal != null) return@withLock
                if (pending.permitted == pending.base) {
                    if (!pending.dirty) setting.draft = null
                    return@withLock
                }
                val shown = content ?: return@withLock
                fun PersonSettings.with(value: T) = setting.write(this, value)
                val settings = shown.settings?.with(pending.base) ?: PersonSettings().with(pending.base).takeIf { it != PersonSettings() }
                val base = shown.copy(settings = settings)
                setting.draft = pending.writing()
                val result = attempt { agent.editAccount(base) { it.copy(settings = (it.settings ?: PersonSettings()).with(pending.permitted)) } }
                see()
                result.fold(
                    { setting.draft = setting.draft?.written(pending.permitted) },
                    { setting.draft = setting.draft?.refused(it.asClientError(), pending.permitted) },
                )
            }
        }
    }
}

private const val IDENTIFIED_LAYOUTS = 32

internal val ClientError.cardsFull: Boolean get() = this is ClientError.Limit && reason == "cards_full"

private fun Layout.byId(): Map<String, Widget> = (row + detail).associateBy { it.id }

/** What happened to a card since `base`, so a drop that fails can be taken out from under everything done after it. */
internal class LayoutLog(private val base: Layout, card: Card? = null) {
    sealed interface Step {
        class Drop(val ids: Set<String>, val made: MadeTile, val apply: (Layout) -> Layout) : Step {
            var done = false
        }

        class Edit(val before: Layout, val after: Layout) : Step

        class Reset(val card: Card?, val layout: Layout) : Step
    }

    private val steps = mutableStateListOf<Step>(Step.Reset(card, base))
    private val failed = mutableSetOf<String>()

    val pending: Boolean get() = steps.any { it is Step.Drop && !it.done }

    val placing: List<MadeTile> get() = steps.filterIsInstance<Step.Drop>().map { it.made }

    val dead: Set<String>
        get() {
            val alive = (base.row + base.detail).mapTo(HashSet()) { it.id }
            steps.forEach { if (it is Step.Drop) alive += it.ids }
            return failed - alive
        }

    fun add(step: Step) {
        steps += step
    }

    fun done(drop: Step.Drop) {
        drop.done = true
    }

    fun fail(drop: Step.Drop): Layout {
        steps -= drop
        failed += drop.ids
        return states().last()
    }

    fun card(layout: Layout, own: (Layout) -> Card): Card? {
        val origin = steps.filterIsInstance<Step.Reset>().last()
        return if (layout.spots() == origin.layout.spots()) origin.card else own(layout)
    }

    fun states(): List<Layout> {
        val gone = dead
        return steps.runningFold(base) { layout, step ->
            when (step) {
                is Step.Drop -> step.apply(layout)
                is Step.Edit -> layout.replaying(step, gone)
                is Step.Reset -> step.layout
            }
        }
    }
}

internal class Dropped(val plan: DropPlan, val step: LayoutLog.Step.Drop, val layout: Layout)

internal fun Layout.dropping(
    addition: Addition,
    variant: TileVariant,
    at: TileDrop,
    made: MadeTile,
    commands: List<Command> = emptyList(),
    device: ByteString? = null,
): Dropped? {
    val fresh = at.id ?: newTileId()
    fun Layout.put(id: String): Pair<DropPlan, Layout>? {
        val shown = fitted()
        val plan = putAt(PutContext(shown, commands, device), addition, variant, TileDrop(at.grid, at.col, at.row, id)) ?: return null
        val merged = if (shown == this) plan.layout else applying(shown, plan.layout) ?: return null
        return plan to merged
    }
    val (plan, layout) = put(fresh) ?: return null
    // A replay that no longer finds the twin adds the tile under the twin's id, so what the user did to it still applies.
    val step = LayoutLog.Step.Drop(setOf(plan.id, fresh), made) { under ->
        val id = plan.id.takeIf { id -> (under.row + under.detail).none { it.id == id } } ?: fresh
        under.put(id)?.second ?: under
    }
    return Dropped(plan, step, layout)
}

internal fun Layout.without(ids: Set<String>): Layout = copy(row = row.filterNot { it.id in ids }, detail = detail.filterNot { it.id in ids })

internal fun Layout.elements(): List<String> = (row + detail).mapNotNull { it.programRef?.element }

private fun Card.withoutElement(element: String): Card = copy(layout = layout?.withoutElement(element))

private fun Layout.withoutElement(element: String): Layout {
    fun List<Widget>.left() = filterNot { it.ownTileRef?.element == element }
        .map { if (it.drawn?.ref?.element == element) it.copy(drawn = null) else it }
    return copy(row = row.left(), detail = detail.left())
}

private data class Spot(val grid: GridKind, val tile: Widget)

private fun Layout.spots(): Map<String, Spot> = GridKind.entries.flatMap { grid -> widgets(grid).map { it.id to Spot(grid, it) } }.toMap()

private fun Layout.replaying(edit: LayoutLog.Step.Edit, dead: Set<String>): Layout {
    val was = edit.before.spots()
    val wanted = edit.after.spots()
    val here = spots()
    val removed = was.keys - wanted.keys
    val kept = mutableMapOf<String, Widget>()
    val placed = mutableMapOf<String, Spot>()
    for ((id, next) in wanted) {
        val old = was[id]
        val current = here[id]
        when {
            old == null -> if (id !in dead) placed[id] = next
            old == next || current == null -> Unit
            old.grid != next.grid || old.tile.place != next.tile.place -> placed[id] = next
            else -> kept[id] = next.tile.copy(place = current.tile.place)
        }
    }
    return GridKind.entries.fold(this) { layout, grid ->
        val rest = layout.widgets(grid).filterNot { it.id in removed || it.id in placed }.map { kept[it.id] ?: it }
        val arriving = placed.values.filter { it.grid == grid }.map { it.tile }
        val visible = edit.after.widgets(grid).fittedInto(grid).mapTo(HashSet()) { it.id }
        layout.withWidgets(grid, rest.receiving(arriving, visible, grid))
    }
}

private fun List<Widget>.receiving(arriving: List<Widget>, visible: Set<String>, kind: GridKind): List<Widget> {
    if (arriving.isEmpty()) return this
    val shown = fittedInto(kind)
    val settled = arriving.fold(shown) { settled, tile -> (if (tile.id in visible) settled.yieldingTo(tile, kind) else settled) + tile }
    val spots = settled.associateBy { it.id }
    val shownIds = shown.mapTo(HashSet()) { it.id }
    return mapNotNull { if (it.id in shownIds) spots[it.id] else it } + arriving.map { spots.getValue(it.id) }
}

private fun List<Widget>.yieldingTo(tile: Widget, kind: GridKind): List<Widget> {
    val place = tile.gridPlace
    if (!place.fitsIn(kind)) return this
    fun List<Widget>.cleared() = placementByMakingRoom(place.size, kind, place.col to place.row)?.widgets
    val (covered, clear) = partition { it.gridPlace.overlaps(place) }
    val staying = covered.sortedByDescending { it.gridPlace.cols * it.gridPlace.rows }
        .fold(clear) { staying, next -> (staying + next).takeIf { it.cleared() != null } ?: staying }
    val moved = checkNotNull(staying.cleared()).associateBy { it.id }
    return mapNotNull { old -> moved[old.id]?.let { old.withGridPlace(it.gridPlace) } }
}
