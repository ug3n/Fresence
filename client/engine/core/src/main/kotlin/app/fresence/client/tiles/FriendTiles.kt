package app.fresence.client.tiles

import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.touchesKey
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.tiles.drawings.FriendDrawing
import app.fresence.client.tiles.drawings.FriendDrawings
import app.fresence.client.tiles.drawings.LONGEST_SLEEP
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.boundSection
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.size
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.waitingTouches
import app.fresence.model.toWire
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneSizes
import fresence.content.v1.TileArt
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toJavaDuration

/** What became of a friend's touch. */
internal sealed interface FriendTouch {
    data class Taken(val n: Long) : FriendTouch

    data object NotForFriends : FriendTouch

    /** No more touches fit until the owner folds those that wait. */
    data object WaitsForOwner : FriendTouch
}

/** A member's tile as drawn for this viewer; [drawn] is absent while it is run here. */
internal data class FriendPicture(val scenes: Map<TileSize, Scene>, val drawn: Published? = null)

/** The owner's drawing a picture came from: it is current until [until], and their card reads it from [devices]. */
internal data class Published(val devices: Set<DeviceId>, val since: Instant, val until: Instant)

/**
 * The sections with each picture in place of the owner's scene of its size, where the section still fits with it. A tile `me`
 * draws here keeps its own scene.
 */
internal fun RoomElements.withPictures(pictures: Map<FriendTile, FriendPicture>, me: AccountId? = null): RoomElements {
    if (pictures.isEmpty()) return this
    val merged = toMutableMap()
    for ((tile, picture) in pictures) {
        val devices = merged[tile.room]?.get(tile.owner).orEmpty()
        val id = ElementId(TILE_PREFIX + tile.tile)
        if (tile.owner == me && devices.values.any { it[id]?.scene != null }) continue
        val drawn = devices.mapValues { (_, section) -> section.withPicture(id, picture) }
        // On all of the owner's devices or on none, so that the tile does not depend on which of them is shown.
        if (picture.scenes.isNotEmpty() && devices.any { (device, section) -> !drawn.getValue(device).holdsAsManyAs(section) }) continue
        val made = picture.drawn?.devices.orEmpty()
            .filter { devices[it]?.get(id)?.scene == null }
            .associateWith { drawn[it].orEmpty() + (id to picture.element(id)) }
        if (drawn.isEmpty() && made.isEmpty()) continue
        merged[tile.room] = merged[tile.room].orEmpty() + (tile.owner to drawn + made)
    }
    return merged
}

private fun Map<ElementId, Element>.withPicture(id: ElementId, picture: FriendPicture): Map<ElementId, Element> {
    val element = this[id] ?: return this
    val sizes = element.scene ?: return this
    // No size at all: a drawing this version cannot read, so the card names the tile and draws nothing of it.
    val drawings = if (picture.scenes.isEmpty()) {
        emptyList()
    } else {
        sizes.drawings.map { drawing -> picture.scenes[drawing.size]?.let { drawing.copy(scene = it) } ?: drawing }
    }
    return this + (id to element.copy(scene = sizes.copy(drawings = drawings)).aged(picture.drawn))
}

// The age of the drawing, so that one past its end gets the mark of old data.
private fun Element.aged(drawn: Published?): Element = if (drawn == null) {
    this
} else {
    copy(observed_at = drawn.since.toWire(), valid_for = (drawn.until - drawn.since).coerceAtLeast(Duration.ZERO).toJavaDuration())
}

private fun FriendPicture.element(id: ElementId): Element {
    val drawings = scenes.entries.sortedWith(compareBy({ it.key.cols }, { it.key.rows })).map { (size, scene) ->
        SceneDrawing(tile = id.value.removePrefix(TILE_PREFIX), scene = scene, observed_at = drawn?.since?.toWire(), cols = size.cols, rows = size.rows)
    }
    return Element(id = id.value, scene = SceneSizes(drawings)).aged(drawn)
}

