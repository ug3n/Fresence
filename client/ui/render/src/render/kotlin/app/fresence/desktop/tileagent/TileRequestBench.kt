package app.fresence.desktop.tileagent

import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.SystemClock
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileFinding
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TilePut
import app.fresence.desktop.os.HostOs
import app.fresence.model.AccountContent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileRun
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.DurationUnit
import kotlin.time.Instant

private const val AT_ONCE = 2
private val RUN_LIMIT = 10.minutes
private val LOOKS = 500.milliseconds
private val LAST_LINES = 1500.milliseconds
private const val EVENTS_ENV = "FRESENCE_BENCH_EVENTS"

private class Choice(val label: String, val agents: List<String>, val requests: List<BenchRequest>, val out: File)

private fun chosen(spec: String): Choice {
    val (label, agents, picked) = spec.split(':').also { require(it.size == 3) { "label:agents:tags, a tag, an id, all, none or a list" } }
    val all = benchRequests()
    val names = picked.split(',')
    val known = all.flatMap { it.tags + it.id } + "all" + "none"
    require(known.containsAll(names)) { "no requests under ${names - known.toSet()}" }
    val requests = all.filter { request -> "all" in names || request.id in names || request.tags.any { it in names } }
    return Choice(label, agents.split(','), requests, File(System.getProperty("fresence.tileBenchOut")))
}

private object Quiet : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = println("warn $event ${fields.toList()} $cause")

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = println("error $event ${fields.toList()} $cause")
}

/** The app's own launch with the events of the run on stdout; Claude Code has none in the app yet. */
private val benchPrograms = listOf(
    agentPrograms.single { it.id == "codex" }.let { codex ->
        val launch = checkNotNull(codex.launch)
        AgentProgram(
            codex.id,
            codex.name,
            AgentLaunch(
                launch.provenOn,
                arguments = { url, model, effort ->
                    val arguments = launch.arguments(url, model, effort)
                    listOf(arguments.first(), "--json") + arguments.drop(1)
                },
                environment = launch.environment,
            ),
            look = codex.look,
            models = codex.models,
        )
    },
    AgentProgram(
        "claude",
        "Claude Code",
        AgentLaunch(
            provenOn = setOf(HostOs.LINUX),
            arguments = { url, model, effort ->
                val server = """{"mcpServers":{"fresence":{"type":"http","url":"$url",""" +
                    """"headers":{"Authorization":"Bearer ${'$'}{$SECRET_ENV}"}}}}"""
                listOf("-p", "--output-format", "stream-json", "--verbose", "--no-session-persistence", "--disable-slash-commands") +
                    listOfNotNull(model).flatMap { listOf("--model", it) } +
                    listOfNotNull(effort).flatMap { listOf("--effort", it) } +
                    listOf("--setting-sources", "", "--strict-mcp-config", "--mcp-config", server, "--tools", "") +
                    listOf("--permission-mode", "dontAsk", "--allowedTools", "mcp__fresence")
            },
        ),
        look = agentPrograms.single { it.id == "claude" }.look,
        models = { claudeModels },
    ),
)

private fun wrapper(program: FoundAgent, directory: File) {
    val real = program.file.toAbsolutePath()
    directory.resolve(program.program.id).apply {
        writeText(
            """
            #!/bin/sh
            unset CLAUDECODE CLAUDE_CODE_ENTRYPOINT CLAUDE_CODE_SESSION_ID CLAUDE_CODE_CHILD_SESSION
            PATH="${real.parent}:${'$'}PATH"
            if [ -z "${'$'}$EVENTS_ENV" ]; then exec "$real" "${'$'}@"; fi
            "$real" "${'$'}@" | tee "${'$'}$EVENTS_ENV"
            """.trimIndent() + "\n",
        )
        setExecutable(true)
    }
}

private class Clock : CoreClock {
    private val began = SystemClock.monotonic()

    override fun now(): Instant = Instant.parse("2026-12-28T02:10:00Z") + (monotonic() - began)

    override fun monotonic(): Duration = SystemClock.monotonic()
}

private class Desk(scope: CoroutineScope) {
    val account = MutableStateFlow<AccountContent?>(AccountContent())
    val env = CoreEnv(scope, CoreDispatchers.Default, Clock(), Quiet)
    val bench = TileBench(env, account, { emptyMap() }, { "device".encodeUtf8() }, { block -> account.update { block(it!!) } })
}

