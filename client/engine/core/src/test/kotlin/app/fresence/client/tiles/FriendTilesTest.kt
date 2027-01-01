package app.fresence.client.tiles

import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.DEN
import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.MAYA
import app.fresence.client.delivery.PET
import app.fresence.client.delivery.SASHA
import app.fresence.client.delivery.SimDevice
import app.fresence.client.delivery.SimRoom
import app.fresence.client.runtime.RoomElements
import app.fresence.client.store.packedArt
import app.fresence.client.testEnv
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.sceneElement
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.roundAfter
import app.fresence.protocol.TILE_FORMAT
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneChange
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneStep
import fresence.content.v1.SceneText
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileRenewal
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import fresence.content.v1.TileWithdrawal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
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
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.TileSize as ArtSize

private val HOME = RoomId("home".encodeUtf8())
private val SMALL = TileSize(2, 1)
private val TILE = FriendTile(HOME, MAYA, PET)

private const val PROGRAM = "tile({ state: { fed: '' }, sample: {}, on: { feed: { friends: true, run: (s, e) => ({ fed: s.fed + e.value }) }, " +
    "wipe: { run: s => ({ fed: '' }) } }, render: ({ data }) => [text('fed ' + data.fed, 0, 0, 12)] });"

private const val CUP = "tile({ state: { fed: '' }, sample: {}, on: { feed: { friends: true, run: (s, e) => ({ fed: s.fed + e.value }) } }, " +
    "render: ({ data }) => [text('fed ', 0, 0, 12), canvas(0, 0, 152, 72, c => c.fill(rect(0, 0, data.fed.length + 1, 4), 'primary'), { id: 'art' })] });"

private fun Scene.says(): String = nodes.single().text!!.text

private class FriendRoom(val log: SimRoom, val me: SimDevice, val account: AccountId) : TileRooms {
    private val tick = MutableStateFlow(0)
    override val changes: Flow<Unit> = tick.map { }
    var incognito = false
    val wrote = mutableListOf<Content>()
    var drawn = emptyList<HeldDrawing>()

    override fun drawings(room: RoomId, owner: AccountId) = mapOf(PET to drawn)

    var named = mapOf(FriendTile(HOME, MAYA, PET) to emptySet<ByteString>())

    override fun cardTiles() = named

    fun arrived() {
        me.read()
        tick.update { it + 1 }
    }

    override fun shown() = mapOf(HOME to emptySet<String>())

    override fun kept() = emptySet<String>()

    override fun silent() = incognito

    override fun published(room: RoomId) = emptySet<String>()

    var reads = 0
        private set

    override fun held(room: RoomId, tile: String, unwritten: TileTouches?, owner: AccountId?): HeldTile {
        reads++
        return me.held(unwritten?.let { Content(tile_touches = it) })
    }

    override fun touchesKeys(room: RoomId) = me.touchesKeys()

    override fun account() = account

    override fun people(room: RoomId, owner: AccountId?) = namesByWho(listOf(MAYA, SASHA), owner) { if (it == MAYA) "Maya" else "Sasha" }

    override suspend fun head(room: RoomId): LogHead {
        me.read()
        return log.headOf()
    }

    override suspend fun write(room: RoomId, content: Content) {
        wrote += content
        me.queue(content)
        me.send()
        tick.update { it + 1 }
    }

    override suspend fun restate(room: RoomId, content: Content) = write(room, content)

    override fun unsent(room: RoomId, tile: String) = false
}

private class TileOwner(private val log: SimRoom, val thread: CoroutineDispatcher) {
    val device = log.device(MAYA, "laptop")

    fun publishes(code: String = PROGRAM, rev: Long = 1, runtime: Int = TILE_RUNTIME, tone: String = "") {
        device.queue(Content(tile_view = TileView(tile = PET, code = code, rev = rev, runtime = runtime, tone = tone)))
        device.queue(Content(tile_snapshot = TileSnapshot(tile = PET, rev = rev, round = roundAfter(null, log.now))))
        device.send()
    }
}

