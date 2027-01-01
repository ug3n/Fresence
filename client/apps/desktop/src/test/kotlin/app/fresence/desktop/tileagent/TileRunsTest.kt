package app.fresence.desktop.tileagent

import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileRequest
import app.fresence.client.tiles.TileShell
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.tempDir
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileLineLeft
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
import kotlinx.coroutines.flow.filterNotNull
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
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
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
private const val AGY_SIGN_IN = ".gemini/antigravity-cli/antigravity-oauth-token"
private val AGY_FLAGS = listOf("--no-server", "--model", "--agent", "--disable-slash-commands", "--settings") +
    listOf("--input-format", "--output-format", "--print-timeout")
private const val PUT = """{"id":"cups","code":"tile({ name: 'Cups', sample: {}, render: () => ({ plate: '#000000', nodes: [] }) });"}"""

/** Only over a link to the planted sign-in: with any other home the real one could be hit. */
private fun renew(signIn: Path) =
    """[ "${'$'}(readlink "${'$'}CODEX_HOME/auth.json")" = '$signIn' ] && printf renewed > "${'$'}CODEX_HOME/new" && mv "${'$'}CODEX_HOME/new" "${'$'}CODEX_HOME/auth.json""""

private fun codexOf(account: Path, environment: Map<String, String> = emptyMap()) = codexProgram(environment + ("CODEX_HOME" to "$account"), account)

class TileRunsTest {
    private val dir = tempDir("fresence-tile-runs")
    private val bin = dir.resolve("bin").createDirectories()
    private val codexAccount = dir.resolve("codex-account").createDirectories()
    private val signIn = codexAccount.resolve("auth.json")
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
        { emptySet() },
        { "device".encodeUtf8() },
        { block -> if (offline) throw ClientError.Offline else account.update { block(it!!) } },
        shell = TileShell { _, _ -> "5" },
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
        codexOf(codexAccount),
        antigravityProgram(dir.resolve("home")),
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

    private fun codexThatReadsItsHome(then: String, first: String = ":") {
        pipe("ready")
        pipe("go")
        val script = """
            #!/bin/sh
            if [ "${'$'}1" = debug ]; then exit 2; fi
            { ls -A "${'$'}CODEX_HOME"; readlink "${'$'}CODEX_HOME/auth.json"; echo "${'$'}CODEX_HOME"; echo "${'$'}HOME"; } > '$dir/home'
            cat > /dev/null
            $first
            echo ${'$'}${'$'} > '$dir/ready'
            $then
        """
        program("codex", script.trimIndent() + "\n")
    }

    private fun assertTheSignInOutlivesACodexRun(exit: Int = 0, end: () -> Unit = ::go) {
        signIn.writeText("planted")
        codexThatReadsItsHome("read line < '$dir/go'; exit $exit")
        runBlocking { bench.wish("cups", WISH) }
        assertTrue(start(agent = "codex"))
        up()
        val own = "${runDir.resolve("settings")}"
        assertEquals(listOf("auth.json", "$signIn", own, own), dir.resolve("home").readText().trim().lines())

        end()
        ended()

        assertFalse(runDir.exists())
        assertEquals("planted", signIn.readText())
    }

    @Test
    fun aCodexRunThatEndsLeavesTheSignInOfTheAccount() = assertTheSignInOutlivesACodexRun()

    @Test
    fun aStoppedCodexRunLeavesTheSignInOfTheAccount() = assertTheSignInOutlivesACodexRun { runBlocking { runs.stop() } }

    @Test
    fun aFailedCodexRunLeavesTheSignInOfTheAccount() = assertTheSignInOutlivesACodexRun(exit = 1)

    @Test
    fun aCodexLookHasAHomeOfItsOwnAndLeavesTheSignIn() {
        signIn.writeText("planted")
        val script = """
            #!/bin/sh
            if [ "${'$'}1" = debug ]; then exit 2; fi
            readlink "${'$'}CODEX_HOME/auth.json" > '$dir/link'
            cat > /dev/null
            echo 'Flaws: crooked'
        """
        program("codex", script.trimIndent() + "\n")
        val shown = Shown(TileRequest("cups", WISH, null), card = false, byteArrayOf(1))

        val bothers = runBlocking { FreshLook(log, Dispatchers.IO).at(shown, FoundAgent(codexOf(codexAccount), bin.resolve("codex"))) }

        assertEquals("crooked", bothers)
        assertEquals("$signIn", dir.resolve("link").readText().trim())
        assertEquals("planted", signIn.readText())
    }

