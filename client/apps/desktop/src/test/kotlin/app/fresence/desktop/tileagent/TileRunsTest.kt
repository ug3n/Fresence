package app.fresence.desktop.tileagent

import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileRequest
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.tempDir
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileRun
import app.fresence.model.tileVersions
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assume.assumeTrue
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val WISH = "count my cups of tea"
private val AGY_FLAGS = listOf("--no-server", "--model", "--agent", "--disable-slash-commands", "--settings") +
    listOf("--input-format", "--output-format", "--print-timeout")
private const val PUT = """{"id":"cups","code":"tile({ name: 'Cups', sample: {}, render: () => ({ plate: '#000000', nodes: [] }) });"}"""

class TileRunsTest {
    private val dir = tempDir("fresence-tile-runs")
    private val bin = dir.resolve("bin").createDirectories()
    private val runDir = dir.resolve("run")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Lines()
    private val scheduler = TestCoroutineScheduler()
    private val account = MutableStateFlow<AccountContent?>(AccountContent())
    private val config = MutableStateFlow(Config())
    private val env = CoreEnv(scope, CoreDispatchers.of(Dispatchers.Default), TestClock(scheduler), log)

    @Volatile private var offline = false
    private val bench = TileBench(
        env,
        account,
        { emptyMap() },
        { "device".encodeUtf8() },
        { block -> if (offline) throw ClientError.Offline else account.update { block(it!!) } },
    )
    private val programs = listOf(
        AgentProgram(
            "helper",
            "Helper",
            AgentLaunch(setOf(HostOs.current), arguments = { url, _, _ -> listOf("--url", url) }),
            look = LookLaunch(setOf(HostOs.current), "helper-client", arguments = { _, picture -> listOf("look", "$picture") }),
            signedOut = "Not logged in",
        ),
        AgentProgram("talker", "Talker"),
        antigravity,
    )
    private val search = AgentSearch(programs, HostOs.current, dir.resolve("home"), mapOf("PATH" to bin.toString()))
    private var lookLimit = 20.seconds
    private val runs by lazy {
        TileRuns(env, bench, { config.value }, { config.update(it) }, runDir, search, fresh = FreshLook(log, Dispatchers.IO, lookLimit))
    }
    private val server by lazy { TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs) }

    private val serving get() = assertIs<TileAgentState.Serving>(server.state.value)
    private val secret get() = dir.resolve("secret").readText().trim()
    private val versions get() = account.value!!.tileVersions("cups").size

    @BeforeTest
    fun needsAShell() = assumeTrue(HostOs.current != HostOs.WINDOWS)

    @AfterTest
    fun close() {
        server.close()
        scope.cancel()
    }

    private fun program(id: String, script: String) {
        val file = bin.resolve(id)
        file.writeText(script)
        file.toFile().setExecutable(true)
    }

    private fun pipe(name: String): Path = dir.resolve(name).also { check(ProcessBuilder("mkfifo", it.toString()).start().waitFor() == 0) }

    /** Writes down what it was given, says so in the `ready` pipe, then does `then`. */
    private fun helper(then: String, look: String = "exit 3") {
        pipe("ready")
        pipe("go")
        val script = """
            #!/bin/sh
            if [ "${'$'}1" = look ]; then
            echo "${'$'}(wc -c < "${'$'}2") ${'$'}$SECRET_ENV" >> '$dir/looks'
            cat > '$dir/lookPrompt'
            $look
            exit
            fi
            printf '%s\n' "${'$'}@" > '$dir/arguments'
            printf '%s' "${'$'}$SECRET_ENV" > '$dir/secret'
            cat > '$dir/prompt'
            echo ${'$'}${'$'} > '$dir/ready'
            $then
        """
        program("helper", script.trimIndent() + "\n")
    }

    private fun helperThatWaits(exit: Int = 0) = helper("read line < '$dir/go'; exit $exit")

    private fun go() = dir.resolve("go").writeText("go\n")

    private fun start(tile: String = "cups", agent: String = "helper"): Boolean = runBlocking { server.start(tile, agent) }

    /** The process of the program, once it is up; null when it has ended already. */
    private fun up(): ProcessHandle? {
        val pid = CompletableFuture.supplyAsync { dir.resolve("ready").readText().trim().toLong() }.get(10, TimeUnit.SECONDS)
        return ProcessHandle.of(pid).orElse(null)
    }

    private fun wishAndStart(): ProcessHandle? {
        runBlocking { bench.wish("cups", WISH) }
        assertTrue(start())
        return up()
    }

    private fun ended(): TileRun? = runBlocking { withTimeout(10.seconds) { server.run.first { it !is TileRun.Drawing } } }

    private fun assertStillDrawing() = assertNull(runBlocking { withTimeoutOrNull(300.milliseconds) { server.run.first { it !is TileRun.Drawing } } })

    private fun assertGone(process: ProcessHandle?) {
        process?.onExit()?.get(10, TimeUnit.SECONDS)
    }

    private fun assertGivenBack() = assertNull(account.value!!.tile_wishes.getValue("cups").taken_at)

    private fun ask(method: String, params: String = "{}", token: String = secret): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(serving.url)).header("Authorization", "Bearer $token")
            .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":7,"method":"$method","params":$params}""")).build()
        return HttpClient.newHttpClient().use { it.send(request, HttpResponse.BodyHandlers.ofString()) }
    }

    private fun call(tool: String, arguments: String = "{}", token: String = secret): String =
        ask("tools/call", """{"name":"$tool","arguments":$arguments}""", token).body()

    @Test
    fun theAgentTheAppRunsIsNotTakenForTheUsersOwn() {
        helperThatWaits()
        wishAndStart()

        ask("initialize", """{"clientInfo":{"name":"claude-code"}}""")

        assertNull(serving.client)
        assertEquals("", config.value.tile_agent_client)
        go()
        ended()
    }

    @Test
    fun aRunReadsItsWishPutsItsTileAndEnds() {
        helperThatWaits()
        wishAndStart()

        assertTrue("tile_list" in ask("initialize").body())
        assertFalse("tile_wishes" in ask("tools/list").body())
        assertTrue(WISH in call("tile_list"))
        val put = call("tile_put", PUT)
        assertTrue("Added version 1" in put, put)
        assertFalse("tile_wishes" in put, put)
        go()

        assertEquals(TileRun.Made("cups", "Helper", card = false), ended())
        assertEquals(1, versions)
        assertFalse("cups" in account.value!!.tile_wishes)
        assertEquals("helper", config.value.tile_agent_program)
    }

    @Test
    fun theSecretOfARunOpensOneTileAndTheTokenOfTheUserStaysWhole() {
        runBlocking { server.connect() }
        val token = serving.token
        helperThatWaits()
        wishAndStart()

        assertNotEquals(token, secret)
        assertTrue("Only tile cups" in call("tile_list", """{"id":"steps"}"""))
        assertTrue("Only tile cups" in call("tile_put", PUT.replace("cups", "steps")))
        assertTrue("unknown tool" in call("tile_wishes"))
        assertEquals(token, serving.token)
        assertTrue("tile_wishes" in ask("tools/list", token = token).body())
        assertFalse(WISH in call("tile_wishes", token = token))
    }

    @Test
    fun aStoppedRunLosesItsSecretItsProcessAndItsWish() {
        helperThatWaits()
        val process = wishAndStart()
        val old = secret

        runBlocking { server.stop() }

        assertNull(server.run.value)
        assertEquals(401, ask("ping", token = old).statusCode())
        assertGone(process)
        assertGivenBack()
        assertFalse(runDir.exists())
    }

    @Test
    fun revokingTheOutsideKeyLeavesTheRunDrawing() {
        helperThatWaits()
        wishAndStart()
        val outside = serving.token

        runBlocking { server.revoke() }

        assertIs<TileRun.Drawing>(server.run.value)
        assertEquals(401, ask("ping", token = outside).statusCode())
        assertEquals(200, ask("ping", token = secret).statusCode())
    }

    @Test
    fun aProgramThatEndsWithoutATileFailedWhateverItsExitCode() {
        helper("echo out of credit; echo key ${'$'}$SECRET_ENV; exit 0")
        wishAndStart()

        assertEquals(TileRun.Failed("cups", "Helper", outOfTime = false), ended())
        assertGivenBack()
        assertTrue("out of credit" in server.said())
        assertFalse(secret in server.said())
    }

    @Test
    fun aProgramNobodyIsSignedInToSaysSo() {
        helper("echo 'Not logged in. Please run /login'; exit 1")
        wishAndStart()

        assertEquals(TileRun.Failed("cups", "Helper", outOfTime = false, signedOut = true), ended())
        assertGivenBack()
    }

    @Test
    fun wordsAboutSigningInFromAProgramThatEndedWellAreNoSignOut() {
        helper("echo 'the tile says Not logged in'; exit 0")
        wishAndStart()

        assertEquals(TileRun.Failed("cups", "Helper", outOfTime = false), ended())
    }

    @Test
    fun aProgramThatFailsAfterItsTileIsStoredDidItsWork() {
        helperThatWaits(exit = 1)
        wishAndStart()
        call("tile_put", PUT)
        go()

        assertEquals(TileRun.Made("cups", "Helper", card = false), ended())
        assertEquals(1, versions)
    }

    @Test
    fun aProgramThatCannotStartGivesTheWishBack() {
        program("helper", "#!/no/such/shell\n")
        runBlocking { bench.wish("cups", WISH) }

        assertTrue(start())

        assertIs<TileRun.Failed>(ended())
        assertGivenBack()
    }

    @Test
    fun aStartTheAccountRefusedLeavesTheTurnFree() {
        helperThatWaits()
        runBlocking { bench.wish("cups", WISH) }
        offline = true
        assertFailsWith<ClientError.Offline> { start() }
        offline = false

        assertTrue(start())
        up()
    }

    @Test
    fun aRunThatEndsOfflineIsOverAndItsWishComesBackAtTheNextStart() {
        helperThatWaits()
        wishAndStart()
        offline = true
        go()

        assertEquals(TileRun.Failed("cups", "Helper", outOfTime = false), ended())
        offline = false
        assertFalse(runDir.resolve("work").exists() || runDir.resolve("settings").exists())
        runBlocking { runs.recover() }
        assertGivenBack()
        assertFalse(runDir.exists())
        assertTrue(start())
        up()
    }

    @Test
    fun aRequestTheMomentTheLastRunIsSeenToEndStarts() {
        helperThatWaits()
        wishAndStart()
        val again = CompletableFuture<Boolean>()
        scope.launch(Dispatchers.Unconfined) {
            server.run.first { it !is TileRun.Drawing }
            again.complete(server.start("cups", "helper"))
        }
        go()

        assertTrue(again.get(10, TimeUnit.SECONDS))
        up()
    }

    @Test
    fun oneRunAtATimeAndOnlyOfAnAgentTheAppMayStart() {
        helperThatWaits()
        program("talker", "#!/bin/sh\n")
        runBlocking { bench.wish("steps", "count my steps") }
        assertFalse(start("steps", "talker"))
        assertFalse(start("steps", "nobody"))
        assertFalse(start("cups"))
        wishAndStart()

        assertFalse(start("steps"))
        assertNull(account.value!!.tile_wishes.getValue("steps").taken_at)
    }

    private fun wishAndStartWithLook(look: String) {
        helper("read line < '$dir/go'", look)
        wishAndStart()
    }

    private fun looks(): List<String> = dir.resolve("looks").takeIf { it.exists() }?.readText()?.trim()?.lines().orEmpty()

    private fun lookingProcess(): ProcessHandle? {
        val pid = CompletableFuture.supplyAsync { dir.resolve("lookUp").readText().trim().toLong() }.get(20, TimeUnit.SECONDS)
        return ProcessHandle.of(pid).orElse(null)
    }

    private fun assertPlain(put: String) = assertTrue("Added version" in put && "if you can make it better" in put, put)

    @Test
    fun theFirstPutBringsWhatBotheredAFreshReaderAndTheNextOneDoesNot() {
        wishAndStartWithLook("echo 'Sees: a mug.'; echo '**Flaws:** the handle floats'")

        val first = call("tile_put", PUT)
        assertTrue("Added version 1" in first && "the handle floats" in first && "a mug" !in first, first)
        assertPlain(call("tile_put", PUT))

        val (size, secretOfTheRun) = looks().single().split(' ', limit = 2).let { it[0].toInt() to it.getOrElse(1) { "" } }
        assertTrue(size > 0)
        assertEquals("", secretOfTheRun)
        assertTrue(WISH in dir.resolve("lookPrompt").readText())
        assertFalse("the handle floats" in log.all.joinToString())
    }

    @Test
    fun aReaderThatFindsNothingOrFailsLeavesThePutAsItWas() {
        listOf("echo 'Flaws: none.'" to "NOTHING", "echo 'Flaws: half an answer'; exit 1" to "FAILED", "echo 'no credit'" to "FAILED")
            .forEach { (look, end) ->
                val shown = Shown(TileRequest("cups", look, null), card = false, byteArrayOf(1))
                program("helper", "#!/bin/sh\n$look\n")
                assertNull(runBlocking { runs.look(shown, null, "helper-client") })
                assertTrue(log.all.last { "tile_look_ended" in it }.contains(end), log.all.toString())
            }
    }

    @Test
    fun aSessionOfTheUserGetsALookOnlyFromAProgramThatIsKnown() {
        program("helper", "#!/bin/sh\necho 'Flaws: it leans'\n")
        val shown = Shown(TileRequest("cups", WISH, null), card = false, byteArrayOf(1))

        assertNull(runBlocking { runs.look(shown, null, "somebody") })
        assertNull(runBlocking { runs.look(shown, null, null) })
        assertEquals("it leans", runBlocking { runs.look(shown, null, "helper-client") })
        assertNull(runBlocking { runs.look(shown, null, "helper-client") })
    }

    @Test
    fun aReaderThatHangsIsEndedAndThePutIsAnswered() {
        lookLimit = 1.seconds
        pipe("lookUp")
        wishAndStartWithLook("echo ${'$'}${'$'} > '$dir/lookUp'; sleep 60")
        val put = CompletableFuture.supplyAsync { call("tile_put", PUT) }
        val reader = lookingProcess()

        assertPlain(put.get(20, TimeUnit.SECONDS))
        assertGone(reader)
        assertEquals(1, versions)
    }

    @Test
    fun aStoppedOrClosedRunEndsItsReaderAndKeepsTheVersion() {
        listOf<() -> Unit>({ runBlocking { server.stop() } }, { server.close() }).forEachIndexed { index, end ->
            if (index == 0) pipe("lookUp")
            if (index == 0) wishAndStartWithLook("echo ${'$'}${'$'} > '$dir/lookUp'; sleep 60") else wishAndStart()
            CompletableFuture.supplyAsync { call("tile_put", PUT) }
            val reader = lookingProcess()
            assertTrue(assertIs<TileRun.Drawing>(server.run.value).looking)

            end()

            assertGone(reader)
            assertEquals(index + 1, versions)
            scheduler.advanceTimeBy(1.seconds)
        }
    }

    @Test
    fun aPutWithFaultsGetsNoLookAndTheOneThatFixesThemDoes() {
        wishAndStartWithLook("echo 'Flaws: the handle floats'")
        val faulty = PUT.replace("nodes: []", "nodes: [text('Cups of tea today', 500, 0, 12)]")

        val first = call("tile_put", faulty)
        assertTrue("fix the problems" in first, first)
        assertEquals(emptyList(), looks())
        assertTrue("the handle floats" in call("tile_put", PUT))
    }

    @Test
    fun aPickedModelAndEffortReachTheArgumentsOfTheRun() {
        val offered = TileAgentModels(
            listOf(TileAgentModel("small", "Small", listOf("low", "high")), TileAgentModel("big", "Big", listOf("low", "high"))),
            model = "small",
            effort = "high",
        )
        val helper = AgentProgram(
            "helper",
            "Helper",
            AgentLaunch(setOf(HostOs.current), arguments = { _, model, effort -> listOf("--model", "$model", "--effort", "$effort") }),
            models = { offered },
        )
        helperThatWaits()
        val found = AgentSearch(listOf(helper), HostOs.current, dir.resolve("home"), mapOf("PATH" to bin.toString()))
        val picking = TileRuns(env, bench, { config.value }, { config.update(it) }, runDir, found)

        runBlocking {
            picking.pick("helper", "big", "low")

            assertEquals("big" to "low", picking.models("helper").let { it.model to it.effort })
            config.update { it.copy(tile_agent_models = mapOf("helper" to "retired")) }
            assertEquals("small", picking.models("helper").model)
        }
    }

    @Test
    fun nothingStartsWithoutATap() {
        helperThatWaits()
        config.update { it.copy(tile_agent_program = "helper") }
        runBlocking {
            server.connect()
            server.start()
            bench.wish("cups", WISH)
            assertEquals(listOf(TileAgentProgram("helper", "Helper", starts = true, picked = true)), server.agents())
        }

        assertNull(server.run.value)
        assertFalse(dir.resolve("arguments").exists())
    }

    @Test
    fun aRunThatTakesTooLongIsEnded() {
        helperThatWaits()
        val process = wishAndStart()

        scheduler.advanceTimeBy(11.minutes)

        assertEquals(TileRun.Failed("cups", "Helper", outOfTime = true), ended())
        assertGone(process)
        assertGivenBack()
    }

    private fun wishCardAndStart(): ProcessHandle? {
        runBlocking { bench.cards.ask("c1", WISH, CardMakeup.MIX) }
        assertTrue(start("c1"))
        return up()
    }

    private fun putOwnTile(card: String, name: String, size: String) =
        call("tile_put", """{"id":"$name","card":"$card","size":"$size","code":${JsonPrimitive(DRAWS)}}""")

    private fun putCard(card: String): String {
        val strip = """{"kind":"own","id":"strip","col":0,"row":0,"cols":4,"rows":1}"""
        val main = """{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2}"""
        return call("card_put", """{"id":"$card","name":"Tea","plan":"cups","row":[$strip],"detail":[$main]}""")
    }

    @Test
    fun aRunOfACardIsToldToStoreACardAndEndsOnceItIsStored() {
        helperThatWaits()
        wishCardAndStart()

        assertTrue("card_put" in dir.resolve("prompt").readText())
        putOwnTile("c1", "strip", "4x1")
        putOwnTile("c1", "main", "4x2")
        val put = putCard("c1")
        assertTrue("Stored card c1" in put, put)
        go()

        assertEquals(TileRun.Made("c1", "Helper", card = true), ended())
        assertEquals(setOf("c1-strip", "c1-main"), account.value!!.saved_cards.getValue("c1").tiles.keys)
    }

    @Test
    fun theRunOfACardOpensNoOtherCard() {
        runBlocking { bench.cards.ask("c2", WISH, CardMakeup.MIX) }
        helperThatWaits()
        wishCardAndStart()

        val refused = listOf(
            call("card_guide", """{"id":"c2"}"""),
            call("tile_list", """{"id":"c2"}"""),
            putOwnTile("c2", "main", "4x2"),
            putCard("c2"),
        )

        refused.forEach { assertTrue("Only card c1" in it, it) }
        assertNull(account.value!!.saved_cards["c2"])
        assertNull(account.value!!.tile_wishes.getValue("c2").taken_at)
    }

    @Test
    fun aRunOfACardGetsLongerThanOneOfATile() {
        helperThatWaits()
        val process = wishCardAndStart()

        scheduler.advanceTimeBy(11.minutes)
        assertStillDrawing()
        scheduler.advanceTimeBy(20.minutes)

        assertEquals(TileRun.Failed("c1", "Helper", outOfTime = true), ended())
        assertGone(process)
    }

    private fun askAndStart(over: Layout? = null): ProcessHandle? {
        runBlocking { bench.open.ask("r1", WISH, over, "My card", CardMakeup.MIX) }
        assertTrue(start("r1"))
        return up()
    }

    private fun kind(kind: String, id: String = "r1") = call("request_kind", """{"id":"$id","kind":"$kind"}""")

    @Test
    fun aRunOfARequestWithNoKindIsToldThatUnclearWordsFallToThePlace() {
        helperThatWaits()
        askAndStart()

        val prompt = dir.resolve("prompt").readText()
        assertTrue("request_kind" in prompt && "the place they were typed at" in prompt, prompt)
        val listed = call("tile_list")
        assertTrue("words that do not say which mean tile" in listed, listed)
        assertTrue("request_kind" in ask("tools/list").body())
    }

    @Test
    fun aRunOpensNothingElseBeforeTheKindAndOnlyThatOneAfter() {
        helperThatWaits()
        askAndStart()

        val early = listOf(
            call("tile_put", PUT.replace("cups", "r1")),
            call("card_guide", """{"id":"r1"}"""),
            call("card_put", """{"id":"r1","row":[],"detail":[]}"""),
            call("tile_list", """{"id":"steps"}"""),
        )
        early.forEach { assertTrue("request_kind" in it, it) }
        assertTrue(account.value!!.tile_drafts.isEmpty())

        val named = kind("tile")
        assertTrue("put it under id r1" in named, named)
        val again = kind("card")
        assertTrue("named already" in again, again)
        assertTrue("Only tile r1" in call("tile_put", PUT))
        val put = call("tile_put", PUT.replace("cups", "r1"))
        assertTrue("Added version 1" in put, put)
    }

    @Test
    fun aRequestNamedACardGetsTheTimeOfACard() {
        helperThatWaits()
        askAndStart()
        kind("card")

        scheduler.advanceTimeBy(11.minutes)
        assertStillDrawing()
        scheduler.advanceTimeBy(20.minutes)

        assertEquals(TileRun.Failed("r1", "Helper", outOfTime = true), ended())
    }

    @Test
    fun aRunFollowsAChangeToTheIdOfItsCard() {
        val widget = Widget(id = "w", place = Place(cols = 1, rows = 1), scene = SceneTile(ref = ElementRef(element = "clock")))
        helperThatWaits()
        askAndStart(Layout(detail = listOf(widget)))

        val named = kind("change")
        val card = account.value!!.saved_cards.keys.single()
        assertTrue("a change to card $card" in named, named)
        assertEquals(card, assertIs<TileRun.Drawing>(server.run.value).tile)
        assertTrue("Only card $card" in call("tile_list", """{"id":"r1"}"""))
        assertTrue("This card is `$card`" in call("card_guide", """{"id":"$card"}"""))
        scheduler.advanceTimeBy(31.minutes)

        assertEquals(TileRun.Failed(card, "Helper", outOfTime = true), ended())
        assertNull(account.value!!.tile_wishes.getValue(card).taken_at)
    }

    @Test
    fun aWishTheUserTookBackEndsItsRunWithNoFailure() {
        helperThatWaits()
        val process = wishAndStart()

        runBlocking { bench.stop("cups") }

        assertNull(ended())
        assertGone(process)
    }

    @Test
    fun disconnectAndQuitEndTheRun() {
        helperThatWaits()
        val first = wishAndStart()
        runBlocking { server.disconnect() }
        assertGone(first)
        assertGivenBack()

        assertTrue(start())
        val second = up()
        server.close()
        assertGone(second)
    }

    @Test
    fun whatTheProgramLeavesBehindIsEndedWithIt() {
        helper("sh -c 'sleep 60 & echo ${'$'}! > \"$dir/child\"; sleep 1'; exit 0")
        wishAndStart()

        assertIs<TileRun.Failed>(ended())

        assertGone(ProcessHandle.of(dir.resolve("child").readText().trim().toLong()).orElse(null))
    }

    @Test
    fun aLotOfOutputNeitherBlocksTheProgramNorIsKept() {
        helper("head -c 1000000 /dev/zero | tr '\\0' a; echo the end")
        wishAndStart()

        assertIs<TileRun.Failed>(ended())
        assertTrue(server.said().endsWith("the end"))
        assertTrue(server.said().length <= 4100)
    }

    @Test
    fun theSecretTheWishAndTheOutputStayOutOfTheCommandLineAndTheLog() {
        helper("echo something private")
        wishAndStart()
        ended()

        val arguments = dir.resolve("arguments").readText()
        assertEquals(listOf("--url", serving.url), arguments.trim().lines())
        assertFalse(WISH in dir.resolve("prompt").readText())
        val lines = log.all.joinToString()
        listOf(secret, WISH, "something private").forEach { assertFalse(it in lines, "the log holds $it") }
    }

    /** An `agy` that answers what it is asked about itself and, run, writes down what it was given. */
    private fun agy(then: String, flags: List<String> = AGY_FLAGS) {
        assumeTrue(HostOs.current == HostOs.LINUX)
        pipe("ready")
        pipe("go")
        val script = """
            #!/bin/sh
            case "${'$'}*" in
            --help) printf '  %s  text\n' ${flags.joinToString(" ")} >&2; exit 0;;
            '--no-server models') printf 'Fetching available models...\ngemini-helium-low\tGemini Helium (Low)\ngemini-helium-medium\tGemini Helium (Medium)\n'; exit 0;;
            esac
            printf '%s\n' "${'$'}@" > '$dir/arguments'
            printf '%s' "${'$'}$SECRET_ENV" > '$dir/secret'
            printf '%s\n' "${'$'}HOME" "${'$'}(ls -A "${'$'}HOME" | wc -l)" > '$dir/home'
            stat -c %a .agents/mcp_config.json > '$dir/mode'
            cp .agents/mcp_config.json '$dir/servers'
            cp .agents/agents/tile.md '$dir/agent'
            cat .git/HEAD > '$dir/root'
            cat > '$dir/prompt'
            echo ${'$'}${'$'} > '$dir/ready'
            $then
        """
        program("agy", script.trimIndent() + "\n")
    }

    private fun wishAndStartAgy(): ProcessHandle? {
        runBlocking { bench.wish("cups", WISH) }
        assertTrue(start(agent = "agy"))
        return up()
    }

    private fun read(name: String) = dir.resolve(name).readText().trim()

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun anAgyRunGetsItsFilesAndAnEmptyHomeAndLeavesNothing() {
        agy("read line < '$dir/go'")
        wishAndStartAgy()

        assertEquals("600", read("mode"))
        assertEquals(listOf("$runDir/settings", "0"), read("home").lines().map { it.trim() })
        assertEquals(
            listOf(
                "--no-server", "--model", "gemini-helium-medium", "--agent", "tile", "--disable-slash-commands", "--settings",
                """{"permissions":{"allow":["mcp(fresence/*)"],"deny":["command(*)","read_file(*)","write_file(*)","read_url(*)","execute_url(*)"]}}""",
                "--input-format", "stream-json", "--output-format", "stream-json", "--print-timeout", "1860s",
            ),
            read("arguments").lines(),
        )
        val server = json(read("servers")).getValue("mcpServers").jsonObject.getValue("fresence").jsonObject
        assertEquals(JsonPrimitive(serving.url), server["serverUrl"])
        assertEquals(JsonPrimitive("Bearer $secret"), server.getValue("headers").jsonObject["Authorization"])
        val listed = json(ask("tools/list").body()).getValue("result").jsonObject.getValue("tools").jsonArray
        val eager = server.getValue("tools").jsonObject
        assertEquals(listed.map { it.jsonObject.getValue("name").jsonPrimitive.content }, eager.keys.toList())
        assertTrue(eager.values.all { it.jsonObject["eager"] == JsonPrimitive(true) })
        assertTrue("excludeDefaultComponents: true\ntools: []\n" in read("agent"))
        val event = json(read("prompt"))
        assertEquals(JsonPrimitive("user"), event["event"])
        assertTrue("tile_put" in event.getValue("message").jsonObject.getValue("content").jsonPrimitive.content)

        call("tile_put", PUT)
        go()

        assertEquals(TileRun.Made("cups", "Antigravity CLI", card = false), ended())
        assertFalse(runDir.exists())
    }

    @Test
    fun anAgyNobodyIsSignedInToSaysSoAndLeavesNothing() {
        agy("echo \"Error: authentication required. Run 'agy' to log in, then retry.\"; exit 1")
        wishAndStartAgy()

        assertEquals(TileRun.Failed("cups", "Antigravity CLI", outOfTime = false, signedOut = true), ended())
        assertFalse(runDir.exists())
    }

    @Test
    fun aStoppedAgyRunLeavesNothing() {
        agy("read line < '$dir/go'")
        val process = wishAndStartAgy()

        runBlocking { server.stop() }

        assertGone(process)
        assertFalse(runDir.exists())
    }

    @Test
    fun anAgyRunLoadsNothingOfAFolderAboveItsOwn() {
        agy("read line < '$dir/go'")
        wishAndStartAgy()

        assertEquals("ref: refs/heads/main", read("root"))
        go()
        ended()
    }

    @Test
    fun anAgyRunThatFailsSaysItInWordsAndNotInItsEvents() {
        agy(
            """
            echo '{"event":"init","init":{"tools":["run_command"]}}'
            echo 'Warning: no network'
            echo '{"event":"step_update","step_update":{"step_type":"agent_response","text_delta":"Let me"}}'
            echo '{"event":"result","result":{"status":"ERROR","response":"","error":"quota is used up"}}'
            exit 1
            """.trimIndent(),
        )
        wishAndStartAgy()

        ended()

        assertEquals("Warning: no network\nquota is used up", server.said())
    }

    @Test
    fun anAgyWithoutAFlagOfARunIsNotStarted() {
        agy("exit 0", flags = AGY_FLAGS - "--no-server")
        runBlocking { bench.wish("cups", WISH) }

        assertEquals(listOf(TileAgentProgram("agy", "Antigravity CLI", starts = false, picked = false)), runBlocking { server.agents() })
        assertFalse(start(agent = "agy"))
        assertFalse(dir.resolve("arguments").exists())
    }

    @Test
    fun theFilesOfARunKilledBeforeItsNoteAreClearedAtTheNextStart() {
        RunFiles(runDir).apply {
            prepare()
            write(checkNotNull(antigravity.launch).files("http://127.0.0.1:1/mcp", "a secret", listOf("tile_put")))
        }

        runBlocking { server.start() }

        assertFalse(runDir.exists())
    }

    @Test
    fun aRunCutShortByACrashIsCleanedUpAtTheNextStart() {
        val orphan = ProcessBuilder("sleep", "60").start()
        RunFiles(runDir).apply {
            prepare()
            write(checkNotNull(antigravity.launch).files("http://127.0.0.1:1/mcp", "a secret", listOf("tile_put")))
            keep("cups", orphan.toHandle())
        }
        runBlocking {
            bench.wish("cups", WISH)
            bench.take("cups", "a session of the app that crashed")
            server.start()
        }

        assertTrue(orphan.waitFor(5, TimeUnit.SECONDS))
        assertGivenBack()
        assertFalse(runDir.exists())
    }
}

