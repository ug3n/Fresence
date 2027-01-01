package app.fresence.client.delivery.publish

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Elements
import app.fresence.client.collect.PUSHED_PREFIX
import app.fresence.client.collect.Placement
import app.fresence.client.collect.Readings
import app.fresence.client.collect.isMedia
import app.fresence.client.collect.isPublic
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.OwnLogs
import app.fresence.client.delivery.RefusedWrites
import app.fresence.client.delivery.Republish
import app.fresence.client.delivery.StuckRows
import app.fresence.client.delivery.TurnedDown
import app.fresence.client.delivery.applyWithdrawals
import app.fresence.client.delivery.catchUp
import app.fresence.client.delivery.hasPostNotRefused
import app.fresence.client.delivery.holdingBack
import app.fresence.client.delivery.notQueuedOver
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.queuedSections
import app.fresence.client.delivery.roomsHaving
import app.fresence.client.delivery.roomsOfPosts
import app.fresence.client.delivery.sceneKey
import app.fresence.client.delivery.sectionRows
import app.fresence.client.delivery.sectionsOfDevice
import app.fresence.client.delivery.sectionsOfOtherDevices
import app.fresence.client.delivery.tileStateKey
import app.fresence.client.delivery.unreadPosts
import app.fresence.client.delivery.withPostsRefused
import app.fresence.client.delivery.withdrawalsLast
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.lists
import app.fresence.client.pushed.PushedValues
import app.fresence.client.pushed.expiresAfter
import app.fresence.client.refresh.REFRESHED_PREFIX
import app.fresence.client.refresh.RefreshOutbox
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rpc.IN_DOUBT_REASONS
import app.fresence.client.rpc.LimitPasses
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.rpc.limitKind
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.DEFAULT_PUBLISH_GAP
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.launchOwned
import app.fresence.client.runtime.pause
import app.fresence.client.store.Stores
import app.fresence.client.store.refusalOf
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.audience
import app.fresence.model.cardFor
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.model.scene.size
import app.fresence.model.storedTile
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.HideSettings
import fresence.content.v1.LookRows
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SectionContent
import fresence.local.v1.Config
import fresence.local.v1.Outbox
import fresence.local.v1.PendingUpload
import fresence.local.v1.WantedMedia
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val CLOSE_WAIT = 2.seconds
private val DEFAULT_COLLECT = 60.seconds
private val ABSENT_COLLECT = 5.minutes
private val NEEDS_SCREEN = setOf("app", "game")
private val KEPT_WHILE_AWAY = setOf("time_zone")
private val QUOTA_PAUSE = 1.minutes
private const val MAX_SECTION_BYTES = 64 * 1024
private val SECTION_TOO_LARGE = refusalOf(ClientError.Limit("message_too_large", null))

