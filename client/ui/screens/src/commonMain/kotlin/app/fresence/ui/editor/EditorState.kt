package app.fresence.ui.editor

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.tile.gridPlace
import app.fresence.media.LogError
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.avatarIn
import app.fresence.model.avatarOf
import app.fresence.model.cardFor
import app.fresence.model.onCard
import app.fresence.model.ownAvatar
import app.fresence.model.resolveCard
import app.fresence.model.scene.LookLapse
import app.fresence.model.scene.TileTrouble
import app.fresence.model.takenBack
import app.fresence.ui.Packs
import app.fresence.ui.editor.battery.keepingAccessoriesOf
import app.fresence.ui.editor.battery.observedAt
import app.fresence.ui.editor.battery.ownAccessories
import app.fresence.ui.editor.battery.withAccessories
import app.fresence.ui.editor.sets.CardUse
import app.fresence.ui.editor.sets.LineApproval
import app.fresence.ui.editor.sets.SetToShow
import app.fresence.ui.editor.sets.SetUse
import app.fresence.ui.editor.sets.showsSameTiles
import app.fresence.ui.factory.CardTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.factory.VersionPut
import app.fresence.ui.factory.stillOn
import app.fresence.ui.model.ownShown
import app.fresence.ui.onboarding.starterSets
import app.fresence.ui.platform.Accessories
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.settings.AvatarEditState
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Value
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.Instant

sealed interface EditorScope {
    data object Main : EditorScope

    data class Room(val room: RoomId) : EditorScope
}

enum class ScopeLine { Main, RoomOnMain, RoomOwn }

data class EditorRoom(val id: RoomId, val name: String)

data class EditorSet(val id: String, val name: String?, val label: StringResource?, val layout: Layout)

// set: null when the room went back to the main card.
data class SetUndo(val scope: EditorScope, val set: EditorSet?, val roomName: String?)

internal class PushOutOffer(val pill: PushedOut, val undone: (Layout) -> Unit = {})

internal data class UndoOffer(val pill: PushedOut? = null, val timed: Any? = null, val take: () -> Unit = {}, val lapse: (Any) -> Unit = {})

internal sealed interface UndoEntry {
    val scope: EditorScope

    sealed class Layouts(override val scope: EditorScope, val before: Layout) : UndoEntry {
        abstract val after: Layout

        fun over(current: Layout): Layout = takenBack(before.fitted(), after.fitted(), current.fitted())

        fun leftOut(current: Layout, back: Layout): Boolean {
            val kept = after.tileIds()
            val found = current.tileIds() + back.tileIds()
            return before.tileIds().any { it !in kept && it !in found }
        }
    }

    class Tiles(scope: EditorScope, before: Layout, override val after: Layout, val offer: PushOutOffer) : Layouts(scope, before) {
        fun matters(current: Layout): Boolean {
            val back = over(current)
            return back != current.fitted() || leftOut(current, back)
        }
    }

    class Version(override val scope: EditorScope, val put: VersionPut) : UndoEntry {
        val pill = PushedOut(0, PlacedChange.REMADE)
    }

    class SetUsed(val earlier: Card?, before: Layout, private val shown: Layout, val use: CardUse?, val undo: SetUndo) : Layouts(undo.scope, before) {
        override val after: Layout get() = use?.asWritten(shown) ?: shown
    }

    class Unfit(override val scope: EditorScope) : UndoEntry
}

private fun UndoEntry.isWithinReach(ui: EditorUi): Boolean =
    scope == ui.scope || this is UndoEntry.SetUsed && use == null && !ui.roomSwitch && ui.rooms.any { EditorScope.Room(it.id) == scope }

private fun Layout.tileIds(): Set<String> = (row + detail).mapTo(HashSet()) { it.id }

// A device publishes its battery only once a tile names it, so a choice cannot wait for a reading; the desktop app is a laptop only when it has a battery.
private val BatteryKinds = setOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET, DeviceKind.DEVICE_KIND_LAPTOP)