class AgentSearchTest {
    private val home: Path = tempDir("fresence-agent-home")
    private val path = home.resolve("path").createDirectories()

    @BeforeTest
    fun needsExecutableFiles() = assumeTrue(HostOs.current != HostOs.WINDOWS)

    private fun search(os: HostOs = HostOs.LINUX) = AgentSearch(os = os, home = home, environment = mapOf("PATH" to "$path:relative:"))

    private fun install(directory: Path, name: String, runs: Boolean = true) =
        directory.createDirectories().resolve(name).createFile().also { it.toFile().setExecutable(runs) }

    private fun foundHere(search: AgentSearch = search()) = search.find().filter { it.file.startsWith(home) }

    @Test
    fun anAgentIsFoundInPathAndWhereItsInstallerPutsIt() {
        val codex = install(path, "codex")
        install(home.resolve(".local/bin"), "codex")
        val opencode = install(home.resolve(".opencode/bin"), "opencode")
        val claude = install(home.resolve(".nvm/versions/node/v24.1.0/bin"), "claude")

        assertEquals(listOf(opencode, codex, claude), foundHere().map { it.file })
    }

    @Test
    fun aFileThatDoesNotRunIsNoAgent() {
        install(path, "codex", runs = false)
        path.resolve("opencode").createDirectories()

        assertEquals(emptyList(), foundHere())
    }