private class Friend(private val scope: TestScope, val log: SimRoom, account: AccountId = SASHA, private val thread: CoroutineDispatcher? = null) {
    private val env = scope.testEnv()
    val rooms = FriendRoom(log, log.device(account, "phone"), account)
    val elements = MutableStateFlow<RoomElements>(emptyMap())
    val atHand = MutableStateFlow(true)
    val engines = mutableListOf<TileEngine>()

    /** What each reading of the clock takes, so that engine runs cost time. */
    var cost = Duration.ZERO

    /** What each call to the engine waits for its thread. */
    var queued = Duration.ZERO
    private var spent = Duration.ZERO
    val tiles = FriendTiles(env, rooms, elements, atHand, { log.now }, ::engine, ::clock)

    val loop = scope.backgroundScope.launch { tiles.run() }

    private fun engine(tile: String, code: String) =
        TileEngine(tile, code, thread = thread ?: BusyThread(StandardTestDispatcher(scope.testScheduler)), clock = ::clock).also { engines += it }

    private fun clock(): Duration {
        spent += cost
        return env.clock.monotonic() + spent
    }

    @OptIn(InternalCoroutinesApi::class)
    private inner class BusyThread(private val inner: CoroutineDispatcher) :
        CoroutineDispatcher(),
        Delay by (inner as Delay) {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            spent += queued
            inner.dispatch(context, block)
        }
    }

    private val ownersEngine = TileEngine(PET, PROGRAM, thread = StandardTestDispatcher(scope.testScheduler))

    private val ownersLog = log.device(MAYA, "reader")

    /** The name of the state the owner shows, having read the log as it is now. */
    suspend fun ownersState(): Long {
        ownersLog.read()
        return ownersLog.held().shown(ownersEngine)?.stateHash() ?: 0L
    }

    /** The owner's scene as it arrives, drawn from the state `from`. */
    suspend fun ownerDraws(word: String, from: Long? = null) {
        val input = TileInput(SMALL.cols, SMALL.rows, log.now.toEpochMilliseconds(), remembered = TileState(keys = mapOf("fed" to word)))
        val scene = (ownersEngine.render(input) as TileResult.Ok).value
        val drawing = SceneDrawing(
            tile = PET,
            scene = scene,
            observed_at = wireOf(log.now),
            cols = SMALL.cols,
            rows = SMALL.rows,
            state = from ?: ownersState(),
        )
        val element = sceneElement(PET, listOf(drawing))!!
        elements.value = mapOf(HOME to mapOf(MAYA to mapOf(DeviceId("laptop".encodeUtf8()) to mapOf(ElementId(element.id) to element))))
        scope.runCurrent()
    }

    fun arrived() {
        rooms.arrived()
        scope.runCurrent()
    }

    val picture: String? get() = tiles.pictures.value[TILE]?.scenes?.getValue(SMALL)?.says()

    val runs get() = engines.sumOf { it.runs.value }

    suspend fun feeds(word: String): FriendTouch? {
        val answer = tiles.touch(TILE, "feed", JsonPrimitive(word))
        scope.runCurrent()
        return answer
    }

    val written get() = rooms.wrote.mapNotNull { it.tile_touches }

    suspend fun pictureSays(text: String) {
        tiles.pictures.first { it[TILE]?.scenes?.getValue(SMALL)?.says() == text }
    }
}

private class Friends(scope: TestScope, thread: CoroutineDispatcher? = null) {
    val log = SimRoom()
    val owner = TileOwner(log, StandardTestDispatcher(scope.testScheduler))
    val friend = Friend(scope, log, thread = thread)

    suspend fun starts(code: String = PROGRAM, rev: Long = 1, runtime: Int = TILE_RUNTIME, tone: String = "") {
        owner.publishes(code, rev, runtime, tone)
        friend.arrived()
        friend.ownerDraws("")
    }

    /** The owner comes, runs the waiting touches and writes the state that covers them. */
    suspend fun ownerFolds() {
        log.pass(1.minutes)
        owner.device.read()
        TileEngine(PET, PROGRAM, thread = owner.thread).use { owner.device.fold(it) }
        owner.device.send()
        friend.arrived()
    }

