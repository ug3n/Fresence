package app.fresence.client.tiles

import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.MAYA
import app.fresence.client.delivery.PET
import app.fresence.client.delivery.SASHA
import app.fresence.client.delivery.SimDevice
import app.fresence.client.delivery.SimRoom
import app.fresence.client.delivery.fed
import app.fresence.client.delivery.standIn
import app.fresence.client.testEnv
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.TileReplay
import app.fresence.model.tiles.roundAfter
import app.fresence.model.tiles.waitingTouches
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val HOME = RoomId("home".encodeUtf8())
private val WORK = RoomId("work".encodeUtf8())

private const val CODE = "tile({ v: 1 })"
private const val FEEDER = "tile({ state: { fed: '' }, on: { feed: { friends: true, run: (s, e) => ({ fed: s.fed + e.value }) } }, render: () => [] });"

private fun program(code: String = CODE, mood: String = "calm") =
    SharedProgram(code, JsonObject(emptyMap()), JsonObject(mapOf("mood" to JsonPrimitive(mood))), zoneMinutes = 0)

// The stand-in of the room, with the time of the last touch as the engine keeps it.
private val acted = TileReplay { state, touches, owner, zone ->
    standIn().stateAfter(state, touches, owner, zone)?.copy(acted_at = touches.lastOrNull()?.touch?.at ?: state.acted_at)
}

private class Place {
    val log = SimRoom()
    val mine = log.device(MAYA, "laptop")
    val friend = log.device(SASHA, "phone")

    fun friendFeeds(word: String) {
        friend.read()
        check(friend.touch("feed", word))
        friend.send()
    }
}

private class Rooms(val places: Map<RoomId, Place>) : TileRooms {
    private val tick = MutableStateFlow(0)
    override val changes: Flow<Unit> = tick.map { }
    var carded = places.mapValues { setOf(PET) }
    var incognito = false
    var refuses: (Content) -> Boolean = { false }
    val wrote = mutableListOf<Pair<RoomId, Content>>()

    fun arrived() {
        places.values.forEach { it.mine.read() }
        tick.update { it + 1 }
    }

    private fun mine(room: RoomId): SimDevice = places.getValue(room).mine

    override fun shown() = carded

    var tiles = setOf(PET)

    override fun kept() = tiles

    var waits = false

    override fun draws(): (String) -> Boolean = { !waits }

    override fun silent() = incognito

    override fun published(room: RoomId) = if (mine(room).held().view == null) emptySet() else setOf(PET)

    override fun held(room: RoomId, tile: String, unwritten: TileTouches?, owner: AccountId?): HeldTile =
        mine(room).held(unwritten?.let { Content(tile_touches = it) })

    override fun touchesKeys(room: RoomId) = mine(room).touchesKeys()

    override fun account() = MAYA

    override fun people(room: RoomId, owner: AccountId?) = namesByWho(listOf(MAYA, SASHA), owner ?: MAYA) { if (it == MAYA) "Maya" else "Sasha" }

    override suspend fun head(room: RoomId): LogHead {
        mine(room).read()
        return places.getValue(room).log.headOf()
    }

    private class Queued(val room: RoomId, val content: Content, val restated: Boolean)

    var offline = false
    private val queued = mutableListOf<Queued>()

    override suspend fun write(room: RoomId, content: Content) = post(Queued(room, content, restated = false))

    override suspend fun restate(room: RoomId, content: Content) = post(Queued(room, content, restated = true))

    override fun unsent(room: RoomId, tile: String) = queued.any { it.room == room }

    private fun post(write: Queued) {
        check(!refuses(write.content)) { "refused" }
        if (offline) queued += write else send(write)
    }

    private fun send(write: Queued) {
        wrote += write.room to write.content
        mine(write.room).queue(write.content)
        mine(write.room).send()
        tick.update { it + 1 }
    }