    @Test
    fun onlyAnAgentWithAProvenLaunchIsStarted() {
        listOf("opencode", "codex", "claude").forEach { install(path, it) }

        assertEquals(listOf("opencode", "codex", "claude"), foundHere().filter(search()::starts).map { it.program.id })
        assertEquals(emptyList(), foundHere().filter(search(HostOs.WINDOWS)::starts))
    }

    private fun codexArguments(program: AgentProgram, taken: TileAgentModels) =
        checkNotNull(program.launch).arguments("http://127.0.0.1:1/mcp", taken.model, taken.effort)

    @Test
    fun codexRunsOnTheNewestListedSolModelOfItsCatalogAtHighEffort() {
        val codex = install(path, "codex")
        codex.writeText(
            """
            #!/bin/sh
            echo '{"models":[{"slug":"a-astra","priority":1,"visibility":"list"},{"slug":"new-sol","priority":2,"visibility":"hide"},'
            echo '{"slug":"old-sol","priority":9,"visibility":"list"},{"slug":"mid-sol","priority":3,"visibility":"list","extra":1}]}'
            """.trimIndent() + "\n",
        )
        val program = agentPrograms.single { it.id == "codex" }

        val given = codexArguments(program, program.models(codex))

        assertEquals("mid-sol", given[given.indexOf("--model") + 1])
        assertTrue("model_reasoning_effort=\"high\"" in given, "$given")
    }