private fun BenchRequest.cardMakeup() = if (makeup == "mix") CardMakeup.MIX else CardMakeup.OWN

/** The programs the agent sent, checked again on an empty account: the check hands out faults by type, the events only as text. */
private suspend fun checked(request: BenchRequest, id: String, puts: List<JsonObject>, scope: CoroutineScope): List<Checked> {
    val desk = Desk(scope)
    if (request.kind == "card") desk.bench.cards.ask(id, request.words, request.cardMakeup())
    return puts.mapNotNull { arguments ->
        val tile = arguments.word("id") ?: return@mapNotNull null
        val code = arguments.word("code") ?: return@mapNotNull null
        val card = arguments.word("card")
        val size = arguments.word("size")?.let(::tileSize)
        val put = if (card != null && size != null) {
            val name = tile.removePrefix("$card-")
            val source = arguments.word("source").orEmpty()
            desk.bench.cards.putTile(card, name, size, code, source, arguments.word("name"), arguments.word("printed"), tilePalettes)
        } else {
            val printed = arguments.word("printed")
            desk.bench.put(tile, code, arguments.word("name"), "", printed, tilePalettes, null, arguments.word("source"))
        }
        Checked(tile.removePrefix("$card-"), put.kinds())
    }
}

private fun TilePut.kinds(): List<String> {
    fun List<TileFinding>.faults() = filter { it.fault }.map { it.problem::class.simpleName.orEmpty() }
    return when (this) {
        is TilePut.Added -> findings.faults()
        is TilePut.Refused -> findings.faults().ifEmpty { listOf("Refused") }
    }
}

/** By the last program sent for each tile. */
private fun layoutsSent(request: String, puts: List<JsonObject>): Map<String, String> = puts.mapNotNull { arguments ->
    val tile = arguments.word("id")?.removePrefix("$request-") ?: return@mapNotNull null
    val layout = layoutOf(arguments.word("code") ?: return@mapNotNull null)
    tile to if (layout == OWN_DRAWING) layout else "widget $layout"
}.toMap()

private class Checked(val tile: String, val faults: List<String>)

private fun List<List<String>>.byKind(): Map<String, Int> = flatten().groupingBy { it }.eachCount()