// Publishes this device's elements as its section of each room and its tile scenes as objects of their own: stamps readings on server time, decides which rooms'
// sections changed and writes each as one application message, at most one pass a second. What the log holds of this
// device's own sections is the record of what was published. Nothing from a collector is published before the account
// data was read after start, and nothing while incognito is on, nor, to a room the account holds by its own incognito
// record, sensors or the day. Sections, the own card and the privacy rules follow the shown account content.
class Publisher internal constructor(
    private val env: CoreEnv,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val logs: OwnLogs,
    private val shown: StateFlow<IdentityState>,
    private val rooms: StateFlow<RoomsState>,
    stores: Stores,
    private val serverClock: ServerClock,
    signals: PublishSignals,
    private val collector: Collector?,
    private val pushed: PushedValues,
    private val backoffRandom: Random = Random.Default,
    private val seams: PublishSeams = PublishSeams.None,
) : RefreshOutbox {
    private val identity: StateFlow<IdentityState> = shown
    private val outbox = stores.outbox
    private val config = stores.config.state
    private val roomsLoaded = signals.roomsLoaded
    private val synced = signals.synced
    private val privacy = signals.privacy
    private val present = signals.present
    private val starterCard = signals.starterCard
    private val ownCardBack = signals.ownCardBack
    private val reconnect = signals.reconnect
    private val tileReads = signals.tileReads
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val latest = MutableStateFlow(Collected.None)
    private val firstCollect = FirstCollect(env.log, expected = collector != null)
    private val publics = MutableStateFlow<Map<String, Element>>(emptyMap())
    private val observed = MutableStateFlow<Set<String>>(emptySet())
    private val sectionResends = Republish()
    private val sceneResends = Republish()
    private val refused = RefusedWrites<Pair<RoomId, String>>(env.pace, backoffRandom)
    private val media = outbox.state.map { recoverMedia() }.distinctUntilChanged()
        .stateIn(env.scope, SharingStarted.Eagerly, recoverMedia())
    private val refreshed = MutableStateFlow<Map<String, Pair<Element, Set<RoomId>>>>(emptyMap())
    private val scenes = MutableStateFlow<Map<SceneOf, Map<TileSize, Drawn>>>(emptyMap())
    private val settledAt = MutableStateFlow<Map<SceneOf, Duration>>(emptyMap())
    private val sceneBudget = SceneBudget()
    private val sceneHeldUntil = MutableStateFlow<Duration?>(null)
    private val leftOut = MutableStateFlow<Set<RoomId>>(emptySet())
    private val passes = MutableStateFlow(0)
    private val sectionsTurnedDown = TurnedDown()
    private val tries: FirstTries = FirstTries { synced.value && Unit !in queue.pausedKeys.value }
    private val restoredRooms = mutableSetOf<RoomId>()
    private val restored = MutableStateFlow(false)
    private var earliest = Instant.DISTANT_PAST
    private val unreadPosts = UnreadPosts(QUOTA_PAUSE, backoffRandom)
    private val doubtfulPosts = DoubtfulPosts(env, logs, reconnect, ::takeBackWithdrawn)
    private val refusedUnder = MutableStateFlow<Any?>(null)
    private val queue = OutboxLoop(
        name = "publish",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = 1.seconds,
        cap = QUOTA_PAUSE,
        random = backoffRandom,
        key = { if (it.ofUnreadPosts) UnreadPostsKey else Unit },
        next = { tries.forgetIfFails(::nextPass) },
        send = ::sendPass,
        classify = ::failed,
    )

    val posted: StateFlow<Map<String, Pair<Element, Set<RoomId>>>> get() = media

    val unpublished: StateFlow<Set<RoomId>> get() = leftOut

    internal val turnedDown: StateFlow<Set<RoomId>> get() = sectionsTurnedDown.rooms

    internal val stuck = StuckRows(merge(passes, writer.gate.changes), ::stuckIn)

    internal val firstTries: StateFlow<Set<String>> get() = tries.posts

    internal val pausedKeys: StateFlow<Map<Any, Any>> get() = queue.pausedKeys

    override val held: StateFlow<Set<String>> = refreshed.map { it.keys }.stateIn(env.scope, SharingStarted.Eagerly, refreshed.value.keys)

    val own: StateFlow<Map<RoomId, Map<ElementId, Element>>> = merge(
        latest.map { }, publics.map { }, media.map { }, refreshed.map { }, pushed.released.map { }, scenes.map { },
        shown.map { }, rooms.map { }, config.map { }, privacy.map { },
        outbox.state.map { it.media_ops }.distinctUntilChanged().map { },
    ).map { ownCardNow() }.distinctUntilChanged().stateIn(env.scope, SharingStarted.Eagerly, ownCardNow())

    internal val wanted = merge(identity.map { }, shown.map { }, rooms.map { }, config.map { }, starterCard.map { }, tileReads.map { })
        .map { wantedNow() }.distinctUntilChanged().stateIn(env.scope, SharingStarted.Eagerly, wantedNow())

    // This device's readings while the account is in no room, so the own card has values before any room exists. They stay
    // until a room sends the own card back, so the first room made or joined does not empty the card meanwhile.
    val roomless: StateFlow<Map<ElementId, Element>> = merge(
        latest.map { },
        publics.map { },
        shown.map { },
        rooms.map { },
        config.map { },
        privacy.map { },
        starterCard.map { },
        ownCardBack.map { },
        pushed.released.map { },
        scenes.map { },
    ).map { roomlessNow() }.distinctUntilChanged().stateIn(env.scope, SharingStarted.Eagerly, roomlessNow())

    internal fun start() {
        writer.gate.sendAgainOnlyIf(::stillShown)
        launch { queue.run() }
        launch { doubtfulPosts.run() }
        launch { tries.forgetOnPause(queue.pausedKeys) }
        launch { watchTriggers() }
        launch { media.collect { queue.wake() } }
        launch { pushed.run(queue::wake) }
        launch { releaseHeldScenes() }
        launch { refused.wakeWhenDue(queue::wake) }
        launch {
            store.changed.conflate().collect {
                if (takeBackWithdrawn().isNotEmpty()) doubtfulPosts.check()
                if (scenes.value.isNotEmpty()) queue.wake()
            }
        }
        if (collector != null) launch { collectLoop(collector) }
    }

    private suspend fun takeBackWithdrawn() = outbox.applyWithdrawals(store, identity.value as? IdentityState.Ready, rooms.value.rooms.keys)

    suspend fun close() {
        jobs.cancel()
        withTimeoutOrNull(CLOSE_WAIT) { jobs.join() }
    }

    suspend fun submit(readings: Readings) {
        val view = viewNow()
        submit(readings, shareableUnder(view, synced.value), CollectRequest(config.value, view.shownHide, present = true, wantedNow()))
    }

    private fun shareableUnder(view: AccountView, syncedBefore: Boolean) = view.ready != null && syncedBefore && !view.incognito

    private fun shownHide(): HideSettings? = (shown.value as? IdentityState.Ready)?.content?.hide

    private fun viewNow(): AccountView {
        val shownNow = shown.value
        return AccountView(identity.value as? IdentityState.Ready, shownNow, privacy.at(shownNow), rooms.value, config.value)
    }

    private suspend fun submit(readings: Readings, shareable: Boolean, request: CollectRequest) {
        val fresh = readings.stamped(serverClock.now(), wantedNow(), config.value)
        latest.value = Collected(if (request.present) fresh else keptWhileAway(fresh) + fresh, shareable, request.hide, request.wanted)
        if (!shareable) return
        observed.update { it + fresh.keys }
        queue.wake()
    }

    private fun keptWhileAway(fresh: Map<String, Element>): Map<String, Element> {
        val now = serverClock.now()
        val published = takenSections().newestLive(now, KEPT_WHILE_AWAY::contains)
        return published + latest.value.elements.filter { (id, element) -> id in KEPT_WHILE_AWAY && element.liveAt(now) } - fresh.keys
    }

    // The scenes a program drew for its tile, one per size, replacing all of them; none withdraws the tile. The rooms get
    // them while the card has the tile and the account the program, once `settle` passed with no newer scene of the tile.
    // A tile is drawn either once for all rooms or for each room apart; a scene of one kind drops those of the other.
    // With a renewed `life` this device keeps the scenes valid for that long ahead, with any other they age from the first
    // submit that says so; with none they stand until withdrawn.
    fun submitScenes(tile: String, sizes: Map<TileSize, Scene>) = submitScenes(tile, sizes, Duration.ZERO, null, 0, null, null)

    fun submitScenes(tile: String, sizes: Map<TileSize, Scene>, settle: Duration) = submitScenes(tile, sizes, settle, null, 0, null, null)

    internal fun submitScenes(tile: String, sizes: Map<TileSize, Scene>, settle: Duration, room: RoomId?, state: Long, look: LookRows?, life: Life?) {
        val of = SceneOf(tile, room)
        val lasting = scenes.value[of].orEmpty().lastingFor(life, serverClock.now())
        fun replaced(other: SceneOf) = other.tile == tile && (other.room == null) != (room == null)
        if (scenes.value[of]?.shows(sizes, look) == true && scenes.value.keys.none(::replaced)) {
            val sameLasting = scenes.value[of].orEmpty().values.all { it.lasting == lasting }
            // The new state goes with the next write of these scenes and is no reason for one.
            scenes.update { all -> all + (of to all[of].orEmpty().mapValues { it.value.copy(state = state, lasting = lasting) }) }
            if (!sameLasting) queue.wake()
            return
        }
        val now = serverClock.now()
        settledAt.update { it + (of to env.pace.now() + settle) }
        scenes.update { all ->
            all.filterKeys { !replaced(it) } + (of to all[of].orEmpty().redrawn(sizes, Drawing(now, state, look, lasting)))
        }
        queue.wake()
    }

    // A fetched public element (weather, chess) lives beside the collector readings, which replace each other.
    fun submitPublic(reading: Element) {
        val element = Readings.of(reading).stamped(serverClock.now(), wantedNow(), config.value).values.singleOrNull() ?: return
        publics.update { it + (element.id to element) }
        observed.update { it + element.id }
        queue.wake()
    }

    // Waits until the stored values of this device are back, so that an empty map before that is not read as nothing held.
    suspend fun observedPublic(id: String): Instant? {
        restored.first { it }
        return publics.value[id]?.takeIf { it.liveAt(serverClock.now()) }?.observed_at?.let(::instantOf)
    }

    // What a tile program may read: null while nothing of this device may go out, so a drawing never holds what was seen
    // in incognito.
    internal val readings: Flow<Map<String, Element>?> = merge(latest.map { }, publics.map { }, shown.map { }).map { readingsNow() }.distinctUntilChanged()

    private fun readingsNow(): Map<String, Element>? {
        if (!latest.value.sendableUnder(shownHide())) return null
        val now = serverClock.now()
        return (latest.value.elements + publics.value).filterValues { it.liveAt(now) }
    }

    internal val givenChanges: Flow<*> = merge(latest, shown, privacy, synced, firstCollect.isOver)

    // The readings of this device for the tiles its account's other devices draw, null while it is not known what may go: what
    // was sent then stays. An element past its validity stays too: nothing newer was read.
    internal fun givenNow(): Map<String, Element>? {
        val view = viewNow()
        val held = latest.value
        return when {
            view.ready == null -> null
            view.incognito -> emptyMap()
            !synced.value || !firstCollect.isOver.value || held.staleUnder(view.shownHide) -> null
            held.sendableUnder(view.shownHide) -> held.elements.forOwnDevices(askedNow())
            else -> emptyMap()
        }
    }

    /** The readings asked by the account's other devices that this one looked for and does not have. */
    internal fun absentNow(): Set<String> {
        val view = viewNow()
        val held = latest.value
        if (view.incognito || !held.sendableUnder(view.shownHide)) return emptySet()
        return askedNow().intersect(held.lookedFor) - held.elements.keys
    }

    // The element is final (stamped, valid until the media expires); the rooms are those it was uploaded for.
    suspend fun submitMedia(element: Element, rooms: Set<RoomId>, upload: String?, update: ((WantedMedia) -> WantedMedia)?) =
        tries.begin(element.id) { putMedia(element.id, element, rooms, upload, update) }

    private suspend fun putMedia(key: String, element: Element, rooms: Set<RoomId>, upload: String? = null, update: ((WantedMedia) -> WantedMedia)? = null) {
        require(isMedia(element.id) && element.observed_at != null && element.valid_for != null) { "media element not stamped" }
        outbox.edit { box ->
            val addressed = if (upload == null) rooms else box.uploads.firstOrNull { it.id == upload }?.rooms.orEmpty().map(::RoomId).toSet()
            if (upload != null && addressed.isEmpty()) box else box.withMedia(key, element, addressed, upload, update)
        }
        queue.wake()
    }

    internal fun sendQueuedObjects() = writer.wake()

    // Moves an own post to other rooms. `left` are the rooms another own device may keep publishing it to: they get the
    // expired copy in the same write, so a kill between the two cannot leave friends there seeing it. `logged` are the
    // rooms whose log holds the post.
    suspend fun moveMedia(
        element: Element,
        rooms: Set<RoomId>,
        update: (WantedMedia) -> WantedMedia,
        expired: Element,
        left: Set<RoomId>,
        logged: Set<ByteString>,
    ) {
        outbox.edit { box ->
            val moved = box.withMedia(element.id, element, rooms, null, update)
            val key = withdrawnKey(element.id)
            val before = box.media.firstOrNull { it.key == key }?.rooms?.map(::RoomId)?.toSet().orEmpty()
            val having = box.roomsHaving(element.id, logged)
            val gone = before + left.filter { it.bytes in having } - rooms
            if (gone.isEmpty()) moved.copy(media = moved.media.filterNot { it.key == key }) else moved.withMedia(key, expired, gone, null, null)
        }
        queue.wake()
    }

    fun resend(room: RoomId) {
        if (refused.held().none { (held, key) -> held == room && !sceneKey(key) }) sectionsTurnedDown.underWay(room)
        sectionResends.request(room)
        sceneResends.request(room)
        queue.wake()
    }

    override fun put(element: Element, rooms: Set<RoomId>) {
        require(element.id.startsWith(REFRESHED_PREFIX) && element.observed_at != null && element.valid_for != null) { "refreshed element not stamped" }
        refreshed.update { it + (element.id to (element to rooms)) }
        queue.wake()
    }

    override fun retarget(audience: Map<String, Set<RoomId>>) {
        val now = serverClock.now()
        val next = refreshed.value.mapNotNull { (id, held) ->
            val rooms = audience[id].orEmpty()
            if (rooms.isEmpty() || !held.first.liveAt(now)) null else id to (held.first to rooms)
        }.toMap()
        if (next == refreshed.value) return
        refreshed.value = next
        queue.wake()
    }

    suspend fun dropExpiredMedia() {
        val now = serverClock.now()
        outbox.edit { it.withoutExpiredMedia(now) }
        queue.wake()
    }

    private fun launch(block: suspend () -> Unit) = env.launchOwned(jobs, block)

    internal fun postedNow(): Map<String, Pair<Element, Set<RoomId>>> = recoverMedia()

    private fun recoverMedia(): Map<String, Pair<Element, Set<RoomId>>> = outbox.state.value.media.mapNotNull { wanted ->
        wanted.element?.let { wanted.key to (it to wanted.rooms.map(::RoomId).toSet()) }
    }.toMap()

    // The sections of this device the log holds, per room: the record of what was published.
    internal fun ownSections(among: Set<RoomId> = rooms.value.rooms.keys): Map<RoomId, SectionContent> {
        val me = identity.value as? IdentityState.Ready ?: return emptyMap()
        return store.sectionsOfDevice(me.account, me.device, among)
    }

    // The log of a room that cannot be read does not show the section the server took: the plan counts it as published.
    private fun takenSections(): Map<RoomId, SectionContent> = ownSections() + writer.acceptedSections.value.notQueuedOver(outbox.state.value)

    internal fun sectionsElsewhere(): List<Map<ByteString, SectionContent>> =
        (identity.value as? IdentityState.Ready)?.let { store.sectionsOfOtherDevices(it, rooms.value.rooms.keys) }.orEmpty()

    private fun heldScenes(room: RoomId, me: IdentityState.Ready) = store.heldScenes(room, me, writer.queued(room.bytes.toByteArray()))

    // A room that holds a state of a tile has a scene of its own for it, which no other room gets.
    private fun recoverScenes(among: Set<RoomId>): Map<SceneOf, Map<TileSize, Drawn>> {
        val me = identity.value as? IdentityState.Ready ?: return emptyMap()
        val perRoom = among.flatMapTo(HashSet()) { room ->
            store.all(room.bytes).filter { it.author == me.account && it.content.tile_snapshot != null }.map { it.key }
        }
        return among.flatMap { room -> heldScenes(room, me).values.mapNotNull { held -> held.drawing?.let { room to it } } }
            .sortedBy { (_, drawing) -> instantOf(checkNotNull(drawing.observed_at)) }
            .groupBy({ (room, drawing) -> SceneOf(drawing.tile, room.takeIf { tileStateKey(drawing.tile) in perRoom }) }, { it.second })
            .mapValues { (_, drawings) ->
                drawings.associate { it.size to it.readBack() }
            }
    }

    // Where each room may see the tiles of this device: on its card for the room, with a program, under the section's rules.
    private fun sceneAudience(view: AccountView): Map<RoomId, Map<String, Set<Placement>>> {
        val ready = view.ready ?: return emptyMap()
        if (view.incognito) return emptyMap()
        return (memberRooms(view.rooms, ready) - view.hidden).associateWith { room ->
            Elements.scenePlacements(ready.content, cardFor(ready.content, room), ready.device)
        }
    }

    private fun scenePlan(view: AccountView, rooms: Set<RoomId>, forced: Set<RoomId>): List<SceneWrite> {
        val ready = view.ready ?: return emptyList()
        val now = env.pace.now()
        val serverNow = serverClock.now()
        var heldUntil: Duration? = null
        val drawn = scenes.value.entries
        val forAll = drawn.filter { it.key.room == null }.associate { it.key.tile to it.value }
        val forRoom = drawn.filter { it.key.room != null }.groupBy { checkNotNull(it.key.room) }
            .mapValues { (_, own) -> own.associate { it.key.tile to it.value } }
        val audience = sceneAudience(view)
        val held = rooms.associateWith { heldScenes(it, ready) }
        val others = rooms.associateWith { store.otherScenes(it, ready) }
        val writes = planScenes(
            forAll,
            audience,
            roomDrawn = forRoom,
            all = Elements.tilePlacements(ready.content, ready.device),
            held = held,
            now = serverNow,
            others = others,
            forced = forced,
            allowed = { room, slot ->
                val settled = settledAt.value[SceneOf(slot.tile, room)] ?: settledAt.value[SceneOf(slot.tile, null)]
                val at = maxOf(settled ?: Duration.ZERO, sceneBudget.readyAt(room, slot))
                if (at > now) heldUntil = minOf(at, heldUntil ?: at)
                at <= now
            },
        )
        val renewal = rooms.mapNotNull { nextRenewal((forAll + forRoom[it].orEmpty()).slots(audience[it]), held.getValue(it), others.getValue(it), serverNow) }
        sceneHeldUntil.value = listOfNotNull(heldUntil, renewal.minOrNull()?.let { now + (it - serverNow) }).minOrNull()
        return writes
    }

    private suspend fun releaseHeldScenes() = sceneHeldUntil.filterNotNull().collectLatest { at ->
        env.pace.pause(at - env.pace.now())
        sceneHeldUntil.value = null
        queue.wake()
    }

    private fun sceneElements(view: AccountView, audience: Map<String, Set<RoomId>>): List<Entry> {
        val ready = view.ready ?: return emptyList()
        val placed = sceneAudience(view)
        val all = Elements.tilePlacements(ready.content, ready.device)
        return scenes.value.filterKeys { ready.content.storedTile(it.tile) != null }.mapNotNull { (of, sizes) ->
            val drawings = sizes.map { (size, drawn) -> drawn.shownHere(SceneSlot(of.tile, size)) }
            val element = sceneElement(of.tile, drawings) ?: return@mapNotNull null
            val look = drawings.firstOrNull()?.look
            val reached = (audience[element.id].orEmpty() - view.hidden)
                .filterTo(HashSet()) { look == null || placed[it]?.get(of.tile).keeps(look, all[of.tile]) { heldScenes(it, ready).of(of.tile) } }
            Entry(element, of.room?.let { room -> reached.filterTo(HashSet()) { it == room } } ?: reached, observed = false)
        }
    }

    private fun recoverRefreshed(sections: Map<RoomId, SectionContent>) = buildMap<String, Pair<Element, Set<RoomId>>> {
        val now = serverClock.now()
        for ((room, section) in sections) {
            for (element in section.elements.filter { it.id.startsWith(REFRESHED_PREFIX) && it.liveAt(now) }) {
                put(element.id, element to (get(element.id)?.second.orEmpty() + room))
            }
        }
    }

    private suspend fun watchTriggers() {
        val content = identity.map { id -> (id as? IdentityState.Ready)?.let { it.content to it.chains[it.account]?.activeDevices()?.map { d -> d.sign_key } } }
            .distinctUntilChanged()
        merge(content.map { }, rooms.map { }, roomsLoaded.map { }, config.map { }, privacy.map { }, synced.map { }).collect {
            val complete = identity.value !is IdentityState.Ready || roomsLoaded.value
            restoreNewRooms()
            restored.value = complete
            queue.wake()
        }
    }

    private fun restoreNewRooms() {
        if (identity.value !is IdentityState.Ready) return
        val fresh = rooms.value.rooms.keys - restoredRooms
        if (fresh.isEmpty()) return
        val sections = ownSections(fresh)
        restoredRooms += fresh
        scenes.update { recoverScenes(fresh) + it }
        publics.update { sections.newestLive(serverClock.now(), ::isPublic) + it }
        refreshed.update { recoverRefreshed(sections) + it }
    }

    private fun memberRooms(ready: IdentityState.Ready): Set<RoomId> = memberRooms(rooms.value, ready)

    private fun audience(view: AccountView, id: IdentityState?): Map<String, Set<RoomId>> {
        val ready = id as? IdentityState.Ready ?: return emptyMap()
        return audience(ready.content, memberRooms(view.rooms, ready), ready.device, view.config)
    }

    private fun wantedNow(): Set<String> = wantedIn(identity.value) + wantedIn(shown.value) + tileReads.value + askedNow()

    private fun askedNow(): Set<String> = (shown.value as? IdentityState.Ready)?.askedByOwnDevices().orEmpty()

    // The ids anyone reads. With no room the own card still reads its main card, under a room id that matches nothing.
    private fun wantedIn(id: IdentityState): Set<String> {
        if (id is IdentityState.Gone) return emptySet()
        val ready = id as? IdentityState.Ready
        val rooms = ready?.let(::memberRooms).orEmpty()
        val content = if (rooms.isEmpty() && ready?.content?.main_card?.layout == null && starterCard.value != null) {
            AccountContent(main_card = starterCard.value)
        } else {
            ready?.content ?: AccountContent()
        }
        return audience(content, rooms.ifEmpty { setOf(RoomId(ByteString.EMPTY)) }, ready?.device ?: DeviceId(ByteString.EMPTY), config.value).keys
    }

    private fun roomlessNow(): Map<ElementId, Element> {
        val id = shown.value
        val ready = id as? IdentityState.Ready
        val inRoom = ready?.let(::memberRooms).orEmpty().isNotEmpty()
        if (id is IdentityState.Gone || privacy.at(id).incognito || (inRoom && ownCardBack.value)) return emptyMap()
        val wanted = wantedIn(id)
        val values = (pushedEntries(emptyMap()) + sceneElements(viewNow(), emptyMap())).map { it.element }
        return ((latest.value.elements + publics.value).values + values).filter { it.id in wanted }.associateBy { ElementId(it.id) }
    }

    private fun ownCardNow(): Map<RoomId, Map<ElementId, Element>> {
        val view = viewNow()
        return ownNow(view, audience(view, view.shown), local = true)
    }

    private fun ownNow(
        view: AccountView,
        audience: Map<String, Set<RoomId>> = audience(view, view.ready),
        local: Boolean = false,
    ): Map<RoomId, Map<ElementId, Element>> = buildMap<RoomId, MutableMap<ElementId, Element>> {
        for (entry in currentEntries(view, audience, local)) {
            val element = entry.element
            val expiry = element.photo?.expires_at ?: element.clip?.expires_at
            val live = if (expiry != null && expiry <= checkNotNull(element.observed_at)) element.copy(valid_for = wireDuration(Duration.ZERO)) else element
            for (room in entry.audience) getOrPut(room) { mutableMapOf() }[ElementId(element.id)] = live
        }
    }

    // Readings collected before this run read the account data followed cached hide rules: they reach the own card only.
    private fun currentEntries(view: AccountView, audience: Map<String, Set<RoomId>> = audience(view, view.ready), local: Boolean = false): List<Entry> {
        val ready = view.ready
        val hidden = view.hidden
        val members = ready?.let { memberRooms(view.rooms, it) }
        val sensors = if (view.incognito) {
            emptyList()
        } else {
            val mine = members.orEmpty() - hidden
            val collected = latest.value.takeIf { local || it.sendableUnder(view.shownHide) }?.elements.orEmpty()
            val read = (collected + publics.value).values.map { Entry(it, audience[it.id].orEmpty() - hidden, it.id in observed.value) }
            read + pushedEntries(audience, hidden) +
                refreshed.value.values.map { (element, rooms) -> Entry(element, rooms.filter { it in mine }.toSet(), observed = false) }
        }
        val media = recoverMedia().values.map { (element, rooms) ->
            Entry(element, rooms.filter { members == null || it in members }.toSet(), observed = false)
        }
        val drawn = if (local && !view.incognito) sceneElements(view, audience) else emptyList()
        return sensors + media + drawn
    }

    // Until the account is read, and the readings under its hide rules, nobody can tell what a room may see.
    private fun stillShown(room: RoomId, content: Content): Boolean {
        content.reading?.let { return givenNow().gives(it) }
        val section = content.section
        val tile = content.scene?.tile ?: content.scene_patch?.tile
        if (section == null && tile == null) return true
        val view = viewNow()
        if (!synced.value || room !in epochOf(view)?.rooms.orEmpty()) return false
        return if (section != null) currentEntries(view).show(room, section) else sceneAudience(view)[room]?.get(tile).drawnFrom(content.look)
    }

    // Asked of a write that waited its turn. A reading that only changed goes out as planned and the next pass follows.
    private fun stillMeant(epoch: PublishEpoch, write: SceneWrite): Boolean {
        val section = write.content.section ?: return stillShown(write.room, write.content)
        val view = viewNow()
        return epochOf(view) == epoch && currentEntries(view).reach(write.room, section)
    }

    private fun pushedEntries(audience: Map<String, Set<RoomId>>, hidden: Set<RoomId> = emptySet()): List<Entry> {
        val now = serverClock.now()
        return pushed.released.value.shown.filterValues { it.expiresAfter(now) }.map { (name, stored) ->
            val id = PUSHED_PREFIX + name
            pushedEntry(now, id, stored, audience[id].orEmpty() - hidden)
        }
    }

    private suspend fun collectLoop(collector: Collector) = coroutineScope {
        val changed = merge(collector.changes, flow { awaitCancellation() }).conflate().produceIn(this)
        var wasIncognito = false
        val hide = shown.map { (it as? IdentityState.Ready)?.content?.hide }.distinctUntilChanged()
        val accountData = combine(synced, hide) { _, _ -> }
        combine(config, present, wanted, accountData, privacy) { cfg, here, _, _, _ -> cfg to here }.collectLatest { (cfg, here) ->
            while (true) {
                // Identity.refresh writes the account data before synced, so synced must be read before identity.
                val syncedBefore = synced.value
                val view = viewNow()
                val hiding = view.incognito
                if (hiding && !wasIncognito) {
                    collector.incognitoStarted(env.clock.now())
                    latest.update { it.localOnly() }
                    queue.wake()
                }
                wasIncognito = hiding
                if ((identity.value == IdentityState.NoAccount || view.ready != null) && !hiding) {
                    val shareable = shareableUnder(view, syncedBefore)
                    val request = CollectRequest(cfg, view.shownHide, here, wantedNow().let { if (here) it else it - NEEDS_SCREEN })
                    catchNonCancel({ e -> env.log.collectFailed(e).also { releaseStale(request.hide) } }) {
                        val readings = collector.collect(request)
                        seams.reached(PublishSeam.Collected)
                        submit(readings, shareable, request)
                    }
                    if (view.ready != null && syncedBefore && view.shownHide == shownHide()) firstCollect.over()
                }
                withTimeoutOrNull(collectInterval(cfg, here)) { changed.receive() }
            }
        }
    }

    private fun releaseStale(failedUnder: HideSettings?) {
        if (failedUnder != shownHide() || !latest.value.staleUnder(shownHide())) return
        latest.update { if (it.staleUnder(shownHide())) it.localOnly() else it }
        queue.wake()
    }

    private fun withdrawsNow(): Boolean {
        val view = viewNow()
        return view.incognito || takenSections().filterKeys { it in view.hidden }.newestLive(serverClock.now()) { !isMedia(it) }.isNotEmpty()
    }

    private suspend fun nextPass(): List<PlannedPass> {
        synced.first { it }
        firstCollect.await(merge(privacy, rooms), ::withdrawsNow)
        val gap = earliest - env.clock.now()
        if (gap > Duration.ZERO) delay(gap)
        val view = viewNow()
        val epoch = epochOf(view) ?: return emptyList<PlannedPass>().also { tries.forgetAll() }
        retryWhenPrivacyMoves(view)
        val owed = sectionResends.snapshot()
        val redraw = sceneResends.snapshot()
        val waiting = waitingRooms()
        takeBackWithdrawn()
        val firstTryOf = tries.carriedBy(outbox.state.value)
        val logged = takenSections()
        val queued = outbox.state.value.queuedSections()
        if (outbox.state.value.writes.isNotEmpty()) writer.wake()
        val planned = plan(serverClock.now(), currentEntries(view), logged, owed.keys - waiting, queued).filterKeys { it in epoch.rooms }
        val sections = planned.filterValues { SectionContent.ADAPTER.encodedSize(it) <= MAX_SECTION_BYTES }
        sectionsTurnedDown.leftOut(owed.keys.intersect(waiting) - sections.keys)
        val collected = view.incognito || latest.value.sendableUnder(view.shownHide)
        if (collected && writer.dropRepeats(queued - planned.keys, ownSections(), ::stillShown, sectionResends::request)) queue.wake()
        val tooLarge = (planned - sections.keys).withoutRefused(::held)
        leaveOut(tooLarge, logged)
        passes.update { it + 1 }
        val scenes = scenePlan(view, epoch.rooms, redraw.keys - waiting).filterNot(::held)
        val whole = PlannedPass(epoch, sections, scenes, owed - tooLarge.keys - waiting, redraw - waiting, firstTryOf)
        val (pass, posts) = whole.splitAt(unreadPosts.ids, logged, ::held)
        if (pass.isEmpty) settle(pass)
        if (pass.isEmpty && posts.isEmpty) {
            unreadPosts.forget()
            return emptyList()
        }
        seams.reached(PublishSeam.Planned)
        if (epochOf(viewNow()) != epoch) return emptyList<PlannedPass>().also { queue.wake() }
        return listOf(posts, pass).filterNot { it.isEmpty }
    }

    private fun stuckIn(room: RoomId): Boolean {
        val view = viewNow()
        val box = outbox.state.value
        if (!synced.value || view.privacyInForce != refusedUnder.value) return false
        if (room !in epochOf(view)?.rooms.orEmpty() || box.sectionRows(room).any(writer.gate::mayLeave)) return false
        val wanted = plan(serverClock.now(), currentEntries(view), takenSections(), queued = box.queuedSections())[room] ?: return false
        return SectionContent.ADAPTER.encodedSize(wanted) > MAX_SECTION_BYTES || held(SceneWrite(room, Content(section = wanted)))
    }

    private fun held(write: SceneWrite): Boolean =
        refused.holds(refusalKey(write), write.content.unstamped()) && !(refusalKey(write) in refused.waiting() && bringsNewPost(write))

    // A post the server has not refused yet gets an answer of its own: a wait it is not marked with would look like a sent post.
    private fun bringsNewPost(write: SceneWrite): Boolean = write.content.section?.let { outbox.state.value.hasPostNotRefused(write.room.bytes, it) } ?: false

    // What goes under a new hide or incognito setting withdraws values, so it does not wait out an earlier refusal.
    private fun retryWhenPrivacyMoves(view: AccountView) {
        if (view.privacyInForce != refusedUnder.value) refused.forgetAll()
        refusedUnder.value = view.privacyInForce
    }

    private fun waitingRooms(): Set<RoomId> = refused.waiting().mapTo(mutableSetOf()) { it.first }

    // A resend a room still owes stays owed while the room waits out a refusal, or when its section was dropped unsent.
    private fun settle(pass: PlannedPass, refusedNow: Set<RoomId> = emptySet(), dropped: Set<RoomId> = emptySet(), whole: Boolean = true) {
        val waiting = waitingRooms() + refusedNow
        sectionResends.settle(pass.sectionsServed - waiting - dropped)
        sceneResends.settle(pass.scenesServed - waiting)
        if (!whole) return
        if (!pass.ofUnreadPosts) observed.value = emptySet()
        tries.ended(pass.firstTryOf)
    }

    private suspend fun leaveOut(tooLarge: Map<RoomId, SectionContent>, logged: Map<RoomId, SectionContent>) {
        (tooLarge.keys - leftOut.value).forEach { env.log.error("publish_section_too_large", "room_id" to it.bytes.hex()) }
        leftOut.value = tooLarge.keys
        sectionsTurnedDown.leftOut(tooLarge.keys)
        if (tooLarge.isEmpty()) return
        outbox.edit { it.withPostsRefused(tooLarge, logged, sectionsElsewhere(), SECTION_TOO_LARGE) }
    }

    private suspend fun sendPass(pass: PlannedPass) {
        val inLogs = { store.roomsOfPosts(pass.epoch.account.account, rooms.value.rooms.keys).keys }
        val unread = logs.unreadPosts(outbox, pass.sections, takenSections(), inLogs)
        if (epochOf(viewNow()) != pass.epoch) return queue.wake()
        val logged = takenSections()
        unreadPosts.found(pass, unread)
        val sections = pass.sections.holdingBack(unread, logged, pass.sectionsServed.keys).withoutRefused(::held).withdrawalsLast(logged)
        earliest = env.clock.now() + env.publishGap
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            var failure: ClientError? = null
            // A wait may end while the pass is still sending, so the rooms refused in it are remembered here.
            val refusedNow = mutableSetOf<RoomId>()
            val dropped = (pass.sections.keys - sections.map { it.first }.toSet()).toMutableSet()
            val unsent = mutableSetOf<RoomId>()
            try {
                val writes = sections.map { (room, content) -> SceneWrite(room, Content(section = content)) } + pass.scenes
                for (write in writes) {
                    try {
                        if (!writer.writeOrThrow(write.room.bytes.toByteArray(), write.content) { stillMeant(pass.epoch, write) }) {
                            unsent += write.room
                            if (write.content.section != null) dropped += write.room
                            continue
                        }
                        refused.accepted(refusalKey(write))
                        if (write.content.section != null) sectionsTurnedDown.underWay(write.room)
                        write.charged?.let { sceneBudget.spend(write.room, it, env.pace.now()) }
                    } catch (e: ClientError) {
                        if (turnDown(write, e)) {
                            if (write.room in waitingRooms()) refusedNow += write.room
                            env.log.warn("publish_refused", "room_id" to write.room.bytes.hex(), cause = e)
                        } else {
                            failure = failure ?: e
                        }
                    }
                }
            } finally {
                logs.catchUp(pass.sections.keys.map { it.bytes })
            }
            (failure ?: unreadPosts.failureOf(pass))?.let { throw it }
            settle(pass, refusedNow, dropped, whole = unsent.isEmpty())
        }
        seams.reached(PublishSeam.Sent)
    }

    // True while the refusal is held, which the caller tells from a failure of the pass.
    private fun turnDown(write: SceneWrite, e: ClientError): Boolean {
        val held = refused.refuse(refusalKey(write), write.content.unstamped(), e)
        if (write.content.section != null) sectionsTurnedDown.refused(write.room, e, held)
        return held
    }

    private fun failed(pass: PlannedPass, e: Exception): SendOutcome {
        if (e !is ClientError) throw e
        return unreadPosts.paced(pass, env.log.outcomeOf(e))
    }

    private fun epochOf(view: AccountView): PublishEpoch? {
        val ready = view.ready ?: return null
        if (latest.value.staleUnder(view.shownHide)) return null
        return PublishEpoch(ready, view.shownHide, view.incognito, view.hidden, memberRooms(view.rooms, ready))
    }
}