// The bound keeps drawings in order until the section is full, so fewer of them means something in it does not fit.
private fun Map<ElementId, Element>.holdsAsManyAs(sent: Map<ElementId, Element>): Boolean =
    boundSection(this).drawingCount() >= boundSection(sent).drawingCount()

private fun Map<ElementId, Element>.drawingCount(): Int = values.sumOf { it.scene?.drawings.orEmpty().size }

private data class ViewVersion(val owner: AccountId, val tile: String, val rev: Long)

/** What the owner sent: the drawings of their device that rendered last, each naming the state it shows. */
private data class Sent(val scenes: Map<TileSize, Scene>, val states: Map<TileSize, Long>) {
    fun drewFrom(state: Long): Boolean = scenes.keys.all { states[it] == state }

    // A size the owner did not write again is one the new state did not change, so its scene is equal by itself. No sent
    // scene holds a canvas, so while a touch or an undo is `unsettled` an equal one does not show what was drawn there.
    fun shows(picture: Picture, unsettled: Boolean): Boolean = scenes.all { (size, scene) ->
        picture.state != null && states[size] == picture.state || scene == picture.scenes[size] && !(unsettled && size in picture.canvases)
    }
}

/** [state] is null for a program with share(), which draws also from what the state does not name. */
private class Picture(val scenes: Map<TileSize, Scene>, val state: Long?, val canvases: Map<TileSize, TileArt>)

/** What the room shared and the owner had sent when a program with share() last drew a waiting touch. */
private data class Before(val shared: Map<String, *>?, val sent: Sent) {
    // After a fold only a new drawing of the owner tells that it has the record; after an undo `shared` is as it was.
    fun takenIn(seen: Seen, now: Sent): Boolean = seen.waiting.isEmpty() && (seen.snapshot.shared == shared || now != sent)
}

/** What this device holds of a tile it can run. */
private class Seen(val held: HeldTile, val view: TileView, val snapshot: TileSnapshot) {
    val waiting: List<OrderedTouch> = waitingTouches(snapshot, held.touches).run

    fun runs(): Boolean = view.runtime == TILE_RUNTIME && snapshot.rev == view.rev
}

/** Everything a picture is drawn from; the same mark is not drawn twice. */
private data class Mark(val view: TileView, val snapshot: TileSnapshot, val touches: List<Any?>, val people: Map<String, String>, val sizes: Set<TileSize>)

private sealed interface Painting {
    class Done(val picture: Picture) : Painting

    data object OwnerShowsIt : Painting

    data object Failed : Painting

    data object OutOfTime : Painting
}

/** What this device does with one tile of a member; the loop's own. */
private class Local {
    var engine: TileEngine? = null
    var rev = 0L
    var tried: Mark? = null
    var loaded: Long? = null
    var picture: Picture? = null
    var before: Before? = null

    fun close() {
        engine?.close()
        engine = null
    }
}