private suspend fun run(request: BenchRequest, agent: String, directory: File, path: String, limit: AtomicReference<String?>) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val desk = Desk(scope)
    val config = MutableStateFlow(Config())
    val events = directory.apply { mkdirs() }.resolve("events.jsonl").apply { delete() }
    val programs = benchPrograms.map { program ->
        val launch = checkNotNull(program.launch)
        AgentProgram(
            program.id,
            program.name,
            AgentLaunch(launch.provenOn, launch.arguments) { url, settings ->
                launch.environment(url, settings) + (EVENTS_ENV to events.absolutePath)
            },
            look = program.look,
            models = program.models,
        )
    }
    val search = AgentSearch(programs, HostOs.current, environment = mapOf("PATH" to path))
    val looked = AtomicReference<Pair<Look, Duration>?>(null)
    val fresh = FreshLook(Quiet, desk.env.dispatchers.io) { looked.set(it to SystemClock.monotonic()) }
    val runs = TileRuns(desk.env, desk.bench, { config.value }, { config.update(it) }, createTempDirectory("tile-bench"), search, fresh = fresh)
    val server = TileAgentServer(scope, Quiet, desk.bench, { config.value }, { config.update(it) }, "1.0", runs)
    try {
        val card = request.kind == "card"
        val id = if (card) "c1" else "t1"
        request.base?.let { base ->
            val source = TileGuide.exampleSource(base)
            val put = desk.bench.put(id, checkNotNull(TileGuide.example(base)), schemes = tilePalettes, source = source)
            check(put is TilePut.Added) { "base $base is not stored: $put" }
        }
        fun versions() = desk.bench.list().firstOrNull { it.tile == id }?.versions?.size ?: 0
        val before = versions()
        if (card) desk.bench.cards.ask(id, request.words, request.cardMakeup()) else desk.bench.wish(id, request.words)
        val models = runs.models(agent)
        val began = SystemClock.monotonic()
        check(server.start(id, agent)) { "$agent did not start" }
        var late = false
        while (runs.pass != null) {
            if (SystemClock.monotonic() - began >= RUN_LIMIT) {
                late = true
                server.stop()
            }
            delay(LOOKS)
        }
        val over = SystemClock.monotonic()
        delay(LAST_LINES)
        val took = SystemClock.monotonic() - began
        val log = agentLog(if (events.exists()) events.readLines() else emptyList())
        log.limit?.let { reason ->
            limit.set("$agent, ${request.id}: $reason")
            return
        }
        val saved = desk.account.value?.saved_cards?.get(id)
        val accepted = if (card) saved != null else versions() > before
        val checks = checked(request, id, log.puts.map { it.arguments }, scope)
        val result = BenchResult(
            id = request.id,
            agent = agent,
            accepted = accepted,
            first = checks.distinctBy { it.tile }.map { it.faults }.byKind(),
            last = checks.associate { it.tile to it.faults }.values.toList().byKind(),
            puts = log.puts.size,
            layouts = layoutsSent(id, log.puts.map { it.arguments }),
            cardPuts = log.cardPuts,
            cardRefusals = log.cardRefusals,
            seconds = took.inWholeSeconds,
            model = log.model ?: models.model.orEmpty(),
            effort = models.effort.orEmpty(),
            inputTokens = log.inputTokens,
            outputTokens = log.outputTokens,
            ended = when {
                late -> "stopped after $RUN_LIMIT"
                runs.state.value is TileRun.Failed -> "agent exited without storing: ${runs.said().takeLast(400)}"
                else -> "agent exited"
            },
            look = looked.get()?.let { (look, at) ->
                BenchLook(look.end.name, look.bothers, look.took.toDouble(DurationUnit.SECONDS), (over - at).toDouble(DurationUnit.SECONDS))
            },
        )
        var number = 0
        for (put in log.puts) {
            val code = put.arguments.word("code") ?: continue
            val name = put.arguments.word("id").orEmpty().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            directory.resolve("put${++number}.$name.js").writeText(code)
        }
        val layout = saved?.layout
        if (saved != null && layout != null) {
            saved.tiles.forEach { (tile, program) ->
                directory.resolve("$tile.js").writeText(program.code)
                if (program.source.isNotEmpty()) directory.resolve("$tile.source.js").writeText(program.source)
            }
            val now = desk.env.clock.now()
            val programsNow = desk.bench.cards.programs(id, layout).mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
            val drawings = desk.bench.cards.drawings(layout, programsNow, now)
            directory.resolve("picture.png").writeBytes(cardPicture(saved.name, layout, drawings.values.toList(), now))
        } else if (!card && accepted) {
            desk.bench.program(id)?.let { program ->
                directory.resolve("program.js").writeText(program.code)
                if (program.source.isNotEmpty()) directory.resolve("program.source.js").writeText(program.source)
            }
            directory.resolve("picture.png").writeBytes(offscreenPainter.paint(desk.bench.drawings(id)).png)
        }
        directory.writeResult(result)
    } finally {
        server.close()
        scope.cancel()
    }
}

fun main() {
    val spec = System.getProperty("fresence.tileBench")
    if (spec == null) {
        println("Nothing to run: pass -PtileBench=<label>:<agents>:<tag>")
        return
    }
    runBlocking {
        val choice = chosen(spec)
        val bin = createTempDirectory("tile-bench-bin").toFile()
        AgentSearch(benchPrograms).find().forEach { wrapper(it, bin) }
        val path = bin.absolutePath
        val limit = AtomicReference<String?>(null)
        val slots = Semaphore(AT_ONCE)
        val label = choice.out.resolve(choice.label)
        coroutineScope {
            for (request in choice.requests) {
                for (agent in choice.agents) {
                    val directory = label.resolve("$agent/${request.id}")
                    if (directory.resolve("result.json").exists()) continue
                    launch(Dispatchers.Default) {
                        slots.withPermit {
                            if (limit.get() == null) run(request, agent, directory, path, limit)
                        }
                    }
                }
            }
        }
        for (request in choice.requests) sheet(choice.out, choice.label, request)
        summary(label)
        check(limit.get() == null) { "stopped at a limit: ${limit.get()}" }
    }
}