    /** Another device of a friend, whose touch reaches the log. */
    fun touched(word: String, by: AccountId = AccountId("den".encodeUtf8())) {
        val device = log.device(by, "tablet-$word")
        device.read()
        check(device.touch("feed", word))
        device.send()
        friend.arrived()
    }
}

class FriendTilesTest {
    @Test
    fun aCanvasAFriendTouchedIsDrawnHereWithItsOutlinesUntilTheOwnerFolds() = runTest {
        val room = Friends(this)
        room.starts(CUP)

        room.touched("oats")

        val art = room.friend.tiles.canvases.value.getValue(CanvasSlot(PET, SMALL, HOME, MAYA))
        assertTrue(art.outlines.isNotEmpty())
        assertEquals("fed ", room.friend.picture)

        room.ownerFolds()
        runCurrent()

        assertTrue(room.friend.tiles.canvases.value.isEmpty())
    }

    @Test
    fun aPublishedDrawingStandsInPlaceOfTheOwnersSceneUntilItIsWithdrawn() = runTest {
        val friend = Friend(this, SimRoom())
        friend.ownerDraws("old")

        val canvas = SceneNode(id = "art", canvas = SceneCanvas())
        friend.rooms.drawn = listOf(publishedDrawing(scene("new").let { it.copy(nodes = it.nodes + canvas) }))
        friend.arrived()

        assertEquals("new", friend.picture)
        assertTrue(CanvasSlot(PET, SMALL, HOME, MAYA) in friend.tiles.canvases.value)

        val withdrawn = friend.rooms.drawn.single().let { HeldDrawing(it.device, it.drawing, withdrawal = TileWithdrawal(PET, seq = 1)) }
        friend.rooms.drawn = listOf(withdrawn)
        friend.arrived()

        assertTrue(friend.tiles.pictures.value.isEmpty())
        assertTrue(friend.tiles.canvases.value.isEmpty())
    }

    @Test
    fun aDrawingWithNoSceneOfTheOwnerUnderItMakesTheTileAndOneOfAnUnnamedTileDoesNot() = runTest {
        val friend = Friend(this, SimRoom())
        friend.rooms.drawn = listOf(publishedDrawing(scene("new")))
        friend.arrived()

        val element = friend.elements.value.withPictures(friend.tiles.pictures.value).getValue(HOME).getValue(MAYA).values.single().values.single()
        assertEquals("new", element.scene?.drawings?.single()?.scene?.says())

        friend.rooms.named = emptyMap()
        friend.arrived()

        assertTrue(friend.tiles.pictures.value.isEmpty())
    }

    @Test
    fun aDrawingComesBackWhenATimedWithdrawalEnds() = runTest {
        val friend = Friend(this, SimRoom())
        val drawing = publishedDrawing(scene("new"))
        val until = wireOf(friend.log.now + 5.minutes)
        friend.rooms.drawn = listOf(HeldDrawing(drawing.device, drawing.drawing, withdrawal = TileWithdrawal(PET, seq = Long.MAX_VALUE, until = until)))
        friend.arrived()
        assertTrue(friend.tiles.pictures.value.isEmpty())

        friend.log.pass(6.minutes)
        advanceTimeBy(6.minutes)
        runCurrent()

        assertTrue(friend.tiles.pictures.value.isNotEmpty())
    }

    @Test
    fun aDrawingOfALaterFormatLeavesTheTileWithNoScene() = runTest {
        val friend = Friend(this, SimRoom())
        friend.ownerDraws("old")

        friend.rooms.drawn = listOf(publishedDrawing(scene("new"), format = TILE_FORMAT + 1))
        friend.arrived()

        val shown = friend.elements.value.withPictures(friend.tiles.pictures.value)
        val element = shown.getValue(HOME).getValue(MAYA).values.single().values.single()
        assertTrue(element.scene?.drawings.orEmpty().isEmpty())
    }

    @Test
    fun aProgramOfTheNewApiThatAsksForAnAgeIsDrawnAtAFriend() = runTest {
        TileApi.builtAs("0-dev")
        val room = Friends(this)
        room.starts(
            "tile({ api: 2, state: { fed: '' }, sample: { gpu: { load: 1 } }, " +
                "on: { feed: { friends: true, run: (s, e) => ({ fed: s.fed + e.value }) } }, " +
                "render: ({ data, inputs }) => [text(data.fed + ' ' + inputs.gpu.stale, 0, 0, 12)] });",
        )

        room.touched("oats")

        assertEquals("oats false", room.friend.picture)
    }