    private fun assertARenewedSignInStaysInItsHome(end: () -> Unit) {
        signIn.writeText("planted")
        codexThatReadsItsHome("read line < '$dir/go'", first = "[ -e '$dir/renewed' ] || { ${renew(signIn)}; : > '$dir/renewed'; }")
        runBlocking { bench.wish("cups", WISH) }
        assertTrue(start(agent = "codex"))
        up()

        end()
        ended()

        val kept = runDir.resolve("settings").resolve("auth.json")
        assertFalse(kept.isSymbolicLink())
        assertEquals("renewed", kept.readText())
        assertEquals("planted", signIn.readText())
        assertTrue("codex_home_kept [] null" in log.all, "${log.all}")

        runBlocking { TileRuns(env, bench, { config.value }, { config.update(it) }, runDir, search).recover() }
        assertEquals("renewed", kept.readText())

        assertTrue(start(agent = "codex"))
        up()
        val next = runDir.resolve("settings-2")
        assertEquals(listOf("auth.json", "$signIn", "$next", "$next"), dir.resolve("home").readText().trim().lines())
        go()
        ended()

        assertFalse(next.exists())
        assertEquals("renewed", kept.readText())
        assertEquals("planted", signIn.readText())
    }

    @Test
    fun aFileTheAgentNamesLikeASignInIsClearedWithItsRun() {
        val files = RunFiles(runDir, log)
        files.prepare()
        files.work.resolve("auth.json").writeText("{}")

        files.clear()

        assertFalse(runDir.exists())
    }

    @Test
    fun aSignInRenewedDuringACodexRunStaysInItsHome() = assertARenewedSignInStaysInItsHome(::go)

    @Test
    fun aSignInRenewedDuringAStoppedCodexRunStaysInItsHome() = assertARenewedSignInStaysInItsHome { runBlocking { runs.stop() } }