// What this device's scene objects of a room hold, queued writes counted as written.
private fun ContentStore.heldScenes(room: RoomId, me: IdentityState.Ready, unsent: Collection<Content>): Map<SceneSlot, HeldScene> {
    val logged = all(room.bytes)
        .filter { sceneKey(it.key) && it.author == me.account && it.device == me.device }
        .associate { it.key to it.content }
    val queued = unsent
        .mapNotNull { content -> objectKey(content)?.takeIf(::sceneKey)?.let { it to content } }
        .toMap()
    return scenesIn((logged + queued).values).mapValues { (_, held) ->
        val key = held.full?.let { objectKey(Content(scene = it)) }
        held.copy(logged = key != null && key in logged && key !in queued)
    }
}

// The drawings of the account's other active devices in a room, one map per device.
private fun ContentStore.otherScenes(room: RoomId, me: IdentityState.Ready): List<Map<SceneSlot, SceneDrawing>> = all(room.bytes)
    .filter { sceneKey(it.key) && it.author == me.account && it.device != me.device && me.chains.lists(me.account, it.device) }
    .groupBy({ it.device }, { it.content })
    .values.map { contents ->
        scenesIn(contents).mapNotNull { (slot, held) -> held.drawing?.let { slot to it } }.toMap()
    }