    // Another device of the account wrote the same objects meanwhile, so what was only restated is dropped.
    fun reconnectAfterAnotherDeviceWrote() {
        offline = false
        val edits = queued.filterNot { it.restated }
        queued.clear()
        edits.forEach(::send)
        tick.update { it + 1 }
    }
}

private class Owner(private val scope: TestScope, val rooms: Rooms) {
    private val env = scope.testEnv()
    val online = MutableStateFlow(0)
    val replayed = mutableListOf<String>()
    var remembered: TileState? = null
    var replayOf: (tile: String, code: String) -> TileReplay = { _, code ->
        replayed += code
        acted
    }
    var keep: (HeldTile) -> Unit = {}
    var shared = device()

    fun device(): SharedTiles {
        val made = SharedTiles(env, rooms, { home.log.now }, online, { remembered }, { _, held -> true.also { keep(held) } }) { tile, code ->
            replayOf(tile, code)
        }
        scope.backgroundScope.launch { made.run() }
        return made
    }

    val home get() = rooms.places.getValue(HOME)

    fun offer(program: SharedProgram?) {
        shared.offer(PET, program)
        scope.runCurrent()
    }

    suspend fun tap(word: String, room: RoomId? = HOME): TileTurn {
        val result = shared.act(PET, "feed", JsonPrimitive(word), room)
        scope.runCurrent()
        return (result as TileResult.Ok).value
    }

    val view: TileView? get() = home.mine.held().view
    val state: TileSnapshot? get() = home.mine.held().snapshot
    val touchWrites get() = rooms.wrote.mapNotNull { it.second.tile_touches }

    suspend fun fed(room: RoomId = HOME): List<String> = shared.states(PET).first().getValue(room).state?.keys.orEmpty().fed()
}

private fun TestScope.owner(rooms: List<RoomId> = listOf(HOME)) = Owner(this, Rooms(rooms.associateWith { Place() }))

private fun Content.kind(): String = when {
    tile_view != null -> "view"
    tile_snapshot != null -> "state"
    tile_touches != null -> "touches"
    tombstone?.removed?.tile_view != null -> "view gone"
    tombstone?.removed?.tile_snapshot != null -> "state gone"
    else -> "other"
}

private fun Owner.kinds(): List<String> = rooms.wrote.map { it.second.kind() }

class SharedTilesTest {
    @Test
    fun aFriendsActIsMarkedFoldedOnlyWithTheSharedThatHoldsIt() = runTest {
        val owner = owner()
        val records = mutableSetOf<Long>()
        owner.keep = { held -> records += waitingTouches(checkNotNull(held.snapshot), held.touches).run.map { it.touch.n } }
        val shares = program().copy(data = null, share = { JsonObject(mapOf("cheers" to JsonPrimitive(records.size))) })
        owner.offer(shares)

        owner.home.friendFeeds("a")
        owner.rooms.arrived()
        runCurrent()

        val states = owner.rooms.wrote.mapNotNull { it.second.tile_snapshot }
        assertEquals(listOf(false to 0.0, true to 1.0), states.map { it.folded.isNotEmpty() to it.shared?.get("cheers") }.distinct())

        owner.shared.drop(PET)
        advanceTimeBy(2.minutes)
        owner.home.friendFeeds("b")
        owner.rooms.arrived()
        runCurrent()

        assertEquals(1, waitingTouches(checkNotNull(owner.state), owner.home.mine.held().touches).run.size)
    }

    @Test
    fun aWaitingDeviceSharesTheTileOnlyAfterItsWait() = runTest {
        val owner = owner()
        owner.rooms.waits = true
        owner.offer(program())
        assertEquals(emptyList(), owner.kinds())

        owner.rooms.waits = false
        owner.rooms.arrived()
        runCurrent()
        assertEquals(listOf("view", "state"), owner.kinds())
    }

    @Test
    fun aTileRemovedWhileTheDeviceWaitsIsTakenBackAfterTheWait() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.rooms.waits = true
        owner.rooms.tiles = emptySet()
        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.arrived()
        runCurrent()
        assertEquals(listOf("view", "state"), owner.kinds())