    @Test
    fun aTouchThatWaitsForTheOwnerIsDrawnHere() = runTest {
        val room = Friends(this)
        room.starts()
        assertEquals(0, room.friend.runs)

        room.touched("oats")

        assertEquals("fed oats", room.friend.picture)
    }

    @Test
    fun aTileNobodyTouchedCostsNoReadOfItsRoom() = runTest {
        val room = Friends(this)

        room.starts()

        assertEquals(0, room.friend.rooms.reads)
    }

    @Test
    fun nothingRunsWhileTheAppIsNotInFront() = runTest {
        val room = Friends(this)
        room.starts()
        room.friend.atHand.value = false

        room.touched("oats")
        assertEquals(0, room.friend.runs)

        room.friend.atHand.value = true
        runCurrent()
        assertEquals("fed oats", room.friend.picture)
    }

    @Test
    fun anOpenedTileWithNothingWaitingLoadsItsEngineAndKeepsTheOwnersScene() = runTest {
        val room = Friends(this)
        room.starts()

        backgroundScope.launch { room.friend.tiles.keepOpen(TILE) }
        runCurrent()
        assertTrue(room.friend.engines.single().loaded)
        room.friend.ownerDraws("in the owner's colours")
        room.friend.ownerDraws("after a tap of the owner that has not arrived here", from = 42)

        assertNull(room.friend.picture)
        assertEquals(1, room.friend.runs)
    }

    @Test
    fun theEnginesCloseWhenTheLoopEnds() = runTest {
        val room = Friends(this)
        room.starts()
        backgroundScope.launch { room.friend.tiles.keepOpen(TILE) }
        runCurrent()
        val engine = room.friend.engines.single()
        assertTrue(engine.loaded)

        room.friend.loop.cancel()
        runCurrent()

        assertFalse(engine.loaded)
    }

    @Test
    fun aDescribeThatRanOutOfTimeIsAskedAgainAfterTheNextChange() = runTest {
        val room = Friends(this, Dispatchers.IO.limitedParallelism(1))
        val slowUntil = (room.log.now + 30.minutes).toEpochMilliseconds()
        room.starts(PROGRAM.replace("sample: {}", "sample: t => { if (t < $slowUntil) for (;;) {} return {}; }"))
        room.touched("a")
        room.friend.engines.single().runs.first { it >= 2 }

        room.log.pass(1.hours)
        room.touched("b")

        room.friend.pictureSays("fed ab")
    }

    @Test
    fun theOwnersSceneWithTheTouchTakesOverBeforeTheCoveringState() = runTest {
        val room = Friends(this)
        room.starts()
        room.touched("oats")

        room.log.pass()
        room.friend.ownerDraws("oats, in the owner's colours")
        assertNull(room.friend.picture)

        room.ownerFolds()
        assertNull(room.friend.picture)
    }

    @Test
    fun newDataDrawnBeforeTheTouchReachedTheOwnerIsNoStepBack() = runTest {
        val room = Friends(this)
        room.starts()
        val before = room.friend.ownersState()
        room.friend.feeds("a")

        room.friend.ownerDraws("new data", from = before)
        assertEquals("fed a", room.friend.picture)
        room.ownerFolds()
        assertEquals("fed a", room.friend.picture)

        room.friend.ownerDraws("a and new data")
        assertNull(room.friend.picture)
    }

    @Test
    fun anUndoWhileTheOwnersSceneHasTheTouchShowsTheStateWithoutIt() = runTest {
        val room = Friends(this)
        room.starts()
        val fed = assertIs<FriendTouch.Taken>(room.friend.feeds("a"))
        room.friend.ownerDraws("a")
        assertNull(room.friend.picture)

        room.friend.tiles.undo(TILE, fed.n)
        advanceTimeBy(4.seconds)
        assertEquals("fed ", room.friend.picture)

        room.friend.ownerDraws("")
        assertNull(room.friend.picture)
    }