// The tiles of other members: runs their views over what a room holds while this device is ahead of the owner's drawing,
// and shows that picture in its place until the drawing says the same.
internal class FriendTiles(
    private val env: CoreEnv,
    private val rooms: TileRooms,
    private val elements: StateFlow<RoomElements>,
    private val atHand: StateFlow<Boolean>,
    private val now: () -> Instant,
    private val engineOf: (tile: String, code: String) -> TileEngine,
    private val monotonic: () -> Duration = env.clock::monotonic,
) {
    private val shown = MutableStateFlow<Map<FriendTile, FriendPicture>>(emptyMap())

    /** The tiles drawn here, each in place of the owner's scenes. */
    val pictures: StateFlow<Map<FriendTile, FriendPicture>> = shown.asStateFlow()

    private val drawings = MutableStateFlow<Map<CanvasSlot, TileArt>>(emptyMap())

    /** The sizes among [pictures] that hold a canvas. */
    val canvases: StateFlow<Map<CanvasSlot, TileArt>> = drawings.asStateFlow()

    // How many hold each tile open.
    private val opened = MutableStateFlow<Map<FriendTile, Int>>(emptyMap())

    // A view that does not load stays in it as null.
    private val declared = MutableStateFlow<Map<ViewVersion, TileDeclaration?>>(emptyMap())
    private val locals = mutableMapOf<FriendTile, Local>()
    private val published = FriendDrawings()
    private var byOwner = mapOf<FriendTile, FriendDrawing>()

    // The tiles a touch was taken back of, each with the owner's drawings of that moment.
    private val undone = MutableStateFlow<Map<FriendTile, Sent>>(emptyMap())
    private val time = EngineTime(monotonic)
    private val due = MutableStateFlow<Duration?>(null)
    private val again = MutableStateFlow(0)

    private val queue = TouchQueue<FriendTile>(env.clock::monotonic, rooms) { tile, touches -> send(tile, touches) }

    private val changed: Flow<Unit> =
        merge(rooms.changes, elements.map { }, atHand.map { }, opened.map { }, queue.changes, again.map { }).onStart { emit(Unit) }

    /** Holds the tile open until cancelled; it stays open while anyone holds it. */
    suspend fun keepOpen(tile: FriendTile): Nothing {
        opened.update { it + (tile to (it[tile] ?: 0) + 1) }
        try {
            awaitCancellation()
        } finally {
            opened.update { all ->
                val others = all.getValue(tile) - 1
                if (others == 0) all - tile else all + (tile to others)
            }
        }
    }

    /** Null when nothing was done: nothing may leave the device, the value does not fit or the view cannot be run. */
    suspend fun touch(tile: FriendTile, act: String, value: JsonPrimitive?): FriendTouch? {
        val number = value?.takeUnless { it.isString }?.doubleOrNull
        val text = value?.takeIf { number == null }?.content
        if (rooms.silent() || !valueFits(number, text)) return null
        val seen = see(tile)?.takeIf { it.runs() } ?: return null
        val declared = declarationOf(tile, seen.view) ?: return null
        return if (declared.acts[act]?.friends == true) queued(tile, act, number, text) else FriendTouch.NotForFriends
    }

    /** Takes back this device's touch `n` and those after it, unless a state already covers them. */
    fun undo(tile: FriendTile, n: Long) {
        val drawn = rooms.account()?.let { sentNow(it)[tile] }
        queue.update(tile) { unwritten ->
            val left = rooms.held(tile.room, tile.tile, unwritten, tile.owner)?.withdrawnFrom(n)
            if (left != null && drawn != null) undone.update { it + (tile to drawn) }
            left
        }
    }

    /** Writes the touches still waiting for their turn. */
    suspend fun flush() = queue.flush()

    suspend fun run() {
        try {
            coroutineScope {
                launch { queue.run() }
                launch {
                    due.collectLatest { at ->
                        if (at == null) return@collectLatest
                        delay(at - monotonic())
                        again.update { it + 1 }
                    }
                }
                changed.conflate().collect { pass() }
            }
        } finally {
            locals.values.forEach { it.close() }
            locals.clear()
        }
    }

    private suspend fun pass() {
        val me = rooms.account() ?: return
        val before = byOwner
        val reading = published.of(rooms.cardTiles(), rooms::drawings, now())
        byOwner = reading.drawings
        val sent = sentNow(me)
        for (tile in before.keys + byOwner.keys) if (before[tile] !== byOwner[tile]) publish(tile, locals[tile]?.picture)
        for (tile in locals.keys - sent.keys) forget(tile)
        val lists = HashMap<RoomId, Set<String>>()
        val waits = sent
            .filterKeys { inUseHere(it) || touchesKey(it.owner, it.tile) in lists.getOrPut(it.room) { rooms.touchesKeys(it.room) } }
            .mapNotNull { (tile, drawings) -> look(tile, drawings) }
        val comeback = reading.changesAt?.let { minOf(it - now(), LONGEST_SLEEP) }
        due.value = (waits + listOfNotNull(comeback)).minOrNull()?.let { monotonic() + it }
    }

    private fun inUseHere(tile: FriendTile): Boolean = tile in opened.value || tile in locals || tile in undone.value || queue[tile] != null

    /** How long the tile waits for engine time; null when it does not. */
    private suspend fun look(tile: FriendTile, sent: Sent): Duration? {
        val seen = see(tile)
        if (seen == null) {
            forget(tile)
            return null
        }
        val open = tile in opened.value
        if (!open && seen.waiting.isEmpty() && tile !in locals) return null
        val local = locals.getOrPut(tile) { Local() }
        expireUndo(tile, sent)
        if (local.before?.takenIn(seen, sent) == true) {
            ownerShows(tile, local)
        } else if (local.picture?.let { sent.shows(it, unsettled(tile, seen)) } == true) {
            local.picture = null
        }
        val wait = when {
            !atHand.value || !seen.runs() -> null
            ahead(tile, local, seen) -> redraw(tile, local, seen, sent)
            open -> load(tile, local, seen)
            else -> null
        }
        publish(tile, local.picture)
        if (!open && !ahead(tile, local, seen)) forget(tile)
        return wait
    }

    // Only then can what this device shows differ from the owner's drawing.
    private fun ahead(tile: FriendTile, local: Local, seen: Seen): Boolean = unsettled(tile, seen) || local.picture != null

    private fun unsettled(tile: FriendTile, seen: Seen): Boolean = seen.waiting.isNotEmpty() || tile in undone.value

    private fun expireUndo(tile: FriendTile, sent: Sent) = undone.update { if (it[tile] == sent) it else it - tile }

    private fun see(tile: FriendTile): Seen? {
        val held = rooms.held(tile.room, tile.tile, queue[tile], tile.owner) ?: return null
        return Seen(held, held.view ?: return null, held.snapshot ?: return null)
    }

    private fun queued(tile: FriendTile, act: String, number: Double?, text: String?): FriendTouch? {
        while (true) {
            val before = queue[tile]
            val held = rooms.held(tile.room, tile.tile, before, tile.owner)?.takeIf { it.snapshot != null } ?: return null
            val next = held.touched(act, now(), number, text) ?: return FriendTouch.WaitsForOwner
            if (queue.replace(tile, before, next)) return FriendTouch.Taken(next.touches.last().n)
        }
    }

    private suspend fun declarationOf(tile: FriendTile, view: TileView): TileDeclaration? {
        val version = ViewVersion(tile.owner, tile.tile, view.rev)
        val known = declared.value
        if (version in known) return known[version]
        return engineOf(tile.tile, view.code).use { time.spend(tile.owner, it) { _ -> declaration(version, it) } }
    }

    private fun markOf(tile: FriendTile, seen: Seen, sent: Sent) = Mark(
        view = seen.view,
        snapshot = seen.snapshot,
        touches = seen.held.touches.map { Triple(it.device, it.place, it.touches) },
        people = rooms.people(tile.room, tile.owner),
        sizes = sent.scenes.keys,
    )

    private suspend fun redraw(tile: FriendTile, local: Local, seen: Seen, sent: Sent): Duration? {
        val mark = markOf(tile, seen, sent)
        if (mark == local.tried) return null
        // With nothing waiting the state here is the snapshot's, which needs no engine to be named.
        val settled = seen.waiting.isEmpty() && local.before == null
        if (settled && sent.drewFrom(TileState(keys = seen.snapshot.state, acted_at = seen.snapshot.acted_at).stateHash())) {
            ownerShows(tile, local)
        } else {
            val wait = time.wait(tile.owner)
            if (wait > Duration.ZERO) return wait
            when (val drawn = draw(tile, local, seen, sent)) {
                Painting.OutOfTime -> return time.wait(tile.owner)
                Painting.Failed -> Unit
                Painting.OwnerShowsIt -> ownerShows(tile, local)
                is Painting.Done -> {
                    if (drawn.picture.state == null && seen.waiting.isNotEmpty() && local.before == null) {
                        local.before = Before(seen.snapshot.shared, sent)
                    }
                    local.picture = drawn.picture.takeUnless { sent.shows(it, unsettled(tile, seen)) }
                }
            }
        }
        local.tried = mark
        return null
    }

    private fun ownerShows(tile: FriendTile, local: Local) {
        local.picture = null
        local.before = null
        undone.update { it - tile }
    }

    // An open tile loads its engine ahead of the first touch, once per view.
    private suspend fun load(tile: FriendTile, local: Local, seen: Seen): Duration? {
        if (local.loaded == seen.view.rev) return null
        val wait = time.wait(tile.owner)
        if (wait > Duration.ZERO) return wait
        catchNonCancel({ e -> failed(tile, e) }) {
            val engine = engine(tile, local, seen.view)
            time.spend(tile.owner, engine) { describe(ViewVersion(tile.owner, tile.tile, seen.view.rev), engine) }
        }
        local.loaded = seen.view.rev
        return null
    }

    private suspend fun draw(tile: FriendTile, local: Local, seen: Seen, sent: Sent): Painting {
        var drawn: Painting = Painting.Failed
        catchNonCancel({ e -> failed(tile, e) }) {
            val engine = engine(tile, local, seen.view)
            drawn = time.spend(tile.owner, engine) { left -> picture(engine, tile, seen, sent, left) }
        }
        return drawn
    }

    private fun failed(tile: FriendTile, cause: Throwable) =
        env.log.warn("friend_tile_failed", "tile" to tile.tile, "room_id" to tile.room.bytes.hex(), cause = cause)

    private suspend fun picture(engine: TileEngine, tile: FriendTile, seen: Seen, sent: Sent, left: () -> Boolean): Painting {
        val declared = declaration(ViewVersion(tile.owner, tile.tile, seen.view.rev), engine) ?: return Painting.Failed
        // Without it the program would draw its sample.
        if (declared.shares && seen.snapshot.shared == null) return Painting.OwnerShowsIt
        var late = false
        val state = seen.held.shown { state, touches, owner, zone ->
            val after = engine.replay(state, touches, owner, zone) { left().also { late = !it } }
            (after as? TileResult.Ok)?.value?.takeUnless { late }
        }
        if (late) return Painting.OutOfTime
        if (state == null) return Painting.Failed
        val hash = state.stateHash()
        if (!declared.shares && sent.drewFrom(hash)) return Painting.OwnerShowsIt
        val people = rooms.people(tile.room, tile.owner)
        val waiting = if (declared.shares) waitingAdds(engine, declared, tile, seen, people, left) ?: return Painting.OutOfTime else null
        val arts = sent.scenes.keys.associateWith { size ->
            (engine.draw(input(size, seen, state, people, waiting)) as? TileResult.Ok)?.value ?: return Painting.Failed
        }
        val shown = arts.mapValues { it.value.forFriends() }
        val named = hash.takeUnless { declared.shares }
        return Painting.Done(Picture(shown.mapValues { it.value.published() }, named, shown.filterValues { it.keepsBack() }))
    }

    /** What the touches waiting here will be as records; null out of time. */
    private suspend fun waitingAdds(
        engine: TileEngine,
        declared: TileDeclaration,
        tile: FriendTile,
        seen: Seen,
        people: Map<String, String>,
        left: () -> Boolean,
    ): JsonArray? {
        val adds = AddsOfFriends(engine, declared, seen.snapshot, people)
        for (added in seen.waiting.filter { it.author != seen.held.owner.bytes }) {
            if (!left()) return null
            when (val made = adds.fields(added)) {
                is TileResult.Ok -> made.value?.let { adds.hold(tile.room, added, it) }
                is TileResult.Failed -> if (made.problem == TileProblem.Timeout) return null
            }
        }
        return adds.waiting()
    }

    private fun input(size: TileSize, seen: Seen, state: TileState, people: Map<String, String>, waiting: JsonArray?) = TileInput(
        cols = size.cols,
        rows = size.rows,
        now = now().toEpochMilliseconds(),
        data = seen.snapshot.data_?.toJson().takeIf { waiting == null },
        shared = seen.snapshot.shared?.toJson().takeIf { waiting != null },
        waiting = waiting,
        knobs = seen.view.knobs.toJson(),
        zoneMinutes = seen.snapshot.zone_minutes,
        living = seen.view.living,
        tone = seen.view.tone,
        remembered = state,
        people = people,
    )

    private fun engine(tile: FriendTile, local: Local, view: TileView): TileEngine {
        local.engine?.takeIf { local.rev == view.rev }?.let { return it }
        local.close()
        return engineOf(tile.tile, view.code).also {
            local.engine = it
            local.rev = view.rev
        }
    }

    private suspend fun declaration(program: ViewVersion, engine: TileEngine): TileDeclaration? {
        val known = declared.value
        return if (program in known) known[program] else describe(program, engine)
    }

    private suspend fun describe(program: ViewVersion, engine: TileEngine): TileDeclaration? {
        val told = engine.describe(now().toEpochMilliseconds())
        val declaration = (told as? TileResult.Ok)?.value
        // A run out of time says nothing about the view, only that this device was slow.
        if (told != TileResult.Failed(TileProblem.Timeout)) declared.update { it + (program to declaration) }
        return declaration
    }

    private fun publish(tile: FriendTile, picture: Picture?) {
        // What runs here is ahead of the owner's drawing, and that drawing is ahead of the owner's scenes.
        val drawn = if (picture != null) {
            FriendPicture(picture.scenes)
        } else {
            byOwner[tile]?.let { FriendPicture(it.scenes, Published(it.devices.mapTo(HashSet(), ::DeviceId), it.since, it.until)) }
        }
        val canvases = picture?.canvases ?: byOwner[tile]?.canvases
        val slots = canvases.orEmpty().map { (size, art) -> CanvasSlot(tile.tile, size, tile.room, tile.owner) to art }
        drawings.update { all -> all.filterKeys { it.tile != tile.tile || it.room != tile.room || it.owner != tile.owner } + slots }
        shown.update { if (drawn == null) it - tile else it + (tile to drawn) }
    }

    private fun forget(tile: FriendTile) {
        locals.remove(tile)?.close()
        undone.update { it - tile }
        publish(tile, null)
    }

    private suspend fun send(tile: FriendTile, touches: TileTouches) {
        catchNonCancel({ e -> env.log.warn("friend_touch_failed", "tile" to tile.tile, "room_id" to tile.room.bytes.hex(), cause = e) }) {
            rooms.write(tile.room, Content(tile_touches = touches))
        }
    }

    // A drawing with no scene of the owner under it stands for that scene, with no state to name.
    private fun sentNow(me: AccountId): Map<FriendTile, Sent> =
        byOwner.filterValues { it.scenes.isNotEmpty() }.mapValues { Sent(it.value.scenes, emptyMap()) } + sentBy(elements.value, me)

    private fun sentBy(elements: RoomElements, me: AccountId): Map<FriendTile, Sent> = buildMap {
        for ((room, members) in elements) {
            for ((owner, devices) in members) {
                if (owner == me) continue
                val tiles = devices.values.flatMap { it.values }.filter { it.id.startsWith(TILE_PREFIX) && it.scene != null }.groupBy { it.id }
                for ((id, copies) in tiles) put(FriendTile(room, owner, id.removePrefix(TILE_PREFIX)), sentOf(copies.maxBy { it.renderedAt() }))
            }
        }
    }

    private fun sentOf(element: Element): Sent {
        val drawings = element.scene?.drawings.orEmpty().filter { it.scene != null }.associateBy { TileSize(it.cols, it.rows) }
        return Sent(drawings.mapValues { checkNotNull(it.value.scene) }, drawings.mapValues { it.value.state })
    }

    private fun Element.renderedAt(): Long = observed_at?.toEpochMilli() ?: 0L
}
