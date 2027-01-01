package app.fresence.client.tiles

import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.collect.DevicePower
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.publish.Life
import app.fresence.client.testEnv
import app.fresence.client.tiles.drawings.DrawingOffers
import app.fresence.client.tiles.drawings.DrawnTile
import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.askedOf
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileDress
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.lookRef
import app.fresence.model.toWire
import com.squareup.wire.durationOfSeconds
import fresence.content.v1.Accessory
import fresence.content.v1.AllowedHost
import fresence.content.v1.Battery
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.InputValue
import fresence.content.v1.Load
import fresence.content.v1.LookRows
import fresence.content.v1.Media
import fresence.content.v1.Scene
import fresence.content.v1.Steps
import fresence.content.v1.Storage
import fresence.content.v1.TextTile
import fresence.content.v1.TileChoice
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileState
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import fresence.content.v1.TileInput as InputObject

private val small = TileSize(2, 1)
private const val SHOW = "render: ({ data, knobs, cols }) => ({ nodes: [text([data.load, knobs.unit, cols].join(' '), 0, 0, 12)] })"

private const val GAUGE = "tile({ sample: { load: 99 }, knobs: { unit: { value: 'pct' } }, $SHOW });"

private fun gauge(source: String) = TileProgram(code = GAUGE, source = "source({ $source });")

private const val MIXED = "tile({ sample: { gpu: { load: 9 }, rate: { load: 9 }, power: { level: 9 }, walk: { steps: 9 } }, render: ({ data }) => " +
    "[text([data.gpu?.load ?? '-', data.gpu?.failed ? 'failed' : '-', data.power?.level ?? '-', data.walk?.steps ?? '-'].join(' '), 0, 0, 12)] });"

private fun mixed(needs: String) = TileProgram(code = MIXED, source = "source({ needs: { $needs } });")

private val gpu = gauge("every: '1m', shell: 'gpu'")

private val own = "own".encodeUtf8()
private val laptopId = "laptop".encodeUtf8()

private fun OwnTile.withLineComputers(): OwnTile {
    val card = namedDevice?.bytes ?: own
    return if (lineComputers == LineComputers()) copy(lineComputers = LineComputers(own, card, setOf(own, card))) else this
}

private class Bench(scope: TestScope, first: OwnTile, sharing: TileSharing? = null, hasShell: Boolean = true, phone: Boolean = false) {
    val env = scope.testEnv()
    val power = MutableStateFlow(DevicePower())
    val sends = MutableSharedFlow<Unit>()
    val objects = MutableStateFlow(emptyList<InputObject>())
    val tiles = MutableStateFlow(mapOf("gpu" to first.withLineComputers()))
    val states = MutableStateFlow(emptyMap<String, TileState>())
    val readings = MutableStateFlow<Map<String, Element>?>(null)
    val elsewhere = MutableStateFlow<ReadingsByDevice>(emptyMap())
    val attention = MutableStateFlow(TileAttention.PRESENT)
    val asked = mutableListOf<Duration>()
    val ran = mutableListOf<String>()
    val sentHeaders = mutableListOf<Map<String, String>>()
    val askedAsTaken = mutableListOf<Boolean>()
    val drawings = mutableListOf<Map<TileSize, Scene>>()
    val account = MutableStateFlow<AccountReadings?>(null)
    val drawnLooks = mutableListOf<LookRows?>()
    val lives = mutableListOf<Life?>()
    val settles = mutableListOf<Duration>()
    val drawnFor = mutableMapOf<RoomId?, Map<TileSize, Scene>>()
    val namedFor = mutableMapOf<RoomId?, Long>()
    val offered = mutableListOf<DrawnTile>()
    var answer: suspend () -> String = { "${asked.size}" }

    /** The input objects that would go into the account group. */
    val written = mutableListOf<Any>()

    private suspend fun keep(input: InputObject) {
        written += input
        objects.update { held -> held.filterNot { it.device == input.device && it.input == input.input } + input }
    }

    private suspend fun source(name: String): String {
        ran += name
        asked += env.clock.monotonic()
        return answer()
    }

    val runtime = TileRuntime(
        env,
        tiles,
        states,
        readings,
        attention,
        TileShell { line, _ -> source(line) }.takeIf { hasShell },
        { url, taken ->
            askedAsTaken += taken
            source(url)
        },
        { address, taken ->
            askedAsTaken += taken
            sentHeaders += address.headers
            source(address.url.toString())
        },
        { _, scenes, settle, room, state, look, life ->
            lives += life
            if (life?.renewed == false && drawnFor[room] == scenes) return@TileRuntime
            drawnLooks += look
            namedFor[room] = state
            drawings += scenes
            drawnFor[room] = scenes
            settles += settle
        },
        Random(1),
        StandardTestDispatcher(scope.testScheduler),
        sharing,
        looks = { rows -> account.lookInputs(rows, env.clock::now) },
        elsewhere = elsewhere,
        inputStore = TileInputStore(objects = objects, sends = sends, write = ::keep, power = power, phone = phone),
        forRooms = object : DrawingOffers {
            override fun offer(tile: String, drawn: DrawnTile) {
                offered += drawn
            }

            override fun drop(tile: String) = Unit
        },
    )

    init {
        scope.backgroundScope.launch { runtime.run() }
        scope.runCurrent()
    }

    val status get() = runtime.status.value["gpu"]
    val texts get() = drawings.map { it.getValue(small).nodes.single().text!!.text }
    val offeredTexts get() = offered.map { it.lines.getValue(null).art.sizes.single().scene!!.nodes.single().text!!.text }

    fun laptopReads(load: Int, lineOf: ByteString? = laptopId) {
        val value = InputValue(data_ = mapOf("load" to load.toDouble()), at = env.clock.now().toWire())
        val asked = askedOf(tiles.value.getValue("gpu").program.source, "gpu", emptyMap(), lineOf)
        objects.value = listOf(InputObject(tile = "gpu", input = "gpu", device = laptopId, asked = asked, value_ = value))
    }

    fun edit(change: (OwnTile) -> OwnTile) {
        tiles.value = tiles.value.mapValues { change(it.value) }
    }
}

private val granted = listOf(
    AllowedHost(host = "example.com", settings = listOf("token", "nick")),
    AllowedHost(host = "example.org", settings = listOf("nick")),
)

private fun TestScope.bench(program: TileProgram = gpu, line: String? = "gpu", sharing: TileSharing? = null, allowed: List<AllowedHost> = granted) =
    Bench(this, OwnTile(program, setOf(small), setOfNotNull(line), senders = setOf("there".encodeUtf8().hex()), decidedHosts = allowed, taken = false), sharing)

private const val FEEDER =
    "tile({ sample: { load: '1' }, state: { fed: 0 }, on: { feed: { friends: true, label: 'Feed', run: s => s } }, " +
        "render: ({ data }) => [text([String(data.load).length, data.fed].join(' '), 0, 0, 12)] });"

private class Sharing(rooms: Map<RoomId, TileState>, people: Map<RoomId, Map<String, String>> = emptyMap()) : TileSharing {
    private val held = MutableStateFlow(rooms.mapValues { (room, state) -> RoomTile(state, people[room].orEmpty()) })
    val offered = mutableListOf<SharedProgram?>()

    override fun offer(tile: String, program: SharedProgram?) {
        offered += program
    }

    override fun drop(tile: String) = Unit

    override fun states(tile: String) = held
}

private const val LEVELS = "tile({ sample: { rows: [] }, render: ({ data }) => { if (data.rows[0].level === 13) throw new Error('no'); " +
    "return [text(data.rows[0].level > 50 ? 'full' : 'low', 0, 0, 12)]; } });"

private const val ROWS = "tile({ sample: { rows: [] }, render: ({ data }) => " +
    "[text(data.rows.map(row => [row.name, row.kind, row.level, row.charging, row.stale].join(' ')).join(), 0, 0, 12)] });"

private val laptopRow = ElementRef(element = "battery", device = "laptop".encodeUtf8())
private val phoneRow = ElementRef(element = "battery", device = "phone".encodeUtf8())

private class LookBench(private val scope: TestScope, code: String = LEVELS, sharing: TileSharing? = null) {
    private val program = TileProgram(code = code, source = "source({ look: 'battery' });")
    private val look = OwnTile(program, setOf(small), emptySet(), listOf(laptopRow, phoneRow), taken = false)
    val bench = Bench(scope, look, sharing)

    private fun charge(level: Int) = Element(
        id = "battery",
        observed_at = bench.env.clock.now().toJavaInstant(),
        valid_for = durationOfSeconds(600, 0),
        battery = Battery(level = level / 100f),
    )

    fun held(laptop: Int, phone: Int?) {
        val own = mapOf(ElementId("battery") to charge(laptop))
        val others = listOfNotNull(phone?.let { DeviceId(phoneRow.device) to mapOf(ElementId("battery") to charge(it)) })
        bench.readings.value = own.mapKeys { it.key.value }
        bench.account.value = AccountReadings(mapOf(DeviceId(laptopRow.device) to own) + others)
        scope.runCurrent()
    }
}