private fun scenesIn(contents: Collection<Content>): Map<SceneSlot, HeldScene> {
    val objects = contents.filter { it.tombstone == null }
    val full = objects.mapNotNull { it.scene }.associateBy { SceneSlot(it.tile, it.size) }
    val patches = objects.mapNotNull { it.scene_patch }.associateBy { SceneSlot(it.tile, TileSize(it.cols, it.rows)) }
    return (full.keys + patches.keys).associateWith { HeldScene(full[it], patches[it]) }
}

private fun Logger.outcomeOf(e: ClientError): SendOutcome {
    val limit = e as? ClientError.Limit
    val wait = limit?.retryAfter ?: DEFAULT_PUBLISH_GAP.takeIf { limit?.limitKind()?.passes == LimitPasses.AfterWait }
    if (limit != null && wait != null) {
        info("publish_limited", "reason" to limit.reason, "retry_in" to wait)
        return SendOutcome.Retry(wait, reconnectCuts = false)
    }
    return publishFailed(e)
}

private val AccountView.privacyInForce: Any get() = Triple(shownHide, incognito, hidden)

private fun Map<RoomId, SectionContent>.newestLive(now: Instant, of: (String) -> Boolean): Map<String, Element> = values.flatMap { it.elements }
    .filter { of(it.id) && it.liveAt(now) }
    .groupBy { it.id }
    .mapValues { (_, copies) -> copies.maxBy { checkNotNull(it.expiry) } }