    @Test
    fun aSignInRenewedDuringACodexLookStaysInItsHome() {
        signIn.writeText("planted")
        val script = """
            #!/bin/sh
            if [ "${'$'}1" = debug ]; then exit 2; fi
            ${renew(signIn)}
            echo "${'$'}CODEX_HOME" > '$dir/own'
            cat > /dev/null
            echo 'Flaws: crooked'
        """
        program("codex", script.trimIndent() + "\n")
        val shown = Shown(TileRequest("cups", WISH, null), card = false, byteArrayOf(1))

        runBlocking { FreshLook(log, Dispatchers.IO).at(shown, FoundAgent(codexOf(codexAccount), bin.resolve("codex"))) }

        val home = Path.of(dir.resolve("own").readText().trim())
        assertTrue(home.parent.name.startsWith("fresence-look"), "$home")
        try {
            assertFalse(home.resolve("auth.json").isSymbolicLink())
            assertEquals("renewed", home.resolve("auth.json").readText())
            assertEquals("planted", signIn.readText())
            assertTrue("codex_home_kept [] null" in log.all, "${log.all}")
        } finally {
            home.parent.toFile().deleteRecursively()
        }
    }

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
    fun aRecoveryTheMomentAnOfflineRunIsSeenToEndGivesItsWishBack() {
        helperThatWaits()
        wishAndStart()
        offline = true
        val recovered = CompletableFuture<Unit>()
        scope.launch(Dispatchers.Unconfined) {
            server.run.first { it !is TileRun.Drawing }
            offline = false
            runs.recover()
            recovered.complete(Unit)
        }
        go()

        recovered.get(10, TimeUnit.SECONDS)
        assertGivenBack()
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

    private fun relaunched() = TileAgentServer(
        scope,
        log,
        bench,
        { config.value },
        { config.update(it) },
        "1.0",
        TileRuns(env, bench, { config.value }, { config.update(it) }, runDir, search),
    )

    private fun TileAgentServer.quits() {
        runBlocking { quit() }
        close()
    }

    private fun TileAgentServer.opens() = apply { runBlocking { start() } }

    @Test
    fun aRunCutByQuittingTheAppIsStartedAgainOnce() {
        helperThatWaits()
        wishAndStart()
        server.quits()
        assertGivenBack()

        val second = relaunched().opens()
        up()
        assertIs<TileRun.Drawing>(second.run.value)
        second.quits()

        val third = relaunched().opens()
        assertNull(third.run.value)
        assertGivenBack()
        third.close()
    }

    @Test
    fun aStoppedRunIsNotStartedAgain() {
        helperThatWaits()
        wishAndStart()
        runBlocking { server.stop() }
        server.quits()

        val next = relaunched().opens()
        assertNull(next.run.value)
        next.close()
    }

    @Test
    fun aRunCutByQuittingIsNotStartedForARequestMadeSince() {
        helperThatWaits()
        wishAndStart()
        server.quits()
        scheduler.advanceTimeBy(1.seconds)
        runBlocking { bench.wish("cups", "count my coffee instead") }

        val next = relaunched().opens()
        assertNull(next.run.value)
        assertGivenBack()
        next.close()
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

    @Test
    fun aRunDoesNotRunOutWhileItsCallWaitsForTheUser() {
        helperThatWaits()
        wishAndStart()
        val source = "source({ shell: 'cups-today' });"
        val put = CompletableFuture.supplyAsync {
            call("tile_put", """{"id":"cups","code":${JsonPrimitive(OLD_DRAWS)},"source":"$source"}""")
        }
        val asked = runBlocking { withTimeout(10.seconds) { bench.lines.asked.filterNotNull().first() } }

        scheduler.advanceTimeBy(11.minutes)
        assertStillDrawing()
        bench.lines.answer(asked.tile, asked.line, allowed = false)
        put.get(10, TimeUnit.SECONDS)
        assertStillDrawing()
        go()

        assertIs<TileRun.Made>(ended())
    }

    private fun wishCardAndStart(): ProcessHandle? {
        runBlocking { bench.cards.ask("c1", WISH, CardMakeup.MIX) }
        assertTrue(start("c1"))
        return up()
    }

    private fun putOwnTile(card: String, name: String, size: String) =
        call("tile_put", """{"id":"$name","card":"$card","size":"$size","code":${JsonPrimitive(OLD_DRAWS)}}""")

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
    fun aCardWhoseShellLineNeverRanIsNotToldAsReady() {
        helperThatWaits()
        wishCardAndStart()
        putOwnTile("c1", "strip", "4x1")
        val put = CompletableFuture.supplyAsync {
            call(
                "tile_put",
                """{"id":"main","card":"c1","size":"4x2","code":${JsonPrimitive(OLD_DRAWS)},"source":"source({ shell: 'cups-today' });"}""",
            )
        }
        val asked = runBlocking { withTimeout(10.seconds) { bench.lines.asked.filterNotNull().first() } }
        bench.lines.answer(asked.tile, asked.line, allowed = false)
        put.get(10, TimeUnit.SECONDS)
        putCard("c1")
        go()

        assertEquals(TileRun.Made("c1", "Helper", card = true, line = TileLineLeft.UNALLOWED), ended())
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
    fun anAgyRunIsNotAskedToSignInAgainAndLeavesTheSignInOfTheAccount() {
        val signIn = dir.resolve("home/$AGY_SIGN_IN")
        signIn.createParentDirectories().writeText("planted")
        agy("""readlink "${'$'}HOME/$AGY_SIGN_IN" > '$dir/link'; read line < '$dir/go'""")
        wishAndStartAgy()

        go()
        ended()

        assertEquals("$signIn", read("link"))
        assertFalse(runDir.exists())
        assertEquals("planted", signIn.readText())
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
        RunFiles(runDir, log).apply {
            prepare()
            write(checkNotNull(antigravityProgram().launch).files("http://127.0.0.1:1/mcp", "a secret", listOf("tile_put")))
        }

        runBlocking { server.start() }

        assertFalse(runDir.exists())
    }

    @Test
    fun aRunCutShortByACrashIsCleanedUpAtTheNextStart() {
        val orphan = ProcessBuilder("sleep", "60").start()
        RunFiles(runDir, log).apply {
            prepare()
            write(checkNotNull(antigravityProgram().launch).files("http://127.0.0.1:1/mcp", "a secret", listOf("tile_put")))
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
    private val codexAccount = home.resolve("codex-account").createDirectories()
    private val signIn = codexAccount.resolve("auth.json")
    private val programs = agentPrograms.map {
        when (it.id) {
            "codex" -> codexOf(codexAccount)
            "opencode" -> openCodeProgram(emptyMap(), home)
            else -> it
        }
    }
    private val log = Lines()

    @BeforeTest
    fun needsExecutableFiles() = assumeTrue(HostOs.current != HostOs.WINDOWS)

    private fun search(os: HostOs = HostOs.LINUX) = AgentSearch(programs, os, home, mapOf("PATH" to "$path:relative:"))

    private fun install(directory: Path, name: String, runs: Boolean = true) =
        directory.createDirectories().resolve(name).createFile().also { it.toFile().setExecutable(runs) }

    private fun foundHere(search: AgentSearch = search()) = search.find().filter { it.file.startsWith(home) }

    @Test
    fun anAgentIsFoundInPathAndWhereItsInstallerPutsIt() {
        val codex = install(path, "codex")
        install(home.resolve(".local/bin"), "codex")
        val opencode = install(home.resolve(".opencode/bin"), "opencode")
        val claude = install(home.resolve(".nvm/versions/node/v24.1.0/bin"), "claude")

        assertEquals(listOf(claude, codex, opencode), foundHere().map { it.file })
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

        assertEquals(listOf("claude", "codex", "opencode"), foundHere().filter(search()::starts).map { it.program.id })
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
        val program = programs.single { it.id == "codex" }

        val given = codexArguments(program, program.models(codex))

        assertEquals("mid-sol", given[given.indexOf("--model") + 1])
        assertTrue("model_reasoning_effort=\"high\"" in given, "$given")
    }

    @Test
    fun codexWithNoReadableCatalogGetsOnlyTheEffort() {
        val codex = install(path, "codex")
        codex.writeText("#!/bin/sh\necho 'unknown command'\nexit 2\n")
        val program = programs.single { it.id == "codex" }

        val given = codexArguments(program, program.models(codex))

        assertTrue("--model" !in given, "$given")
        assertTrue("model_reasoning_effort=\"high\"" in given, "$given")
    }

    private fun everyCodexRun(): List<List<String>> {
        val codex = install(path, "codex")
        val program = programs.single { it.id == "codex" }
        val folder = home.resolve("folder").createDirectories()
        return listOf(
            checkNotNull(program.launch).arguments("http://127.0.0.1:1/mcp", null, null),
            checkNotNull(program.folderLaunch).arguments(FolderAccess(codex, folder, folder, emptyList()), null, null),
            checkNotNull(program.look).arguments(codex, folder.resolve("card.png")),
        )
    }

    @Test
    fun aClaudeCodeShellRunWritesOnlyTheShellAndRunsNoCommand() {
        val claude = programs.single { it.id == "claude" }
        val access = FolderAccess(path.resolve("claude"), Path.of("/c/shell"), Path.of("/c/module"), listOf(Path.of("/c/shell/.git")))

        val given = checkNotNull(claude.folderLaunch).arguments(access, null, null)

        assertTrue("--restricted" in given, "$given")
        assertEquals("Read,Glob,Grep,Edit,Write", given[given.indexOf("--tools") + 1])
        assertEquals("/c/module", given[given.indexOf("--add-dir") + 1])
        assertEquals("dontAsk", given[given.indexOf("--permission-mode") + 1])
        assertEquals(
            """{"permissions":{"allow":["Edit(//c/shell/**)"],"deny":["Edit(//c/shell/.git)","Edit(//c/shell/.git/**)",""" +
                """"Edit(//c/module)","Edit(//c/module/**)"]}}""",
            given[given.indexOf("--settings") + 1],
        )
    }

    @Test
    fun noCodexRunIsGivenTheSkillsOfTheAccount() {
        everyCodexRun().forEach { assertTrue("skills.include_instructions=false" in it, "$it") }
    }

    @Test
    fun noCodexRunCanStartAgentsOrBringSkillsOfItsOwn() {
        everyCodexRun().forEach {
            assertTrue("agents.enabled=false" in it, "$it")
            assertTrue("skills.bundled.enabled=false" in it, "$it")
            assertEquals("--disable", it[it.indexOf("skill_mcp_dependency_install") - 1], "$it")
        }
    }

    @Test
    fun onlyAShellRunReadsTheInstructionsOfItsFolder() {
        val runs = everyCodexRun()

        assertEquals(listOf(true, false, true), runs.map { "project_doc_max_bytes=0" in it })
        runs.forEach { assertTrue("project_root_markers=[]" in it, "$it") }
    }

    @Test
    fun onlyTheCommandsOfAShellRunAreGivenTheHomeOfTheUser() {
        val runs = everyCodexRun()
        val moved = codexOf(codexAccount, mapOf("HOME" to "$home/ann"))
        val folder = home.resolve("folder")
        val access = FolderAccess(path.resolve("codex"), folder, folder, emptyList())

        assertEquals(listOf(false, true, false), runs.map { run -> run.any { it.startsWith("shell_environment_policy.") } })
        assertTrue("shell_environment_policy.set.HOME=\"$codexAccount\"" in runs[1], "${runs[1]}")
        val given = checkNotNull(moved.folderLaunch).arguments(access, null, null)
        assertTrue("shell_environment_policy.set.HOME=\"$home/ann\"" in given, "$given")
    }

    private val codex get() = programs.single { it.id == "codex" }

    private fun place(settings: Path, program: Path = path.resolve("codex")) = RunPlace(program, settings, log)

    private fun everyCodexEnvironment(program: AgentProgram, run: RunPlace) = listOf(
        checkNotNull(program.launch).environment("http://127.0.0.1:1/mcp", run),
        checkNotNull(program.folderLaunch).environment(run),
        checkNotNull(program.look).environment(run),
    )

    private fun notMade(reason: String) = "codex_home_not_made [(reason, $reason)] null"

    @Test
    fun aCodexRunWithNoSignInFileIsStartedAsItWas() {
        assertEquals(List(3) { emptyMap() }, everyCodexEnvironment(codex, place(home.resolve("settings"))))
    }

    @Test
    fun aCodexRunThatCannotLinkTheSignInIsStartedAsItWas() {
        signIn.writeText("planted")
        val taken = home.resolve("settings").apply { writeText("a file, not a folder") }

        assertEquals(List(3) { emptyMap() }, everyCodexEnvironment(codex, place(taken)))
        assertEquals("planted", signIn.readText())
    }

    @Test
    fun aCodexRunWithAnApiKeyAndNoSignInFileHasAHomeWithoutALink() {
        val program = codexOf(codexAccount, mapOf("CODEX_API_KEY" to "a key"))
        val settings = home.resolve("settings")
        val own = mapOf("CODEX_HOME" to "$settings", "HOME" to "$settings")

        assertEquals(List(3) { own }, everyCodexEnvironment(program, place(settings)))
        assertEquals(emptyList(), settings.listDirectoryEntries())
        assertEquals(emptyList(), log.all.toList())
    }

    @Test
    fun aBlankApiKeyCountsAsNone() {
        val program = codexOf(codexAccount, mapOf("CODEX_API_KEY" to " "))
        val settings = home.resolve("settings")

        assertEquals(List(3) { emptyMap() }, everyCodexEnvironment(program, place(settings)))
        assertFalse(settings.exists())
        assertEquals(List(3) { notMade("no_sign_in_file") }, log.all.toList())
    }

    @Test
    fun aHomeThatIsNotMadeIsLoggedWithWhyAndNoPath() {
        val keyed = codexOf(codexAccount, mapOf("CODEX_API_KEY" to "a key"))
        val taken = home.resolve("taken").apply { writeText("a file, not a folder") }
        val full = home.resolve("full").createDirectories()
        full.resolve("auth.json").writeText("already here")
        fun given(program: AgentProgram, settings: Path) = checkNotNull(program.look).environment(place(settings))

        assertEquals(emptyMap(), given(codex, home.resolve("settings")))
        assertEquals(emptyMap(), given(keyed, taken))
        signIn.writeText("planted")
        assertEquals(emptyMap(), given(codex, full))

        assertEquals(listOf(notMade("no_sign_in_file"), notMade("home_failed"), notMade("link_failed")), log.all.toList())
    }

    @Test
    fun aCodexRunThroughAShimKeepsTheHomeOfTheUser() {
        val program = codexOf(codexAccount, mapOf("CODEX_API_KEY" to "a key"))
        val settings = home.resolve("settings")
        val shims = listOf(".volta/bin/codex", ".local/share/mise/shims/codex", ".asdf/shims/codex").map(home::resolve)

        shims.forEach { shim ->
            assertTrue(isShim(shim), "$shim")
            assertEquals(List(3) { mapOf("CODEX_HOME" to "$settings") }, everyCodexEnvironment(program, place(settings, shim)))
        }
        assertFalse(isShim(home.resolve(".local/bin/codex")))
    }

    @Test
    fun theSignInIsTheOneOfTheCodexHomeTheUserSet() {
        val set = home.resolve("set")

        assertEquals(set.resolve("auth.json"), codexSignIn(mapOf("CODEX_HOME" to "$set"), home))
        assertEquals(home.resolve(".codex/auth.json"), codexSignIn(emptyMap(), home))
    }

    @Test
    fun opencodeLoadsNothingFromTheFoldersAboveItsRun() {
        val launch = checkNotNull(programs.single { it.id == "opencode" }.launch)

        val given = launch.environment("http://127.0.0.1:1/mcp", place(home))

        assertEquals("1", given["OPENCODE_DISABLE_PROJECT_CONFIG"])
        assertEquals("1", given["OPENCODE_DISABLE_CLAUDE_CODE"])
    }

    @Test
    fun noLaunchCarriesTheSecretInItsArgumentsOrEnvironment() {
        val url = "http://127.0.0.1:1/mcp"
        programs.mapNotNull { it.launch }.forEach { launch ->
            val given = launch.arguments(url, null, null) + launch.environment(url, place(home)).values
            val files = launch.files(url, "the secret", listOf("tile_put")).values
            assertFalse(given.any { "the secret" in it })
            assertTrue(given.any { SECRET_ENV in it } || files.any { "the secret" in it })
            assertTrue((given + files).any { url in it })
        }
    }

    @Test
    fun theLaunchesOfTheOtherAgentsStayAsTheyWere() {
        val url = "http://127.0.0.1:1/mcp"
        val launches = programs.associate { it.id to checkNotNull(it.launch) }
        val codex = """exec --ephemeral --ignore-user-config --ignore-rules --skip-git-repo-check --color never --model m
            |--disable shell_tool --disable view_image --disable hooks --disable plugins --disable apps --disable multi_agent
            |--disable goals --disable image_generation --disable skill_mcp_dependency_install -c model_reasoning_effort="low" -c approval_policy="never" -c web_search="disabled"
            |-c skills.include_instructions=false -c skills.bundled.enabled=false -c agents.enabled=false -c project_root_markers=[] -c project_doc_max_bytes=0 -c default_permissions="tile" -c permissions.tile.filesystem={":minimal"="read"} -c mcp_servers.fresence.url="$url"
            |-c mcp_servers.fresence.bearer_token_env_var="$SECRET_ENV" -c mcp_servers.fresence.default_tools_approval_mode="approve" -c mcp_servers.fresence.tool_timeout_sec=600 -
        """.trimMargin().split(Regex("\\s+")).filter {
            it.isNotEmpty()
        }
        val claude = listOf("-p", "--restricted", "--no-session-persistence", "--disable-slash-commands", "--setting-sources", "") +
            listOf("--model", "m", "--effort", "low", "--strict-mcp-config", "--mcp-config") +
            """{"mcpServers":{"fresence":{"type":"http","url":"$url","headers":{"Authorization":"Bearer ${'$'}{$SECRET_ENV}"}}}}""" +
            listOf("--tools", "", "--permission-mode", "dontAsk", "--allowedTools", "mcp__fresence")
        val opencode = mapOf(
            "OPENCODE_CONFIG_CONTENT" to """{"mcp":{"fresence":{"type":"remote","url":"$url?wait=25",""" +
                """"headers":{"Authorization":"Bearer {env:$SECRET_ENV}"},"oauth":false}},"permission":{"*":"deny","fresence_*":"allow"}}""",
            "XDG_CONFIG_HOME" to home.toString(),
            "OPENCODE_DISABLE_PROJECT_CONFIG" to "1",
            "OPENCODE_DISABLE_CLAUDE_CODE" to "1",
        )

        assertEquals(listOf("run", "--standalone", "--archived"), launches.getValue("opencode").arguments(url, "m", "low"))
        assertEquals(codex, launches.getValue("codex").arguments(url, "m", "low"))
        assertEquals(claude, launches.getValue("claude").arguments(url, "m", "low"))
        assertEquals(opencode, launches.getValue("opencode").environment(url, place(home)))
        listOf("opencode", "codex", "claude").map(launches::getValue).forEach { launch ->
            assertEquals(emptyMap(), launch.files(url, "s", listOf("tile_put")))
            assertEquals("a prompt\n", launch.input("a prompt\n"))
        }
        listOf("codex", "claude").map(launches::getValue).forEach { assertEquals(emptyMap(), it.environment(url, place(home))) }
    }

    @Test
    fun anOpenCodeRunKeepsTheModelsOfTheAccountAndNothingElseOfItsConfig() {
        home.resolve(".config/opencode/opencode.jsonc").createParentDirectories().writeText(
            """
            {
              // the model of the account
              "model": "own/big",
              "provider": {"own": {"options": {"baseURL": "http://127.0.0.1:1/v1"}}},
              "mcp": {"other": {"type": "local", "command": ["other"]}},
              "permission": {"*": "allow"},
              "instructions": ["rules.md"],
            }
            """.trimIndent(),
        )
        val launch = checkNotNull(programs.single { it.id == "opencode" }.launch)

        val given = launch.environment("http://127.0.0.1:1/mcp", place(home.resolve("settings")))
        val config = Json.parseToJsonElement(given.getValue("OPENCODE_CONFIG_CONTENT")).jsonObject

        assertEquals(setOf("model", "provider", "mcp", "permission"), config.keys)
        assertEquals(JsonPrimitive("own/big"), config["model"])
        assertEquals(setOf("fresence"), config.getValue("mcp").jsonObject.keys)
        assertEquals(JsonPrimitive("deny"), config.getValue("permission").jsonObject["*"])
    }

    @Test
    fun anOpenCodeRunKeepsAProviderSplitOverTwoFilesWithItsKeyFile() {
        val config = home.resolve(".config/opencode").createDirectories()
        config.resolve("opencode.json")
            .writeText("""{"provider": {"own": {"options": {"baseURL": "http://127.0.0.1:1/v1", "apiKey": "{file:key}"}}}}""")
        config.resolve("opencode.jsonc").writeText("""{"provider": {"own": {"name": "Own"}}, "providers": {"other": {}}}""")
        val launch = checkNotNull(programs.single { it.id == "opencode" }.launch)

        val given = launch.environment("http://127.0.0.1:1/mcp", place(home.resolve("settings")))
        val copied = Json.parseToJsonElement(given.getValue("OPENCODE_CONFIG_CONTENT")).jsonObject
        val own = copied.getValue("provider").jsonObject.getValue("own").jsonObject

        assertEquals(setOf("other"), copied.getValue("providers").jsonObject.keys)
        assertEquals(JsonPrimitive("Own"), own["name"])
        assertEquals(JsonPrimitive("{file:$config/key}"), own.getValue("options").jsonObject["apiKey"])
        assertEquals(JsonPrimitive("http://127.0.0.1:1/v1"), own.getValue("options").jsonObject["baseURL"])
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
            antigravityProgram(home).models(agy),
        )
    }

    @Test
    fun agyListsItsModelsWithTheSignInOfTheAccount() {
        assumeTrue(HostOs.current == HostOs.LINUX)
        home.resolve(AGY_SIGN_IN).createParentDirectories().writeText("planted")
        val agy = install(path, "agy")
        agy.writeText(
            "#!/bin/sh\n[ -f \"${'$'}HOME/$AGY_SIGN_IN\" ] || { echo 'Error: Please sign in to view available models.'; exit 1; }\n" +
                "printf 'gemini-helium-low\\tGemini Helium (Low)\\n'\n",
        )

        assertEquals(listOf("gemini-helium"), antigravityProgram(home).models(agy).models.map { it.id })
        assertEquals("planted", home.resolve(AGY_SIGN_IN).readText())
    }

    @Test
    fun agyThatCannotListItsModelsIsLeftItsOwn() {
        assumeTrue(HostOs.current == HostOs.LINUX)
        val agy = install(path, "agy")
        agy.writeText("#!/bin/sh\necho 'Error: Please sign in to view available models.'\nexit 1\n")

        assertEquals(TileAgentModels(), antigravityProgram(home).models(agy))
        assertTrue("--model" !in checkNotNull(antigravityProgram(home).launch).arguments("", null, null))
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