    @Test
    fun codexWithNoReadableCatalogGetsOnlyTheEffort() {
        val codex = install(path, "codex")
        codex.writeText("#!/bin/sh\necho 'unknown command'\nexit 2\n")
        val program = agentPrograms.single { it.id == "codex" }

        val given = codexArguments(program, program.models(codex))

        assertTrue("--model" !in given, "$given")
        assertTrue("model_reasoning_effort=\"high\"" in given, "$given")
    }

    private fun everyCodexRun(): List<List<String>> {
        val codex = install(path, "codex")
        val program = agentPrograms.single { it.id == "codex" }
        val folder = home.resolve("folder").createDirectories()
        return listOf(
            checkNotNull(program.launch).arguments("http://127.0.0.1:1/mcp", null, null),
            checkNotNull(program.folderLaunch).arguments(FolderAccess(codex, folder, folder, emptyList()), null, null),
            checkNotNull(program.look).arguments(codex, folder.resolve("card.png")),
        )
    }

    @Test
    fun noCodexRunIsGivenTheSkillsOfTheAccount() {
        everyCodexRun().forEach { assertTrue("skills.include_instructions=false" in it, "$it") }
    }

    @Test
    fun opencodeLoadsNothingFromTheFoldersAboveItsRun() {
        val launch = checkNotNull(agentPrograms.single { it.id == "opencode" }.launch)

        val given = launch.environment("http://127.0.0.1:1/mcp", home)

        assertEquals("1", given["OPENCODE_DISABLE_PROJECT_CONFIG"])
        assertEquals("1", given["OPENCODE_DISABLE_CLAUDE_CODE"])
    }