private fun Logger.collectFailed(e: Exception) = if (e.isIoOutcome()) warn("collect_failed", cause = e) else error("collect_failed", cause = e)

private fun Readings.stamped(now: Instant, wanted: Set<String>, config: Config): Map<String, Element> =
    Elements.assemble(this, wanted, config).mapValues { (id, element) ->
        element.copy(observed_at = wireOf(now), valid_for = wireDuration(checkNotNull(Elements.validFor(id, config))))
    }

private fun Logger.publishFailed(e: ClientError): SendOutcome = when {
    e is ClientError.Offline || e is ClientError.NotSent -> {
        info("publish_offline")
        SendOutcome.Retry()
    }
    e is ClientError.Gone || e is ClientError.UpgradeRequired -> {
        info("publish_halted", cause = e)
        SendOutcome.Retry(QUOTA_PAUSE, reconnectCuts = false)
    }
    else -> {
        if (e is ClientError.Failed && e.reason in IN_DOUBT_REASONS) {
            warn("publish_failed", cause = e)
        } else {
            error("publish_failed", cause = e)
        }
        SendOutcome.Retry(reconnectCuts = false)
    }
}

private fun refusalKey(write: SceneWrite): Pair<RoomId, String> = write.room to objectKey(write.content).orEmpty()