data class OwnReadings(
    val listed: List<Device> = emptyList(),
    val active: Set<DeviceId> = emptySet(),
    val elements: Map<DeviceId, Map<ElementId, Element>> = emptyMap(),
    val currentDevice: DeviceId? = null,
    val batterySources: Set<DeviceId> = elements.filterValues { it[ElementId("battery")]?.battery != null }.keys,
    val accessories: Map<ElementRef, Element?> = emptyMap(),
    val behind: Set<LookLapse> = emptySet(),
) {
    val batteryDevices: List<Device>
        get() = listed.filter { DeviceId(it.device_id) in active && (DeviceId(it.device_id) in batterySources || it.kind in BatteryKinds) }

    val newBatteryDevice: ByteString?
        get() = batteryDevices.map { it.device_id }.let { ids -> ids.firstOrNull { it == currentDevice?.bytes } ?: ids.firstOrNull() }
            ?: currentDevice?.bytes?.takeUnless { current -> listed.any { it.device_id == current && it.kind == DeviceKind.DEVICE_KIND_DESKTOP } }

    fun batteryGone(battery: BatteryTile): List<Device> = battery.devices.distinct()
        .filter { id -> batteryDevices.none { it.device_id == id } }
        .map { id -> listed.firstOrNull { it.device_id == id } ?: Device(device_id = id) }

    fun batteryLastSeen(now: Instant): Map<ByteString, Instant> {
        val tile = Widget(battery = BatteryTile(devices = batteryDevices.map { it.device_id }))
        val rows = resolve(Layout(detail = listOf(tile)), now).detail.firstOrNull()?.batteries.orEmpty()
        return rows.mapNotNull { row -> row.lastSeen?.takeIf { row.offline }?.let { row.device.device.bytes to it } }.toMap()
    }

    fun resolve(layout: Layout, now: Instant): PersonCardView = resolveCard(Card(devices = listed, layout = layout), active, elements, now, behind = behind)
}

private fun ownReadings(scope: EditorScope, model: AppModel, added: Map<ElementId, Element> = emptyMap()): OwnReadings {
    val me = model.me ?: return OwnReadings()
    val batteries = (model.cards.values.mapNotNull { it[me.account]?.elements } + model.roomlessReadings)
        .flatMap { byDevice -> byDevice.filterValues { it[ElementId("battery")]?.battery != null }.keys }.toSet()
    val shown = ownShown(model, (scope as? EditorScope.Room)?.room)
    return OwnReadings(me.content.devices, me.devices.mapTo(HashSet()) { it.id }, shown.elements, me.device, batteries, behind = shown.behind)
        .withAccessories(ownAccessories(model, added))
}

sealed interface EditorEvent {
    class Reverted(val scope: EditorScope, val inEditor: Boolean) : EditorEvent

    class TuneRefused(val error: Throwable) : EditorEvent
}

sealed interface EditorEdit {
    class Tiles internal constructor(val before: Layout, val after: Layout, internal val offer: PushOutOffer? = null) : EditorEdit

    class Place internal constructor(
        internal val addition: Addition,
        internal val variant: TileVariant,
        internal val at: TileDrop,
        internal val made: MadeTile,
        internal val offer: PushOutOffer? = null,
    ) : EditorEdit

    class Version internal constructor(internal val put: VersionPut) : EditorEdit

    data class TileChange(val kind: GridKind, val id: String, val tile: Widget) : EditorEdit

    data class Commands(val commands: List<Command>) : EditorEdit

    data class CommandChange(val command: Command) : EditorEdit

    data class ChessUser(val user: String) : EditorEdit

    data class City(val place: WeatherPlace?) : EditorEdit
}

// scope: whose card is edited; Main is "All rooms". roomSwitch: false while the only room shows the main card and avatar, so the editor stays on Main.
// offered: the room whose card the switch offers beside Main.
// layout: that card's tiles. line: what the line under the switch says.
data class EditorUi(
    val avatar: Avatar? = null,
    val ownAvatar: Boolean = false,
    val scope: EditorScope = EditorScope.Main,
    val rooms: List<EditorRoom> = emptyList(),
    val roomSwitch: Boolean = false,
    val offered: EditorRoom? = null,
    val layout: Layout = Layout(),
    val commands: List<Command> = emptyList(),
    val chessUser: String = "",
    val weatherPlace: WeatherPlace? = null,
    val pushed: Map<String, Value> = emptyMap(),
    val device: ByteString? = null,
    val keys: Set<String> = emptySet(),
    val accountName: String? = null,
    val line: ScopeLine = ScopeLine.Main,
    val unpublished: EditorRoom? = null,
    val accountSets: List<EditorSet> = emptyList(),
    val undo: SetUndo? = null,
    val tilesLeftOut: Boolean = false,
    val problems: List<TileProblem> = emptyList(),
    val refusal: ClientError? = null,
    val placing: List<MadeTile> = emptyList(),
) {
    val roomName: String? get() = (scope as? EditorScope.Room)?.let { s -> rooms.firstOrNull { it.id == s.room }?.name }
}

