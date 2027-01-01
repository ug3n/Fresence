package app.fresence.client.tiles

import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileSize
import app.fresence.model.tileVersions
import fresence.content.v1.AllowedHost
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.FieldValue
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val DRAWS = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val BROKEN = "tile({ name: \"Cups\", sample: {}, render: () => missing() });"

internal class Workbench(scope: TestScope, approved: Map<String, String> = emptyMap(), shell: TileShell? = null, newOnly: Boolean = false) {
    val env = scope.testEnv()
    val account = MutableStateFlow<AccountContent?>(AccountContent())
    val bench = TileBench(
        env,
        account,
        { setOfNotNull(approved[it]) },
        { "device".encodeUtf8() },
        { block -> account.update { block(it!!) } },
        StandardTestDispatcher(scope.testScheduler),
        shell,
        { newOnly },
    )

    val wishes get() = account.value!!.tile_wishes

    suspend fun tryLine(put: TilePut.Added): LineTry? = bench.tryLines(put, 4.minutes)?.each?.values?.single()

    fun stage(tile: String) = wishes[tile]?.stage(env.clock.now())
}

private const val BATTERY_AND_STEPS = "source({ app: ['battery', 'steps'] });"

private fun devices(vararg kinds: DeviceKind) = AccountContent(
    devices = kinds.mapIndexed { index, kind -> Device(device_id = (if (index == 0) "device" else "other$index").encodeUtf8(), kind = kind) },
)