    @Test
    fun aFriendDrawsWithTheOwnersTone() = runTest {
        val room = Friends(this)
        val plated = PROGRAM.replace("render: ({ data }) => [", "render: ({ data }) => ({ plate: tones('primary').plate, nodes: [")
            .replace("0, 0, 12)] });", "0, 0, 12)] }) });")
        room.starts(plated, tone = "tertiary")

        room.touched("a")

        assertEquals("tertiaryContainer", room.friend.tiles.pictures.value[TILE]?.scenes?.getValue(SMALL)?.plate)
    }

    @Test
    fun theStateThatComesBeforeTheOwnersSceneMakesNoStepBack() = runTest {
        val room = Friends(this)
        room.starts()
        room.touched("oats")

        room.ownerFolds()
        assertEquals("fed oats", room.friend.picture)

        room.friend.ownerDraws("oats, in the owner's colours")
        assertNull(room.friend.picture)
    }

    @Test
    fun theOwnersSceneThatShowsTheSameTakesOverOnceNothingWaits() = runTest {
        val room = Friends(this)
        room.starts()
        room.touched("oats")
        room.ownerFolds()

        room.friend.ownerDraws("oats", from = 0)

        assertNull(room.friend.picture)
    }

    @Test
    fun aViewOfAnotherRevisionThanTheStateOrOfAnotherRuntimeIsNotRun() = runTest {
        val room = Friends(this)
        room.starts(runtime = TILE_RUNTIME + 1)
        room.touched("oats")
        assertEquals(0, room.friend.runs)

        room.owner.device.queue(Content(tile_view = TileView(tile = PET, code = PROGRAM, rev = 2, runtime = TILE_RUNTIME)))
        room.owner.device.send()
        room.friend.arrived()

        assertEquals(0, room.friend.runs)
        assertNull(room.friend.picture)
    }

    @Test
    fun overTheMinutesShareTheLastPictureStaysAndGoesOnWhenTheMinuteAllows() = runTest {
        val room = Friends(this)
        room.starts()
        room.touched("a")

        room.friend.cost = 1.seconds
        room.touched("b")
        room.friend.cost = Duration.ZERO
        val runs = room.friend.runs
        room.touched("c")
        assertEquals("fed ab", room.friend.picture)
        assertEquals(runs, room.friend.runs)

        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals("fed abc", room.friend.picture)
    }

    @Test
    fun aFriendsTileIsDrawnAtOnceThoughItsEngineWaitedLongForItsThread() = runTest {
        val room = Friends(this)
        room.starts()
        room.friend.queued = 2.seconds
        backgroundScope.launch { room.friend.tiles.keepOpen(TILE) }
        runCurrent()

        room.touched("a")

        assertEquals("fed a", room.friend.picture)
    }

    @Test
    fun aViewThatFailsLeavesTheLastPictureAndIsTriedAgainAfterTheNextChangeOnly() = runTest {
        val room = Friends(this)
        room.starts(PROGRAM.replace("render: ({ data }) => ", "render: ({ data }) => data.fed === 'ab' ? null.x : "))
        room.touched("a")
        room.touched("b")
        assertEquals("fed a", room.friend.picture)
        val runs = room.friend.runs

        room.friend.arrived()
        assertEquals(runs, room.friend.runs)

        room.touched("c")
        assertEquals("fed abc", room.friend.picture)
    }

    @Test
    fun aViewThatDoesNotLoadLeavesTheOwnersScene() = runTest {
        val room = Friends(this)
        room.starts("tile({")

        room.touched("a")
        room.touched("b")

        assertNull(room.friend.picture)
        assertEquals(0, room.friend.runs)
    }

    @Test
    fun friendsTouchingWhileTheOwnerIsAwaySeeTheSameScene() = runTest {
        val room = Friends(this)
        room.starts()
        val other = Friend(this, room.log, DEN)
        other.arrived()
        other.ownerDraws("")

        assertIs<FriendTouch.Taken>(room.friend.feeds("a"))
        assertEquals("fed a", room.friend.picture)
        other.arrived()
        assertEquals("fed a", other.picture)
        other.feeds("b")
        room.friend.arrived()

        assertEquals("fed ab", room.friend.picture)
        assertEquals("fed ab", other.picture)
    }