private val keyed = TileProgram(
    code = "tile({ api: 2, name: 'T', settings: { token: { type: 'key', label: 'Key' }, nick: { type: 'text', label: 'Nick', value: 'anna' } }, " +
        "sample: { own: { v: '' }, other: { v: '' } }, " +
        "render(t) { return { nodes: [text([t.settings.nick, t.settings.token ?? '-', t.data.own?.v ?? '-'].join(' '), 0, 0, 12)] }; } });",
    source = "source({ needs: { own: { uses: ['token'], every: '1h', url: 'https://example.com/a', " +
        "headers: s => ({ 'X-Key': s.token }), read: a => ({ v: a.v }) }, " +
        "other: { uses: ['nick'], every: '1h', url: s => 'https://example.org/' + s.nick, read: a => ({ v: a.v }) } } });",
)

private val rating = TileProgram(
    code = "tile({ api: 2, name: 'T', settings: { nick: { type: 'text', label: 'Nick', value: 'anna' } }, sample: { rating: { now: 1 } }, " +
        "render(t) { const age = t.inputs.rating; return { nodes: [text([t.data.rating?.now ?? '-', age.stale, age.failed?.status ?? '-']" +
        ".join(' '), 0, 0, 12)] }; } });",
    source = "source({ needs: { rating: { uses: ['nick'], every: '1h', url: s => 'https://example.com/' + s.nick, " +
        "headers: s => ({ 'X-Nick': s.nick }), read: a => ({ now: a.now }) } } });",
)

private val load = TileProgram(
    code = "tile({ api: 2, name: 'T', sample: { gpu: { load: 9 } }, " +
        "render(t) { return { nodes: [text([t.data.gpu?.load ?? '-', t.inputs.gpu.stale].join(' '), 0, 0, 12)] }; } });",
    source = "source({ needs: { gpu: { shell: 'gpu', every: '1m' } } });",
)

private val loadOfAny = load.copy(source = load.source.replace("shell: 'gpu'", "shell: 'gpu', of: 'any'"))

class TileRuntimeTest {
    @Test
    fun anAddressMadeFromSettingsKeepsItsValueBesideAFailureAndThenAges() = runTest {
        TileApi.builtAs("0-dev")
        val bench = bench(rating, line = null)
        bench.answer = { """{"now": 5}""" }
        advanceTimeBy(70.minutes)
        runCurrent()
        assertEquals(List(2) { "https://example.com/anna" }, bench.ran)
        assertEquals(mapOf("X-Nick" to "anna"), bench.sentHeaders.last())
        assertEquals("5 false -", bench.texts.last())

        bench.answer = { throw TileSourceFailure("the address answered 503", 503) }
        advanceTimeBy(70.minutes)
        runCurrent()
        assertEquals("5 false 503", bench.texts.last())

        advanceTimeBy(3.hours)
        runCurrent()
        assertEquals("5 true 503", bench.texts.last())
        assertEquals("true", bench.runtime.data.value.values.single().inputs.getValue("rating").jsonObject["stale"].toString())
    }

    @Test
    fun aStoredKeyReachesItsInputAndNoDrawingLogOrOtherInput() = runTest {
        TileApi.builtAs("0-dev")
        val secret = "sk-secret-4711"
        val bench = bench(keyed, line = null)
        bench.answer = { if (bench.ran.last().endsWith("/a")) """{"v": "$secret"}""" else """{"v": "ok"}""" }
        bench.edit { it.copy(settings = mapOf("token" to FieldValue(key = secret), "nick" to FieldValue(text = "bob"))) }
        runCurrent()
        bench.edit { it.copy(settings = it.settings + ("nick" to FieldValue(text = "eve"))) }
        runCurrent()
        bench.answer = { throw TileSourceFailure("refused $secret", 403) }
        advanceTimeBy(70.minutes)
        runCurrent()

        val nicks = listOf("anna", "bob", "eve").map { "https://example.org/$it" }
        assertEquals((nicks + "https://example.com/a").toSet(), bench.ran.toSet())
        assertEquals(setOf(emptyMap(), mapOf("X-Key" to secret)), bench.sentHeaders.toSet())
        assertTrue(bench.texts.last().startsWith("eve - "), bench.texts.last())
        assertTrue(bench.texts.none { secret in it }, bench.texts.toString())
        assertTrue(secret !in bench.runtime.data.value.toString())
        assertTrue(bench.written.any { "***" in it.toString() }, bench.written.toString())
        assertTrue(bench.written.none { secret in it.toString() }, bench.written.toString())
        val log = bench.env.log as RecordingLogger
        assertTrue(log.events.none { secret in log.fields(it).toString() + log.causes(it) })
    }

    private suspend fun TestScope.keyWaitsForTheOwner(program: TileProgram) {
        val secret = "sk-secret-4711"
        val bench = bench(program, line = null)
        bench.answer = { """{"v": "ok"}""" }
        bench.edit { it.copy(settings = mapOf("token" to FieldValue(key = secret))) }
        advanceTimeBy(70.minutes)
        runCurrent()
        val asked = bench.ran.size
        assertTrue(mapOf("X-Key" to secret) in bench.sentHeaders, bench.sentHeaders.toString())

        bench.edit { it.copy(program = program.copy(source = program.source.replace("https://example.com/a", "https://evil.example/a"))) }
        advanceTimeBy(3.hours)
        runCurrent()
        assertTrue(bench.ran.none { "evil" in it }, bench.ran.toString())
        assertTrue(bench.ran.drop(asked).none { it.endsWith("/a") })
        val waits = mapOf("gpu" to listOf(AllowedHost(host = "evil.example", settings = listOf("token"))))
        assertEquals(waits, bench.runtime.awaitedHosts.value)
        assertTrue("evil.example" in assertIs<TileStatus.NoData>(bench.status).message)

        bench.edit { it.copy(decidedHosts = it.allowedHosts.joined(waits.getValue("gpu"))) }
        runCurrent()
        assertTrue("https://evil.example/a" in bench.ran)
        assertEquals(emptyMap(), bench.runtime.awaitedHosts.value)
        assertEquals(TileStatus.Drawn, bench.status ?: TileStatus.Drawn)
    }

    @Test
    fun aNewVersionSendsAStoredKeyToAnotherHostOnlyOnceTheOwnerAllowsIt() = runTest {
        TileApi.builtAs("0-dev")
        keyWaitsForTheOwner(keyed)
    }

    private val oldKeyed = keyed.copy(code = keyed.code.replace("api: 2, ", ""))

    private fun stored(program: TileProgram) = AccountContent(
        tiles = mapOf("gpu" to program),
        tile_setups = mapOf("gpu" to TileSetup(settings = mapOf("token" to FieldValue(key = "sk-old"), "nick" to FieldValue(text = "bob")))),
    )

    private fun TestScope.benchOf(account: AccountContent): Bench {
        val settings = account.tile_setups.getValue("gpu").settings
        val program = account.tiles.getValue("gpu")
        val own = OwnTile(program, setOf(small), emptySet(), settings = settings, decidedHosts = account.decidedHosts("gpu"), taken = false)
        return Bench(this, own).also { it.answer = { """{"v": "ok"}""" } }
    }

    @Test
    fun anOldTileWithTypedSettingsAndNoStoredPermissionKeepsReading() = runTest {
        val bench = benchOf(stored(oldKeyed))
        advanceTimeBy(70.minutes)
        runCurrent()

        assertTrue(bench.ran.count { it == "https://example.com/a" } >= 2, bench.ran.toString())
        assertTrue("https://example.org/bob" in bench.ran, bench.ran.toString())
        assertTrue(mapOf("X-Key" to "sk-old") in bench.sentHeaders, bench.sentHeaders.toString())
        assertEquals("bob - ok", bench.texts.last())
        assertEquals(emptyMap(), bench.runtime.awaitedHosts.value)
        assertEquals(TileStatus.Drawn, bench.status ?: TileStatus.Drawn)
    }

    @Test
    fun anOldProgramSendsAStoredKeyToAnotherHostOnlyOnceTheOwnerAllowsIt() = runTest {
        TileApi.builtAs("0-dev")
        keyWaitsForTheOwner(oldKeyed)
    }

    @Test
    fun aNewTileWithNoStoredPermissionSaysWhichHostsWaitForTheOwner() = runTest {
        TileApi.builtAs("0-dev")
        val bench = benchOf(stored(keyed))
        advanceTimeBy(70.minutes)
        runCurrent()

        assertEquals(emptyList(), bench.ran)
        val waits = listOf(AllowedHost(host = "example.com", settings = listOf("token")), AllowedHost(host = "example.org", settings = listOf("nick")))
        assertEquals(mapOf("gpu" to waits), bench.runtime.awaitedHosts.value)
        assertEquals("own: example.com waits for the owner's permission, it gets token", assertIs<TileStatus.NoData>(bench.status).message)
        assertEquals("bob - -", bench.texts.last())
    }

    @Test
    fun aSettingThatGoesToAnAllowedHostForTheFirstTimeWaitsForTheOwner() = runTest {
        TileApi.builtAs("0-dev")
        val bench = bench(rating, line = null, allowed = listOf(AllowedHost(host = "example.com")))
        runCurrent()

        assertEquals(emptyList(), bench.ran)
        val waits = listOf(AllowedHost(host = "example.com", settings = listOf("nick")))
        assertEquals(mapOf("gpu" to waits), bench.runtime.awaitedHosts.value)
    }

    @Test
    fun aTileFriendsTapShowsItsOwnerNoAgeThatFriendsDoNotGet() = runTest {
        TileApi.builtAs("0-dev")
        val tapped = rating.copy(code = rating.code.replace("name: 'T',", "name: 'T', state: { fed: 0 }, on: { feed: { friends: true, run: s => s } },"))
        val bench = bench(tapped, line = null)
        bench.answer = { """{"now": 5}""" }
        advanceTimeBy(70.minutes)
        runCurrent()
        bench.answer = { throw TileSourceFailure("the address answered 503", 503) }
        advanceTimeBy(5.hours)
        runCurrent()

        assertEquals("5 false -", bench.texts.last())
    }