    @Test
    fun noLaunchCarriesTheSecretInItsArgumentsOrEnvironment() {
        val url = "http://127.0.0.1:1/mcp"
        agentPrograms.mapNotNull { it.launch }.forEach { launch ->
            val given = launch.arguments(url, null, null) + launch.environment(url, home).values
            val files = launch.files(url, "the secret", listOf("tile_put")).values
            assertFalse(given.any { "the secret" in it })
            assertTrue(given.any { SECRET_ENV in it } || files.any { "the secret" in it })
            assertTrue((given + files).any { url in it })
        }
    }

    @Test
    fun theLaunchesOfTheOtherAgentsStayAsTheyWere() {
        val url = "http://127.0.0.1:1/mcp"
        val launches = agentPrograms.associate { it.id to checkNotNull(it.launch) }
        val codex = """exec --ephemeral --ignore-user-config --ignore-rules --skip-git-repo-check --color never --model m
            |--disable shell_tool --disable view_image --disable hooks --disable plugins --disable apps --disable multi_agent
            |--disable goals --disable image_generation -c model_reasoning_effort="low" -c approval_policy="never" -c web_search="disabled"
            |-c skills.include_instructions=false -c default_permissions="tile" -c permissions.tile.filesystem={":minimal"="read"} -c mcp_servers.fresence.url="$url"
            |-c mcp_servers.fresence.bearer_token_env_var="$SECRET_ENV" -c mcp_servers.fresence.default_tools_approval_mode="approve" -
        """.trimMargin().split(Regex("\\s+")).filter {
            it.isNotEmpty()
        }
        val claude = listOf("-p", "--restricted", "--no-session-persistence", "--disable-slash-commands", "--setting-sources", "") +
            listOf("--model", "m", "--effort", "low", "--strict-mcp-config", "--mcp-config") +
            """{"mcpServers":{"fresence":{"type":"http","url":"$url","headers":{"Authorization":"Bearer ${'$'}{$SECRET_ENV}"}}}}""" +
            listOf("--tools", "", "--permission-mode", "dontAsk", "--allowedTools", "mcp__fresence")
        val opencode = mapOf(
            "OPENCODE_CONFIG_CONTENT" to """{"mcp":{"fresence":{"type":"remote","url":"$url",""" +
                """"headers":{"Authorization":"Bearer {env:$SECRET_ENV}"},"oauth":false}},"permission":{"*":"deny","fresence_*":"allow"}}""",
            "XDG_CONFIG_HOME" to home.toString(),
            "OPENCODE_DISABLE_PROJECT_CONFIG" to "1",
            "OPENCODE_DISABLE_CLAUDE_CODE" to "1",
        )

        assertEquals(listOf("run", "--standalone", "--archived"), launches.getValue("opencode").arguments(url, "m", "low"))
        assertEquals(codex, launches.getValue("codex").arguments(url, "m", "low"))
        assertEquals(claude, launches.getValue("claude").arguments(url, "m", "low"))
        assertEquals(opencode, launches.getValue("opencode").environment(url, home))
        listOf("opencode", "codex", "claude").map(launches::getValue).forEach { launch ->
            assertEquals(emptyMap(), launch.files(url, "s", listOf("tile_put")))
            assertEquals("a prompt\n", launch.input("a prompt\n"))
        }
        listOf("codex", "claude").map(launches::getValue).forEach { assertEquals(emptyMap(), it.environment(url, home)) }
    }