class TileBenchTest {
    @Test
    fun batteryAndStepsAreTakenOnAComputerWhenAPhoneHasBoth() = runTest {
        val held = Workbench(this)
        held.account.value = devices(DeviceKind.DEVICE_KIND_DESKTOP, DeviceKind.DEVICE_KIND_PHONE)

        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = BATTERY_AND_STEPS))
    }

    @Test
    fun aReadingNoDeviceHasIsNamedAndNothingIsStored() = runTest {
        val held = Workbench(this)
        held.account.value = devices(DeviceKind.DEVICE_KIND_DESKTOP, DeviceKind.DEVICE_KIND_LAPTOP)

        val put = assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, source = BATTERY_AND_STEPS))

        assertEquals("no device of the user reads `steps`: `steps` is read by a phone or a tablet", put.reason)
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
    }

    @Test
    fun readingsThatNeverMeetOnOneDeviceAreBothNamed() = runTest {
        val held = Workbench(this)
        held.account.value = devices(DeviceKind.DEVICE_KIND_LAPTOP, DeviceKind.DEVICE_KIND_PHONE)

        val put = assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, source = "source({ app: ['cpu', 'steps'] });"))

        assertTrue("`cpu`, `steps` at once" in put.reason, put.reason)
    }

    private val keyedTile = "tile({ name: 'T', settings: { token: { type: 'key', label: 'Key' } }, sample: {}, render: () => ({ nodes: [] }) });"

    private fun sendsKeyTo(host: String) =
        "source({ needs: { a: { uses: ['token'], every: '1h', url: 'https://$host/a', headers: s => ({ 'X-Key': s.token }) } } });"

    @Test
    fun theFirstPutAllowsItsHostsAndALaterVersionAsksForAnother() = runTest {
        val held = Workbench(this)
        fun allowed() = held.account.value!!.allowedHosts("rate")
        val first = listOf(AllowedHost(host = "one.example", settings = listOf("token")))

        assertIs<TilePut.Added>(held.bench.put("rate", keyedTile, source = sendsKeyTo("one.example")))
        assertEquals(first, allowed())

        assertIs<TilePut.Added>(held.bench.put("rate", keyedTile, source = sendsKeyTo("two.example")))
        assertEquals(first, allowed())

        held.account.value = held.account.value!!.allowing("rate", listOf(AllowedHost(host = "two.example", settings = listOf("token"))))
        assertEquals(listOf("one.example", "two.example"), allowed().map { it.host })
    }

    @Test
    fun aVersionPutAfterAKeyWasTypedAllowsNothingByItself() = runTest {
        val typed = Workbench(this)
        typed.account.value = AccountContent(tile_setups = mapOf("rate" to TileSetup(settings = mapOf("token" to FieldValue(key = "secret")))))
        assertIs<TilePut.Added>(typed.bench.put("rate", keyedTile, source = sendsKeyTo("one.example")))
        assertEquals(emptyList(), typed.account.value!!.allowedHosts("rate"))

        val typedBetween = Workbench(this)
        assertIs<TilePut.Added>(typedBetween.bench.put("rate", keyedTile))
        typedBetween.account.value = typedBetween.account.value!!.copy(tile_setups = typed.account.value!!.tile_setups)
        assertIs<TilePut.Added>(typedBetween.bench.put("rate", keyedTile, source = sendsKeyTo("one.example")))
        assertEquals(emptyList<AllowedHost>(), typedBetween.account.value!!.decidedHosts("rate"))
    }

    @Test
    fun aTilePutBeforeItsSourceReadsWithoutAskingOnceTheSourceIsPut() = runTest {
        val held = Workbench(this)

        assertIs<TilePut.Added>(held.bench.put("rate", keyedTile))
        assertIs<TilePut.Added>(held.bench.put("rate", keyedTile, source = sendsKeyTo("one.example")))

        assertEquals(listOf(AllowedHost(host = "one.example", settings = listOf("token"))), held.account.value!!.allowedHosts("rate"))
    }

    private val walkAndLine = "source({ needs: { walk: { app: 'steps' }, gpu: { shell: 'gpu-load' } } });"

    @Test
    fun stepsOfThePhoneStandBesideAShellLineOfTheComputer() = runTest {
        val held = Workbench(this)
        held.account.value = devices(DeviceKind.DEVICE_KIND_DESKTOP, DeviceKind.DEVICE_KIND_PHONE)
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = walkAndLine))

        held.account.value = devices(DeviceKind.DEVICE_KIND_DESKTOP, DeviceKind.DEVICE_KIND_LAPTOP)
        val put = assertIs<TilePut.Refused>(held.bench.put("walk", DRAWS, source = walkAndLine))
        assertTrue("`steps` is read by a phone or a tablet" in put.reason, put.reason)
    }

    @Test
    fun aTileOpenToTapsIsRefusedTheStepsOfThePhoneBesideAShellLine() = runTest {
        val open = "tile({ state: { n: 0 }, on: { cup: { label: 'Cup', friends: true, run: s => ({ n: s.n + 1 }) } }, " +
            "render: ({ data }) => [text('cups', 0, 0, 12)] });"
        val held = Workbench(this)
        held.account.value = devices(DeviceKind.DEVICE_KIND_DESKTOP, DeviceKind.DEVICE_KIND_PHONE)

        val put = assertIs<TilePut.Refused>(held.bench.put("cups", open, source = walkAndLine))

        assertTrue("a tile friends can tap" in put.reason && "`steps`" in put.reason, put.reason)
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
    }

    @Test
    fun aShellLineThatReadsWhatFresenceReadsNamesTheReading() = runTest {
        val held = Workbench(this)
        val lines = listOf(
            "upower -i /org/freedesktop/UPower/devices/battery_BAT0" to "battery",
            "x=$(playerctl status)" to "media",
            "busctl --user get-property org.kde.kdeconnect /modules/kdeconnect/devices/1/battery" to "battery",
        )
        for ((line, reading) in lines) {
            val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = "source({ shell: '$line' });"))

            val found = put.findings.single { it.problem is TileLook.ReadHere }
            assertEquals(reading, (found.problem as TileLook.ReadHere).reading)
            assertTrue("app: \"$reading\"" in found.problem.describe(), found.problem.describe())
        }
        val other = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = "source({ shell: 'playerctld -V' });"))
        assertEquals(emptyList(), other.findings.filter { it.problem is TileLook.ReadHere })
    }

    private fun rowsLook(shown: String) = "tile({ sample: { rows: [{ name: 'Phone', kind: 'phone', level: 40, charging: false, stale: false }] }, " +
        "render: ({ data, w, h }) => $shown.map((row, i, all) => rect(0, i * h / all.length, w * (row.level ?? 1) / 100, h / all.length - 2, 2, { fill: 'primary' })) });"

    @Test
    fun aLookThatDrawsEveryRowIsTakenAtTheSizesTheBatteryTileHas() = runTest {
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", rowsLook("data.rows"), source = "source({ look: 'battery' });"))

        assertEquals(emptyList(), put.findings.filter { it.problem is TileLook.RowMissing || it.problem is TileProblem.Thrown })
        val drawn = put.drawings.filter { it.place.state?.startsWith("rows: ") == true }.groupBy({ it.place.state!!.substring(6, 7) }, { it.place.size })
        assertEquals(
            mapOf(
                "1" to setOf(TileSize(1, 1), TileSize(2, 1)),
                "2" to setOf(TileSize(1, 1), TileSize(2, 1)),
                "3" to setOf(TileSize(2, 2)),
                "4" to setOf(TileSize(2, 2), TileSize(4, 1)),
            ),
            drawn.mapValues { it.value.toSet() },
        )
        assertEquals("source({ look: 'battery' });", put.program?.source)
    }

    @Test
    fun aLookThatLeavesOutTheFourthDeviceIsToldTheRowAndTheSizes() = runTest {
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", rowsLook("data.rows.slice(0, 3)"), source = "source({ look: 'battery' });"))

        val missing = put.findings.single { it.problem is TileLook.RowMissing }
        assertTrue(missing.fault)
        assertTrue("row 4 of 4 is not drawn" in missing.problem.describe(), missing.problem.describe())
        assertEquals(setOf(TileSize(2, 2), TileSize(4, 1)), missing.seen.map { it.size }.toSet())
    }

    @Test
    fun aLookThatOnlyShowsTheLowestChargeMissesTheOthers() = runTest {
        val lowest = "[data.rows.reduce((low, row) => (row.level ?? 100) < (low.level ?? 100) ? row : low)]"
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", rowsLook(lowest), source = "source({ look: 'battery' });"))

        assertTrue(put.findings.any { "row 1 of 2" in it.problem.describe() })
    }

    private fun computerLook(shown: String) = "tile({ sample: { rows: [{ kind: 'cpu', load: 20, stale: false }, { kind: 'disk', load: 70, stale: false }] }, " +
        "render: ({ data, w, h }) => $shown.map((row, i, all) => rect(0, i * h / all.length, w * row.load / 100, h / all.length - 2, 2, { fill: 'primary' })) });"

    @Test
    fun aComputerLookIsDrawnWithEveryPairAndAllThree() = runTest {
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", computerLook("data.rows"), source = "source({ look: 'computer' });"))

        assertEquals(emptyList(), put.findings.filter { it.problem is TileLook.RowMissing || it.problem is TileProblem.Thrown })
        assertEquals(
            mapOf(
                "rows: cpu, memory" to TileSize(2, 1),
                "rows: cpu, disk" to TileSize(2, 1),
                "rows: memory, disk" to TileSize(2, 1),
                "rows: cpu, memory, disk" to TileSize(3, 1),
            ),
            put.drawings.associate { it.place.state.orEmpty() to it.place.size }.filterKeys { it.startsWith("rows: ") && !it.endsWith("off") },
        )
    }

    @Test
    fun aComputerLookThatNeverDrawsTheDiskIsToldSo() = runTest {
        val noDisk = computerLook("data.rows.filter((row) => row.kind !== 'disk')")
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", noDisk, source = "source({ look: 'computer' });"))

        val missing = put.findings.filter { it.problem is TileLook.RowMissing }.map { it.problem.describe().substringBefore(" is not drawn") }
        assertEquals(listOf("row 2 of cpu, disk", "row 2 of memory, disk", "row 3 of cpu, memory, disk"), missing)
    }

    private suspend fun TestScope.measureLook(sample: String, share: String, of: String = "measure") = assertIs<TilePut.Added>(
        Workbench(this).bench.put(
            "cups",
            "tile({ sample: { rows: [$sample] }, render: ({ data, w, h }) => [rect(0, 0, w * $share, h, 2, { fill: 'primary' })] });",
            source = "source({ look: '$of' });",
        ),
    )

    private suspend fun TestScope.assertLook(of: String, share: String, vararg states: String, probed: Int = 1) {
        val put = measureLook("{ kind: '$of', title: '', recent: [], today: [], name: 'a', rating: 1, history: [], aqi: 1, stale: false }", share, of)
        assertEquals(emptyList(), put.findings.filter { it.problem is TileLook.RowMissing || it.problem is TileProblem.Thrown }, of)
        assertEquals(states.map { "rows: $it" }.toSet(), put.shownRows)
        assertEquals(TILE_SIZES.toSet(), put.drawings.filter { it.place.state == "rows: ${states.first()}" }.map { it.place.size }.toSet())

        val still = measureLook("{ kind: '$of', stale: false }", "0.5", of)
        assertEquals(probed, still.findings.count { it.problem is TileLook.RowMissing }, of)
    }

    @Test
    fun aLookOfMusicIsDrawnWithATrackAndWithNothingOn() = runTest {
        assertLook("media", "(data.rows[0].title ? data.rows[0].position / data.rows[0].length : data.rows[0].recent.length / 3)", "playing", "nothing on")
    }

    @Test
    fun aLookOfAGameIsDrawnWithTheSessionsOfTheDay() = runTest {
        assertLook("game", "Math.min(1, (data.rows[0].since % 86400000) / 86400000 + data.rows[0].today.length / 100)", "game")
    }

    @Test
    fun aLookOfChessIsDrawnBeforeTheFirstGameToo() = runTest {
        assertLook("chess", "(data.rows[0].rating + (data.rows[0].last?.delta ?? 0)) / 2000", "played", "no game yet")
    }

    @Test
    fun aLookOfAirIsDrawnWithItsIndex() = runTest { assertLook("air", "data.rows[0].aqi / 500", "air") }

    @Test
    fun aLookOfWeatherIsDrawnWithItsHoursAndTheDaylight() = runTest {
        assertLook("weather", "(data.rows[0].hours ? (data.rows[0].hours[0].temp + data.rows[0].days.length) / 200 : 0.5)", "forecast")
    }

    @Test
    fun aLookOfATextIsDrawnWithOneLineAndWithTwo() = runTest {
        assertLook("text", "((data.rows[0].text ?? '').length + 1) / 100", "one line", "with a second line", probed = 2)
    }

    private val TilePut.Added.shownRows get() = drawings.mapNotNull { it.place.state }.filter { it.startsWith("rows: ") && !it.endsWith("off") }.toSet()

    @Test
    fun aLookOfOneValueIsDrawnWithTheReadingItsSampleNamesAtEverySize() = runTest {
        val put = measureLook("{ kind: 'steps', count: 4200, goal: 8000, hours: [], stale: false }", "Math.min(1, data.rows[0].count / data.rows[0].goal)")

        assertEquals(emptyList(), put.findings.filter { it.problem is TileLook.RowMissing || it.problem is TileProblem.Thrown })
        assertEquals(setOf("rows: steps"), put.shownRows)
        assertEquals(TILE_SIZES.toSet(), put.drawings.filter { it.place.state == "rows: steps" }.map { it.place.size }.toSet())
    }

    @Test
    fun everyKindOfOneValueHasASampleALookCanShow() = runTest {
        val shares = mapOf(
            "cpu" to "row.load / 100",
            "memory" to "row.load / 100",
            "disk" to "row.load / 100",
            "uptime" to "(row.since % 86400000) / 86400000",
            "sleep" to "row.minutes / 600",
            "app" to "row.name.length / 30",
            "dnd" to "(row.stale ? 0.2 : 0.9)",
            "command" to "row.share / 100",
        )
        for ((kind, share) in shares) {
            val put = measureLook("{ kind: '$kind', load: 1, since: 1, minutes: 1, name: 'a', share: 1, stale: false }", share.replace("row.", "data.rows[0]."))
            assertEquals(emptyList(), put.findings.filter { it.problem is TileProblem.Thrown }, kind)
            assertEquals(setOf("rows: $kind"), put.shownRows)
        }
    }

    @Test
    fun aLookOfOneValueThatIgnoresTheValueOrNamesNoKindIsToldSo() = runTest {
        val still = measureLook("{ kind: 'sleep', minutes: 400, stale: false }", "0.5")
        assertEquals(1, still.findings.count { it.problem is TileLook.RowMissing })

        val nameless = measureLook("{ kind: 'heart', stale: false }", "0.5")
        assertTrue(nameless.findings.any { "rows is one row with a kind" in it.problem.describe() })
    }

    @Test
    fun musicOnALookOfTheBatteryTileIsRefusedWithTheWayToHaveIt() = runTest {
        val put = Workbench(this).bench.put("cups", rowsLook("data.rows"), source = "source({ look: 'battery', app: 'media' });")

        val problem = assertIs<TilePut.Refused>(put).findings.single().problem.describe()
        assertTrue("separate tile of the user's own" in problem, problem)
    }

    @Test
    fun aProgramThatDoesNotExpectAFailedInputIsToldSo() = runTest {
        val held = Workbench(this)
        val source = "source({ needs: { gpu: { shell: 'gpu' }, power: { app: 'battery' } } });"
        val sample = "sample: { gpu: { load: [1] }, power: { level: 3 } }"
        fun drawing(load: String) = "tile({ $sample, render: ({ data }) => [text($load + data.power.level, 16, 16, 24)] });"

        val careless = assertIs<TilePut.Added>(held.bench.put("cups", drawing("data.gpu.load[0]"), source = source))
        val careful = assertIs<TilePut.Added>(held.bench.put("cups", drawing("(data.gpu.failed ? '-' : data.gpu.load[0])"), source = source))

        assertEquals(setOf("without gpu"), careless.findings.filter { it.problem is TileProblem.Thrown }.flatMap { it.seen }.map { it.state }.toSet())
        assertEquals(emptyList(), careful.findings.filter { it.problem is TileProblem.Thrown })
    }

    @Test
    fun theCheckOfTheNewApiDrawsAnInputNeverReadAndAnOldOneAsTheCardDoes() = runTest {
        TileApi.builtAs("0-dev")
        val held = Workbench(this)
        val source = "source({ needs: { gpu: { shell: 'gpu' }, power: { app: 'battery' } } });"
        fun drawing(load: String) = "tile({ api: 2, sample: { gpu: { load: 1 }, power: { level: 3 } }, render({ data, inputs }) { " +
            "const { stale, failed } = inputs.gpu; if (data.gpu?.failed) throw new Error('old shape'); " +
            "return [text([$load, stale, failed?.status ?? '-'].join(' '), 16, 16, 24)]; } });"

        val careless = assertIs<TilePut.Added>(held.bench.put("cups", drawing("data.gpu.load"), source = source))
        val careful = assertIs<TilePut.Added>(held.bench.put("cups", drawing("data.gpu?.load ?? '-'"), source = source))
        val needsOld = assertIs<TilePut.Added>(held.bench.put("cups", drawing("stale ? data.gone.x : 1"), source = source))

        fun TilePut.Added.broken() = findings.filter { it.problem is TileProblem.Thrown }.flatMap { it.seen }.map { it.state }.toSet()
        assertEquals(setOf("without gpu"), careless.broken())
        assertEquals(emptySet(), careful.broken())
        assertEquals(setOf("gpu is old"), needsOld.broken())
        assertEquals(setOf("1 false -"), careful.drawings.map { it.scene.nodes.single().text!!.text }.toSet())
    }

    @Test
    fun aTriedLineOfTheNewApiIsDrawnBesideTheOnesThatWereNotRun() = runTest {
        TileApi.builtAs("0-dev")
        val held = Workbench(this, shell = TileShell { _, _ -> "5" })
        val source = "source({ needs: { gpu: { shell: 'gpu' }, cpu: { shell: 'cpu' } } });"
        val code = "tile({ api: 2, sample: { gpu: { load: 1 }, cpu: { load: 2 } }, render: ({ data, inputs }) => " +
            "[text([data.gpu?.load, inputs.gpu.at > 0, data.cpu === undefined, inputs.cpu.stale, 'at' in inputs.cpu].join(' '), 16, 16, 24)] });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", code, source = source))

        val tried = async { held.bench.tryLines(put, 4.minutes)!! }
        for ((line, allowed) in listOf("gpu" to true, "cpu" to false)) {
            held.bench.lines.asked.first { it?.line == line }
            held.bench.lines.answer(put.tile, line, allowed)
            runCurrent()
        }

        assertEquals(setOf("5 true true false false"), tried.await().drawings.map { it.scene.nodes.single().text!!.text }.toSet())
    }

    @Test
    fun theLineOfANamedInputIsTriedBesideTheSampleOfTheOthers() = runTest {
        val held = Workbench(this, shell = TileShell { line, _ -> "5".also { assertEquals("gpu", line) } })
        val source = "source({ needs: { gpu: { shell: 'gpu' }, power: { app: 'battery' } } });"
        val code = "tile({ sample: { gpu: { load: 1 }, power: { level: 3 } }, " +
            "render: ({ data }) => [text(data.gpu.load + '/' + data.power.level, 16, 16, 24)] });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", code, source = source))
        assertEquals(listOf("gpu"), put.unapproved)

        val tried = async { held.bench.tryLines(put, 4.minutes)!! }
        runCurrent()
        held.bench.lines.answer(put.tile, "gpu", allowed = true)
        assertEquals("""{"gpu":{"load":5}}""", assertIs<LineTry.Ran>(tried.await().each.getValue("gpu")).data.toString())
        assertEquals(setOf("5/3"), tried.await().drawings.map { it.scene.nodes.single().text!!.text }.toSet())
    }

    @Test
    fun everyLineIsAskedAboutApartAndOnlyTheAllowedOnesRun() = runTest {
        val ran = mutableListOf<String>()
        val held = Workbench(this, mapOf("cups" to "gpu"), TileShell { line, _ -> "5".also { ran += line } })
        val source = "source({ needs: { gpu: { shell: 'gpu' }, cpu: { shell: 'cpu' }, fan: { shell: 'fan' } } });"
        val code = "tile({ sample: { gpu: { load: 1 }, cpu: { load: 2 }, fan: { load: 3 } }, " +
            "render: ({ data }) => [text([data.gpu, data.cpu, data.fan].map(one => one.load ?? 'failed').join('/'), 16, 16, 24)] });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", code, source = source))
        assertEquals(listOf("cpu", "fan"), put.unapproved)

        val tried = async { held.bench.tryLines(put, 4.minutes)!! }
        for ((line, allowed) in listOf("gpu" to true, "cpu" to false)) {
            assertEquals(line, held.bench.lines.asked.first { it != null }?.line)
            held.bench.lines.answer(put.tile, line, allowed)
            runCurrent()
        }
        val ends = tried.await()

        assertEquals(listOf("gpu"), ran)
        assertIs<LineTry.Ran>(ends.each.getValue("gpu"))
        assertEquals(LineTry.Left, ends.each["cpu"])
        assertEquals(LineTry.Unanswered, ends.each["fan"])
        assertEquals(setOf("5/failed/failed"), ends.drawings.map { it.scene.nodes.single().text!!.text }.toSet())
    }

    @Test
    fun aLineThatFailsInTheShellIsReportedAsBroken() = runTest {
        val approved = mapOf("cups" to "cups-today")
        val held = Workbench(this, approved, TileShell { _, _ -> throw IllegalStateException("exit status 1") })
        val source = "source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = source))

        val tried = async { held.tryLine(put) }
        runCurrent()
        held.bench.lines.answer(put.tile, "cups-today", allowed = true)
        assertEquals(LineTry.Broke("exit status 1"), tried.await())
    }

    @Test
    fun anApprovedLineIsAskedAboutOnceBeforeAnAgentSeesItsOutput() = runTest {
        val held = Workbench(this, mapOf("cups" to "cups-today"), TileShell { _, _ -> "5" })
        val source = "source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = source))

        assertEquals(LineTry.Unanswered, held.tryLine(put))

        val first = async { held.tryLine(put) }
        runCurrent()
        held.bench.lines.answer(put.tile, "cups-today", allowed = true)
        assertIs<LineTry.Ran>(first.await())
        assertIs<LineTry.Ran>(held.tryLine(put))
    }

    @Test
    fun aLineAskedAboutTwiceAnswersBothCalls() = runTest {
        val held = Workbench(this, shell = TileShell { _, _ -> "5" })
        val source = "source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = source))

        val first = async { held.tryLine(put) }
        val second = async { held.tryLine(put) }
        runCurrent()
        held.bench.lines.answer(put.tile, "cups-today", allowed = false)

        assertEquals(LineTry.Left, first.await())
        assertEquals(LineTry.Left, second.await())
    }

    @Test
    fun aLineNobodyAllowedIsReportedAsNeverRun() = runTest {
        var ran = false
        val held = Workbench(
            this,
            shell = TileShell { _, _ ->
                ran = true
                "5"
            },
        )
        val source = "source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });"
        val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = source))

        assertEquals(LineTry.Unanswered, held.tryLine(put))

        val asked = async { held.tryLine(put) }
        runCurrent()
        held.bench.lines.answer(put.tile, "cups-today", allowed = false)
        assertEquals(LineTry.Left, asked.await())
        assertFalse(ran)
    }

    @Test
    fun theFinishedTilesInTheTaskForAChatHaveNoFaults() = runTest {
        val held = Workbench(this)
        val shown = Regex("```js\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(TileGuide.chatText(newApi = false)).map { it.groupValues[1] }.toList()

        assertEquals(3, shown.size)
        for ((at, code) in shown.withIndex()) {
            val put = assertIs<TilePut.Added>(held.bench.put("shown$at", code), code)
            assertEquals(emptyList(), put.findings.filter { it.fault }.map { it.problem.describe() }, code)
        }
    }

    @Test
    fun aWidgetHasNoFaultsInAnyLookColourOrSizeWithTheLongestWordsAllowed() = runTest {
        val held = Workbench(this)
        val looks = listOf("bold" to "cake", "band" to "flight", "soft" to "cat", "soft" to "dog")
        val colours = listOf("red", "orange", "green", "teal", "blue", "indigo", "purple", "pink")
        for ((at, colour) in colours.withIndex()) {
            val (look, sign) = looks[at % looks.size]
            for (value in listOf("0", "88888")) {
                val number = "label: 'Не занимался', value: '$value', unit: 'километров', foot: 'до Нового года'"
                val options = "look: '$look', color: '$colour', icon: '$sign', $number"
                val put = assertIs<TilePut.Added>(held.bench.put("widget$at$value", "tile({ name: 'W', render: t => widget(t, { $options }) });"), options)
                assertEquals(emptyList(), put.findings.filter { it.fault }.map { it.problem.describe() }, options)
            }
        }
    }

    @Test
    fun aWidgetThatShowsAShareOrACountHasNoFaultsFromNothingToTooMuch() = runTest {
        val held = Workbench(this)
        val moved = listOf("grow" to "share", "fill" to "share", "stack" to "count")
        val amounts = listOf("0" to "orange", "0.5" to "yellow", "1" to "blue", "40" to "purple")
        for ((look, by) in moved) {
            for ((amount, colour) in amounts) {
                val words = "label: 'Не занимался', value: '88888', unit: 'километров', foot: 'до Нового года'"
                val options = "look: '$look', $by: $amount, color: '$colour', icon: 'flight', shape: 'burst', $words"
                val code = "tile({ name: 'W', render: t => widget(t, { $options }) });"
                val put = assertIs<TilePut.Added>(held.bench.put("$look$colour", code), options)
                assertEquals(emptyList(), put.findings.filter { it.fault }.map { it.problem.describe() }, options)
            }
        }
    }

    @Test
    fun aNewLookOfATileWithASourceNeverLosesItSilently() = runTest {
        val held = Workbench(this, approved = mapOf("cups" to "cups-today"))
        val source = "source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });"
        val first = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = source, printed = "5"))
        assertEquals("""{"cups":5}""", assertIs<TileResult.Ok<*>>(first.read).value.toString())

        val left = assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS))
        assertTrue("source.js" in left.reason, left.reason)
        assertEquals(emptyList(), assertIs<TilePut.Added>(held.bench.put("cups", DRAWS.replace("#000000", "#ffffff"), source = source)).unapproved)
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, source = ""))

        assertEquals(listOf(source, source, ""), held.account.value!!.tileVersions("cups").map { it.second.program?.source })
    }

    @Test
    fun aNewVersionWithTheUsersWordsInItIsRefusedAndAStoredOneKeepsWorking() = runTest {
        val held = Workbench(this)
        val worded = DRAWS.replace("sample", "request: \"count my cups\", sample")

        val refused = assertIs<TilePut.Refused>(held.bench.put("cups", worded))
        assertTrue("request: the user" in refused.findings.single().problem.describe())

        held.account.value = AccountContent(tiles = mapOf("cups" to TileProgram(code = worded)))
        assertEquals(10, held.bench.drawings("cups").size)
    }

    @Test
    fun aProgramThatHoldsWhatTheUserFilledInIsRefusedWithoutSayingIt() = runTest {
        val held = Workbench(this)
        val filled = mapOf("nick" to FieldValue(text = "anna64"), "tag" to FieldValue(text = "ab"), "token" to FieldValue(key = "s3cr3t"))
        held.account.value = AccountContent(tile_setups = mapOf("cups" to TileSetup(settings = filled)))
        fun titled(title: String) = DRAWS.replace("\"Cups\"", "\"$title\"")

        for ((setting, code) in listOf("nick" to titled("of anna64's"), "tag" to titled("ab"))) {
            val refused = assertIs<TilePut.Refused>(held.bench.put("cups", code), code)
            assertTrue("setting `$setting`" in refused.reason, refused.reason)
        }
        val sent = assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, source = "// s3cr3t\nsource({});"))
        assertTrue("setting `token`" in sent.reason && "s3cr3t" !in sent.reason, sent.reason)
        assertIs<TilePut.Added>(held.bench.put("cups", titled("about"), source = "source({});"))
    }

    @Test
    fun aTileThatNamedItsSourceInsideTheViewIsAskedForItToo() = runTest {
        val held = Workbench(this)
        val old = DRAWS.replace("sample", "source: { shell: \"cups-today\" }, sample")
        held.account.value = AccountContent(tiles = mapOf("cups" to TileProgram(code = old)))

        val left = assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS))
        assertTrue("source.js" in left.reason, left.reason)
        assertIs<TilePut.Added>(held.bench.paste("cups", DRAWS, request = null, source = "source({});"))

        assertEquals(listOf(old, DRAWS), held.account.value!!.tileVersions("cups").map { it.second.program?.code })
        assertEquals("", held.account.value!!.tileVersions("cups").last().second.program?.source)
    }

    @Test
    fun aPutAddsAVersionAndTheWishIsDoneWhenTheAgentAsksForTheNext() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        val put = assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, note = "first"))

        val (number, draft) = held.account.value!!.tileVersions("cups").single()
        assertEquals(1 to 1, put.version to number)
        assertEquals("count my cups", draft.program?.request)
        assertEquals("Cups", draft.program?.name)
        assertEquals(emptyList(), put.findings.filter { it.fault })
        assertEquals(WishStage.IMPROVING, held.stage("cups"))
        assertEquals(emptyList(), held.bench.wishes(ZERO))
        assertEquals(emptyMap(), held.wishes)
    }

    @Test
    fun anActThatGivesAnotherStateInAUsedEngineIsAProblemThatNamesIt() = runTest {
        fun cups(count: Double) = TileResult.Ok(TileTurn(TileState(), TileState(keys = mapOf("cups" to count))))
        var runs = 0
        assertEquals(cups(1.0).value.after, assertIs<TileResult.Ok<TileTurn>>(agreedTurn("cup", { cups(1.0) }, { cups(1.0) })).value.after)

        val drifted = agreedTurn("cup", { cups(1.0) }, { cups((++runs).toDouble()) })

        val problem = assertIs<TileResult.Failed>(drifted).problem
        assertEquals(TileProblem.Unrepeatable("cup"), problem)
        assertTrue("act \"cup\"" in problem.describe(), problem.describe())
    }

    @Test
    fun aProgramThatDrawsNowhereIsRefusedAndTheWishSaysWhy() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        val put = assertIs<TilePut.Refused>(held.bench.put("cups", BROKEN))

        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
        assertTrue("missing" in held.wishes.getValue("cups").problem)
        assertEquals(10, put.findings.single().seen.size)
    }

    @Test
    fun aBrokenProgramGoesBackToTheAgentWithItsProblemAndNotToTheUser() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO)
        assertIs<TilePut.Refused>(held.bench.put("cups", BROKEN))
        assertEquals(WishStage.MAKING, held.stage("cups"))

        val again = held.bench.wishes(ZERO).single()
        assertEquals("count my cups", again.text)
        assertTrue("missing" in again.problem, again.problem)
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS))
        assertEquals(WishStage.IMPROVING, held.stage("cups"))
    }

    @Test
    fun anAgentThatGivesUpThreeTimesIsNotAskedAgain() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        repeat(3) {
            assertEquals("cups", held.bench.wishes(ZERO).single().tile)
            held.bench.put("cups", BROKEN)
        }

        assertEquals(emptyList(), held.bench.wishes(ZERO))
        assertEquals(WishStage.FAILED, held.stage("cups"))
        held.bench.wish("cups", "count my cups")
        assertEquals("cups", held.bench.wishes(ZERO).single().tile)
    }

    @Test
    fun aBetterProgramForTheSameWishTakesThePlaceOfItsVersion() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO)
        held.bench.put("cups", DRAWS)
        val better = DRAWS.replace("#000000", "#ffffff")
        assertEquals(1, assertIs<TilePut.Added>(held.bench.put("cups", better)).version)
        assertEquals(better, held.account.value!!.tileVersions("cups").single().second.program?.code)
        held.bench.put("cups", BROKEN)
        assertEquals(better, held.account.value!!.tileVersions("cups").single().second.program?.code)
        assertEquals(WishStage.IMPROVING, held.stage("cups"))

        held.bench.wishes(ZERO)
        held.bench.wish("cups", "make them red")
        held.bench.wishes(ZERO)
        assertEquals(2, assertIs<TilePut.Added>(held.bench.put("cups", DRAWS)).version)
    }

    @Test
    fun aVersionIsDoneFiveMinutesAfterASilentAgentMadeIt() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO)
        held.bench.put("cups", DRAWS)
        advanceTimeBy(5.minutes + 1.seconds)

        assertEquals(WishStage.MADE, held.stage("cups"))
        assertEquals(2, assertIs<TilePut.Added>(held.bench.put("cups", DRAWS)).version)
    }

    @Test
    fun aProblemOfOneSizeNamesWhereItWasSeen() = runTest {
        val code = "tile({ sample: {}, render: ({ cols }) => cols === 4 ? missing() : ({ plate: \"#000000\", nodes: [] }) });"
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code))

        assertEquals(setOf(TileSize(4, 1), TileSize(4, 2)), put.findings.single { it.fault }.seen.map { it.size }.toSet())
    }

    @Test
    fun aWaitEndsWhenAWishComesAndTakesIt() = runTest {
        val held = Workbench(this)
        val waiting = async { held.bench.wishes(10.minutes) }
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(TileAgentStatus.LISTENING, held.bench.status.value)
        held.bench.wish("cups", "count my cups")

        assertEquals(listOf(TileWishHeld("cups", "count my cups")), waiting.await())
        assertEquals(30.seconds.inWholeMilliseconds, currentTime)
        assertEquals(emptyList(), held.bench.wishes(ZERO))
    }

    @Test
    fun aWaitWithNoWishEndsInTime() = runTest {
        assertEquals(emptyList(), Workbench(this).bench.wishes(10.minutes))
        assertEquals(10.minutes.inWholeMilliseconds, currentTime)
    }

    @Test
    fun aWishTakenByAClientThatLeftIsGivenAgain() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO)

        assertEquals(listOf("cups"), held.bench.wishes(15.minutes).map { it.tile })
        assertEquals(10.minutes.inWholeMilliseconds, currentTime)
    }

    @Test
    fun aWishMadeWhileTheAgentWorkedOutlivesThePut() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO)
        val put = async { held.bench.put("cups", DRAWS) }
        runCurrent()
        held.bench.wish("cups", "make them red")
        put.await()

        assertEquals("make them red", held.wishes.getValue("cups").text)
        assertNull(held.wishes.getValue("cups").taken_at)
    }

    @Test
    fun aTakenBackRequestIsNotStoredWhenTheAgentPutsIt() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        held.bench.stop("cups")

        assertTrue(assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, session = "agent")).takenBack)
        assertTrue(assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, session = "agent")).takenBack)
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
    }

    @Test
    fun aRequestTakenBackWhileTheProgramWasCheckedIsNotStored() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        val put = async(start = CoroutineStart.UNDISPATCHED) { held.bench.put("cups", DRAWS, session = "agent") }
        held.bench.stop("cups")

        assertTrue(assertIs<TilePut.Refused>(put.await()).takenBack)
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
    }

    @Test
    fun theOldProgramDoesNotAnswerTheRequestThatReplacedTheTakenBackOne() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        held.bench.stop("cups")
        advanceTimeBy(1.seconds)
        held.bench.wish("cups", "show my sleep")

        assertTrue(assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, session = "agent")).takenBack)
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
        assertNull(held.wishes.getValue("cups").taken_at)
        assertEquals(listOf("show my sleep"), held.bench.wishes(ZERO, "agent").map { it.text })
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, session = "agent"))
    }

    @Test
    fun theAgentHearsOnceThatItsRequestWasTakenBack() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        assertEquals(emptyList(), held.bench.takenBack("agent"))
        held.bench.stop("cups")

        assertEquals(emptyList(), held.bench.takenBack("another"))
        assertEquals(listOf("cups"), held.bench.takenBack("agent"))
        assertEquals(emptyList(), held.bench.takenBack("agent"))
        assertTrue(assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, session = "agent")).takenBack)
    }

    @Test
    fun aFinishedRequestIsNotTakenForATakenBackOne() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS, session = "agent"))
        advanceTimeBy(6.minutes)
        held.bench.wish("sleep", "show my sleep")

        assertNull(held.wishes["cups"])
        assertIs<TilePut.Added>(held.bench.put("cups", DRAWS.replace("#000000", "#ffffff"), session = "agent"))
        assertEquals(listOf("sleep"), held.bench.wishes(ZERO, "agent").map { it.tile })
        assertEquals(emptyList(), held.bench.takenBack("agent"))
    }

    @Test
    fun aRequestGivenBackByAnAgentThatLostItsConnectionIsStillKnownAsTakenBack() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "agent")
        held.bench.left("agent")
        held.bench.stop("cups")

        assertTrue(assertIs<TilePut.Refused>(held.bench.put("cups", DRAWS, session = "agent")).takenBack)
    }

    @Test
    fun theAgentIsAwayTwoMinutesAfterItsLastCall() = runTest {
        val held = Workbench(this)
        held.bench.called("agent")
        runCurrent()
        assertEquals(TileAgentStatus.WORKING, held.bench.status.value)
        advanceTimeBy(3.minutes)

        assertEquals(TileAgentStatus.AWAY, held.bench.status.value)
    }

    @Test
    fun anAgentWhoseWaitBroughtNothingIsReadyForHalfAMinuteAndThenAway() = runTest {
        val held = Workbench(this)
        held.bench.wishes(1.minutes)
        runCurrent()
        assertEquals(TileAgentStatus.LISTENING, held.bench.status.value)
        advanceTimeBy(31.seconds)

        assertEquals(TileAgentStatus.AWAY, held.bench.status.value)
    }

    @Test
    fun anAgentClosedWhileItWaitedIsAwayAtOnce() = runTest {
        val held = Workbench(this)
        val waiting = async { held.bench.wishes(10.minutes, "first") }
        advanceTimeBy(30.seconds)
        waiting.cancel()
        runCurrent()

        assertEquals(TileAgentStatus.AWAY, held.bench.status.value)
    }

    @Test
    fun anAgentThatLeftGivesBackOnlyTheWishesItTook() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wishes(ZERO, "first")
        held.bench.wish("sleep", "show my sleep")
        held.bench.wishes(ZERO, "second")
        held.bench.left("first")
        runCurrent()

        assertNull(held.wishes.getValue("cups").taken_at)
        assertTrue(held.wishes.getValue("sleep").taken_at != null)
        assertEquals(TileAgentStatus.WORKING, held.bench.status.value)
        held.bench.left("second")
        runCurrent()
        assertEquals(TileAgentStatus.AWAY, held.bench.status.value)
    }

    @Test
    fun aRunTakesOneWishAndNoOtherSessionGetsIt() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wish("sleep", "show my sleep")

        val taken = held.bench.take("cups", "run")!!

        assertEquals("count my cups", held.bench.asked(taken)?.text)
        assertNull(held.bench.take("cups", "another run"))
        assertNull(held.bench.take("nothing", "run"))
        assertEquals(listOf("sleep"), held.bench.wishes(ZERO, "terminal").map { it.tile })
        assertEquals("count my cups", held.bench.asked(taken)?.text)
    }

    @Test
    fun aRunThatEndsWithAVersionIsDoneAndOneWithoutGivesTheWishBack() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        held.bench.wish("sleep", "show my sleep")
        assertIs<TilePut.Added>(held.bench.put(held.bench.take("cups", "first")!!, DRAWS))
        assertIs<TilePut.Refused>(held.bench.put(held.bench.take("sleep", "second")!!, BROKEN))

        held.bench.left("first")
        held.bench.left("second")

        assertEquals(setOf("sleep"), held.wishes.keys)
        assertEquals(WishStage.WAITING, held.stage("sleep"))
        assertTrue(held.wishes.getValue("sleep").problem.isNotEmpty())
        assertEquals("count my cups", held.account.value!!.tileVersions("cups").single().second.program?.request)
    }

    @Test
    fun aProgramThatComesAfterTheRunEndedIsNotStored() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        val taken = held.bench.take("cups", "run")!!
        held.bench.left("run")

        assertIs<TilePut.Refused>(held.bench.put(taken, DRAWS))
        val again = held.bench.take("cups", "next run")!!
        assertIs<TilePut.Refused>(held.bench.put(taken, DRAWS))
        assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
        assertIs<TilePut.Added>(held.bench.put(again, DRAWS))
    }

    @Test
    fun aWishStoppedOrAskedAnewWhileTheProgramIsCheckedStoresNothing() = runTest {
        val held = Workbench(this)
        for (change in listOf<suspend () -> Unit>({ held.bench.stop("cups") }, { held.bench.wish("cups", "count my teas") })) {
            held.bench.wish("cups", "count my cups")
            advanceTimeBy(1.seconds)
            val taken = held.bench.take("cups", "run")!!
            val put = async(start = CoroutineStart.UNDISPATCHED) { held.bench.put(taken, DRAWS) }
            change()

            assertIs<TilePut.Refused>(put.await())
            assertNull(held.bench.asked(taken))
            assertEquals(emptyList(), held.account.value!!.tileVersions("cups"))
            held.bench.left("run")
            held.bench.stop("cups")
        }
    }

    @Test
    fun aRunKeepsOneVersionHoweverLongItImprovesIt() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        val taken = held.bench.take("cups", "run")!!
        held.bench.put(taken, DRAWS)
        advanceTimeBy(6.minutes)

        assertIs<TilePut.Added>(held.bench.put(taken, DRAWS.replace("Cups", "Teas")))

        assertEquals(listOf(1), held.account.value!!.tileVersions("cups").map { it.first })
    }

    @Test
    fun aRunKeepsItsWishHoweverLateItsNextVersionComes() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        val taken = held.bench.take("cups", "run")!!
        held.bench.put(taken, DRAWS)
        advanceTimeBy(6.minutes)

        held.bench.put(taken, DRAWS.replace("Cups", "Teas"))
        assertEquals("count my cups", held.bench.asked(taken)?.text)
        advanceTimeBy(6.minutes)
        held.bench.wish("sleep", "show my sleep")
        assertEquals("count my cups", held.bench.asked(taken)?.text)

        held.bench.left("run")
        assertEquals(setOf("sleep"), held.wishes.keys)
    }

    @Test
    fun aWishTheAgentsGaveUpOnIsTakenByATap() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        repeat(3) {
            held.bench.wishes(ZERO, "terminal")
            held.bench.put("cups", BROKEN, session = "terminal")
        }
        held.bench.wishes(ZERO, "terminal")
        assertEquals(WishStage.FAILED, held.stage("cups"))

        held.bench.take("cups", "run")!!
        held.bench.left("run")

        assertEquals(WishStage.WAITING, held.stage("cups"))
    }

    @Test
    fun unlinkForgetsTheAgentOfThisComputerOnly() = runTest {
        val held = Workbench(this)
        held.bench.called("agent")
        held.bench.unlink()
        assertNull(held.account.value!!.tile_agent)

        val other = TileAgentLink(client = "agent", device = "laptop".encodeUtf8())
        held.account.update { it!!.copy(tile_agent = other) }
        held.bench.unlink()
        assertEquals(other, held.account.value!!.tile_agent)
    }

    @Test
    fun theAgentLinkIsWrittenAtMostOnceAnHour() = runTest {
        val held = Workbench(this)
        held.bench.called("agent")
        val first = held.account.value!!.tile_agent
        advanceTimeBy(30.minutes)
        held.bench.called()
        assertEquals(first, held.account.value!!.tile_agent)
        advanceTimeBy(31.minutes)
        held.bench.called()

        assertEquals("agent", held.account.value!!.tile_agent?.client)
        assertTrue(held.account.value!!.tile_agent!!.seen_at!! > first!!.seen_at)
    }
}
