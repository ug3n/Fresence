package app.fresence.client.tiles.drawings

import app.fresence.client.identity.LoggedObject
import app.fresence.client.store.unpackedArt
import app.fresence.client.testEnv
import app.fresence.model.RoomId
import app.fresence.model.accountKey
import app.fresence.model.shownDrawing
import app.fresence.model.toWire
import fresence.content.v1.AccountEntry
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.OpenTile
import fresence.content.v1.Outline
import fresence.content.v1.ProgramTile
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneStep
import fresence.content.v1.TileArt
import fresence.content.v1.TileSize
import fresence.content.v1.Widget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import fresence.content.v1.AccountContent as ContentBlob

private const val TILE = "water"
private val room = RoomId("room".encodeUtf8())
private val placed = Widget(program = ProgramTile(tile = TILE))
private val carded = Card(layout = Layout(row = listOf(placed)))

private fun picture(plate: String) = TileArt(sizes = listOf(TileSize(cols = 2, rows = 2, scene = Scene(plate = plate))))

@OptIn(ExperimentalCoroutinesApi::class)
private class Account(private val scope: TestScope) {
    val env = scope.testEnv()
    private val log = mutableMapOf<String, LoggedObject>()
    private val writes = mutableListOf<Pair<ByteString, Content>>()
    private val tick = MutableStateFlow(0)
    private var seq = 0L

    init {
        say(AccountEntry(name = "main_card", content = ContentBlob(main_card = carded)))
    }

    fun say(entry: AccountEntry) {
        seq++
        log[accountKey(entry)] = LoggedObject(accountKey(entry), seq, Content(account = entry), null, seq)
        tick.update { it + 1 }
    }

    fun place(card: Card) = say(AccountEntry(name = "main_card", content = ContentBlob(main_card = card)))

    fun settle(time: Duration = 10.seconds) {
        scope.advanceTimeBy(time)
        scope.runCurrent()
    }

    val wrote get() = writes.map { (device, content) -> device.utf8() to content.kind() }

    private fun Content.kind() = when {
        tile_drawing != null -> "drawing"
        tile_renewal != null -> "renewal"
        else -> "withdrawal"
    }

    private fun held() = heldDrawings(writes)[TILE].orEmpty()

    val drawing get() = shownDrawing(held(), env.clock.now())?.drawing

    val plate get() = drawing?.let { unpackedArt(it.art)?.sizes?.single()?.scene?.plate }