class EditorState(
    private val agent: Agent,
    private val sources: List<String>,
    start: RoomId?,
    shared: EditorSaves? = null,
    logWarn: LogError = { _, _, _ -> },
    files: MediaFiles? = null,
    private val clock: Clock = Clock.System,
    from: RoomId? = start,
    tile: String? = null,
    accessories: Accessories? = null,
) : UiViewModel() {
    val saves: EditorSaves = (shared ?: own(EditorSaves(agent))).also { it.rebinding = agent.customTiles::rebinding }
    val avatar = own(AvatarEditState(agent))
    val media = files ?: MediaFiles(agent, work)
    internal val lookups = EditorLookups(FlightLookup(agent::flightCallsign, agent::knownAirport), agent)
    val cardTiles =
        CardTiles(agent.customTiles, agent.customCards, agent.tileJournal, clock, {
            ui.scope.askKey()
        }, work, saves::tuneRefused, { saves.dropTile(it, ui.scope) }, saves::tileWritten, logWarn)

    fun editAvatar() {
        val target = ui.scope as? EditorScope.Room ?: return
        endSetUndo()
        avatar.start(target.room)
    }

    // Apart from ui: the starter packs land on Dispatchers.Default at any frame, and a ui write there recomposes the whole editor mid-mount.
    private var fixed by mutableStateOf(emptyList<EditorSet>())
    private var requested by mutableStateOf(start?.let(EditorScope::Room) ?: EditorScope.Main)
    private var offered by mutableStateOf(from)

    internal val opening = EditorOpening(tile)
    private var keys by mutableStateOf(agent.integrations.value.held)
    private var entry by mutableStateOf<UndoEntry?>(null)
    private var lastUse by mutableStateOf<SetUse?>(null)
    private var ownTiles by mutableStateOf(agent.customTiles.view.value.tiles)
    private var answered by mutableStateOf(emptySet<LineApproval>())
    private var asked by mutableStateOf(agent.customTiles.view.value.asks)
    private var keptName = ""

    /** The next shell line to ask the user of this computer about: an agent's waiting one, then those of the set just used. */
    val approval: LineApproval? by derivedStateOf {
        val brought = lastUse?.tilesInAccount.orEmpty()
        val waiting = listOfNotNull(asked?.let { LineApproval(it.tile, it.line, forAgent = true) })
        val ofSet = ownTiles.filter { it.id in brought }
            .flatMap { tile -> (tile.trouble as? TileTrouble.AwaitsApproval)?.lines.orEmpty().map { LineApproval(tile.id, it) } }
        (waiting + ofSet).firstOrNull { it !in answered }
    }
    val ui: EditorUi by derivedStateOf(structuralEqualityPolicy()) { project(saves.model) }

    internal val pill: PushedOut? by derivedStateOf {
        when (val held = entry?.takeIf { it.scope == ui.scope }) {
            is UndoEntry.Tiles -> held.offer.pill.takeIf { held.matters(ui.layout) }
            is UndoEntry.Version -> held.pill.takeIf { ownTiles.stillOn(held.put) }
            is UndoEntry.SetUsed, is UndoEntry.Unfit, null -> null
        }
    }

    internal val undoOffer: UndoOffer
        get() {
            val timed = when (val held = entry) {
                is UndoEntry.Tiles, is UndoEntry.Version, is UndoEntry.Unfit -> held
                is UndoEntry.SetUsed, null -> null
            }
            return UndoOffer(pill, timed, ::undo, ::lapse)
        }

    var own by mutableStateOf(ownReadings(ui.scope, agent.model.value))
        private set

    val sets: List<EditorSet> get() = fixed + ui.accountSets.filter { a -> fixed.none { it.id == a.id } }

    init {
        saves.enter(ui.scope)
        work.launch {
            val added = accessories?.known?.map { it.observedAt(clock.now()) } ?: flowOf(emptyMap())
            combine(snapshotFlow { ui.scope }, agent.model, added, ::ownReadings).distinctUntilChanged().collect { own = it.keepingAccessoriesOf(own) }
        }
        work.launch { keptName = loadString(Res.string.card_kept_name) }
        work.launch {
            val device = agent.model.first { it.me != null }.me!!.device
            fixed = withContext(Dispatchers.Default) { starterSets(Packs, sources).map { EditorSet(it.id, null, it.pack.name, it.layout(device)) } }
        }
        work.launch {
            agent.customTiles.view.collect { view ->
                ownTiles = view.tiles
                asked = view.asks
                if (view.asks == null) answered = answered.filterNotTo(mutableSetOf()) { it.forAgent }
            }
        }
        work.launch {
            agent.integrations.map { it.held }.distinctUntilChanged().collect { keys = it }
        }
        work.launch {
            saves.opening.filterNotNull().collect {
                saves.opening.value = null
                select(it)
            }
        }
        work.launch {
            agent.model.collect {
                saves.see()
                keepScope()
            }
        }
    }

    private fun keepScope() {
        requested = ui.scope
        saves.follow(requested)
        if (entry?.isWithinReach(ui) == false) entry = null
    }

    override fun onClose() {
        cardTiles.flush()
        leave()
    }

    fun leave() {
        entry = null
        saves.leave(ui.scope, inEditor = false)
    }

    fun select(scope: EditorScope) {
        if (scope != ui.scope) saves.leave(ui.scope, inEditor = true)
        saves.enter(scope)
        requested = scope
        if (scope is EditorScope.Room) offered = scope.room
        entry = null
        keepScope()
    }

    fun edit(before: Layout, after: Layout) = edit(before, after, null)

    private fun edit(before: Layout, after: Layout, offer: PushOutOffer?) {
        val full = ui.layout
        val merged = if (before == full) after else full.applying(before, after)
        if (merged == null) return
        saves.edit(ui.scope, merged)
        offerBack(full, offer)
    }

    private fun offerBack(before: Layout, offer: PushOutOffer?) {
        val after = ui.layout
        if (offer != null && after != before) entry = UndoEntry.Tiles(ui.scope, before, after, offer) else endSetUndo()
    }

    private fun endSetUndo() {
        if (entry is UndoEntry.SetUsed) entry = null
    }

    fun submit(change: EditorEdit) {
        when (change) {
            is EditorEdit.Tiles -> edit(change.before, change.after, change.offer)
            is EditorEdit.Place -> place(change)
            is EditorEdit.Version -> entry = UndoEntry.Version(ui.scope, change.put)
            is EditorEdit.TileChange -> {
                val shown = ui.layout.fitted()
                val tiles = shown.widgets(change.kind)
                if (tiles.any { it.id == change.id }) {
                    edit(shown, shown.withWidgets(change.kind, tiles.map { w -> if (w.id == change.id) change.tile.copy(id = w.id) else w }))
                }
            }
            is EditorEdit.Commands -> editSources(change.commands, ui.chessUser)
            is EditorEdit.CommandChange -> editSources(ui.commands.map { if (it.id == change.command.id) change.command else it }, ui.chessUser)
            is EditorEdit.ChessUser -> editSources(ui.commands, change.user)
            is EditorEdit.City -> saves.pickPlace(change.place)
        }
    }

    private fun place(change: EditorEdit.Place) {
        val before = ui.layout
        saves.place(ui.scope, change.addition, change.variant, change.at, change.made) { cardTiles.write(change.made) }
        offerBack(before, change.offer)
    }

    fun editSources(typed: List<Command>, chessUser: String) {
        saves.editSources(typed.filter { it.command.isNotEmpty() }, chessUser)
    }

    fun useMainCard() {
        val target = ui.scope as? EditorScope.Room ?: return
        val earlier = saves.permittedSlot(target)
        val before = saves.permittedLayout(target)
        val roomName = ui.roomName
        saves.replace(target, null)
        entry = earlier?.let { UndoEntry.SetUsed(it, before, saves.layout(target), null, SetUndo(target, null, roomName)) }
    }

    fun applySet(id: String) {
        val chosen = sets.firstOrNull { it.id == id } ?: return
        show(SetToShow.Ready(chosen.layout.withNewIds()), keptName) { chosen }
    }

    /**
     * "Use": puts the user's own set `card` on show in the open scope. A card on show that is in no set is kept among them
     * first, named `keepAs`. False when nothing changed, with the reason in [EditorUi.refusal].
     */
    fun useCard(card: String, keepAs: String): Boolean {
        val name = agent.model.value.me?.content?.saved_cards?.get(card)?.name.orEmpty()
        return show(SetToShow.Saved(card), keepAs) { EditorSet(card, name, null, it) }
    }

    private fun show(set: SetToShow, keepAs: String, shownAs: (planned: Layout) -> EditorSet): Boolean {
        val target = ui.scope
        val earlier = saves.permittedSlot(target)
        val before = saves.permittedLayout(target)
        val roomName = ui.roomName
        val outcome = saves.use(target, set, sets.map { it.layout }, keepAs, clock.now()) ?: return false
        answered = emptySet()
        when (outcome) {
            is SetUse.Changed -> {
                lastUse = outcome
                val undo = SetUndo(target, shownAs(outcome.use.planned), roomName)
                entry = UndoEntry.SetUsed(earlier, before, saves.layout(target), outcome.use, undo)
            }
            is SetUse.AlreadyShown -> {
                if (lastUse?.pending != true) lastUse = outcome
                if ((entry as? UndoEntry.SetUsed)?.after?.showsSameTiles(outcome.layout) == false) entry = null
            }
        }
        return true
    }

    private fun answeredAbout(asked: LineApproval) {
        answered = answered + asked + asked.copy(forAgent = false)
    }

    fun approveLine(asked: LineApproval) {
        answeredAbout(asked)
        work.launch { attempt { agent.customTiles.approveTileLine(asked.tile, asked.line) }.onFailure(saves::tuneRefused) }
    }

    fun leaveLine(asked: LineApproval) {
        answeredAbout(asked)
        if (asked.forAgent) agent.customTiles.leaveTileLine(asked.tile, asked.line)
    }

    fun undo() {
        val held = entry ?: return
        when (held) {
            is UndoEntry.Tiles -> takeBack(held)
            is UndoEntry.Version -> {
                entry = null
                cardTiles.putBack(held.put)
            }
            is UndoEntry.SetUsed -> {
                saves.enter(held.scope)
                requested = held.scope
                val current = saves.layout(held.scope)
                val back = held.over(current)
                val card = saves.cardBack(held.scope, held.earlier, held.before, back)
                entry = UndoEntry.Unfit(held.scope).takeIf { held.leftOut(current, back) }
                if (held.use != null) lastUse = null
                saves.undo(held.scope, card, held.use)
            }
            is UndoEntry.Unfit -> Unit
        }
    }

    private fun takeBack(held: UndoEntry.Tiles) {
        val current = ui.layout
        val back = held.over(current)
        entry = UndoEntry.Unfit(held.scope).takeIf { held.leftOut(current, back) }
        if (back != current.fitted()) saves.edit(held.scope, back)
        held.offer.undone(ui.layout.fitted())
    }

    internal fun lapse(timed: Any) {
        if (entry === timed) entry = null
    }

    private fun changes(used: UndoEntry.SetUsed): Boolean {
        val back = used.over(saves.layout(used.scope))
        return saves.changes(used.scope, saves.cardBack(used.scope, used.earlier, used.before, back), used.use)
    }

    private fun project(model: AppModel): EditorUi {
        val me = model.me ?: return EditorUi(scope = requested, keys = keys, undo = (entry as? UndoEntry.SetUsed)?.undo)
        val rooms = model.rooms.map { EditorRoom(it.id, it.name.value) }
        val joined = model.rooms.filterNot { it.joining }
        val roomSwitch = joined.size > 1 || joined.any { me.content.room_cards.containsKey(it.id.bytes.hex()) || me.content.ownAvatar(it.id).size > 0 }
        val scope = (requested as? EditorScope.Room)?.takeIf { s -> roomSwitch && rooms.any { it.id == s.room } } ?: EditorScope.Main
        val line = when {
            scope !is EditorScope.Room -> ScopeLine.Main
            me.content.room_cards.containsKey(scope.room.bytes.hex()) -> ScopeLine.RoomOwn
            else -> ScopeLine.RoomOnMain
        }
        val account = me.content.packs.filter { it.id !in me.content.packs_hidden }.map { EditorSet(it.id, it.name, null, it.layout ?: Layout()) }
        val shown = EditorUi(
            avatar = (scope as? EditorScope.Room)?.let { avatarOf(me.content.avatarIn(it.room)) },
            ownAvatar = (scope as? EditorScope.Room)?.let { me.content.ownAvatar(it.room).size > 0 } == true,
            scope = scope,
            rooms = rooms,
            roomSwitch = roomSwitch,
            offered = rooms.firstOrNull { it.id == offered },
            layout = saves.layout(scope),
            problems = saves.problems(scope),
            refusal = saves.refusal(scope),
            placing = saves.placing(scope),
            commands = saves.commands,
            pushed = model.pushed,
            device = me.device.bytes,
            chessUser = saves.chessUser,
            weatherPlace = saves.weatherPlace,
            accountName = me.content.main_card?.name?.takeIf { it.isNotEmpty() },
            line = line,
            unpublished = rooms.firstOrNull { it.id in model.unpublished && me.content.showsCardOf(scope, it.id) },
            accountSets = account,
            keys = keys,
            tilesLeftOut = entry is UndoEntry.Unfit,
        )
        return shown.copy(undo = (entry as? UndoEntry.SetUsed)?.takeIf { it.isWithinReach(shown) && changes(it) }?.undo)
    }
}