private fun collectInterval(config: Config, present: Boolean): Duration {
    val tick = config.collect_interval_s.takeIf { it > 0 }?.seconds ?: DEFAULT_COLLECT
    return if (present) tick else maxOf(tick, ABSENT_COLLECT)
}

private class Collected(val elements: Map<String, Element>, val shareable: Boolean, val hide: HideSettings?, val lookedFor: Set<String>) {
    fun staleUnder(current: HideSettings?) = shareable && hide != current

    fun sendableUnder(current: HideSettings?) = shareable && hide == current

    fun localOnly() = Collected(elements, shareable = false, hide, lookedFor)

    companion object {
        val None = Collected(emptyMap(), shareable = false, hide = null, lookedFor = emptySet())
    }
}

internal fun withdrawnKey(id: String) = "$id#withdrawn"

internal fun Outbox.without(room: ByteString, logged: Set<String>): Outbox {
    val neverArrived = media.filter { it.key == it.element?.id && it.key !in logged && room in it.rooms && (it.rooms - room).isEmpty() }
    return copy(
        exchanges = exchanges.map { exchange -> exchange.copy(upload = exchange.upload?.let { it.copy(rooms = it.rooms - room) }) },
        uploads = uploads.map { it.copy(rooms = it.rooms - room) } + neverArrived.map { notSent(checkNotNull(it.element)) },
        media = media.mapNotNull { wanted ->
            if (room !in wanted.rooms) return@mapNotNull wanted
            wanted.copy(rooms = wanted.rooms - room, refusals = wanted.refusals.filter { it.room != room }).takeIf { it.rooms.isNotEmpty() }
        },
    )
}

private fun notSent(element: Element): PendingUpload {
    val kind = if (element.clip != null) MediaKind.KIND_CLIP else MediaKind.KIND_PHOTO
    return PendingUpload(id = element.id, kind = kind, sealed_path = element.id)
}

// A tile as drawn: once for all rooms, or for one room.
private data class SceneOf(val tile: String, val room: RoomId?)

// The account inputs one pass plans with, read together so a pass never mixes two account revisions.
private class AccountView(val ready: IdentityState.Ready?, val shown: IdentityState, val privacy: Privacy, val rooms: RoomsState, val config: Config) {
    val incognito: Boolean get() = privacy.incognito
    val hidden: Set<RoomId> get() = privacy.hiddenRooms
    val shownHide: HideSettings? get() = (shown as? IdentityState.Ready)?.content?.hide
}

internal fun memberRooms(rooms: RoomsState, ready: IdentityState.Ready): Set<RoomId> =
    rooms.rooms.filter { (_, entry) -> entry.policy?.members?.any { it.account == ready.account.bytes } == true }.keys