    @Test
    fun touchesAreShownAtOnceAndWrittenAtMostOnceInThreeSeconds() = runTest {
        val room = Friends(this)
        room.starts()

        room.friend.feeds("a")
        room.friend.feeds("b")
        room.friend.feeds("c")
        assertEquals("fed abc", room.friend.picture)
        assertEquals(1, room.friend.written.size)

        advanceTimeBy(4.seconds)
        assertEquals(2, room.friend.written.size)
        assertEquals(listOf("a", "b", "c"), room.friend.written.last().touches.map { it.text })
    }

    @Test
    fun anActClosedToFriendsAndAValueOverTheBoundSendNothing() = runTest {
        val room = Friends(this)
        room.starts()

        assertEquals(FriendTouch.NotForFriends, room.friend.tiles.touch(TILE, "wipe", null))
        assertNull(room.friend.feeds("x".repeat(65)))
        runCurrent()

        assertEquals(emptyList(), room.friend.written)
        assertNull(room.friend.picture)
    }

    @Test
    fun theHundredAndFirstTouchWaitsForTheOwner() = runTest {
        val room = Friends(this)
        room.starts()
        repeat(100) { assertIs<FriendTouch.Taken>(room.friend.tiles.touch(TILE, "feed", JsonPrimitive("a"))) }

        assertEquals(FriendTouch.WaitsForOwner, room.friend.feeds("a"))
        assertEquals("fed " + "a".repeat(100), room.friend.picture)

        room.ownerFolds()
        assertIs<FriendTouch.Taken>(room.friend.feeds("b"))
    }

    @Test
    fun anUndoTakesBackTheTouchesOfThisDeviceOnly() = runTest {
        val room = Friends(this)
        room.starts()
        val first = assertIs<FriendTouch.Taken>(room.friend.feeds("a"))
        room.touched("b")
        room.friend.feeds("c")
        assertEquals("fed abc", room.friend.picture)

        room.friend.tiles.undo(TILE, first.n)
        advanceTimeBy(4.seconds)

        assertEquals("fed b", room.friend.picture)
        assertEquals(emptyList(), room.friend.written.last().touches)
    }

    @Test
    fun inIncognitoNoTouchLeavesTheDevice() = runTest {
        val room = Friends(this)
        room.starts()
        room.friend.feeds("a")
        room.friend.feeds("b")
        room.friend.rooms.incognito = true

        assertNull(room.friend.feeds("c"))
        advanceTimeBy(10.seconds)
        room.friend.tiles.flush()

        assertEquals(1, room.friend.written.size)
    }

    @Test
    fun aViewThatNeverEndsIsStoppedAndTheNextChangeIsDrawn() = runTest {
        val room = Friends(this, Dispatchers.IO.limitedParallelism(1))
        room.starts(PROGRAM.replace("render: ({ data }) => ", "render: ({ data }) => data.fed === 'ax' ? (() => { for (;;) {} })() : "))
        room.touched("a")
        room.friend.pictureSays("fed a")
        val runs = room.friend.engines.single().runs.value

        room.touched("x")
        room.friend.engines.single().runs.first { it >= runs + 2 }
        room.touched("b")

        room.friend.pictureSays("fed axb")
    }
}

private fun momentsDrawing(from: Instant, vararg moments: Pair<Duration, String>, until: Duration): HeldDrawing {
    fun words(text: String) = SceneNode(id = "a", text = SceneText(text = text))
    val later = moments.drop(1).map { (_, text) -> SceneStep(nodes = listOf(SceneChange(node = words(text)))) }
    val first = Scene(nodes = listOf(words(moments.first().second)))
    val art = TileArt(sizes = listOf(ArtSize(cols = SMALL.cols, rows = SMALL.rows, scene = first, later = later)))
    val drawing = TileDrawing(
        tile = PET,
        seq = 1,
        format = TILE_FORMAT,
        starts = moments.map { wireOf(from + it.first) },
        valid_until = wireOf(from + until),
        art = checkNotNull(packedArt(art, starts = moments.size)),
    )
    return HeldDrawing(LAPTOP.bytes, drawing)
}

