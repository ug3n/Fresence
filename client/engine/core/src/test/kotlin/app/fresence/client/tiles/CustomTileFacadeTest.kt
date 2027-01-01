package app.fresence.client.tiles

import app.fresence.client.RecordingLogger
import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.InputReading
import app.fresence.model.RoomId
import app.fresence.model.scene.DeviceInput
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileSourceState
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileTrouble
import app.fresence.model.storedTile
import app.fresence.model.storedTiles
import app.fresence.model.tileVersions
import app.fresence.model.toWire
import app.fresence.model.withStoredTiles
import fresence.content.v1.AllowedHost
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.CardMakeup
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.InputFailure
import fresence.content.v1.InputProblem
import fresence.content.v1.InputValue
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.ProgramTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileDraft
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PLAIN = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val TONED = "tile({ name: \"Tone\", sample: {}, render: () => ({ plate: tones(\"primary\").plate, nodes: [] }) });"
private const val LINE_VIEW = "tile({ name: \"Gpu\", sample: { load: 1 }, render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val BROKEN_WHEN_WIDE = "tile({ sample: {}, render: ({ cols }) => cols === 4 ? missing() : ({ plate: \"#000000\", nodes: [] }) });"
private const val LINE_SOURCE = "source({ shell: \"nvidia-smi\" });"
private const val LINE = "```js\n$LINE_VIEW\n```\n```js\n$LINE_SOURCE\n```"
private const val LOAD = "```js\ntile({ name: \"Cpu\", sample: { load: 1 }, " +
    "render: ({ data }) => ({ nodes: [text(String(data.load), 0, 0, 12)] }) });\n```\n```js\nsource({ app: \"cpu\" });\n```"

private const val TURNED = "tile({ name: \"Turn\", knobs: { n: { value: 1, min: 1, max: 9 } }, sample: {}, " +
    "render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val HEATED = "tile({ name: \"Heat\", sample: { hot: false }, states: { \"Hot\": { hot: true } }, " +
    "render: ({ data }) => ({ plate: data.hot ? \"#ff0000\" : \"#000000\", nodes: [] }) });"
private const val DRUNK = "tile({ name: \"Cups\", state: { cups: 0 }, sample: { cups: 2, hot: false }, " +
    "render: ({ data }) => ({ nodes: [text(data.cups + (data.hot ? \" hot\" : \"\"), 0, 0, 12)] }) });"
private const val WHITE = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#ffffff\", nodes: [] }) });"

private const val ENDLESS = "for (;;) {}"

private class HeldEngine : CoroutineDispatcher() {
    private val queued = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued.add(block)
    }

    fun run() {
        while (queued.isNotEmpty()) queued.removeFirst().run()
    }
}

private class CountedEngine(private val engine: CoroutineDispatcher) : CoroutineDispatcher() {
    var starts = 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        starts++
        engine.dispatch(context, block)
    }
}

internal class Factory(
    scope: TestScope,
    hasShell: Boolean = true,
    drawsOn: CoroutineDispatcher? = null,
    friends: FriendTiles = scope.idleFriendTiles(),
    loadBudget: Duration = LOAD_BUDGET,
    newApi: Boolean = true,
) {
    val log = RecordingLogger()
    val env = scope.testEnv(log)
    val tappedIn = mutableListOf<RoomId?>()
    val account = MutableStateFlow<AccountContent?>(AccountContent())
    val config = MutableStateFlow(Config())
    val live = MutableStateFlow(LiveTiles())
    val shownIn = MutableStateFlow(emptyMap<RoomId, Set<String>>())
    val drawingsOfOthers = MutableStateFlow(emptySet<ElementRef>())
    val readings = MutableStateFlow(emptyMap<String, Element>())
    val statuses = MutableStateFlow(emptyMap<String, TileStatus>())
    val awaitedHosts = MutableStateFlow(emptyMap<String, List<AllowedHost>>())
    private val engine = StandardTestDispatcher(scope.testScheduler)
    val here = "here".encodeUtf8()
    var active = setOf(here)
    private val bench = TileBench(
        env,
        account,
        { config.value.approvedLines(it) },
        { here },
        { block -> account.update { block(it!!) } },
        engine,
    )
    val tiles = CustomTileFacade(
        env,
        account,
        config,
        { here },
        { active },
        hasShell,
        bench,
        statuses,
        combine(account, shownIn, drawingsOfOthers) { content, shown, drawn -> content!!.awaitedDrawings(here, shown, drawn) },
        live,
        { readings },
        { _, _, _, room ->
            tappedIn += room
            null
        },
        { _, _ -> },
        { _, _ -> },
        friends,
        { block -> account.update { block(it!!) } },
        { block -> config.update(block) },
        drawsOn ?: engine,
        loadBudget = loadBudget,
        awaitedHosts = awaitedHosts,
        newApi = { newApi },
    )

    fun preview(look: TileLook) = tiles.tilePreview(flowOf(look))

    suspend fun textOf(look: TileLook) = preview(look).first().scene!!.nodes.single().text!!.text

    suspend fun pasted(tile: String, code: String): Int = assertIs<TilePasted.Added>(tiles.pasteTile(tile, code)).version
}

private const val LINE_OF_ONE = "```js\ntile({ api: 2, name: 'Gpu', sample: { gpu: { load: 1 } }, render: () => ({ nodes: [] }) });\n```\n" +
    "```js\nsource({ needs: { gpu: { shell: 'gpu', every: '1m' } } });\n```"

private fun look(tile: String, version: Int? = 1, tone: TileTone? = null) = TileLook(tile, version, TileSize(2, 2), null, TileSetup(tone = tone))

private fun turned(n: Int) = look("turn").copy(setup = TileSetup(knobs = mapOf("n" to KnobValue.Amount(n.toDouble()))))

private fun TestScope.watch(previews: Flow<TilePreview>): List<TilePreview> {
    val seen = mutableListOf<TilePreview>()
    backgroundScope.launch { previews.toList(seen) }
    runCurrent()
    return seen
}

class CustomTileFacadeTest {
    @Test
    fun aPreviewNamesTheSettingsWithWhatTheOwnerSet() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        held.pasted(
            "cups",
            "tile({ api: 2, name: 'T', sample: {}, settings: { " +
                "nick: { type: 'text', label: 'Nick', hint: 'yours' }, " +
                "goal: { type: 'number', label: 'Goal', unit: 'ml', min: 100, max: 900, value: 300 }, " +
                "mode: { type: 'choice', label: 'Mode', choices: { a: 'First', b: 'Second' }, value: 'a' } }, " +
                "render(t) { return { nodes: [text([t.settings.nick ?? '-', t.settings.goal, t.settings.mode].join(' '), 0, 0, 12)] }; } });",
        )
        val seen = watch(held.tiles.tilePreview(flowOf(look("cups"))))
        val (nick, goal, mode) = seen.last().settings
        assertEquals(listOf("Nick", "yours", null), listOf(nick.label, nick.hint, nick.value))
        assertEquals(listOf("ml", 100.0, 900.0, 300.0), listOf(goal.unit, goal.min, goal.max, goal.value?.number))
        assertEquals(mapOf("a" to "First", "b" to "Second"), mode.choices)

        held.tiles.setTileSetting("cups", "nick", FieldValue(text = "bob"))
        runCurrent()

        assertEquals("bob", seen.last().settings.first().value?.text)
        assertEquals("bob 300 a", seen.last().scene?.nodes?.single()?.text?.text)
    }

    @Test
    fun aTileWaitingForAHostNamesItAheadOfAnythingButALine() = runTest {
        val held = Factory(this)
        val hosts = listOf(AllowedHost(host = "chess.invalid", settings = listOf("nick")))
        held.account.value = AccountContent(tiles = mapOf("chess" to TileProgram(code = PLAIN)))
        fun trouble() = runCurrent().let { held.tiles.view.value.tiles.single().trouble }

        held.awaitedHosts.value = mapOf("chess" to hosts)
        held.statuses.value = mapOf("chess" to TileStatus.NoData("rating: chess.invalid waits"))
        assertEquals(TileTrouble.AwaitsHosts(hosts), trouble())
        held.statuses.value = mapOf("chess" to TileStatus.AwaitsReading("steps", emptyList(), emptyList()))
        assertEquals(TileTrouble.AwaitsHosts(hosts), trouble())
        held.statuses.value = mapOf("chess" to TileStatus.AwaitsApproval(listOf("uptime")))
        assertEquals(TileTrouble.AwaitsApproval(listOf("uptime")), trouble())

        held.tiles.allowTileHosts("chess", hosts)
        assertEquals(hosts, held.account.value?.allowedHosts("chess"))
    }

    @Test
    fun aTapCarriesTheRoomItWasMadeIn() = runTest {
        val held = Factory(this)
        val home = RoomId("home".encodeUtf8())

        held.tiles.actOnTile("cups", "drink", room = home)
        held.tiles.actOnTile("cups", "drink")

        assertEquals(listOf(home, null), held.tappedIn)
    }

    @Test
    fun aPasteTakesTheProgramOutOfAChattyAnswerAndLeavesTheAgentLinkAlone() = runTest {
        val held = Factory(this)
        val answer = "Sure!\n```js\n$PLAIN\n```\nInstall nothing:\n```sh\necho done\n```\nEnjoy."
        held.pasted("cups", answer)
        held.pasted("cups", PLAIN)
        runCurrent()

        assertEquals(PLAIN, held.account.value!!.tileVersions("cups").first().second.program?.code)
        assertNull(held.account.value!!.tile_agent)
        assertIs<TilePasted.Problem>(held.tiles.pasteTile("cups", "I cannot do that"))
        val broken = assertIs<TilePasted.Problem>(held.tiles.pasteTile("cups", "tile({ render: () => missing() });"))
        assertTrue("missing" in broken.text)
    }

    @Test
    fun findingsOfAPastedTileReachThePersonWhoPastedAndTheVersionStays() = runTest {
        val held = Factory(this)
        assertEquals<TilePasted>(TilePasted.Added(1), held.tiles.pasteTile("cups", PLAIN))

        val added = assertIs<TilePasted.Added>(held.tiles.pasteTile("cups", BROKEN_WHEN_WIDE))

        assertEquals(2, added.version)
        assertTrue("missing" in added.problem.orEmpty(), added.problem)
        assertEquals(BROKEN_WHEN_WIDE, held.account.value!!.tileVersions("cups").last().second.program?.code)
    }

    @Test
    fun theCopiedTaskPastedAsTheAnswerMakesNoTileOfItsExample() = runTest {
        val held = Factory(this)
        held.pasted("cups", PLAIN)
        val fresh = held.tiles.tileTask("steps", "a counter of steps")
        val remake = held.tiles.tileTask("cups", "make it red")
        assertTrue(PLAIN in remake, remake)
        val unreadable = assertIs<TilePasted.Problem>(held.tiles.pasteTile("steps", "I cannot do that"))

        val crlf = "\n  " + fresh.replace("\n", "\r\n") + "\r\n"
        val respaced = fresh.replace("\n", " \n\n").replace("    ", "\t")
        for ((tile, pasted) in listOf("steps" to fresh, "steps" to crlf, "steps" to respaced, "cups" to remake)) {
            assertEquals<TilePasted>(unreadable.copy(quotesTask = true), held.tiles.pasteTile(tile, pasted), pasted.take(40))
        }

        held.pasted("steps", "You asked:\n$fresh\n\nHere it is.\n```js\n$WHITE\n```")
        assertEquals(WHITE, held.account.value!!.tileVersions("steps").single().second.program?.code)
        assertEquals(1, held.account.value!!.tileVersions("cups").size)
    }

    @Test
    fun aTileIsNamedBeforeItIsWrittenAsItIsNamedOnceItIs() = runTest {
        val held = Factory(this)
        held.pasted("cpu", LOAD)
        val named = held.tiles.tileRef(look("cpu"))
        assertTrue(held.account.value!!.tiles.isEmpty())

        assertEquals(held.tiles.placeTile(look("cpu"), emptyList()), named)
    }

    @Test
    fun aLookIsNamedByItsTileAndDrawnByTheDeviceThatPlacesIt() = runTest {
        val held = Factory(this)
        held.pasted("bars", "```js\n$PLAIN\n```\n```js\nsource({ look: 'battery' });\n```")
        held.pasted("cpu", LOAD)

        assertEquals("battery" to null, held.tiles.lookOf(look("bars")) to held.tiles.lookOf(look("cpu")))
        assertEquals(held.here, held.tiles.placeTile(look("bars"), emptyList()).device)
    }

    @Test
    fun aTileOfBatteryAndStepsPlacedOnAComputerIsDrawnByThePhone() = runTest {
        val held = Factory(this)
        val phone = "phone".encodeUtf8()
        held.account.value = AccountContent(
            devices = listOf(
                Device(device_id = held.here, kind = DeviceKind.DEVICE_KIND_LAPTOP),
                Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
            ),
        )
        held.pasted("day", "```js\n$PLAIN\n```\n```js\nsource({ app: ['battery', 'steps'] });\n```")

        assertEquals(phone, held.tiles.placeTile(look("day"), emptyList()).device)
    }

    @Test
    fun aKnobTurnedOnThePlacedTileKeepsItsLiveDataAndDoesNotFallBackToTheSample() = runTest {
        val held = Factory(this)
        held.pasted("cups", DRUNK)
        held.tiles.placeTile(look("cups"), emptyList())
        held.live.value = LiveTiles(
            data = mapOf("cups" to JsonObject(mapOf("hot" to JsonPrimitive(true)))),
            states = mapOf("cups" to TileState(keys = mapOf("cups" to 5.0))),
        )

        assertEquals("5 hot", held.textOf(look("cups", version = null)))
    }

    @Test
    fun theNowOfAVersionInTheFactoryIsWhatTheCardShowsAndNotTheSample() = runTest {
        val held = Factory(this)
        held.pasted("cups", DRUNK)
        assertEquals("2", held.textOf(look("cups")))

        held.tiles.placeTile(look("cups"), emptyList())
        held.live.value = LiveTiles(
            data = mapOf("cups" to JsonObject(mapOf("hot" to JsonPrimitive(true)))),
            states = mapOf("cups" to TileState(keys = mapOf("cups" to 5.0))),
        )

        assertEquals("5 hot", watch(held.preview(look("cups"))).last().scene!!.nodes.single().text!!.text)
    }

    @Test
    fun aPreviewOfATileWithACanvasKeepsWhatTheCanvasDrew() = runTest {
        val held = Factory(this)
        held.pasted("art", "tile({ name: 'T', render: () => [canvas(0, 0, 152, 72, c => c.fill(rect(0, 0, 4, 4), 'primary'), { id: 'art' })] });")

        val preview = watch(held.preview(look("art"))).last()

        assertEquals(0, preview.scene!!.nodes.size)
        assertEquals(1, preview.art!!.sizes.single().scene!!.nodes.count { it.canvas != null })
    }

    @Test
    fun aTileTellsTheWordsItWasFirstAskedWithAfterAChange() = runTest {
        val held = Factory(this)
        for ((words, code) in listOf("count my coffee" to PLAIN, "make it white" to WHITE)) {
            held.tiles.askForTile("cups", words)
            held.pasted("cups", code)
        }
        held.tiles.placeTile(look("cups", version = 2), emptyList())
        runCurrent()

        assertEquals("count my coffee\nmake it white", held.tiles.view.value.tiles.single().request)
    }

    @Test
    fun aPlacedTileOfTheOldFormatIsOldUntilAVersionOfTheNewOneComes() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        fun old() = held.tiles.view.value.tiles.single().old
        held.pasted("cups", PLAIN)
        runCurrent()
        assertEquals(false, old())

        held.tiles.placeTile(look("cups"), emptyList())
        runCurrent()
        assertEquals(true, old())

        held.pasted("cups", "tile({ api: 2, name: 'Cups', sample: {}, render: () => ({ nodes: [] }) });")
        runCurrent()
        assertEquals(false, old())
    }

    @Test
    fun theAccountTellsATileMadeAgainButNotPlacedAndNeverOffersItsOldFormatBack() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        fun tile() = held.tiles.view.value.tiles.single()
        fun told() = tile().remadeNotPlaced to tile().versions.map { it.number }
        held.pasted("cups", PLAIN)
        held.tiles.placeTile(look("cups"), emptyList())
        held.pasted("cups", "tile({ api: 2, name: 'Cups', sample: {}, render: () => ({ nodes: [] }) });")
        runCurrent()
        assertEquals(true to listOf(2), told())

        held.tiles.placeTile(look("cups", version = 2), emptyList())
        runCurrent()
        assertEquals(false to listOf(2), told())
    }

    @Test
    fun noTileIsOldWhereTheNewFormatDoesNotRun() = runTest {
        val held = Factory(this, newApi = false)
        held.pasted("cups", PLAIN)
        held.tiles.placeTile(look("cups"), emptyList())
        runCurrent()

        assertEquals(false, held.tiles.view.value.tiles.single().old)
    }

    @Test
    fun thePanelOfAPlacedTileTellsEachInputWithItsDeviceItsAgeAndTheFailureAfterTheValue() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        val code = "tile({ api: 2, name: 'T', sample: {}, render: () => ({ nodes: [] }) });"
        val source = "source({ needs: { score: { shell: 'score', label: 'Score' }, walk: { app: 'steps' } } });"
        held.pasted("day", "```js\n$code\n```\n```js\n$source\n```")
        held.tiles.placeTile(look("day"), emptyList())
        val laptop = Device(device_id = held.here, name = "Laptop")
        held.account.update { it!!.copy(devices = listOf(laptop)) }
        val timedOut = InputFailure(at = java.time.Instant.ofEpochSecond(200), problem = InputProblem.INPUT_PROBLEM_TIMEOUT)
        held.live.value = LiveTiles(
            appReads = mapOf("day" to mapOf("walk" to listOf(AppRead(held.here, at = Instant.fromEpochSeconds(300))))),
            readings = mapOf(
                InputKey("day", "score") to InputReading(
                    value = InputValue(at = java.time.Instant.ofEpochSecond(100)),
                    valueDevice = held.here,
                    failure = timedOut,
                    failureDevice = held.here,
                    failed = true,
                ),
            ),
        )

        assertEquals(
            listOf(
                TileSourceState("Score", line = true, device = laptop, at = Instant.fromEpochSeconds(100), failure = timedOut),
                TileSourceState("", "steps", device = laptop, at = Instant.fromEpochSeconds(300)),
            ),
            held.preview(look("day", version = null)).first().sources,
        )
    }

    @Test
    fun anOlderProgramNamesEachDeviceOfAnInputWithItsOwnTimeAndLeavesItsLinesOut() = runTest {
        val held = Factory(this)
        val laptop = Device(device_id = held.here, kind = DeviceKind.DEVICE_KIND_LAPTOP, name = "ann")
        val pixel = Device(device_id = "pixel".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE, name = "ann.phone")
        held.account.update { it!!.copy(devices = listOf(laptop, pixel)) }
        val needs = "power: { app: 'battery', from: 'many', accessories: true, label: 'Batteries' }, work: { app: 'cpu' }, gpu: { shell: 'gpu-load' }"
        val version = held.pasted("day", mixed(needs))
        held.tiles.placeTile(look("day", version), emptyList())
        val (now, yesterday) = Instant.fromEpochSeconds(200_000) to Instant.fromEpochSeconds(100_000)
        val power = listOf(AppRead(held.here, at = now), AppRead(held.here, "Buds", yesterday), AppRead(pixel.device_id))
        held.live.value = LiveTiles(data = mapOf("day" to JsonObject(emptyMap())), appReads = mapOf("day" to mapOf("power" to power)))

        assertEquals(
            listOf(
                TileSourceState("Batteries", "battery", device = laptop, at = now),
                TileSourceState("Batteries", "battery", device = laptop, accessory = "Buds", at = yesterday),
                TileSourceState("Batteries", "battery", device = pixel),
                TileSourceState("", "cpu"),
            ),
            held.preview(look("day", version = null)).first().sources,
        )
    }

    @Test
    fun aPreviewOfTheNewApiShowsTheAgesTheCardShowsAndFreshOnesOnTheSample() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        val code = "tile({ api: 2, name: 'T', sample: { gpu: { load: 9 } }, " +
            "render: ({ data, inputs }) => [text([data.gpu?.load ?? '-', inputs.gpu.stale].join(' '), 0, 0, 12)] });"
        held.pasted("gpu", "```js\n$code\n```\n```js\nsource({ needs: { gpu: { shell: 'gpu' } } });\n```")
        assertEquals("9 false", held.textOf(look("gpu")))

        held.tiles.placeTile(look("gpu"), emptyList())
        held.live.value = LiveTiles(
            data = mapOf("gpu" to JsonObject(mapOf("gpu" to JsonObject(mapOf("load" to JsonPrimitive(7)))))),
            inputs = mapOf("gpu" to JsonObject(mapOf("gpu" to JsonObject(mapOf("stale" to JsonPrimitive(true)))))),
        )
        assertEquals("7 true", held.textOf(look("gpu", version = null)))

        held.live.value = LiveTiles(data = mapOf("gpu" to JsonObject(emptyMap())))
        assertEquals("- false", watch(held.preview(look("gpu", version = null))).last().scene!!.nodes.single().text!!.text)
    }

    @Test
    fun aTileOfTheNewApiPlacedAsASceneBecomesAProgramWidgetAndAnOldVersionASceneAgain() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        held.pasted("cups", "tile({ api: 2, name: 'Cups', render: () => ({ nodes: [] }) });")
        held.pasted("cups", "tile({ name: 'Cups', render: () => ({ nodes: [] }) });")
        val scene = Widget(id = "w", scene = SceneTile(ref = ElementRef(element = "tile_cups")))
        val battery = Widget(id = "b", battery = BatteryTile(), drawn = SceneTile(ref = ElementRef(element = "tile_cups")))
        suspend fun place(version: Int): List<Widget> {
            held.tiles.placeTile(look("cups", version), emptyList())
            return held.account.value!!.main_card!!.layout!!.detail
        }

        assertEquals("Cups", held.tiles.programName(look("cups", 1)))
        assertNull(held.tiles.programName(look("cups", 2)))
        held.tiles.placeTile(look("cups", 1), emptyList())
        held.account.update { it!!.copy(main_card = Card(layout = Layout(detail = listOf(scene, battery)))) }

        val program = Widget(id = "w", label = "Cups", program = ProgramTile(tile = "cups"))
        assertEquals(listOf(program, battery), place(version = 1))
        assertEquals(listOf(scene, battery), place(version = 2))
        assertEquals(listOf(program, battery), place(version = 1))
    }

    @Test
    fun aTileChangedByHandIsChangedInTheSetThatHoldsItsProgram() = runTest {
        val held = Factory(this)
        held.pasted("cups", DRUNK)
        held.tiles.placeTile(look("cups"), emptyList())
        val placed = held.account.value!!.tiles.getValue("cups")
        val set = SavedCard(tiles = mapOf("cups" to placed))
        held.account.update {
            it!!.copy(saved_cards = mapOf("c1" to set, "c2" to SavedCard(tiles = mapOf("cups" to placed.copy(code = "older")))))
        }

        held.tiles.tuneTile(look("cups", tone = TileTone.Named.entries.first()))

        val account = held.account.value!!
        assertEquals(account.tiles.getValue("cups"), account.saved_cards.getValue("c1").tiles.getValue("cups"))
        assertEquals("older", account.saved_cards.getValue("c2").tiles.getValue("cups").code)
    }

    @Test
    fun aRemovedTileThatASetHoldsKeepsWhatItCountedAndACardRequestIsNoTile() = runTest {
        val held = Factory(this)
        held.pasted("cups", DRUNK)
        held.tiles.placeTile(look("cups"), emptyList())
        val counted = TileState(keys = mapOf("cups" to 5.0))
        held.account.update {
            it!!.copy(
                tile_states = mapOf("cups" to counted),
                saved_cards = mapOf("c1" to SavedCard(tiles = mapOf("cups" to it.tiles.getValue("cups")))),
                tile_wishes = mapOf("c2" to TileWish(text = "tea", card = CardMakeup.CARD_MAKEUP_MIX)),
            )
        }

        held.tiles.removeCustomTile("cups")
        runCurrent()

        assertEquals(counted, held.account.value!!.tile_states["cups"])
        assertEquals(emptyList(), held.tiles.view.value.tiles.map { it.id })
    }

    @Test
    fun aVersionThatReadsSomethingElseDoesNotGetTheDataOfTheOneOnTheCard() = runTest {
        val held = Factory(this)
        held.pasted("cpu", DRUNK)
        held.tiles.placeTile(look("cpu"), emptyList())
        held.pasted("cpu", LOAD)
        held.live.value = LiveTiles(data = mapOf("cpu" to JsonObject(mapOf("hot" to JsonPrimitive(true)))))

        assertEquals("1", held.textOf(look("cpu", version = 2)))
    }

    @Test
    fun aTileNotOnTheCardYetShowsWhatThisDeviceReadsNotTheSample() = runTest {
        val held = Factory(this)
        held.pasted("cpu", LOAD)
        val seen = watch(held.preview(look("cpu")))
        assertEquals("1", seen.last().scene!!.nodes.single().text!!.text)

        held.readings.value = mapOf("cpu" to Element(load = Load(fraction = 0.73f)))
        runCurrent()

        assertEquals("73", seen.last().scene!!.nodes.single().text!!.text)
    }

    @Test
    fun aPreviewOfAnUnknownVersionSaysSo() = runTest {
        val preview = Factory(this).preview(look("cups", version = 7)).first()

        assertNull(preview.scene)
        assertNotNull(preview.problem)
    }

    @Test
    fun aFailingVersionKeepsTheLastGoodScene() = runTest {
        val held = Factory(this)
        held.pasted("cups", PLAIN)
        val looks = MutableStateFlow(look("cups"))
        val seen = watch(held.tiles.tilePreview(looks))
        val good = assertNotNull(seen.last().scene)
        held.pasted("cups", "tile({ sample: {}, render: ({ cols, rows }) => cols === 2 && rows === 2 ? missing() : { nodes: [] } });")
        looks.value = look("cups", version = 2)
        runCurrent()

        assertNotNull(seen.last().problem)
        assertEquals(good, seen.last().scene)
    }

    @Test
    fun openingAMadeTileDescribesItsProgramOnceForAllSizes() = runTest {
        suspend fun startsOf(open: suspend Factory.() -> Unit): Int {
            val engine = CountedEngine(StandardTestDispatcher(testScheduler))
            val held = Factory(this, drawsOn = engine)
            held.pasted("cups", PLAIN)
            val before = engine.starts
            held.open()
            return engine.starts - before
        }

        val oneSize = startsOf { preview(look("cups")).first() }
        val everySize = startsOf { tiles.tilePreviews(flowOf(look("cups"))).first() }

        assertEquals(oneSize + TILE_SIZES.size - 1, everySize)
    }

    @Test
    fun aChangedLookIsDrawnAtItsOwnSizeFirstAndNeverBesideTheFormerOne() = runTest {
        val held = Factory(this)
        held.pasted("turn", TURNED)
        val looks = MutableStateFlow(turned(1))
        val seen = mutableListOf<Map<TileSize, TilePreview>>()
        backgroundScope.launch { held.tiles.tilePreviews(looks).toList(seen) }
        runCurrent()
        looks.value = turned(2)
        runCurrent()

        val drawn = seen.map { sizes -> sizes.size to sizes.values.map { (it.knobs.single() as TileKnob.Slider).value }.distinct() }
        assertEquals(listOf(TILE_SIZES.size to listOf(1.0), 1 to listOf(2.0), TILE_SIZES.size to listOf(2.0)), drawn)
    }

    @Test
    fun aBurstOfLooksDrawsTheFirstAndTheLast() = runTest {
        val engine = HeldEngine()
        val held = Factory(this, drawsOn = engine)
        held.pasted("turn", TURNED)
        val looks = MutableStateFlow(turned(1))
        val seen = watch(held.tiles.tilePreview(looks))
        (2..9).forEach {
            looks.value = turned(it)
            runCurrent()
        }
        assertEquals(emptyList<TilePreview>(), seen)
        repeat(50) {
            engine.run()
            runCurrent()
        }

        assertEquals(listOf(1.0, 9.0), seen.map { (it.knobs.single() as TileKnob.Slider).value })
    }

    @Test
    fun thePageOfAVersionNeverShowsAnotherVersionsScene() = runTest {
        val held = Factory(this)
        held.pasted("cups", PLAIN)
        held.pasted("cups", WHITE)
        val first = held.preview(look("cups")).first().scene
        val page = watch(held.preview(look("cups", version = 2)))

        assertEquals(1, page.map { it.scene }.distinct().size)
        assertNotEquals(first, page.first().scene)
    }

    @Test
    fun aReopenedPageStartsWholeAndNeverWithTheCardsFormerProgram() = runTest {
        val held = Factory(this)
        held.pasted("turn", TURNED)
        held.tiles.placeTile(look("turn"), emptyList())
        val page = held.preview(look("turn", version = null))
        val former = page.first()
        assertEquals(former, page.first())
        assertEquals(1, former.knobs.size)

        held.pasted("turn", WHITE)
        held.tiles.placeTile(look("turn", version = 2), emptyList())
        val reopened = watch(page)

        assertEquals(1, reopened.map { it.scene }.distinct().size)
        assertNotEquals(former.scene, reopened.first().scene)
    }

    @Test
    fun aNamedStateDrawsItsData() = runTest {
        val held = Factory(this)
        held.pasted("heat", HEATED)
        val sample = held.preview(look("heat")).first()
        val hot = held.preview(look("heat").copy(state = "Hot")).first()

        assertEquals(listOf("Hot"), sample.states)
        assertNotEquals(sample.scene, hot.scene)
    }

    @Test
    fun aChosenToneSwapsTheMainRole() = runTest {
        val held = Factory(this)
        held.pasted("tone", TONED)
        val own = held.preview(look("tone")).first()
        val toned = held.preview(look("tone", tone = TileTone.Named.BLUE)).first()

        assertTrue(own.toned)
        assertNotEquals(own.scene, toned.scene)
    }

    @Test
    fun aShellLineIsBoundAndApprovedOnTheComputerThatPlacesIt() = runTest {
        val held = Factory(this)
        held.pasted("gpu", LINE)

        assertEquals(held.here, held.tiles.placeTile(look("gpu"), listOf("another line")).device)
        assertEquals(emptyMap(), held.config.value.tile_shells)
        held.tiles.placeTile(look("gpu"), listOf("nvidia-smi"))
        assertEquals(mapOf("gpu" to "nvidia-smi"), held.config.value.tile_shells)
    }

    @Test
    fun aLineApprovedBeforeTheListStaysApprovedBesideASecondOne() = runTest {
        val held = Factory(this)
        held.pasted("gpu", LINE)
        held.config.value = Config(tile_shells = mapOf("gpu" to "nvidia-smi"))
        assertEquals(emptyList(), held.preview(look("gpu")).first().unapproved)

        held.tiles.approveTileLine("gpu", "sensors")
        assertEquals(setOf("nvidia-smi", "sensors"), held.config.value.approvedLines("gpu"))
        assertEquals("sensors", held.config.value.tile_shells["gpu"])

        held.tiles.removeCustomTile("gpu")
        assertEquals(emptySet(), held.config.value.approvedLines("gpu"))
    }

    @Test
    fun aTileAnOlderAppRemovedHasNoApprovedLines() {
        val both = Config().approving("gpu", "nvidia-smi").approving("gpu", "sensors")
        assertEquals(setOf("nvidia-smi", "sensors"), both.approvedLines("gpu"))
        assertEquals(emptySet(), both.approvedLines("cpu"))

        assertEquals(emptySet(), both.copy(tile_shells = emptyMap()).approvedLines("gpu"))
    }

    @Test
    fun aPasteOfTheLookAloneDoesNotLoseTheSourceAndTheTaskShowsBothTexts() = runTest {
        val held = Factory(this)
        held.pasted("gpu", LINE)

        val problem = assertIs<TilePasted.Problem>(held.tiles.pasteTile("gpu", LINE_VIEW))
        assertTrue("source.js" in problem.text, problem.text)
        val task = held.tiles.tileTask("gpu", "make it red")
        assertTrue("tile.js:\n```js\n$LINE_VIEW\n```" in task && "source.js:\n```js\n$LINE_SOURCE\n```" in task, task)
    }

    @Test
    fun bothPartsInOneCodeBlockAreReadHoweverTheyWereCopied() = runTest {
        val held = Factory(this)
        val copies = mapOf(
            "answer" to "An idea.\n```js\n$LINE_VIEW\n\n$LINE_SOURCE\n```\nDone.",
            "block" to "$LINE_VIEW\n\n$LINE_SOURCE",
            "turned" to "```js\n$LINE_SOURCE\n$LINE_VIEW\n```",
        )
        for ((tile, answer) in copies) {
            held.pasted(tile, answer)
            val program = held.account.value!!.tileVersions(tile).single().second.program!!
            assertEquals(LINE_VIEW to LINE_SOURCE, program.code to program.source, tile)
        }
    }

    @Test
    fun theTaskForAChatNamesNoToolOnlyAnAgentHas() = runTest {
        val task = Factory(this).tiles.tileTask("cups", "a red cup")

        assertEquals(emptyList(), listOf("tile_put", "tile_wishes", "tile_list").filter { it in task })
        assertTrue(TileGuide.chatText() in task && "a red cup" in task, task)
        assertTrue("tile_put" in TileGuide.text())
    }

    @Test
    fun aProgramStoredBeforeTheSplitShowsTheChecksLineAndNoDrawing() = runTest {
        val held = Factory(this)
        val stored = TileProgram(name = "Gpu", code = "tile({ source: { shell: 'gpu' }, sample: { load: 1 }, render: () => ({ nodes: [] }) });")
        held.account.value = AccountContent(tiles = mapOf("gpu" to stored))

        val preview = watch(held.preview(look("gpu", version = null))).last()

        assertNull(preview.scene)
        assertTrue("belongs in source.js" in preview.problem.orEmpty(), preview.problem)
    }

    @Test
    fun aPhoneLeavesAShellLineToTheAgentsComputer() = runTest {
        val held = Factory(this, hasShell = false)
        held.pasted("gpu", LINE)

        assertEquals(ByteString.EMPTY, held.tiles.placeTile(look("gpu"), listOf("nvidia-smi")).device)
        assertEquals(emptyMap(), held.config.value.tile_shells)
    }

    private val phone = "here".encodeUtf8()
    private val computer = "computer".encodeUtf8()
    private val otherComputer = "other".encodeUtf8()

    @Test
    fun aPlacingOrAnApprovalElsewhereTakesNoLineFromAComputerStillInTheAccount() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        held.pasted("gpu", LINE_OF_ONE)
        held.tiles.placeTile(look("gpu"), emptyList())
        held.holds("gpu", computer, computer)
        held.account.update { it!!.copy(devices = listOf(held.here, computer).map { id -> Device(device_id = id, kind = DeviceKind.DEVICE_KIND_LAPTOP) }) }
        fun owner() = held.account.value!!.storedTile("gpu")!!.program().choices["gpu"]?.computer

        held.active = setOf(held.here, computer)
        assertEquals(held.here, held.tiles.placeTile(look("gpu"), listOf("gpu")).device)
        assertEquals(computer, owner())
        held.tiles.approveTileLine("gpu", "gpu")
        assertEquals(computer, owner())

        held.active = setOf(held.here)
        held.tiles.placeTile(look("gpu"), emptyList())
        assertEquals(computer, owner())
        held.account.update { account ->
            account!!.copy(
                saved_cards = account.saved_cards.mapValues { (_, card) ->
                    card.withStoredTiles(card.storedTiles.mapValues { (_, one) -> one.setLike(one.program().copy(tone = "blue"), one.ownSetup) })
                },
            )
        }
        held.tiles.approveTileLine("gpu", "gpu")
        assertEquals(held.here, owner())
        val saved = held.account.value!!.saved_cards.values.single().storedTiles.getValue("gpu").program()
        assertEquals("blue" to held.here, saved.tone to saved.choices.getValue("gpu").computer)
    }

    @Test
    fun theSettingsOfATileOpenSinceBeforeALineMovedDoNotBringTheOldComputerBack() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        held.pasted("gpu", LINE_OF_ONE)
        held.tiles.placeTile(look("gpu"), listOf("gpu"))
        val open = held.tiles.view.first { it.tiles.singleOrNull()?.setup != null }.tiles.single().setup!!

        held.account.update { account ->
            val setup = account!!.tile_setups.getValue("gpu")
            val moved = setup.copy(choices = setup.choices.mapValues { (_, choice) -> choice.copy(computer = computer) })
            account.copy(tile_setups = mapOf("gpu" to moved))
        }
        held.tiles.tuneTile(look("gpu").copy(setup = open))
        assertEquals(computer, held.account.value!!.tile_setups.getValue("gpu").choices.getValue("gpu").computer)
    }

    @Test
    fun aPlacedTileOfTheNewApiIsShownWithItsNameItsToneAndTheVersionOnTheCard() = runTest {
        TileApi.builtAs("0-dev")
        val held = Factory(this)
        held.pasted("gpu", LINE_OF_ONE)
        fun shown() = runCurrent().let { held.tiles.view.value.tiles.single() }
        assertEquals(listOf(1) to null, shown().versions.map { it.number } to shown().onCard)

        val tone = TileTone.Named.entries.first()
        held.tiles.placeTile(look("gpu", tone = tone), emptyList())

        assertEquals(held.account.value!!.custom_tiles.getValue("gpu").name, shown().name)
        assertEquals(tone to 1, shown().setup?.tone to shown().onCard)
    }

    private fun Factory.holds(tile: String, vararg bound: ByteString) {
        val cards = bound.map { Layout(detail = listOf(Widget(scene = SceneTile(ref = ElementRef(element = "tile_$tile", device = it))))) }
        account.update { held ->
            held!!.copy(
                devices = listOf(
                    Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
                    Device(device_id = computer, kind = DeviceKind.DEVICE_KIND_DESKTOP),
                    Device(device_id = otherComputer, kind = DeviceKind.DEVICE_KIND_LAPTOP),
                ),
                tile_agent = TileAgentLink(device = computer),
                main_card = Card(layout = cards[0]),
                room_cards = mapOf("room" to Card(layout = cards[1])),
                saved_cards = mapOf("saved" to SavedCard(layout = cards[0]).withStoredTiles(held.storedTiles.filterKeys { it == tile })),
            )
        }
    }

    private fun Factory.bound(): List<ByteString> {
        val held = account.value!!
        return listOf(held.main_card!!.layout!!, held.room_cards.getValue("room").layout!!, held.saved_cards.getValue("saved").layout!!)
            .map { it.detail.single().scene!!.ref!!.device }
    }

    private suspend fun Factory.replaces(tile: String, first: String, next: String, vararg cards: ByteString) {
        pasted(tile, first)
        tiles.placeTile(look(tile), emptyList())
        holds(tile, *cards)
        tiles.placeTile(look(tile, version = pasted(tile, next)), emptyList())
    }

    @Test
    fun widgetsOfAPhoneMoveToTheComputerWhenTheTileStartsToNeedAShell() = runTest {
        val held = Factory(this, hasShell = false)
        held.replaces("cpu", LOAD, LINE, phone, otherComputer)

        assertEquals(listOf(computer, otherComputer, computer), held.bound())
    }

    @Test
    fun widgetsFollowATileThatStopsAndStartsToReadItsDevice() = runTest {
        val held = Factory(this, hasShell = false)
        held.replaces("cpu", LOAD, "```js\n$PLAIN\n```\n```js\nsource({});\n```", computer, phone)
        assertEquals(listOf(ByteString.EMPTY, ByteString.EMPTY, ByteString.EMPTY), held.bound())

        held.tiles.placeTile(look("cpu", version = held.pasted("cpu", LOAD)), emptyList())
        assertEquals(listOf(otherComputer, otherComputer, otherComputer), held.bound(), "a phone reads no cpu")
    }

    @Test
    fun aSetHoldingAnotherVersionKeepsItsDevice() = runTest {
        val held = Factory(this, hasShell = false)
        held.pasted("cpu", LOAD)
        held.tiles.placeTile(look("cpu"), emptyList())
        held.holds("cpu", phone, phone)
        held.account.update {
            val saved = it!!.saved_cards.getValue("saved").copy(tiles = mapOf("cpu" to TileProgram(code = "another")))
            it.copy(saved_cards = mapOf("saved" to saved))
        }

        held.tiles.placeTile(look("cpu", version = held.pasted("cpu", LINE)), emptyList())

        assertEquals(listOf(computer, computer, phone), held.bound())
    }

    private fun batteries(color: String) = "```js\ntile({ sample: { power: [], steps: { steps: 1 } }, render: () => [text('$color', 0, 0, 12)] });\n```\n" +
        "```js\nsource({ needs: { power: { app: 'battery', from: 'many', accessories: true }, steps: { app: 'steps' } } });\n```"

    private fun Factory.chosen(input: String) = account.value!!.tiles.getValue("power").choices.getValue(input).from

    @Test
    fun aPlacedTileTakesTheDevicesOfThatDayAndANewVersionKeepsTheUsersChoice() = runTest {
        val held = Factory(this)
        val first = held.pasted("power", batteries("red"))
        val ofThatDay = listOf(
            Device(device_id = computer, kind = DeviceKind.DEVICE_KIND_DESKTOP),
            Device(device_id = otherComputer, kind = DeviceKind.DEVICE_KIND_LAPTOP),
            Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
        )
        held.account.update { it!!.copy(devices = ofThatDay) }

        assertEquals(phone, held.tiles.placeTile(look("power", first), emptyList()).device)
        assertEquals(listOf(phone, otherComputer).map { ElementRef(element = "battery", device = it) }, held.chosen("power"))
        assertEquals(listOf(ElementRef(element = "steps", device = phone)), held.chosen("steps"))

        val tablet = Device(device_id = "tablet".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_TABLET)
        held.account.update { it!!.copy(devices = ofThatDay.filter { device -> device.device_id != otherComputer } + tablet) }
        held.tiles.placeTile(look("power", held.pasted("power", batteries("blue"))), emptyList())

        assertEquals(listOf(ElementRef(element = "battery", device = phone)), held.chosen("power"), "the tablet stays off, the laptop is gone")
    }

    @Test
    fun thePanelNamesTheInputsOfADeviceAndANewVersionKeepsWhatWasChosenThere() = runTest {
        val held = Factory(this)
        fun version(color: String, steps: String) = "```js\ntile({ render: () => [text('$color', 0, 0, 12)] });\n```\n" +
            "```js\nsource({ needs: { power: { app: 'battery', from: 'many', accessories: true, label: 'Batteries' }, $steps: { app: 'steps' }, sky: { app: 'weather' } } });\n```"
        val ofAccount = listOf(
            Device(device_id = otherComputer, kind = DeviceKind.DEVICE_KIND_LAPTOP),
            Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
        )
        held.account.update { it!!.copy(devices = ofAccount) }
        held.tiles.placeTile(look("power", held.pasted("power", version("red", "walk"))), emptyList())
        val placed = look("power", version = null).copy(setup = held.tiles.view.first { it.tiles.single().setup != null }.tiles.single().setup!!)
        assertEquals(setOf("power", "walk"), placed.setup.devices.keys)
        assertEquals(
            listOf(
                DeviceInput("power", "Batteries", "battery", many = true, accessories = true),
                DeviceInput("walk", "", "steps", many = false),
            ),
            held.tiles.tilePreview(flowOf(placed)).first().inputs,
        )

        val laptop = listOf(ElementRef(element = "battery", device = otherComputer))
        val chosen = placed.copy(setup = placed.setup.copy(devices = placed.setup.devices + ("power" to laptop)))
        held.tiles.tuneTile(chosen)
        assertEquals(laptop, held.chosen("power"))
        held.tiles.placeTile(look("power", held.pasted("power", version("blue", "day"))), emptyList())
        assertEquals(laptop, held.chosen("power"))

        held.tiles.tuneTile(chosen)
        assertEquals(setOf("power", "day"), held.account.value!!.tiles.getValue("power").choices.keys, "a panel of the version before adds no input")
    }

    private fun mixed(needs: String, friends: Boolean = false) =
        "```js\ntile({ state: { n: 0 }, on: { cup: { label: 'Cup', friends: $friends, run: s => s } }, render: () => [text('mix', 0, 0, 12)] });\n```\n" +
            "```js\nsource({ needs: { $needs } });\n```"

    @Test
    fun aMixedTileIsDrawnByOneDeviceAndTakesTheRestFromTheOthers() = runTest {
        val held = Factory(this)
        val steps = listOf(ElementRef(element = "steps", device = phone))
        for ((tile, needs) in listOf(
            "line" to "walk: { app: 'steps' }, gpu: { shell: 'gpu-load' }",
            "load" to "walk: { app: 'steps' }, cpu: { app: 'cpu' }",
            "maybe" to "walk: { app: 'steps', optional: true }, sky: { app: 'weather' }",
        )) {
            val version = held.pasted(tile, mixed(needs))
            val devices = listOf(
                Device(device_id = held.here, kind = DeviceKind.DEVICE_KIND_DESKTOP),
                Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
            )
            held.account.update { it!!.copy(devices = devices) }

            assertEquals(held.here, held.tiles.placeTile(look(tile, version), emptyList()).device, tile)
            assertEquals(steps, held.account.value!!.tiles.getValue(tile).choices.getValue("walk").from, tile)
        }
    }

    @Test
    fun thePanelOfATileThePhoneDrawsSaysWhatItWaitsForUntilTheDrawingComes() = runTest {
        val held = Factory(this)
        val pixel = "pixel".encodeUtf8()
        val devices = listOf(
            Device(device_id = held.here, kind = DeviceKind.DEVICE_KIND_LAPTOP, name = "Laptop"),
            Device(device_id = pixel, kind = DeviceKind.DEVICE_KIND_PHONE, name = "Pixel"),
        )
        held.account.update { it!!.copy(devices = devices) }
        val version = held.pasted("day", mixed("power: { app: 'battery', from: 'many' }, walk: { app: 'steps' }"))
        val ref = held.tiles.placeTile(look("day", version), emptyList())
        assertEquals(pixel, ref.device)
        held.account.update { it!!.copy(main_card = Card(layout = Layout(detail = listOf(Widget(scene = SceneTile(ref = ref)))))) }
        fun trouble(): TileTrouble? {
            runCurrent()
            return held.tiles.view.value.tiles.single().trouble
        }

        assertNull(trouble(), "no room takes the drawing")
        val home = RoomId("home".encodeUtf8())
        held.shownIn.value = mapOf(home to setOf("day"))
        assertEquals(TileTrouble.AwaitsDrawing(devices.last()), trouble())
        held.account.update { it!!.copy(room_cards = mapOf(home.bytes.hex() to Card())) }
        assertNull(trouble(), "the only room has a card of its own without the tile")
        held.account.update { it!!.copy(room_cards = emptyMap()) }
        assertEquals(TileTrouble.AwaitsDrawing(devices.last()), trouble())

        held.drawingsOfOthers.value = setOf(ref)
        assertNull(trouble())
    }

    @Test
    fun aTileOpenToTapsGoesToTheDeviceThatHasItsReadingAndNamesNoOther() = runTest {
        val held = Factory(this)
        val version = held.pasted("open", mixed("walk: { app: 'steps' }, power: { app: 'battery', from: 'many' }", friends = true))
        val devices = listOf(
            Device(device_id = held.here, kind = DeviceKind.DEVICE_KIND_LAPTOP),
            Device(device_id = phone, kind = DeviceKind.DEVICE_KIND_PHONE),
        )
        held.account.update { it!!.copy(devices = devices) }

        assertEquals(phone, held.tiles.placeTile(look("open", version), emptyList()).device)
        val choices = held.account.value!!.tiles.getValue("open").choices.values
        assertEquals(setOf(phone), choices.flatMap { it.from }.map { it.device }.toSet())
    }

    @Test
    fun placingTheSameVersionLeavesTheDevicesOfOtherCards() = runTest {
        val held = Factory(this, hasShell = false)
        held.pasted("cpu", LOAD)
        held.tiles.placeTile(look("cpu"), emptyList())
        held.holds("cpu", computer, computer)

        held.tiles.placeTile(look("cpu"), emptyList())

        assertEquals(listOf(computer, computer, computer), held.bound())
    }

    @Test
    fun aVersionThatReadsTheSameOrFailsToLoadMovesNothing() = runTest {
        val held = Factory(this, hasShell = false)
        held.replaces("cpu", LOAD, LOAD.replace("12)", "14)"), computer, otherComputer)
        assertEquals(listOf(computer, otherComputer, computer), held.bound())

        held.account.update { it!!.copy(tiles = it.tiles + ("cpu" to TileProgram(code = "tile({"))) }
        held.tiles.placeTile(look("cpu"), emptyList())
        assertEquals(listOf(computer, otherComputer, computer), held.bound())
    }

    private fun Factory.stores(tile: String, code: String) = account.update {
        it!!.copy(tile_drafts = it.tile_drafts + ("$tile/1" to TileDraft(program = TileProgram(code = code), put_at = env.clock.now().toWire())))
    }

    @Test
    fun aProgramThatRunsOutOfTimeWhileLoadingIsNotPlacedAsOneThatDeclaresNothing() = runTest {
        val held = Factory(this, loadBudget = 20.milliseconds)
        held.stores("bars", ENDLESS)
        val before = held.account.value

        assertFailsWith<IllegalStateException> { held.tiles.lookOf(look("bars")) }
        assertFailsWith<IllegalStateException> { held.tiles.placeTile(look("bars"), emptyList()) }

        assertEquals(before, held.account.value)
        assertEquals(mapOf<String, Any?>("tile" to "bars", "reason" to "timeout"), held.log.fields("warn:tile_program_not_loaded").first())
    }

    @Test
    fun statesThatRanOutOfTimeOnceAreAskedForAgain() = runTest {
        val held = Factory(this, loadBudget = 500.milliseconds)
        val slowUntil = held.env.clock.now() + 1.minutes
        val slow = "now => { if (now < ${slowUntil.toEpochMilliseconds()}) for (;;) {} return { \"Hot\": { hot: true } }; }"
        held.stores("heat", HEATED.replace("{ \"Hot\": { hot: true } }", slow))
        assertEquals(emptyList(), held.preview(look("heat")).first().states)

        testScheduler.advanceTimeBy(2.minutes)

        assertEquals(listOf("Hot"), held.preview(look("heat").copy(size = TileSize(4, 1))).first().states)
    }

    private suspend fun TestScope.isDrawnOnceTheDeviceIsFree(program: (busy: String) -> String) {
        val held = Factory(this, loadBudget = 500.milliseconds)
        val busyUntil = held.env.clock.now() + 2.seconds
        held.stores("heat", program("if (Date.now() < ${busyUntil.toEpochMilliseconds()}) for (;;) {}"))
        val shown = watch(held.preview(look("heat")))
        assertEquals(listOf(null), shown.map { it.scene })

        testScheduler.advanceTimeBy(1.minutes)
        runCurrent()

        assertNotNull(shown.last().scene)
        val drawn = shown.size
        testScheduler.advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(drawn, shown.size)
    }

    @Test
    fun aGalleryCellLeftBlankByASlowLoadIsDrawnLaterWithNoChangeOfTheTile() = runTest {
        isDrawnOnceTheDeviceIsFree { busy -> "$busy $HEATED" }
    }

    @Test
    fun aGalleryCellLeftBlankByASlowRenderIsDrawnLaterWithNoChangeOfTheTile() = runTest {
        isDrawnOnceTheDeviceIsFree { busy -> HEATED.replace("=> ({ plate", "=> { $busy return ({ plate").replace("nodes: [] }) });", "nodes: [] }); } });") }
    }

    @Test
    fun aGalleryCellGetsItsStatesLaterWhenTheyRanOutOfTime() = runTest {
        val held = Factory(this, loadBudget = 500.milliseconds)
        val busyUntil = held.env.clock.now() + 2.seconds
        val slow = "now => { if (now < ${busyUntil.toEpochMilliseconds()}) for (;;) {} return { \"Hot\": { hot: true } }; }"
        held.stores("heat", HEATED.replace("{ \"Hot\": { hot: true } }", slow))
        val shown = watch(held.preview(look("heat")))
        assertEquals(emptyList(), shown.last().states)

        testScheduler.advanceTimeBy(1.minutes)
        runCurrent()

        assertEquals(listOf("Hot"), shown.last().states)
    }

    @Test
    fun aGalleryCellThatNeverDrawsInTimeIsGivenUpOn() = runTest {
        val held = Factory(this, loadBudget = 20.milliseconds)
        held.stores("bars", ENDLESS)
        val shown = watch(held.preview(look("bars")))

        testScheduler.advanceTimeBy(1.hours)
        runCurrent()

        assertEquals(7, shown.size)
    }

    @Test
    fun onlyTheSizesThatRanOutOfTimeAreDrawnAgain() = runTest {
        val held = Factory(this)
        val busyUntil = held.env.clock.now() + 2.seconds
        held.stores(
            "clock",
            "tile({ sample: {}, render: ({ cols }) => { if (cols === 4 && Date.now() < ${busyUntil.toEpochMilliseconds()}) for (;;) {} " +
                "return { nodes: [text(String(Date.now()), 0, 0, 12)] }; } });",
        )
        val seen = mutableListOf<Map<TileSize, TilePreview>>()
        backgroundScope.launch { held.tiles.tilePreviews(flowOf(look("clock"))).toList(seen) }
        runCurrent()
        val first = seen.last()

        testScheduler.advanceTimeBy(1.minutes)
        runCurrent()

        val (wide, others) = TILE_SIZES.partition { it.cols == 4 }
        assertEquals(wide.map { null }, wide.map { first.getValue(it).scene })
        wide.forEach { assertNotNull(seen.last().getValue(it).scene) }
        assertEquals(others.map { first.getValue(it).scene }, others.map { seen.last().getValue(it).scene })
    }

    @Test
    fun aProgramThatDoesNotStartIsPlacedUnboundAndTheLogSaysWhatIsWrong() = runTest {
        val held = Factory(this)
        held.stores("bars", "tile({")

        assertEquals(ByteString.EMPTY, held.tiles.placeTile(look("bars"), emptyList()).device)
        assertEquals("syntax", held.log.fields("warn:tile_program_not_loaded").first()["reason"])
    }

    @Test
    fun aTileOfThisDevicesReadingsIsBoundToItAndAPlainOneIsNot() = runTest {
        val held = Factory(this, hasShell = false)
        held.pasted("cpu", LOAD)
        held.pasted("cups", PLAIN)

        assertEquals(held.here, held.tiles.placeTile(look("cpu"), emptyList()).device)
        val ref = held.tiles.placeTile(look("cups", tone = TileTone.Hue(285)), emptyList())
        assertEquals("tile_cups" to ByteString.EMPTY, ref.element to ref.device)
        assertEquals("hue285", held.account.value!!.tiles.getValue("cups").tone)
        held.tiles.tuneTile(look("cups").copy(setup = TileSetup(knobs = mapOf("a" to KnobValue.Flag(true)))))
        assertEquals(mapOf<String, Any?>("a" to true), held.account.value!!.tiles.getValue("cups").knobs)
    }
}