    inner class Device(name: String, gap: Duration) : DrawingRooms {
        private val id = name.encodeUtf8()
        private val drawings = TileDrawings(env, this, env.clock::now, gap = { gap })
        private val queue = mutableListOf<Content>()
        private var job = scope.backgroundScope.launch { drawings.run() }
        var online = true
            set(value) {
                field = value
                if (value) queue.forEach { post(it) }
            }
        var waits = false
            set(value) {
                field = value
                tick.update { it + 1 }
            }

        override val changes: Flow<Unit> = tick.map { }

        fun draw(plate: String, life: Duration = 1.hours) = offer(Timeline(picture(plate), listOf(env.clock.now()), env.clock.now() + life))

        fun offer(line: Timeline) = drawings.offer(TILE, DrawnTile(mapOf(null to line)))

        fun off() = job.cancel()

        override fun device() = id

        override fun rooms(): Map<RoomId, DrawingRoom> {
            val mine = queue.map { id to it }
            val now = env.clock.now()
            return mapOf(room to DrawingRoom(heldDrawings(writes + mine), setOf(TILE), { !waits }) { hideOf(log, room, it, now) })
        }

        override suspend fun place(room: RoomId) = ReadPlace(seq, 0)

        override suspend fun write(room: RoomId, content: Content) {
            if (online) post(content) else queue += content
        }

        private fun post(content: Content) {
            writes += id to content
            tick.update { it + 1 }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TileDrawingsTest {
    @Test
    fun aWaitingDeviceNeitherDrawsNorWithdrawsUntilItsWaitEnds() = runTest {
        val account = Account(this)
        val phone = account.Device("phone", 1.seconds).also { it.draw("full") }
        account.settle()
        phone.off()

        val tablet = account.Device("tablet", 1.seconds).also { it.waits = true }
        tablet.draw("empty")
        account.settle()
        account.place(Card())
        account.settle()
        assertEquals(listOf("phone" to "drawing"), account.wrote)

        tablet.waits = false
        account.settle()
        assertEquals(listOf("phone" to "drawing", "tablet" to "withdrawal"), account.wrote)
    }

    @Test
    fun oneDeviceDrawsAndTheOtherStaysQuiet() = runTest {
        val account = Account(this)
        val devices = listOf(account.Device("phone", 1.seconds), account.Device("laptop", 2.seconds))
        devices.forEach { it.draw("full") }
        account.settle()

        account.say(AccountEntry(name = "tile_states", key = "other", content = ContentBlob()))
        account.settle()

        assertEquals(listOf("phone" to "drawing"), account.wrote)
        assertEquals("full", account.plate)
    }

    @Test
    fun aHiddenTileIsWithdrawnOnceAndDrawnAgainWhenShown() = runTest {
        val account = Account(this)
        val devices = listOf(account.Device("phone", 1.seconds), account.Device("laptop", 2.seconds))
        devices.forEach { it.draw("full") }
        account.settle()

        account.place(Card(layout = Layout()))
        account.settle()
        assertNull(account.plate)

        account.place(carded)
        account.settle()

        assertEquals("full", account.plate)
        assertEquals(listOf("phone" to "drawing", "phone" to "withdrawal", "phone" to "drawing"), account.wrote)
    }

    @Test
    fun aHideWithTheLastDrawerOffIsWithdrawnByADeviceThatDrawsNothing() = runTest {
        val account = Account(this)
        val phone = account.Device("phone", 1.seconds)
        account.Device("laptop", 2.seconds)
        phone.draw("private")
        account.settle()
        phone.online = false
        phone.draw("private, later")
        account.settle()
        phone.off()

        account.say(AccountEntry(name = "tiles", key = TILE))
        account.settle()
        phone.online = true

        assertEquals("laptop" to "withdrawal", account.wrote[1])
        assertEquals("phone" to "drawing", account.wrote.last())
        assertNull(account.plate)
    }

    @Test
    fun aTileOffTheCardAndOpenToTheRoomIsNotWithdrawn() = runTest {
        val account = Account(this)
        account.Device("phone", 1.seconds).draw("full")
        account.settle()

        val open = OpenTile(widget = placed, rooms = listOf(room.bytes))
        account.say(AccountEntry(name = "open_tiles", key = TILE, content = ContentBlob(open_tiles = mapOf(TILE to open))))
        account.place(Card(layout = Layout()))
        account.settle()

        assertEquals("full", account.plate)

        account.say(AccountEntry(name = "incognito", content = ContentBlob(incognito = Incognito(note = "away"))))
        account.settle()

        assertNull(account.plate)
    }

    @Test
    fun aTimedIncognitoEndsByItselfWithNoNewWrite() = runTest {
        val account = Account(this)
        account.Device("phone", 1.seconds).draw("full", life = 48.hours)
        account.settle()

        val end = account.env.clock.now() + 30.minutes
        account.say(AccountEntry(name = "incognito", content = ContentBlob(incognito = Incognito(until = end.toWire()))))
        account.settle()
        assertNull(account.plate)
        account.settle(1.hours)

        assertEquals("full", account.plate)
        assertEquals(listOf("phone" to "drawing", "phone" to "withdrawal"), account.wrote)
    }

    @Test
    fun anAgeChangeGivesOnlyARenewal() = runTest {
        val account = Account(this)
        val phone = account.Device("phone", 1.seconds)
        phone.draw("full")
        account.settle(30.minutes)
        val first = assertNotNull(account.drawing)
        val end = account.env.clock.now() + 1.hours

        phone.draw("full")
        account.settle(40.minutes)

        assertEquals(listOf("phone" to "drawing", "phone" to "renewal"), account.wrote)
        assertEquals(first.rev, account.drawing?.rev)
        assertEquals(end.toWire(), account.drawing?.valid_until)
    }

    @Test
    fun anotherCityReplacesTheWholeDrawing() = runTest {
        val account = Account(this)
        val phone = account.Device("phone", 1.seconds)
        phone.draw("oslo")
        account.settle(30.minutes)

        phone.draw("paris")
        account.settle()

        assertEquals(listOf("phone" to "drawing", "phone" to "drawing"), account.wrote)
        assertEquals("paris", account.plate)
    }

    @Test
    fun aDrawingGoesOutWithItsLaterStartsAndNotAgainWhenOnlyAMomentPassed() = runTest {
        val account = Account(this)
        val phone = account.Device("phone", 1.seconds)
        val start = account.env.clock.now()
        val day = picture("day")
        val both = day.copy(sizes = day.sizes.map { it.copy(later = listOf(SceneStep(plate = "dusk"))) })
        phone.offer(Timeline(both, listOf(start, start + 1.hours), start + 2.hours))
        account.settle()
        assertEquals(2, account.drawing?.starts?.size)
        assertEquals("dusk", account.drawing?.let { unpackedArt(it.art)?.shownAt(1)?.sizes?.single()?.scene?.plate })

        account.settle(1.hours)
        phone.offer(Timeline(picture("dusk"), listOf(account.env.clock.now()), start + 2.hours))
        account.settle()

        assertEquals(1, account.wrote.size)
    }

    @Test
    fun anOldDrawingWithNoNewDataIsNotWrittenOverAndOver() = runTest {
        val account = Account(this)
        account.Device("phone", 1.seconds).draw("full", life = 1.minutes)

        account.settle(3.hours)

        assertEquals(1, account.wrote.size)
    }

    @Test
    fun theSizesOfATileKeepTheirOwnOutlines() {
        fun sized(cols: Int, vararg verbs: String): TileArt {
            val fill = CanvasOp(fill = CanvasFill(outline = verbs.lastIndex))
            val scene = Scene(nodes = listOf(SceneNode(canvas = SceneCanvas(ops = listOf(fill)))))
            return TileArt(sizes = listOf(TileSize(cols = cols, rows = 1, scene = scene)), outlines = verbs.map { Outline(verbs = it) })
        }

        val art = merged(listOf(sized(1, "ML", "MQ"), sized(2, "MC", "ML")))

        val filled = art.sizes.map { size -> art.outlines[assertNotNull(size.scene?.nodes?.single()?.canvas?.ops?.single()?.fill).outline].verbs }
        assertEquals(listOf("MQ", "ML"), filled)
        assertEquals(3, art.outlines.size)
    }

    @Test
    fun aPatternInASizeOfATileKeepsItsOwnOutline() {
        fun patterned(cols: Int, mark: String): TileArt {
            val pattern = CanvasPattern(w = 4f, h = 4f, ops = listOf(CanvasOp(fill = CanvasFill(outline = 1))))
            val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(pattern = pattern)))
            val scene = Scene(nodes = listOf(SceneNode(canvas = SceneCanvas(ops = listOf(fill)))))
            return TileArt(sizes = listOf(TileSize(cols = cols, rows = 1, scene = scene)), outlines = listOf(Outline(verbs = "ML"), Outline(verbs = mark)))
        }

        val art = merged(listOf(patterned(1, "MQ"), patterned(2, "MC")))

        val marks = art.sizes.map { size ->
            val fill = assertNotNull(size.scene?.nodes?.single()?.canvas?.ops?.single()?.fill)
            art.outlines[assertNotNull(fill.paint?.pattern?.ops?.single()?.fill).outline].verbs
        }
        assertEquals(listOf("MQ", "MC"), marks)
    }
}