    @Test
    fun agyListsOneModelForTheIdsThatDifferByEffort() {
        assumeTrue(HostOs.current == HostOs.LINUX)
        val agy = install(path, "agy")
        agy.writeText(
            "#!/bin/sh\nprintf 'Fetching available models...\\ngemini-helium-high\\tGemini Helium (High)\\n" +
                "gemini-helium-low\\tGemini Helium (Low)\\ngemini-4-hydrogen-medium\\tGemini Hydrogen (Medium)\\n'\n",
        )

        assertEquals(
            TileAgentModels(
                listOf(
                    TileAgentModel("gemini-helium", "Gemini Helium", listOf("low", "high")),
                    TileAgentModel("gemini-4-hydrogen", "Gemini Hydrogen", listOf("medium")),
                ),
                model = "gemini-helium",
                effort = "medium",
            ),
            antigravity.models(agy),
        )
    }

    @Test
    fun agyThatCannotListItsModelsIsLeftItsOwn() {
        assumeTrue(HostOs.current == HostOs.LINUX)
        val agy = install(path, "agy")
        agy.writeText("#!/bin/sh\necho 'Error: Please sign in to view available models.'\nexit 1\n")

        assertEquals(TileAgentModels(), antigravity.models(agy))
        assertTrue("--model" !in checkNotNull(antigravity.launch).arguments("", null, null))
    }
}

class LastWordsTest {
    private val secret = "7".repeat(16)

    @Test
    fun aSecretCutInHalfByTheLimitShowsNoPartOfIt() {
        (0..secret.length).forEach { shift ->
            val words = LastWords(secret)
            words.add("x".repeat(100) + secret + "y".repeat(4000 + shift))

            assertFalse(words.text().any { it.isDigit() }, "shift $shift")
        }
    }

    @Test
    fun aSecretThatCameInTwoPartsIsCutOut() {
        val words = LastWords(secret)
        words.add("key " + secret.take(5))
        words.add(secret.drop(5) + "\u001B[31m red")

        assertEquals("key ... red", words.text())
    }
}