        owner.rooms.waits = false
        owner.rooms.arrived()
        runCurrent()
        assertEquals(listOf("view", "state", "state gone", "view gone"), owner.kinds())
    }

    @Test
    fun theViewLeavesBeforeTheStateMadeForIt() = runTest {
        val owner = owner()
        owner.offer(program())

        assertEquals(listOf("view", "state"), owner.kinds())
        assertEquals(owner.view!!.rev, owner.state!!.rev)
        assertEquals(TILE_RUNTIME, owner.view!!.runtime)
        assertEquals(roundAfter(null, owner.home.log.now), owner.state!!.round)
    }

    @Test
    fun aNewLookWritesTheViewAgainUnderTheSameRev() = runTest {
        val owner = owner()
        owner.offer(program())
        val rev = owner.view!!.rev

        owner.offer(program().copy(tone = "blue", living = false))

        assertEquals(listOf("view", "state", "view"), owner.kinds())
        assertEquals("blue" to false, owner.view!!.tone to owner.view!!.living)
        assertEquals(rev, owner.view!!.rev)
    }

    @Test
    fun theOwnersNewZoneReachesTheSharedStateWithNoNewData() = runTest {
        val owner = owner()
        owner.offer(program().copy(zoneMinutes = 60))

        owner.offer(program().copy(zoneMinutes = 540))

        assertEquals(540, owner.state!!.zone_minutes)
        assertEquals(listOf("view", "state", "state"), owner.kinds())
    }

    @Test
    fun aStateLeftBehindItsViewByAFailureIsWrittenByTheNextPass() = runTest {
        val owner = owner()
        owner.offer(program())
        val round = owner.state!!.round
        owner.rooms.refuses = { it.tile_snapshot != null }
        owner.offer(program("tile({ v: 2 })"))
        assertEquals(false, owner.view!!.rev == owner.state!!.rev)

        owner.rooms.refuses = { false }
        owner.rooms.arrived()
        runCurrent()

        assertEquals(owner.view!!.rev, owner.state!!.rev)
        assertEquals(round, owner.state!!.round)
    }

    @Test
    fun theTouchesMadeOnAnOldVersionAreRunByItBeforeTheNewOne() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.home.friendFeeds("oats")
        owner.replayed.clear()

        owner.offer(program("tile({ v: 2 })"))

        assertEquals(listOf("view", "state", "state", "view", "state"), owner.kinds())
        assertEquals(CODE, owner.replayed.first())
        assertEquals(listOf("oats"), owner.state!!.state.orEmpty().fed())
        assertEquals(owner.view!!.rev, owner.state!!.rev)
    }

    @Test
    fun sourceDataWritesAStateOnlyWhenItChanges() = runTest {
        val owner = owner()
        owner.offer(program())
        val before = owner.state!!
        owner.offer(program())
        owner.rooms.arrived()
        runCurrent()
        assertEquals(2, owner.rooms.wrote.size)

        owner.offer(program(mood = "hungry"))

        assertEquals(listOf("view", "state", "state"), owner.kinds())
        assertEquals("hungry", owner.state!!.data_?.get("mood"))
        assertEquals(before.round to before.upto, owner.state!!.round to owner.state!!.upto)
    }

    @Test
    fun aQueuedReadingIsNotPostedOverAnotherDevicesWrite() = runTest {
        val owner = owner()
        owner.offer(program(mood = "calm"))
        owner.rooms.offline = true
        owner.offer(program(mood = "hungry"))

        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.reconnectAfterAnotherDeviceWrote()
        runCurrent()

        assertEquals(emptyList(), owner.rooms.wrote.filter { it.second.tile_snapshot?.data_?.get("mood") == "hungry" })
    }

    @Test
    fun aDroppedReadingIsMadeAgainWhileTheTileStaysOnTheCard() = runTest {
        val owner = owner()
        owner.offer(program(mood = "calm"))
        owner.rooms.offline = true
        owner.offer(program(mood = "hungry"))

        owner.rooms.reconnectAfterAnotherDeviceWrote()
        runCurrent()

        assertEquals("hungry", owner.state!!.data_?.get("mood"))
    }

    @Test
    fun aFriendsTouchIsFoldedAsSoonAsItIsSeen() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.home.friendFeeds("oats")

        owner.rooms.arrived()
        runCurrent()

        assertEquals(listOf("oats"), owner.state!!.state.orEmpty().fed())
    }

    @Test
    fun tenTapsInASecondMakeTwoWritesAndLoseNoTouch() = runTest {
        val owner = owner()
        owner.offer(program())
        repeat(10) {
            owner.tap("$it")
            advanceTimeBy(90)
        }
        assertEquals((0..9).map { "$it" }, owner.fed())
        advanceTimeBy(10.seconds)

        assertEquals(2, owner.touchWrites.size)
        assertEquals((0..9).map { "$it" }, owner.touchWrites.last().touches.map { it.text })
    }

    @Test
    fun anUndoneTapLeavesNoTouchBehind() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.tap("oats")
        val turn = owner.tap("rye")

        owner.shared.undo(PET, turn.touch!!)
        advanceTimeBy(10.seconds)

        assertEquals(listOf("oats"), owner.fed())
        assertEquals(listOf("oats"), owner.touchWrites.last().touches.map { it.text })
    }

    @Test
    fun anUndoAfterTheTapWasFoldedChangesNothing() = runTest {
        val owner = owner()
        owner.offer(program())
        val turn = owner.tap("oats")
        owner.home.log.pass(1.minutes)
        owner.home.mine.stir()
        owner.home.friendFeeds("rye")
        owner.rooms.arrived()
        advanceTimeBy(2.minutes)
        assertEquals(listOf("oats", "rye"), owner.state!!.state.orEmpty().fed())
        val written = owner.rooms.wrote.size

        owner.shared.undo(PET, turn.touch!!)
        advanceTimeBy(10.seconds)

        assertEquals(listOf("oats", "rye"), owner.fed())
        assertEquals(written, owner.rooms.wrote.size)
    }

    @Test
    fun eachRoomHoldsItsOwnStateAndATapOutsideGoesToTheOneActedOnLast() = runTest {
        val owner = owner(listOf(HOME, WORK))
        owner.offer(program())
        owner.tap("oats", WORK)
        owner.home.log.pass()
        owner.tap("rye", room = null)

        assertEquals(emptyList(), owner.fed(HOME))
        assertEquals(listOf("oats", "rye"), owner.fed(WORK))
    }

    @Test
    fun aTileClosedToFriendsIsTakenBackAndItsTapsStayOwn() = runTest {
        val owner = owner()
        owner.offer(program())

        owner.offer(null)

        assertEquals(listOf("view", "state", "state gone", "view gone"), owner.kinds())
        assertNull(owner.view)
        assertNull(owner.state)
        assertEquals(false, owner.shared.holds(PET))
    }

    @Test
    fun aTileTakenOffTheCardLeavesItsStateAndNotTheDataOfItsSource() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.home.friendFeeds("oats")
        owner.rooms.arrived()
        runCurrent()

        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.arrived()
        runCurrent()
        assertNull(owner.state!!.data_)
        assertEquals(listOf("oats"), owner.state!!.state.orEmpty().fed())

        owner.rooms.carded = mapOf(HOME to setOf(PET))
        owner.rooms.arrived()
        runCurrent()
        assertEquals("calm", owner.state!!.data_?.get("mood"))
    }

    @Test
    fun aDeletedTileLeavesNothingInTheRoom() = runTest {
        val owner = owner()
        owner.offer(program())

        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.tiles = emptySet()
        owner.shared.drop(PET)
        owner.rooms.arrived()
        runCurrent()

        assertNull(owner.view)
        assertNull(owner.state)
    }

    private fun TestScope.withEngines(owner: Owner): List<TileEngine> {
        val engines = mutableListOf<TileEngine>()
        owner.replayOf = { tile, code ->
            TileEngine(tile, code, thread = StandardTestDispatcher(testScheduler), atOwner = true).also { engines += it }
        }
        return engines
    }

    private fun TestScope.friendFeedsAndItIsFolded(owner: Owner, word: String) {
        owner.home.log.pass(1.minutes)
        owner.home.friendFeeds(word)
        owner.rooms.arrived()
        advanceTimeBy(2.minutes)
    }

    @Test
    fun aDeletedTileKeepsNoEngine() = runTest {
        val owner = owner()
        val engines = withEngines(owner)
        owner.offer(program(FEEDER))
        friendFeedsAndItIsFolded(owner, "oats")
        assertEquals(listOf(true), engines.map { it.loaded })

        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.tiles = emptySet()
        owner.shared.drop(PET)
        owner.rooms.arrived()
        runCurrent()

        assertEquals(listOf(false), engines.map { it.loaded })
    }

    @Test
    fun aTileNoLongerSharedKeepsNoEngineAndGetsAWorkingOneWhenSharedAgain() = runTest {
        val owner = owner()
        val engines = withEngines(owner)
        owner.offer(program(FEEDER))
        friendFeedsAndItIsFolded(owner, "oats")

        owner.offer(null)
        assertEquals(listOf(false), engines.map { it.loaded })

        owner.offer(program(FEEDER))
        friendFeedsAndItIsFolded(owner, "rye")
        assertEquals("rye", owner.state!!.state?.get("fed"))
        assertEquals(listOf(false, true), engines.map { it.loaded })
    }

    @Test
    fun theEngineOfAnOldProgramIsNotKept() = runTest {
        val owner = owner()
        val engines = withEngines(owner)
        owner.offer(program(FEEDER))
        friendFeedsAndItIsFolded(owner, "oats")

        owner.offer(program("$FEEDER "))

        assertEquals(listOf(false), engines.map { it.loaded })
    }

    @Test
    fun aTileThisDeviceHasNotSeenInTheAccountYetIsLeftAlone() = runTest {
        val owner = owner()
        owner.offer(program())
        val written = owner.rooms.wrote.size
        owner.rooms.carded = mapOf(HOME to emptySet())
        owner.rooms.tiles = emptySet()

        owner.device()
        runCurrent()

        assertEquals(written, owner.rooms.wrote.size)
    }

    @Test
    fun aTileOpenedToFriendsStartsFromWhatItRemembered() = runTest {
        val owner = owner()
        owner.remembered = TileState(keys = mapOf("fed" to listOf("hay")), acted_at = wireOf(owner.home.log.now - 1.minutes))
        owner.offer(program())

        assertEquals(listOf("hay"), owner.fed())
        assertEquals(wireOf(owner.home.log.now - 1.minutes), owner.state!!.acted_at)
    }

    @Test
    fun aTapStillWaitingWhenIncognitoBeginsIsNotSentOnTheWayOut() = runTest {
        val owner = owner()
        owner.offer(program())
        owner.tap("oats")
        owner.tap("rye")
        val written = owner.rooms.wrote.size
        owner.rooms.incognito = true

        owner.shared.flush()

        assertEquals(written, owner.rooms.wrote.size)
    }

    @Test
    fun aProgramNamesTheOwnerByTheEmptyIdItActsWith() = runTest {
        val owner = owner()
        owner.offer(program())

        assertEquals(mapOf("" to "Maya", SASHA.bytes.hex() to "Sasha"), owner.shared.states(PET).first().getValue(HOME).people)
    }

    @Test
    fun inIncognitoNothingLeavesTheDevice() = runTest {
        val owner = owner()
        owner.rooms.incognito = true

        owner.offer(program())

        assertNull(owner.shared.act(PET, "feed", JsonPrimitive("oats"), HOME))
        assertEquals(emptyList(), owner.rooms.wrote)
    }
}