class FriendTilesMomentsTest {
    private fun TestScope.asleep(): Friend {
        val friend = Friend(this, SimRoom())
        friend.rooms.drawn = listOf(
            momentsDrawing(friend.log.now, Duration.ZERO to "monday", 2.hours to "tuesday", until = 26.hours),
        )
        friend.arrived()
        return friend
    }

    private fun TestScope.pass(friend: Friend, by: Duration) {
        friend.log.pass(by)
        advanceTimeBy(by)
        runCurrent()
    }

    @Test
    fun midnightComesWithAllDevicesAsleep() = runTest {
        val friend = asleep()
        assertEquals("monday", friend.picture)

        pass(friend, 2.hours - 1.seconds)
        assertEquals("monday", friend.picture)
        pass(friend, 1.seconds)

        assertEquals("tuesday", friend.picture)
    }

    @Test
    fun theMomentIsPickedByServerTimeNotTheViewersClock() = runTest {
        val friend = asleep()

        advanceTimeBy(5.hours)
        friend.arrived()
        assertEquals("monday", friend.picture)
        friend.log.pass(2.hours)
        friend.arrived()

        assertEquals("tuesday", friend.picture)
    }

    @Test
    fun pastTheLastMomentTheDrawingStaysAndIsOld() = runTest {
        val friend = asleep()
        val start = friend.log.now

        pass(friend, 2.hours)
        pass(friend, 72.hours)

        assertEquals("tuesday", friend.picture)
        val drawn = checkNotNull(friend.tiles.pictures.value.getValue(TILE).drawn)
        assertEquals(start to start + 26.hours, drawn.since to drawn.until)
    }

    @Test
    fun aRenewalMovesTheNextMomentAndTheEnd() = runTest {
        val friend = asleep()
        val start = friend.log.now
        val held = friend.rooms.drawn.single()
        val starts = listOf(start, start + 5.hours).map(::wireOf)
        val renewal = TileRenewal(tile = PET, rev = 0, seq = 2, starts = starts, valid_until = wireOf(start + 50.hours))

        friend.rooms.drawn = listOf(HeldDrawing(held.device, held.drawing, renewal))
        friend.arrived()
        pass(friend, 2.hours)
        assertEquals("monday", friend.picture)
        pass(friend, 3.hours)

        assertEquals("tuesday", friend.picture)
        assertEquals(start + 50.hours, friend.tiles.pictures.value.getValue(TILE).drawn?.until)
    }
}

private val LARGE = TileSize(2, 2)
private val PHONE = DeviceId("phone".encodeUtf8())
private val LAPTOP = DeviceId("laptop".encodeUtf8())

private fun scene(text: String) = Scene(nodes = listOf(SceneNode(text = SceneText(text = text))))

private fun publishedDrawing(scene: Scene, format: Int = TILE_FORMAT): HeldDrawing {
    val art = TileArt(sizes = listOf(ArtSize(cols = SMALL.cols, rows = SMALL.rows, scene = scene)))
    val drawing = TileDrawing(
        tile = PET,
        seq = 1,
        format = format,
        starts = listOf(wireOf(Instant.fromEpochSeconds(1))),
        art = checkNotNull(packedArt(art, starts = 1)),
    )
    return HeldDrawing(LAPTOP.bytes, drawing)
}

private fun element(tile: String, vararg scenes: Pair<TileSize, Scene>): Pair<ElementId, Element> {
    val drawings = scenes.map { (size, scene) ->
        SceneDrawing(tile = tile, scene = scene, observed_at = wireOf(Instant.fromEpochSeconds(1)), cols = size.cols, rows = size.rows)
    }
    val element = checkNotNull(sceneElement(tile, drawings))
    return ElementId(element.id) to element
}

private fun sections(vararg devices: Pair<DeviceId, Map<ElementId, Element>>): RoomElements = mapOf(HOME to mapOf(MAYA to mapOf(*devices)))

internal fun TestScope.idleFriendTiles(): FriendTiles = Friend(this, SimRoom()).tiles