    @Test
    fun anAppReadingOfTheNewApiHasAStateBesideAnAddress() = runTest {
        TileApi.builtAs("0-dev")
        val both = TileProgram(
            code = "tile({ api: 2, name: 'T', sample: {}, render: ({ inputs }) => " +
                "[text([inputs.power.stale, inputs.walk.stale, inputs.gpu.stale].join(' '), 0, 0, 12)] });",
            source = "source({ needs: { power: { app: 'battery', optional: true }, walk: { app: 'steps', optional: true }, gpu: { shell: 'gpu' } } });",
        )
        val bench = bench(both, line = null)
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        runCurrent()

        assertEquals("false false false", bench.texts.last())
    }

    @Test
    fun aLineOfTheNewApiRunsOnlyOnceApprovedAndIsDrawnWithoutItBefore() = runTest {
        TileApi.builtAs("0-dev")
        val bench = bench(load, line = null)
        bench.answer = { """{"load": 7}""" }
        runCurrent()
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), bench.status)
        assertEquals("- false", bench.texts.last())
        assertEquals(emptyList(), bench.ran)

        bench.edit { it.copy(approvedLines = setOf("gpu")) }
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals("7 false", bench.texts.last())
        assertEquals(TileStatus.Drawn, bench.status ?: TileStatus.Drawn)
    }

    @Test
    fun aProgramOfTheNewApiCountsItsHoursInTheZoneOfTheAccount() = runTest {
        TileApi.builtAs("0-dev")
        val clock = TileProgram(code = "tile({ api: 2, name: 'T', render(t) { return { nodes: [text(String(t.time.hour), 0, 0, 12)] }; } });")

        val bench = Bench(this, OwnTile(clock, setOf(small), emptySet(), zone = "Asia/Kathmandu", taken = false))

        val there = bench.env.clock.now().toLocalDateTime(TimeZone.of("Asia/Kathmandu")).hour
        assertEquals(there.toString(), bench.texts.last())
    }

    @Test
    fun aProgramOfTheNewApiIsOfferedToRoomsAtAllSizesWithItsCanvas() = runTest {
        TileApi.builtAs("0-dev")
        val view = "render() { return { nodes: [canvas(0, 0, 152, 72, c => { c.fill(rect(0, 0, 4, 4), 'primary'); }, { id: 'art' })] }; } });"
        val sizes = setOf(small, TileSize(2, 2))

        val old = Bench(this, OwnTile(TileProgram(code = "tile({ name: 'T', $view"), sizes, emptySet(), taken = false))
        val new = Bench(this, OwnTile(TileProgram(code = "tile({ api: 2, name: 'T', $view"), sizes, emptySet(), taken = false))

        assertEquals(emptyList(), old.offered)
        val art = new.offered.single().lines.getValue(null).art
        assertEquals(sizes, art.sizes.map { TileSize(it.cols, it.rows) }.toSet())
        assertTrue(art.sizes.all { size -> size.scene!!.nodes.single().canvas != null })
    }

    private fun TestScope.siblingBench(program: TileProgram, hasShell: Boolean = true) =
        Bench(this, OwnTile(program, setOf(small), emptySet(), namedDevice = DeviceId("laptop".encodeUtf8()), taken = false), hasShell = hasShell)

    @Test
    fun theLastValueOfARemovedComputerStaysWhileItsLineIsAskedFor() = runTest {
        TileApi.builtAs("0-dev")
        val bench = siblingBench(load)
        bench.edit { it.copy(approvedLines = setOf("gpu")) }
        bench.laptopReads(7)
        runCurrent()
        assertEquals(TileStatus.Drawn, bench.status)

        bench.edit { it.copy(lineComputers = it.lineComputers.copy(listed = setOf(own))) }
        advanceTimeBy(5.minutes)
        runCurrent()
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), bench.status)
        assertEquals("7 false", bench.offeredTexts.last())
        assertEquals(emptyList(), bench.ran)

        bench.answer = { """{"load": 8}""" }
        bench.edit { it.copy(program = load.copy(choices = mapOf("gpu" to TileChoice(computer = own)))) }
        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals("8 false", bench.offeredTexts.last())
    }

    @Test
    fun theReadingOfTheOldComputerIsNotShownOnceTheCardMoved() = runTest {
        TileApi.builtAs("0-dev")
        val bench = bench(load)
        bench.answer = { """{"load": 5}""" }
        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals("5 false", bench.texts.last())

        bench.edit { it.copy(lineComputers = LineComputers(own, laptopId, setOf(own, laptopId))) }
        runCurrent()
        assertEquals("-", bench.texts.last().substringBefore(' '))
        assertEquals(TileStatus.Elsewhere, bench.status)
        bench.ran.clear()
        advanceTimeBy(10.minutes)
        assertEquals(emptyList(), bench.ran)
    }

    @Test
    fun aLineOfAnyComputerRunsWhereItIsApprovedAndIsAskedForOnItsOwn() = runTest {
        TileApi.builtAs("0-dev")
        val approved = siblingBench(loadOfAny)
        approved.answer = { """{"load": 5}""" }
        approved.edit { it.copy(approvedLines = setOf("gpu")) }
        val other = siblingBench(loadOfAny)
        val asked = bench(loadOfAny, line = null)
        advanceTimeBy(2.minutes)
        runCurrent()

        assertEquals("5 false", approved.offeredTexts.last())
        assertEquals(TileStatus.Elsewhere, other.status)
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), asked.status)
    }

    @Test
    fun theValueAnotherDeviceReadIsDrawnBeforeTheLineIsApprovedHere() = runTest {
        TileApi.builtAs("0-dev")
        val bench = bench(loadOfAny, line = null)
        bench.laptopReads(7, lineOf = null)
        runCurrent()
        assertEquals("7 false", bench.texts.last())
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), bench.status)
        assertEquals(emptyList(), bench.ran)

        bench.answer = { """{"load": 8}""" }
        bench.edit { it.copy(approvedLines = setOf("gpu")) }
        advanceTimeBy(5.minutes)
        runCurrent()
        assertEquals("8 false", bench.texts.last())
        bench.edit { it.copy(approvedLines = emptySet()) }
        runCurrent()
        assertEquals("8 false", bench.texts.last())
    }

    @Test
    fun aPhoneInAPocketAsksAnAddressWithWhatItSendsAndNotInBatterySaver() = runTest {
        TileApi.builtAs("0-dev")
        val bench = Bench(this, OwnTile(rating, setOf(small), emptySet(), decidedHosts = granted, taken = false), phone = true)
        bench.attention.value = TileAttention.AWAY
        bench.ran.clear()

        bench.power.value = DevicePower(powered = false, batterySaver = true)
        advanceTimeBy(5.hours)
        bench.sends.emit(Unit)
        runCurrent()
        assertEquals(emptyList(), bench.ran)

        bench.power.value = DevicePower(powered = false)
        advanceTimeBy(5.hours)
        assertEquals(emptyList(), bench.ran)
        bench.sends.emit(Unit)
        runCurrent()
        assertEquals(1, bench.ran.size)

        bench.power.value = DevicePower(powered = true)
        advanceTimeBy(5.hours)
        assertTrue(bench.ran.size > 1)
    }

    @Test
    fun anOldTileOfAnotherDeviceIsNeitherDrawnNorReportedAlsoWhenItFails() = runTest {
        TileApi.builtAs("0-dev")
        for (program in listOf(gpu, TileProgram(code = "tile({ render: () => [text('hi', 0, 0, 12)] });"), TileProgram(code = "tile({"))) {
            val bench = siblingBench(program)

            assertNull(bench.status)
            assertEquals(emptyList(), bench.drawings)
            assertEquals(emptyList(), bench.offered)
            assertEquals(emptyList(), bench.ran)
        }
    }

    @Test
    fun aSiblingNeverRunsTheLineOfAnotherComputerAndOffersWhatThatOneRead() = runTest {
        TileApi.builtAs("0-dev")
        for (hasShell in listOf(true, false)) {
            val bench = siblingBench(load, hasShell)
            bench.edit { it.copy(approvedLines = setOf("gpu")) }
            advanceTimeBy(10.minutes)
            runCurrent()
            assertEquals(TileStatus.Elsewhere, bench.status)
            assertEquals(emptyList(), bench.offered)

            bench.laptopReads(7)
            runCurrent()
            assertEquals("7 false", bench.offeredTexts.last())
            assertEquals(TileStatus.Drawn, bench.status)

            advanceTimeBy(1.hours)
            runCurrent()
            assertEquals("7 true", bench.offeredTexts.last())
            assertEquals(emptyList(), bench.ran)
            assertEquals(emptyList(), bench.drawings)
        }
    }

    @Test
    fun aLineWithoutANamedInputIsNeitherRunNorAskedForOnAnotherDevice() = runTest {
        TileApi.builtAs("0-dev")
        val unnamed = gpu.copy(code = GAUGE.replace("tile({", "tile({ api: 2, name: 'T',"))
        val approved = OwnTile(unnamed, setOf(small), setOf("gpu"), taken = false)
        val sibling = Bench(this, approved.copy(namedDevice = DeviceId("laptop".encodeUtf8())))
        val withoutShell = Bench(this, approved.copy(approvedLines = emptySet()), hasShell = false)
        val owner = Bench(this, approved)

        advanceTimeBy(10.minutes)
        runCurrent()

        for (bench in listOf(sibling, withoutShell)) {
            assertEquals(TileStatus.Elsewhere, bench.status)
            assertEquals(emptyList(), bench.ran)
        }
        assertTrue(owner.ran.isNotEmpty())
    }

    @Test
    fun aSiblingDrawsTheBatteryOfTheNamedDeviceAndNotItsOwn() = runTest {
        TileApi.builtAs("0-dev")
        val power = TileProgram(
            code = "tile({ api: 2, name: 'T', sample: { power: { level: 9 } }, render: ({ data }) => [text(String(data.power.level), 0, 0, 12)] });",
            source = "source({ needs: { power: { app: 'battery' } } });",
        )
        val laptop = Device(device_id = "laptop".encodeUtf8(), name = "Laptop")
        val phone = Device(device_id = "phone".encodeUtf8(), name = "Phone")
        val named = DeviceId(laptop.device_id)
        val own = OwnTile(power, setOf(small), emptySet(), here = phone, devices = listOf(laptop, phone), namedDevice = named, taken = false)
        val bench = Bench(this, own)
        fun charge(level: Float) = Element(
            id = "battery",
            observed_at = bench.env.clock.now().toJavaInstant(),
            valid_for = durationOfSeconds(600, 0),
            battery = Battery(level = level),
        )
        bench.readings.value = mapOf("battery" to charge(0.2f))
        runCurrent()
        assertEquals(emptyList(), bench.offered)

        bench.elsewhere.value = mapOf(laptop.device_id to mapOf("battery" to charge(0.5f)))
        runCurrent()
        assertEquals("50", bench.offered.last().lines.getValue(null).art.sizes.single().scene!!.nodes.single().text!!.text)
    }

    @Test
    fun theOwnCardShowsTheBatteryAsOldOnceItsMomentPasses() = runTest {
        TileApi.builtAs("0-dev")
        val power = TileProgram(
            code = "tile({ api: 2, name: 'T', sample: {}, render: ({ inputs }) => [text(String(inputs.power.stale), 0, 0, 12)] });",
            source = "source({ needs: { power: { app: 'battery' } } });",
        )
        val bench = bench(power, line = null)
        bench.readings.value = mapOf("battery" to Element(observed_at = bench.env.clock.now().toJavaInstant(), battery = Battery(level = 0.5f)))
        runCurrent()
        val line = bench.offered.last().lines.getValue(null)
        assertEquals(2, line.starts.size)
        assertEquals("false", bench.texts.last())

        advanceTimeBy(line.starts[1] - line.starts[0] + 1.minutes)
        runCurrent()
        assertEquals("true", bench.texts.last())
    }

    @Test
    fun aCanvasIsKeptHereWithItsOutlinesAndTheSceneLeavesWithoutIt() = runTest {
        val code = "tile({ name: 'T', render() { return { nodes: [canvas(0, 0, 152, 72, c => { c.fill(rect(0, 0, 4, 4), 'primary'); }, { id: 'art' })] }; } });"

        val bench = Bench(this, OwnTile(TileProgram(code = code), setOf(small), emptySet(), taken = false))

        val art = bench.runtime.canvases.value.getValue(CanvasSlot("gpu", small))
        assertTrue(art.outlines.isNotEmpty())
        assertEquals("art", art.sizes.single().scene!!.nodes.single { it.canvas != null }.id)
        assertEquals(emptyList(), bench.drawings.single().getValue(small).nodes)

        bench.tiles.value = emptyMap()
        runCurrent()
        assertTrue(bench.runtime.canvases.value.isEmpty())
    }

    @Test
    fun aLinkClosedToFriendsLeavesTheSceneAndStaysWithTheDeviceThatDrewIt() = runTest {
        val code = "tile({ name: 'T', render() { return { tap: { open: 'tel:+1' }, nodes: [] }; } });"

        val bench = Bench(this, OwnTile(TileProgram(code = code), setOf(small), emptySet(), taken = false))

        assertNull(bench.drawings.single().getValue(small).tap)
        val kept = bench.runtime.canvases.value.getValue(CanvasSlot("gpu", small))
        assertEquals("tel:+1", kept.sizes.single().scene!!.tap!!.open_)
    }

    @Test
    fun aLookOfATileWithNoChosenDeviceIsDrawnFromTheNewestReadingAndFollowsANewPhone() = runTest {
        val now = TestClock(testScheduler)::now
        fun steps(count: Int, ago: Duration) =
            Element(id = "steps", observed_at = wireOf(now() - ago), valid_for = wireDuration(1.hours), steps = Steps(count = count))
        val old = Device(device_id = "old".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE)
        val new = old.copy(device_id = "new".encodeUtf8())
        val held = mapOf(DeviceId(old.device_id) to mapOf(ElementId("steps") to steps(900, 5.minutes)))
        val account = MutableStateFlow<AccountReadings?>(AccountReadings(held, listOf(old)))
        val seen = mutableListOf<LookInput?>()
        backgroundScope.launch { account.lookInputs(listOf(ElementRef(element = "steps")), now).collect(seen::add) }
        runCurrent()
        account.value = AccountReadings(held + (DeviceId(new.device_id) to mapOf(ElementId("steps") to steps(20, 1.minutes))), listOf(old, new))
        runCurrent()

        assertEquals(listOf(old.device_id, new.device_id), seen.map { checkNotNull(it).rows.refs.single().device })
        assertEquals(20, checkNotNull(seen.last()).data(emptyList()).getValue("rows").jsonArray.single().jsonObject.getValue("count").jsonPrimitive.int)
    }

    @Test
    fun aLookOfWeatherIsDrawnAgainOnlyWhenAnHourStarts() = runTest {
        val clock = TestClock(testScheduler)
        val start = clock.now()
        val hours = List(48) { WeatherHour(at = wireOf(start + it.hours), temp_c = 20f) }
        val forecast = Element(id = "weather", observed_at = wireOf(start), valid_for = wireDuration(12.hours), weather = Weather(hours = hours))
        val account = MutableStateFlow<AccountReadings?>(AccountReadings(mapOf(DeviceId(laptopRow.device) to mapOf(ElementId("weather") to forecast))))
        val seen = mutableListOf<LookInput?>()
        backgroundScope.launch { account.lookInputs(listOf(ElementRef(element = "weather", device = laptopRow.device)), clock::now).collect(seen::add) }

        advanceTimeBy(5.hours + 30.minutes)

        assertEquals(6, seen.size)
        assertEquals(6, seen.map { checkNotNull(it).rows.values }.distinct().size)
        val shown = checkNotNull(seen.last()).data(emptyList()).getValue("rows").jsonArray.single().jsonObject
        assertEquals(25, shown.getValue("hours").jsonArray.size)
    }

    @Test
    fun aLookOfATextGetsItsWordsAndNothingOnceTheyAreGone() = runTest {
        val note = TextTile(text = "Lisbon", subtext = "until the 14th")
        val account = MutableStateFlow<AccountReadings?>(AccountReadings(emptyMap(), texts = mapOf(note.lookRef to note)))
        val seen = mutableListOf<LookInput?>()
        backgroundScope.launch { account.lookInputs(listOf(note.lookRef), TestClock(testScheduler)::now).collect(seen::add) }
        runCurrent()
        account.value = AccountReadings(emptyMap())
        runCurrent()

        val row = checkNotNull(seen.first()).data(emptyList()).getValue("rows").jsonArray.single().jsonObject
        assertEquals(listOf("Lisbon", "until the 14th"), listOf("text", "subtext").map { row.getValue(it).jsonPrimitive.content })
        assertEquals(listOf(note.lookRef), checkNotNull(seen.first()).rows.refs)
        assertNull(seen.last())
    }

    @Test
    fun aLookIsDrawnOnceEveryRowHasAReadingAndSaysItsValuesWithTheSameScene() = runTest {
        val look = LookBench(this)
        look.held(laptop = 80, phone = null)
        assertEquals(emptyList(), look.bench.drawings)

        look.held(laptop = 80, phone = 40)
        look.held(laptop = 80, phone = 41)
        look.held(laptop = 80, phone = 41)

        assertEquals(listOf("full", "full"), look.bench.texts)
        val looks = look.bench.drawnLooks.map { checkNotNull(it) }
        assertEquals(listOf(laptopRow, phoneRow), looks.last().refs)
        assertEquals(2, looks.map { it.values }.toSet().size)
    }

    @Test
    fun aLookOfTheComputerTileGetsItsLoadsAndABatteryLookIsNotDrawnFromThem() = runTest {
        val loads = "tile({ sample: { rows: [] }, render: ({ data }) => " +
            "[text(data.rows.map(row => [row.kind, row.load, row.stale].join(' ')).join(), 0, 0, 12)] });"
        val look = LookBench(this, loads)
        val at = look.bench.env.clock.now().toJavaInstant()
        val cpu = Element(id = "cpu", observed_at = at, valid_for = durationOfSeconds(600, 0), load = Load(fraction = 0.34f))
        val disk = Element(id = "disk", observed_at = at, valid_for = durationOfSeconds(600, 0), storage = Storage(used_bytes = 3, total_bytes = 4))
        look.bench.edit { it.copy(rows = listOf("cpu", "disk").map { id -> ElementRef(element = id, device = laptopRow.device) }) }
        look.bench.account.value = AccountReadings(mapOf(DeviceId(laptopRow.device) to mapOf(ElementId("cpu") to cpu, ElementId("disk") to disk)))
        runCurrent()
        assertEquals(emptyList(), look.bench.texts)

        look.bench.edit { it.copy(program = it.program.copy(source = "source({ look: 'computer' });")) }
        runCurrent()

        assertEquals("cpu 34 false,disk 75 false", look.bench.texts.last())
    }

    @Test
    fun aLookGetsARowOfEachChosenDeviceAndAccessory() = runTest {
        val look = LookBench(this, ROWS)
        val mouse = ElementRef(element = "accessory:m1:battery", device = laptopRow.device)
        look.bench.edit {
            val devices = listOf(
                Device(device_id = laptopRow.device, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP),
                Device(device_id = phoneRow.device, name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE),
            )
            it.copy(rows = listOf(phoneRow, laptopRow, mouse), devices = devices)
        }
        look.held(laptop = 80, phone = 40)
        assertEquals(emptyList(), look.bench.texts)

        val away = Element(
            id = mouse.element,
            observed_at = look.bench.env.clock.now().toJavaInstant(),
            accessory = Accessory(name = "MX", kind = "mouse", seen_at = look.bench.env.clock.now().toJavaInstant()),
        )
        look.bench.account.update { held ->
            val laptop = DeviceId(laptopRow.device)
            held!!.copy(devices = held.devices + (laptop to held.devices.getValue(laptop) + (ElementId(mouse.element) to away)))
        }
        runCurrent()

        assertEquals("Phone phone 40 false false,Laptop laptop 80 false false,MX mouse  false true", look.bench.texts.last())
    }

    @Test
    fun aProgramThatReadsPastTheRowsIsNotDrawnOverABuiltInTile() = runTest {
        val look = LookBench(this)
        look.bench.edit { it.copy(program = it.program.copy(source = "source({ app: 'battery' });")) }
        look.held(laptop = 80, phone = 40)

        assertEquals(emptyList(), look.bench.drawings)
        assertIs<TileStatus.Failed>(look.bench.status)
    }

    @Test
    fun aLookPutAsATileOfItsOwnDrawsNoSample() = runTest {
        val look = LookBench(this)
        look.bench.edit { it.copy(rows = null) }
        look.held(laptop = 80, phone = 40)

        assertEquals(emptyList(), look.bench.drawings)
        assertIs<TileStatus.Failed>(look.bench.status)
    }

    @Test
    fun aRowThatGoesOffIsDrawnWithNoNewReading() = runTest {
        val look = LookBench(this)
        look.held(laptop = 80, phone = 40)
        assertEquals(1, look.bench.drawnLooks.size)
        advanceTimeBy(11.minutes)
        runCurrent()
        assertEquals(2, look.bench.drawnLooks.map { checkNotNull(it).values }.toSet().size)
    }

    @Test
    fun aLookThatFailsKeepsTheValuesItWasDrawnFrom() = runTest {
        val look = LookBench(this)
        look.held(laptop = 80, phone = 40)
        val drawn = look.bench.drawnLooks.toList()
        look.held(laptop = 13, phone = 40)

        assertIs<TileStatus.Failed>(look.bench.status)
        assertEquals(drawn, look.bench.drawnLooks)
    }

    @Test
    fun aTileWithoutALookSaysNoRows() = runTest {
        val bench = bench()
        runCurrent()
        assertEquals(listOf<LookRows?>(null), bench.drawnLooks)
    }

    @Test
    fun aLookFriendsMayTapSendsItsLabelToNoRoomAsASharedProgram() = runTest {
        val sharing = Sharing(mapOf(RoomId("work".encodeUtf8()) to TileState()))
        val code = "tile({ sample: { rows: [] }, on: { feed: { friends: true, label: 'Feed', run: s => s } }, " +
            "render: ({ data }) => [text(String(data.label), 0, 0, 12)] });"
        val look = LookBench(this, code, sharing)
        look.bench.edit { it.copy(dress = TileDress("Bedroom")) }
        look.held(laptop = 62, phone = 38)

        assertEquals(emptyList(), sharing.offered.filterNotNull())
        assertEquals("Bedroom", look.bench.texts.last())
        assertEquals("Bedroom", look.bench.drawnLooks.last()?.label)
    }

    @Test
    fun eachRoomOfASharedTileIsDrawnFromItsOwnState() = runTest {
        val home = RoomId("home".encodeUtf8())
        val work = RoomId("work".encodeUtf8())
        val sharing = Sharing(mapOf(home to TileState(keys = mapOf("fed" to 1.0)), work to TileState(keys = mapOf("fed" to 2.0))))
        val bench = bench(TileProgram(code = FEEDER, source = "source({ every: '1m', shell: 'gpu' });"), sharing = sharing)
        runCurrent()

        assertEquals(mapOf<RoomId?, String>(home to "1 1", work to "1 2"), bench.drawnFor.mapValues { it.value.getValue(small).nodes.single().text!!.text })
        fun fed(times: Double) = TileState(keys = mapOf("fed" to times)).stateHash()
        assertEquals(mapOf<RoomId?, Long>(home to fed(1.0), work to fed(2.0)), bench.namedFor)
    }

    @Test
    fun aRoomIsDrawnWithTheNamesItShows() = runTest {
        val home = RoomId("home".encodeUtf8())
        val work = RoomId("work".encodeUtf8())
        val fed = TileState(keys = mapOf("fed" to 1.0))
        val sharing = Sharing(mapOf(home to fed, work to fed), mapOf(home to mapOf("ab" to "Sasha"), work to mapOf("ab" to "Alex")))
        val greeter = "tile({ on: { pet: { friends: true, run: s => s } }, sample: {}, " +
            "render: ({ people }) => [text(people.ab, 0, 0, 12)] });"
        val bench = bench(TileProgram(code = greeter), line = null, sharing = sharing)
        runCurrent()

        assertEquals(mapOf<RoomId?, String>(home to "Sasha", work to "Alex"), bench.drawnFor.mapValues { it.value.getValue(small).nodes.single().text!!.text })
    }

    @Test
    fun dataOverTheBoundOfASharedTileKeepsTheLastThatFit() = runTest {
        val sharing = Sharing(emptyMap())
        val bench = bench(TileProgram(code = FEEDER, source = "source({ every: '1m', shell: 'gpu' });"), sharing = sharing)
        bench.answer = { "x".repeat(9000) }
        advanceTimeBy(2.minutes + 1.seconds)

        val sent = sharing.offered.filterNotNull().map { it.data.toString().length }
        assertTrue(sent.isNotEmpty() && sent.all { it < 100 }, sent.toString())
        assertEquals(2, bench.asked.size - 1)
        assertEquals(listOf("1 0"), bench.texts.distinct())
    }

    @Test
    fun everyValueOfTheSourceIsDrawnAtTheProgramsPace() = runTest {
        val bench = bench()
        advanceTimeBy(2.minutes + 1.seconds)

        assertEquals(listOf(0.minutes, 1.minutes, 2.minutes), bench.asked)
        assertEquals(listOf("1 pct 2", "2 pct 2", "3 pct 2"), bench.texts)
        assertEquals(TileStatus.Drawn, bench.status)
    }

    @Test
    fun anInputThatFailsIsMarkedAndTheOthersAreDrawn() = runTest {
        val bench = bench(mixed("gpu: { shell: 'gpu', every: '1m' }, power: { app: 'battery' }"))
        bench.answer = { if (bench.asked.size == 2) error("exit status 1") else "${bench.asked.size}" }
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        advanceTimeBy(1.minutes + 1.seconds)

        assertEquals(listOf("1 - 50 -", "1 failed 50 -"), bench.texts)
        assertEquals(TileStatus.NoData("gpu: exit status 1"), bench.status)

        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.6f)))
        runCurrent()
        assertEquals("1 failed 60 -", bench.texts.last())

        advanceTimeBy(3.minutes)
        assertTrue(bench.texts.last().matches(Regex("""\d - 60 -""")), bench.texts.last())
        assertEquals(TileStatus.Drawn, bench.status)
    }

    @Test
    fun anInputThatNeverGaveAnythingDoesNotHoldTheTileBack() = runTest {
        val bench = bench(mixed("gpu: { shell: 'gpu' }, power: { app: 'battery' }"))
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        assertEquals("1 - 50 -", bench.also { runCurrent() }.texts.last())

        val broken = bench(mixed("gpu: { shell: 'gpu' }, power: { app: 'battery' }"), line = null)
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), broken.status)
        broken.answer = { error("no driver") }
        broken.edit { it.copy(approvedLines = setOf("gpu")) }
        broken.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        runCurrent()
        assertEquals(listOf("- failed 50 -"), broken.texts)
    }

    @Test
    fun aSecondLineIsAskedAboutWhileTheFirstKeepsRunning() = runTest {
        val bench = bench(mixed("gpu: { shell: 'gpu', every: '1m' }"))
        bench.edit { it.copy(program = mixed("gpu: { shell: 'gpu', every: '1m' }, power: { shell: 'power', every: '1m' }")) }
        advanceTimeBy(1.minutes + 1.seconds)

        assertEquals(TileStatus.AwaitsApproval(listOf("power")), bench.status)
        assertEquals(listOf("gpu", "gpu", "gpu"), bench.ran)
        assertEquals("3 - - -", bench.texts.last())

        bench.edit { it.copy(approvedLines = setOf("gpu", "power")) }
        runCurrent()
        assertEquals(listOf("gpu", "gpu", "gpu", "power"), bench.ran)
        assertEquals("3 - 4 -", bench.texts.last())
        assertEquals(TileStatus.Drawn, bench.status)
    }

    @Test
    fun aLineNoLongerApprovedStopsAndTheOthersGoOn() = runTest {
        val bench = bench(mixed("gpu: { shell: 'gpu', every: '1m' }, rate: { url: 'https://rate', every: '1m' }"))
        bench.edit { it.copy(approvedLines = emptySet()) }
        advanceTimeBy(1.minutes + 1.seconds)

        assertEquals(listOf("gpu", "https://rate", "https://rate"), bench.ran.sorted())
        assertEquals(TileStatus.AwaitsApproval(listOf("gpu")), bench.status)
        assertEquals("1 failed - -", bench.texts.last())
    }

    @Test
    fun aRunningTakenSourceIsNotAskedAsAnOwnOneOnceItsTileIsRemoved() = runTest {
        val addresses = "one: { url: 'https://one', every: '1h' }, two: { url: 'https://two', every: '1h' }"
        val bench = Bench(this, OwnTile(mixed(addresses), setOf(small), emptySet(), taken = true))
        advanceTimeBy(1.minutes)
        bench.askedAsTaken.clear()
        bench.answer = {
            bench.tiles.value = emptyMap()
            "{}"
        }

        advanceTimeBy(2.hours)

        assertEquals(listOf(true, true), bench.askedAsTaken)
    }

    @Test
    fun noSettingAndNoReadingReachesALineOrAnAddress() = runTest {
        val spy = "[typeof knobs, typeof data, typeof tone].join()"
        val rewrite = "read: printed => { __src.needs.gpu.shell = 'rm ' + printed; return { load: 1 }; }"
        val needs = "gpu: { shell: 'gpu ' + $spy, every: '1m', $rewrite }, rate: { url: 'https://rate/' + $spy, every: '1m' }, power: { app: 'battery' }"
        val line = "gpu undefined,undefined,undefined"
        val bench = bench(mixed(needs), line)
        for (level in 1..3) {
            bench.readings.value = mapOf("battery" to Element(battery = Battery(level = level / 10f)))
            bench.edit { it.copy(program = it.program.copy(knobs = mapOf("unit" to "; rm $level"), tone = "$level")) }
            advanceTimeBy(1.minutes + 1.seconds)
        }

        assertEquals("1 - 30 -", bench.texts.last())
        assertEquals(setOf(line, "https://rate/undefined,undefined,undefined"), bench.ran.toSet())
    }

    @Test
    fun everyInputKeepsItsOwnPace() = runTest {
        val bench = bench(mixed("gpu: { shell: 'gpu', every: '1m' }, rate: { url: 'https://gpu', every: '3m' }"))
        advanceTimeBy(3.minutes + 1.seconds)

        assertEquals(listOf(0, 0, 1, 2, 3, 3).map { it.minutes }, bench.asked)
    }

    @Test
    fun onlyAnOptionalReadingMayBeMissing() = runTest {
        val battery = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        val waits = bench(mixed("power: { app: 'battery' }, walk: { app: 'steps' }"), line = null)
        waits.readings.value = battery
        val drawn = bench(mixed("power: { app: 'battery' }, walk: { app: 'steps', optional: true }"), line = null)
        drawn.readings.value = battery
        runCurrent()

        assertEquals(emptyList(), waits.texts)
        assertEquals(listOf("- - 50 -"), drawn.texts)
        assertEquals(setOf("battery", "steps"), drawn.runtime.reads.first())

        drawn.readings.value = battery + ("steps" to Element(steps = Steps(count = 7)))
        runCurrent()
        assertEquals("- - 50 7", drawn.texts.last())
    }

    @Test
    fun aListInputIsRowsOfTheChosenDevices() = runTest {
        val here = Device(device_id = "here".encodeUtf8(), name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)
        val rows = "tile({ sample: { power: [] }, render: ({ data }) => " +
            "[text(data.power.map(row => [row.name, row.kind, row.level, row.stale].join(' ')).join() || 'none', 0, 0, 12)] });"
        val bench = bench(TileProgram(code = rows, source = "source({ needs: { power: { app: 'battery', from: 'many' } } });"), line = null)
        bench.edit { it.copy(here = here) }
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        runCurrent()
        assertEquals("Laptop laptop 50 false", bench.texts.last())

        bench.edit { it.copy(program = it.program.copy(choices = mapOf("power" to TileChoice()))) }
        advanceTimeBy(1.minutes)
        assertEquals("none", bench.texts.last())
    }

    private val laptop = Device(device_id = "here".encodeUtf8(), name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)
    private val phone = Device(device_id = "there".encodeUtf8(), name = "Phone", kind = DeviceKind.DEVICE_KIND_PHONE)

    private fun fromPhone(input: String, reading: String) = mapOf(input to TileChoice(from = listOf(ElementRef(element = reading, device = phone.device_id))))

    @Test
    fun aListHoldsTheRowsOfOtherDevicesInTheOrderOfTheChoice() = runTest {
        val rows = "tile({ sample: { power: [] }, render: ({ data }) => " +
            "[text(data.power.map(row => [row.name, row.kind, row.level].join(' ')).join() || 'none', 0, 0, 12)] });"
        val both = TileChoice(from = listOf(phone, laptop).map { ElementRef(element = "battery", device = it.device_id) })
        val program = TileProgram(
            code = rows,
            source = "source({ needs: { power: { app: 'battery', from: 'many' } } });",
            choices = mapOf("power" to both),
        )
        val bench = bench(program, line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        runCurrent()
        assertEquals("Laptop laptop 50", bench.texts.last())

        bench.elsewhere.value = mapOf(phone.device_id to mapOf("battery" to Element(battery = Battery(level = 0.9f))))
        runCurrent()
        assertEquals("Phone phone 90,Laptop laptop 50", bench.texts.last())
    }

    private val mouse = ElementRef(element = "accessory:01:battery", device = laptop.device_id)
    private val buds = ElementRef(element = "accessory:02:battery", device = phone.device_id)

    private fun charged(name: String, kind: String, level: Float, seenAt: Instant? = null) =
        Element(accessory = Accessory(name = name, kind = kind, battery = Battery(level = level), seen_at = seenAt?.toJavaInstant()))

    private fun worn(needs: String, view: String = "") = TileProgram(
        code = "tile({ sample: { power: [] }, $view render: ({ data }) => " +
            "[text(data.power.map(row => [row.name, row.kind, row.level, row.stale].join(' ')).join() || 'none', 0, 0, 12)] });",
        source = "source({ needs: { power: { app: 'battery', from: 'many'$needs } } });",
        choices = mapOf("power" to TileChoice(from = listOf(ElementRef(element = "battery", device = laptop.device_id), mouse, buds))),
    )

    @Test
    fun aListInputHoldsTheChosenAccessoriesOfEveryDevice() = runTest {
        val bench = bench(worn(", accessories: true"), line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)), mouse.element to charged("MX", "mouse", 0.7f))
        bench.elsewhere.value = mapOf(phone.device_id to mapOf(buds.element to charged("Buds", "headphones", 0.3f, bench.env.clock.now())))
        runCurrent()

        assertEquals("Laptop laptop 50 false,MX mouse 70 false,Buds headphones 30 true", bench.texts.last())
        assertEquals(setOf("battery", mouse.element), bench.runtime.reads.first(), "only the mouse is of the device that draws")
    }

    @Test
    fun accessoriesStayOutOfAnInputWithoutThemAndOfATileOpenToTaps() = runTest {
        val open = "state: { n: 0 }, on: { cup: { label: 'Cup', friends: true, run: s => s } },"
        for (program in listOf(worn(""), worn(", accessories: true", open))) {
            val bench = bench(program, line = null)
            bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
            bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)), mouse.element to charged("MX", "mouse", 0.7f))
            runCurrent()
            assertEquals("Laptop laptop 50 false", bench.texts.last(), program.source)
        }
    }

    @Test
    fun theReadingOfAChosenDeviceThatLeftIsNotReplacedByTheDrawersOwn() = runTest {
        val song = "tile({ sample: { song: {} }, render: ({ data }) => [text(data.song.title || 'silence', 0, 0, 12)] });"
        val program = TileProgram(code = song, source = "source({ needs: { song: { app: 'media' } } });", choices = fromPhone("song", "media"))
        val bench = bench(program, line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.elsewhere.value = mapOf(phone.device_id to mapOf("media" to Element(media = Media(title = "Theirs"))))
        bench.readings.value = mapOf("media" to Element(media = Media(title = "Mine")))
        runCurrent()

        bench.edit { it.copy(devices = listOf(laptop)) }
        bench.elsewhere.value = emptyMap()
        advanceTimeBy(1.minutes)

        assertEquals(listOf("Theirs"), bench.texts.distinct())
    }

    private fun powerAt(at: Instant, level: Float = 0.5f) = Element(observed_at = wireOf(at), battery = Battery(level = level))

    @Test
    fun eachSourceOfAListInputIsToldWithItsOwnTimeAndASilentDeviceWithNone() = runTest {
        val bench = bench(worn(", accessories: true"), line = null)
        bench.edit { tile ->
            val theirs = ElementRef(element = "battery", device = phone.device_id)
            val from = tile.program.choices.getValue("power").from + theirs
            tile.copy(program = tile.program.copy(choices = mapOf("power" to TileChoice(from))), here = laptop, devices = listOf(laptop, phone))
        }
        val now = bench.env.clock.now()
        bench.readings.value = mapOf(
            "battery" to powerAt(now),
            mouse.element to charged("MX", "mouse", 0.7f, now - 24.hours).copy(observed_at = wireOf(now)),
        )
        runCurrent()
        val ofLaptop = listOf(AppRead(laptop.device_id, at = now), AppRead(laptop.device_id, "MX", now - 24.hours))
        assertEquals(mapOf("gpu" to mapOf("power" to ofLaptop + AppRead(phone.device_id))), bench.runtime.appReads.value)

        bench.elsewhere.value = mapOf(phone.device_id to mapOf("battery" to powerAt(now - 72.hours)))
        runCurrent()
        assertEquals(ofLaptop + AppRead(phone.device_id, at = now - 72.hours), bench.runtime.appReads.value["gpu"]?.get("power"))

        bench.edit { it.copy(devices = listOf(laptop)) }
        runCurrent()
        assertEquals(ofLaptop, bench.runtime.appReads.value["gpu"]?.get("power"), "a device that left the account is no source")
    }

    @Test
    fun theSourcesOfAnOlderProgramAreToldAlsoWhereAnotherDeviceDrawsIt() = runTest {
        val program = mixed("power: { app: 'battery' }, walk: { app: 'steps' }").copy(choices = fromPhone("walk", "steps"))
        val drawer = bench(program, line = null)
        drawer.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        val sibling = Bench(
            this,
            OwnTile(program, setOf(small), emptySet(), here = laptop, devices = listOf(laptop, phone), namedDevice = DeviceId(phone.device_id), taken = false),
        )
        val own = Instant.fromEpochSeconds(100)
        val theirs = Instant.fromEpochSeconds(200)
        for (bench in listOf(drawer, sibling)) {
            bench.readings.value = mapOf("battery" to powerAt(own))
            val steps = Element(observed_at = wireOf(theirs), steps = Steps(count = 7))
            bench.elsewhere.value = mapOf(phone.device_id to mapOf("battery" to powerAt(theirs), "steps" to steps))
        }
        runCurrent()

        val walk = "walk" to listOf(AppRead(phone.device_id, at = theirs))
        assertEquals(mapOf("gpu" to mapOf("power" to listOf(AppRead(laptop.device_id, at = own)), walk)), drawer.runtime.appReads.value)
        assertEquals(mapOf("gpu" to mapOf("power" to listOf(AppRead(phone.device_id, at = theirs)), walk)), sibling.runtime.appReads.value)
        assertEquals(emptyList(), sibling.offered)
    }

    @Test
    fun aTileWithARequiredReadingThatNeverCameSaysWhatItWaitsForAndFromWhere() = runTest {
        val needs = "power: { app: 'battery' }, walk: { app: 'steps' }"
        val bench = bench(mixed(needs).copy(choices = fromPhone("walk", "steps")), line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.readings.value = emptyMap()
        runCurrent()
        assertEquals(TileStatus.AwaitsReading("battery", listOf("Laptop")), bench.status)

        bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
        runCurrent()
        assertEquals(TileStatus.AwaitsReading("steps", listOf("Phone")), bench.status)
        assertEquals(emptyList(), bench.texts)

        bench.elsewhere.value = mapOf(phone.device_id to mapOf("steps" to Element(steps = Steps(count = 7))))
        runCurrent()
        assertEquals("- - 50 7" to TileStatus.Drawn, bench.texts.last() to bench.status)

        bench.elsewhere.value = emptyMap()
        runCurrent()
        assertEquals(TileStatus.Drawn, bench.status, "a tile that was drawn keeps its last value")
    }

    @Test
    fun aTileWaitingForADeviceWithAnOldAppSaysToUpdateItUntilItIsUpdated() = runTest {
        val bench = bench(mixed("walk: { app: 'steps' }").copy(choices = fromPhone("walk", "steps")), line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone), senders = emptySet()) }
        bench.readings.value = emptyMap()
        runCurrent()
        assertEquals(TileStatus.AwaitsReading("steps", listOf("Phone"), toUpdate = listOf("Phone")), bench.status)

        bench.edit { it.copy(senders = setOf(phone.device_id.hex())) }
        runCurrent()
        assertEquals(TileStatus.AwaitsReading("steps", listOf("Phone")), bench.status)
    }

    @Test
    fun aTrackOfAnotherDeviceIsWaitedForUntilThatDeviceSaysItPlaysNothing() = runTest {
        val song = "tile({ sample: { song: {} }, render: ({ data }) => [text(data.song.title || 'silence', 0, 0, 12)] });"
        val program = TileProgram(code = song, source = "source({ needs: { song: { app: 'media' } } });", choices = fromPhone("song", "media"))
        val bench = bench(program, line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.readings.value = emptyMap()
        runCurrent()
        assertEquals(emptyList<String>() to TileStatus.AwaitsReading("media", listOf("Phone")), bench.texts to bench.status)

        bench.elsewhere.value = mapOf(phone.device_id to mapOf("media" to Element(id = "media")))
        runCurrent()
        assertEquals(listOf("silence") to TileStatus.Drawn, bench.texts to bench.status)
    }

    @Test
    fun aTileOpenToTapsNeverTakesTheReadingOfAnotherDevice() = runTest {
        val open = "tile({ sample: { walk: { steps: 0 } }, state: { n: 0 }, on: { cup: { label: 'Cup', friends: true, run: s => s } }, " +
            "render: ({ data }) => [text(data.walk.steps + ' steps', 0, 0, 12)] });"
        val program = TileProgram(code = open, source = "source({ needs: { walk: { app: 'steps' } } });", choices = fromPhone("walk", "steps"))
        val bench = bench(program, line = null)
        bench.edit { it.copy(here = laptop, devices = listOf(laptop, phone)) }
        bench.elsewhere.value = mapOf(phone.device_id to mapOf("steps" to Element(steps = Steps(count = 4200))))
        bench.readings.value = emptyMap()
        runCurrent()
        assertEquals(emptyList(), bench.texts)

        bench.readings.value = mapOf("steps" to Element(steps = Steps(count = 7)))
        runCurrent()
        assertEquals("7 steps", bench.texts.last())
    }

    @Test
    fun aLineNobodyApprovedHereNeverRunsAndTheOldDrawingStays() = runTest {
        val bench = bench()
        bench.edit { it.copy(program = gauge("every: '1m', shell: 'rm'")) }
        advanceTimeBy(1.hours)

        assertEquals(TileStatus.AwaitsApproval(listOf("rm")), bench.status)
        assertEquals(1, bench.asked.size)
        assertEquals(listOf("1 pct 2"), bench.texts)
    }

    @Test
    fun anApprovedLineIsNoLongerAskedForWhileItRunsForTheFirstTime() = runTest {
        val bench = bench()
        bench.edit { it.copy(program = gauge("every: '1m', shell: 'https://gpu'")) }
        runCurrent()
        assertEquals(TileStatus.AwaitsApproval(listOf("https://gpu")), bench.status)

        bench.answer = {
            delay(5.seconds)
            "3"
        }
        bench.edit { it.copy(approvedLines = setOf("https://gpu")) }
        advanceTimeBy(1.seconds)
        assertEquals(null, bench.status)

        advanceTimeBy(5.seconds)
        assertEquals(TileStatus.Drawn, bench.status)
    }

    @Test
    fun theApprovalOfALineSurvivesANewViewAlone() = runTest {
        val bench = bench()
        bench.edit { it.copy(program = it.program.copy(code = GAUGE.replace("cols].join(' ')", "cols].join('/')"))) }
        runCurrent()

        assertEquals(TileStatus.Drawn, bench.status)
        assertEquals("2/pct/2", bench.texts.last())
    }

    @Test
    fun aProgramStoredBeforeTheSplitKeepsItsLastDrawingAndSaysWhy() = runTest {
        val bench = bench()
        val stored = "tile({ sample: { load: 99 }, knobs: { unit: { value: 'pct' } }, every: '1m', source: { shell: 'gpu' }, $SHOW });"
        bench.edit { it.copy(program = TileProgram(code = stored)) }
        advanceTimeBy(1.hours)

        val failed = assertIs<TileStatus.Failed>(bench.status)
        assertTrue("belongs in source.js" in failed.problem.describe(), failed.problem.describe())
        assertEquals(listOf("1 pct 2"), bench.texts)

        val fresh = bench(TileProgram(code = stored))
        advanceTimeBy(1.hours)
        assertEquals(emptyList(), fresh.texts)
    }

    @Test
    fun withTheUserAwayTheShellSlowsDown() = runTest {
        val bench = bench()
        bench.attention.value = TileAttention.AWAY
        advanceTimeBy(11.minutes)

        assertEquals(listOf(0.minutes, 5.minutes, 10.minutes), bench.asked)
    }

    @Test
    fun withTheUserAwayAnAddressIsNotAskedAndADueOneIsAskedOnTheReturn() = runTest {
        val bench = bench(gauge("every: '1m', url: 'https://gpu'"), line = null)
        bench.attention.value = TileAttention.AWAY
        advanceTimeBy(1.hours)
        assertEquals(1, bench.asked.size)

        bench.attention.value = TileAttention.PRESENT
        runCurrent()
        assertEquals(2, bench.asked.size)
    }

    @Test
    fun nothingSeenInIncognitoIsEverDrawn() = runTest {
        val bench = bench()
        bench.answer = {
            bench.attention.value = TileAttention.INCOGNITO
            "666"
        }
        advanceTimeBy(1.hours)
        assertEquals(2, bench.asked.size)

        bench.answer = { "3" }
        bench.attention.value = TileAttention.PRESENT
        runCurrent()
        assertEquals(listOf("1 pct 2", "3 pct 2"), bench.texts)
    }

    @Test
    fun aFailingSourceKeepsTheDrawingAndIsAskedLessAndLess() = runTest {
        val bench = bench()
        bench.answer = { throw TileSourceFailure("exit 1") }
        advanceTimeBy(1.minutes + 1.seconds)
        assertEquals(TileStatus.NoData("exit 1"), bench.status)
        advanceTimeBy(6.hours)
        val gaps = bench.asked.drop(1).zipWithNext { a, b -> b - a }
        assertEquals(listOf("1 pct 2"), bench.texts)
        assertEquals(true, gaps.last() > 30.minutes && gaps.last() <= 1.hours, "$gaps")

        bench.answer = { "7" }
        advanceTimeBy(1.hours)
        assertEquals("7 pct 2" to TileStatus.Drawn, bench.texts.last() to bench.status)
    }

    @Test
    fun aKnobAndASizeAreDrawnAtOnceAndSettleBeforeFriendsSeeThem() = runTest {
        val bench = bench()
        bench.edit { it.copy(program = it.program.copy(knobs = mapOf("unit" to "%"))) }
        runCurrent()
        bench.edit { it.copy(sizes = setOf(small, TileSize(4, 2))) }
        runCurrent()

        assertEquals(listOf("1 pct 2", "1 % 2", "1 % 2"), bench.texts)
        assertEquals(setOf(small, TileSize(4, 2)), bench.drawings.last().keys)
        assertEquals(listOf(Duration.ZERO, TAPS_SETTLE, TAPS_SETTLE), bench.settles)
        assertEquals(1, bench.asked.size, "the source is not asked again")
    }

    @Test
    fun theDataOfAProgramIsForgottenWithTheProgram() = runTest {
        val bench = bench()
        assertEquals(setOf("gpu"), bench.runtime.data.value.keys)

        bench.edit { it.copy(program = gauge("shell: 'other'")) }
        runCurrent()

        assertEquals(emptyMap(), bench.runtime.data.value)
    }

    @Test
    fun aProgramThatFailsKeepsTheLastDrawing() = runTest {
        val bench = bench()
        bench.edit { it.copy(program = TileProgram(code = "tile({ render() { throw new Error('no') } })")) }
        runCurrent()

        assertIs<TileProblem.Thrown>(assertIs<TileStatus.Failed>(bench.status).problem)
        assertEquals(listOf("1 pct 2"), bench.texts)
    }

    @Test
    fun aReadingOfTheAppIsDrawnOnlyWhereItExists() = runTest {
        val code = "tile({ sample: { steps: 9 }, render: ({ data }) => [text(data.steps + '', 0, 0, 12)] });"
        val bench = bench(TileProgram(code = code, source = "source({ app: 'steps' });"))
        bench.readings.value = mapOf("media" to Element(id = "media", media = Media(title = "Song")))
        runCurrent()
        assertEquals(emptyList(), bench.texts)

        for (count in listOf(100, 100, 250)) {
            bench.readings.value = mapOf("steps" to Element(id = "steps", steps = Steps(count = count)))
            runCurrent()
        }
        assertEquals(listOf("100", "250"), bench.texts)
    }

    @Test
    fun aDrawingLivesAsLongAsItsShortestLivedInputAndHalfAnHourAtLeast() = runTest {
        fun lifeOf(program: TileProgram): Duration? {
            val bench = bench(program)
            runCurrent()
            return bench.lives.last()?.length
        }

        assertEquals(6.hours, lifeOf(mixed("rate: { url: 'https://rate', every: '2h' }")))
        assertEquals(30.minutes, lifeOf(mixed("gpu: { shell: 'gpu', every: '1m' }, rate: { url: 'https://rate', every: '2h' }")))
        assertEquals(null, lifeOf(TileProgram(code = "tile({ render: () => [text('up', 0, 0, 12)] });")))
    }

    @Test
    fun aTileWhoseSourceKeepsFailingIsNoLongerRenewedUntilItAnswers() = runTest {
        val bench = bench()
        assertEquals(true, bench.lives.last()?.renewed)

        bench.answer = { error("exit 1") }
        advanceTimeBy(1.hours)
        assertEquals(false, bench.lives.last()?.renewed)
        assertEquals(listOf("1 pct 2"), bench.texts)

        bench.answer = { "1" }
        advanceTimeBy(1.hours)
        assertEquals(true, bench.lives.last()?.renewed)
    }

    @Test
    fun aTileOfNamedInputsIsRenewedWhileOneOfThemIsFresh() = runTest {
        fun renewedWith(needs: String, failing: Set<String>): Boolean? {
            val bench = bench(mixed(needs))
            bench.readings.value = mapOf("battery" to Element(battery = Battery(level = 0.5f)))
            runCurrent()
            bench.answer = { if (bench.ran.last() in failing) error("exit 1") else "2" }
            advanceTimeBy(1.minutes + 1.seconds)
            return bench.lives.last()?.renewed
        }

        val two = "gpu: { shell: 'gpu', every: '1m' }, rate: { url: 'https://rate', every: '1m' }"
        assertEquals(true, renewedWith(two, setOf("gpu")))
        assertEquals(false, renewedWith(two, setOf("gpu", "https://rate")))
        assertEquals(true, renewedWith("gpu: { shell: 'gpu', every: '1m' }, power: { app: 'battery' }", setOf("gpu")))
    }

    private fun TestScope.isDrawnOnceTheDeviceIsFree(program: (busy: String) -> String) {
        val busyUntil = testEnv().clock.now() + 30.seconds
        val bench = bench(TileProgram(code = program("if (Date.now() < ${busyUntil.toEpochMilliseconds()}) for (;;) {}")), line = null)
        assertEquals<TileStatus?>(TileStatus.Failed(TileProblem.Timeout), bench.status)

        advanceTimeBy(5.minutes)
        runCurrent()

        assertEquals<TileStatus?>(TileStatus.Drawn, bench.status)
        assertEquals(listOf("up"), bench.texts)
    }

    @Test
    fun aTileOnTheCardLeftBlankByASlowLoadIsDrawnLaterWithNoChangeOfTheTile() = runTest {
        isDrawnOnceTheDeviceIsFree { busy -> "$busy tile({ sample: {}, render: () => [text('up', 0, 0, 12)] });" }
    }

    @Test
    fun aTileOnTheCardLeftBlankByASlowRenderIsDrawnLaterWithNoChangeOfTheTile() = runTest {
        isDrawnOnceTheDeviceIsFree { busy -> "tile({ sample: {}, render: () => { $busy return [text('up', 0, 0, 12)]; } });" }
    }

    @Test
    fun aSizeThatRanOutOfTimeIsDrawnLaterThoughAnotherSizeThrows() = runTest {
        val wide = TileSize(4, 2)
        val busyUntil = testEnv().clock.now() + 30.seconds
        val code = "tile({ sample: {}, render: ({ cols }) => { if (cols === 2) missing(); " +
            "if (Date.now() < ${busyUntil.toEpochMilliseconds()}) for (;;) {} return [text('up', 0, 0, 12)]; } });"
        val bench = Bench(this, OwnTile(TileProgram(code = code), setOf(small, wide), emptySet(), taken = false))
        assertEquals(emptyList(), bench.drawings)

        advanceTimeBy(5.minutes)
        runCurrent()

        assertEquals(setOf(wide), bench.drawings.lastOrNull()?.keys)
    }

    @Test
    fun aProgramThatNoLongerDrawsLeavesADrawingNobodyRenews() = runTest {
        val throwsOnTwo = "tile({ sample: { load: 9 }, render: ({ data }) => { if (data.load === 2) throw new Error('no'); return [text('up', 0, 0, 12)]; } });"
        val rendering = bench(gpu.copy(code = throwsOnTwo))
        assertEquals(true, rendering.lives.last()?.renewed)
        advanceTimeBy(1.minutes + 1.seconds)
        assertIs<TileStatus.Failed>(rendering.status)
        assertEquals(false, rendering.lives.last()?.renewed)

        val replaced = bench()
        replaced.edit { it.copy(program = it.program.copy(code = "tile({")) }
        runCurrent()
        assertIs<TileStatus.Failed>(replaced.status)
        assertEquals(false, replaced.lives.last()?.renewed)
    }

    @Test
    fun aTileOfTheDayStartsAgainAtMidnightWithNobodyTouchingIt() = runTest {
        val counter = "tile({ state: { cups: 0 }, reset: 'day', render: ({ data }) => [text(data.cups + '', 0, 0, 12)] });"
        val bench = bench(TileProgram(code = counter))
        val tapped = bench.env.clock.now().toJavaInstant()
        bench.states.value = mapOf("gpu" to TileState(keys = mapOf("cups" to 3.0), acted_at = tapped))
        advanceTimeBy(1.days)

        assertEquals(listOf("0", "3", "0"), bench.texts)
    }

    @Test
    fun aTileThatLeftTheCardAsksNothingMore() = runTest {
        val bench = bench()
        bench.tiles.value = emptyMap()
        advanceTimeBy(1.hours)

        assertEquals(1, bench.asked.size)
        assertEquals(null, bench.status)
    }
}