internal fun Layout.applying(before: Layout, after: Layout): Layout? {
    val row = row.applying(before.row, after.row, GridKind.ROW) ?: return null
    val detail = detail.applying(before.detail, after.detail, GridKind.DETAIL) ?: return null
    return copy(row = row, detail = detail)
}

private fun List<Widget>.applying(before: List<Widget>, after: List<Widget>, kind: GridKind): List<Widget>? {
    val added = after.toMutableList()
    val removed = before.filterNot { added.remove(it) }
    val at = mutableListOf<Int>()
    for (tile in removed) {
        at += indices.firstOrNull { it !in at && this[it] == tile } ?: return null
    }
    val replaced = at.zip(added).toMap()
    val dropped = at.drop(added.size).toSet()
    val merged = mapIndexedNotNull { i, w -> if (i in dropped) null else replaced[i] ?: w } + added.drop(at.size)
    val expected = fittedInto(kind).toMutableList().also { visible -> removed.forEach(visible::remove) } + added
    val shown = merged.fittedInto(kind).toMutableList()
    return merged.takeIf { expected.all(shown::remove) }
}

internal fun Layout.widgets(kind: GridKind): List<Widget> = when (kind) {
    GridKind.ROW -> row
    GridKind.DETAIL -> detail
}

internal fun Layout.placeOf(tile: String): Pair<GridKind, Place>? = gridOf(tile)?.let { kind -> kind to widgets(kind).first { it.id == tile }.gridPlace }