class FriendTileFacadeTest {
    @Test
    fun aTouchOnAMembersTileIsAnsweredAndTakenBackByItsUndo() = runTest {
        val room = Friends(this)
        room.starts()
        val tiles = Factory(this, friends = room.friend.tiles).tiles

        assertEquals(TileTouched.NotForFriends, tiles.touchTile(TILE, "wipe"))
        room.friend.rooms.incognito = true
        assertNull(tiles.touchTile(TILE, "feed", KnobValue.Word("oats")))
        room.friend.rooms.incognito = false
        val taken = assertIs<TileTouched.Taken>(tiles.touchTile(TILE, "feed", KnobValue.Word("oats")))
        runCurrent()
        assertEquals(PET, taken.undo.tile)
        assertEquals("fed oats", room.friend.picture)

        tiles.undoTile(taken.undo)
        runCurrent()

        assertNull(room.friend.picture)
    }

    @Test
    fun aTouchThatNoLongerFitsIsAnsweredAsWaitingForTheOwner() = runTest {
        val room = Friends(this)
        room.starts()
        val tiles = Factory(this, friends = room.friend.tiles).tiles
        repeat(100) { assertIs<TileTouched.Taken>(tiles.touchTile(TILE, "feed", KnobValue.Word("a"))) }

        assertEquals(TileTouched.WaitsForOwner, tiles.touchTile(TILE, "feed", KnobValue.Word("a")))
    }

    @Test
    fun aMembersTileStaysOpenUntilItsLastHolderLeaves() = runTest {
        val room = Friends(this)
        room.starts()
        val tiles = Factory(this, friends = room.friend.tiles).tiles
        val card = backgroundScope.launch { tiles.keepTileOpen(TILE) }
        val sheet = backgroundScope.launch { tiles.keepTileOpen(TILE) }
        runCurrent()
        val engine = room.friend.engines.single()
        assertTrue(engine.loaded)

        card.cancel()
        runCurrent()
        assertTrue(engine.loaded)

        sheet.cancel()
        runCurrent()
        assertFalse(engine.loaded)
    }
}

class FriendPicturesTest {
    @Test
    fun aPictureTakesThePlaceOfItsSizeOnEveryDeviceThatHasTheTile() {
        val owners = mapOf(element(PET, SMALL to scene("old"), LARGE to scene("old large")))
        val drawn = mapOf(element(PET, SMALL to scene("new"), LARGE to scene("old large")))

        val shown = sections(PHONE to owners, LAPTOP to owners).withPictures(mapOf(TILE to FriendPicture(mapOf(SMALL to scene("new")))))

        assertEquals(sections(PHONE to drawn, LAPTOP to drawn), shown)
    }

    @Test
    fun aPictureOfATileNoDeviceShowsAddsNothing() {
        val held = sections(PHONE to mapOf(element("cup", SMALL to scene("cup"))))
        val pictures = mapOf(
            TILE to FriendPicture(mapOf(SMALL to scene("new"))),
            FriendTile(RoomId("work".encodeUtf8()), MAYA, "cup") to FriendPicture(mapOf(SMALL to scene("new"))),
        )

        assertEquals(held, held.withPictures(pictures))
    }

    @Test
    fun aPictureThatDoesNotFitOneDeviceLeavesTheOwnersSceneOnAllOfThem() {
        val full = "x".repeat(8000)
        val others = (1..5).map { element("t$it", SMALL to scene(full)) }
        val pet = element(PET, SMALL to scene("old"))
        val held = sections(PHONE to (listOf(pet) + others).toMap(), LAPTOP to mapOf(pet))
        val pictures = mapOf(
            TILE to FriendPicture(mapOf(SMALL to scene(full))),
            FriendTile(HOME, MAYA, "t1") to FriendPicture(mapOf(SMALL to scene("new"))),
        )

        val devices = held.withPictures(pictures).getValue(HOME).getValue(MAYA)

        fun texts(device: DeviceId) = devices.getValue(device).values.map { it.scene!!.drawings.single().scene!!.nodes.single().text!!.text }
        assertEquals(listOf("old", "new", full, full, full, full), texts(PHONE))
        assertEquals(listOf("old"), texts(LAPTOP))
    }
}