internal fun Layout.gridOf(tile: String): GridKind? = GridKind.entries.firstOrNull { kind -> widgets(kind).any { it.id == tile } }

internal fun Layout.withWidgets(kind: GridKind, widgets: List<Widget>): Layout = when (kind) {
    GridKind.ROW -> copy(row = widgets)
    GridKind.DETAIL -> copy(detail = widgets)
}

internal fun Layout.fitted(): Layout = copy(row = row.fittedInto(GridKind.ROW), detail = detail.fittedInto(GridKind.DETAIL))

internal fun AccountContent.layoutOf(scope: EditorScope): Layout = when (scope) {
    EditorScope.Main -> main_card?.layout
    is EditorScope.Room -> cardFor(this, scope.room).layout?.onCard()
} ?: Layout()

internal fun AccountContent.slot(scope: EditorScope): Card? = when (scope) {
    EditorScope.Main -> main_card
    is EditorScope.Room -> room_cards[scope.room.bytes.hex()]
}

// What a scope without a card of its own starts from. A room's card carries no name, so it shows the main card's.
internal fun AccountContent.inherited(scope: EditorScope): Card {
    val main = main_card ?: Card()
    return if (scope is EditorScope.Room) main.copy(name = "") else main
}

private fun AccountContent.showsCardOf(scope: EditorScope, room: RoomId): Boolean = when (scope) {
    EditorScope.Main -> room.bytes.hex() !in room_cards
    is EditorScope.Room -> scope.room == room
}

internal fun AccountContent.withSlot(scope: EditorScope, card: Card?): AccountContent = when (scope) {
    EditorScope.Main -> copy(main_card = card)
    is EditorScope.Room -> {
        val key = scope.room.bytes.hex()
        copy(room_cards = if (card == null) room_cards - key else room_cards + (key to card))
    }
}

internal fun AccountContent.withLayout(scope: EditorScope, layout: Layout): AccountContent = when (scope) {
    EditorScope.Main -> copy(main_card = (main_card ?: Card()).copy(layout = layout))
    is EditorScope.Room -> {
        val base = slot(scope) ?: inherited(scope)
        copy(room_cards = room_cards + (scope.room.bytes.hex() to base.copy(layout = layout)))
    }
}
