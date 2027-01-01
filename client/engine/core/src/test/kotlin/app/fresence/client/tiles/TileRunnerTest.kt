package app.fresence.client.tiles

import app.fresence.model.SceneBound
import fresence.content.v1.Scene
import fresence.content.v1.Tap
import fresence.content.v1.TileState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)

private fun tile(render: String) = "tile({ name: 'T', render(input) {\n$render\n} });"

// Only a test of the time limit runs under it: a loaded machine must not turn another verdict into a timeout.
private suspend fun draw(code: String, id: String = "a", input: TileInput = TileInput(2, 1, NOW), runBudget: Duration = 10.seconds) =
    TileRunner(id, code, runBudget = runBudget).render(input)

private suspend fun problem(code: String, runBudget: Duration = 10.seconds): TileProblem =
    assertIs<TileResult.Failed>(draw(code, runBudget = runBudget)).problem

private suspend fun scene(code: String, id: String = "a"): Scene = assertIs<TileResult.Ok<Scene>>(draw(code, id)).value

private suspend fun words(expression: String): String = scene(tile("return { nodes: [text(String($expression), 0, 0, 12)] };")).nodes.single().text!!.text

class TileRunnerTest {
    private suspend fun alpha(expression: String) = scene(tile("return { nodes: [text('a', 0, 0, 12, { alpha: $expression })] };")).nodes.single().alpha

    private fun track(playing: Boolean, position: Int, length: Int = 200_000) =
        "progress({ playing: $playing, length: $length, position: $position, positionAt: $NOW })"

    @Test
    fun aPlayingTrackRunsToItsEndAndAPausedOneStands() = runTest {
        assertEquals(alpha("between(0.25, 1, $NOW, ${NOW + 150_000})"), alpha(track(playing = true, position = 50_000)))
        assertEquals(alpha("0.25"), alpha(track(playing = false, position = 50_000)))
        assertEquals(alpha("1"), alpha(track(playing = true, position = 210_000)))
        assertEquals(alpha("0"), alpha(track(playing = true, position = 5_000, length = 0)))
        assertEquals(alpha("0"), alpha("progress(undefined)"))
    }

    @Test
    fun aGameSessionCountsItsTimeAndNothingIsSaidWithNoGame() = runTest {
        assertEquals("[{since:${NOW - 60_000}:hm}]", words("'[' + elapsed({ playing: true, name: 'Go', since: ${NOW - 60_000} }) + ']'"))
        assertEquals("[]", words("'[' + elapsed({ playing: false }) + ']'"))
        assertEquals("[]", words("'[' + elapsed(undefined) + ']'"))
    }

    @Test
    fun theProgramsOfTheNewApiInTheGuideDrawAtEverySizeAndState() = runTest {
        val blocks = Regex("```js\n// tile.js\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(TileGuide.text(newApi = false)).map { it.groupValues[1] }
        val programs = blocks.filter { "api: 2" in it }.toList()
        assertEquals(2, programs.size)
        for ((index, program) in programs.withIndex()) {
            val (code, source) = program.split("// source.js\n").let { it.first() to it.getOrElse(1) { "" } }
            val runner = TileRunner("guide$index", code, source, newApi = true)
            assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW), code)
            val states = assertIs<TileResult.Ok<Map<String, JsonObject>>>(runner.states(NOW), code).value
            for (data in listOf(null) + states.values) {
                for ((cols, rows) in listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)) {
                    assertIs<TileResult.Ok<*>>(runner.render(TileInput(cols, rows, NOW, data = data)), "$index $cols x $rows")
                }
            }
        }
    }

    @Test
    fun theShareOfAnOutlineTakesTheProgressOfAPlayingTrack() = runTest {
        val node = scene(tile("return { nodes: [outline('circle', 36, 36, 56, 6, 'primary', ${track(playing = true, position = 50_000)})] };")).nodes.single()
        assertEquals(NOW + 150_000, node.shape!!.trim.last().span?.end_ms)
    }

    @Test
    fun everyStudioTileDrawsAtEverySizeAndState() = runTest {
        val files = listOf("ci", "coffee", "commits", "focus", "gpu", "price", "review", "server", "trip", "water")
        for (name in files) {
            val own = javaClass.getResource("/tiles/$name.source.js")?.readText().orEmpty()
            val source = if (name in TileGuide.examples) TileGuide.exampleSource(name, newApi = false) else own
            val code = TileGuide.example(name, newApi = false) ?: checkNotNull(javaClass.getResource("/tiles/$name.js")).readText()
            val runner = TileRunner(name, code, source)
            val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW), name).value
            assertEquals(source.isNotEmpty(), declared.shell != null || declared.url != null, name)
            val states = assertIs<TileResult.Ok<Map<String, JsonObject>>>(runner.states(NOW), name).value
            for ((state, data) in states + ("sample" to null)) {
                for ((cols, rows) in sizes) {
                    for (living in listOf(false, true)) {
                        val result = runner.render(TileInput(cols, rows, NOW, data, living = living))
                        val drawn = assertIs<TileResult.Ok<Scene>>(result, "$name $state ${cols}x$rows living=$living").value
                        assertTrue(drawn.nodes.isNotEmpty(), "$name $state")
                    }
                }
            }
        }
    }

    @Test
    fun momentsAreTheProgramsTimesAfterNowInOrder() = runTest {
        val code = "tile({ api: 2, name: 'T', moments: t => [t.now + 7200000.4, t.now, t.nextDay, t.now - 1], render: () => [] });"
        val nextDay = NOW + 3_600_000

        val moments = TileRunner("a", code, newApi = true).moments(TileInput(2, 1, NOW, nextDay = nextDay))

        assertEquals(TileResult.Ok(listOf(nextDay, NOW + 7_200_000)), moments)
    }

    @Test
    fun aNewProgramSeesTheYearAndTheNextDayOfTheOwner() = runTest {
        val code = "tile({ api: 2, name: 'T', render: t => [text(t.time.year + ' ' + t.nextDay, 0, 0, 12)] });"
        val runner = TileRunner("a", code, newApi = true)
        suspend fun said(input: TileInput) = assertIs<TileResult.Ok<Scene>>(runner.render(input)).value.nodes.single().text!!.text

        assertEquals("2025 7", said(TileInput(2, 1, NOW, nextDay = 7)))
        // NOW is 2025-12-22T10:40Z, and the owner is three hours ahead.
        assertEquals("2025 1766437200000", said(TileInput(2, 1, NOW, zoneMinutes = 180)))
    }

    @Test
    fun anOldProgramHasNoMomentsYearOrNextDay() = runTest {
        val code = "tile({ name: 'T', moments: t => [t.now + 1], render: t => [text(typeof t.time.year + typeof t.nextDay, 0, 0, 12)] });"
        val runner = TileRunner("a", code)

        assertEquals(TileResult.Ok(emptyList()), runner.moments(TileInput(2, 1, NOW, nextDay = 7)))
        assertEquals("undefinedundefined", words("typeof input.time.year + typeof input.nextDay"))
        assertIs<TileResult.Ok<Scene>>(runner.render(TileInput(2, 1, NOW, nextDay = 7)))
    }

    @Test
    fun theSizeAndTheDataReachTheProgram() = runTest {
        val code = tile("return { plate: 'primary', nodes: [text(input.data.load + '/' + input.cols, input.w, input.h, 12)] };")
        val input = TileInput(4, 2, NOW, data = kotlinx.serialization.json.JsonObject(mapOf("load" to JsonPrimitive(7))))
        val drawn = assertIs<TileResult.Ok<Scene>>(draw(code, input = input)).value
        val node = drawn.nodes.single()
        assertEquals("primary" to "7/4", drawn.plate to node.text!!.text)
        assertEquals(312f to 152f, drawn.width to drawn.height)
        assertEquals(312f to 152f, node.x!!.value_ to node.y!!.value_)
    }

    @Test
    fun everyNodeHasAStableId() = runTest {
        val drawn = scene(tile("return { nodes: [group(0, 0, [text('a', 0, 0, 12)]), shape('circle', 0, 0, 4, { id: 'dot' })] };"))
        val (group, dot) = drawn.nodes
        assertEquals(listOf("/0:group", "/0:group/0:text", "dot"), listOf(group.id, group.group!!.children.single().id, dot.id))
    }

    @Test
    fun theDataMovesTheFormOfAWidgetAndNotOnlyItsNumber() = runTest {
        suspend fun drawn(options: String) = assertIs<TileResult.Ok<Scene>>(
            draw(tile("return widget(input, { value: 1, icon: 'flight', $options });"), input = TileInput(4, 2, NOW)),
        ).value.nodes
        suspend fun grown(share: Double) = drawn("look: 'grow', share: $share").single { it.id == "mark" }.scale!!.value_!!
        suspend fun filledFrom(share: Double) = drawn("look: 'fill', share: $share").single { it.id == "level" }.liquid!!.level!!.value_!!
        suspend fun copies(count: Int) = drawn("look: 'stack', count: $count").count { it.id.startsWith("copy") }

        assertTrue(grown(0.1) < grown(0.9))
        assertTrue(filledFrom(0.1) > filledFrom(0.9))
        assertEquals(listOf(0, 0, 2), listOf(copies(0), copies(1), copies(3)))
    }

    @Test
    fun aGroupTakesOneNodeAsWellAsAList() = runTest {
        val group = scene(tile("return { nodes: [group(0, 0, text('a', 0, 0, 12))] };")).nodes.single()
        assertEquals("a", group.group!!.children.single().text!!.text)
    }

    @Test
    fun aProgramMayNameItsOwnHelpersAsTheLibraryDoes() = runTest {
        val own = "const plural = (n) => n + ' cups';\n"
        assertEquals("2 cups", scene(own + tile("return { nodes: [text(plural(2), 0, 0, 12)] };")).nodes.single().text!!.text)
    }

    @Test
    fun aSyntaxErrorNamesItsLine() = runTest {
        assertEquals(2, assertIs<TileProblem.Syntax>(problem("const a = 1;\nconst = 2;")).line)
    }

    @Test
    fun aThrownErrorNamesItsLineAndText() = runTest {
        val thrown = assertIs<TileProblem.Thrown>(problem(tile("throw new Error('no load');")))
        assertEquals(2, thrown.line)
        assertTrue("no load" in thrown.message, thrown.message)
    }

    @Test
    fun anEndlessLoopIsATimeout() = runTest {
        assertEquals(TileProblem.Timeout, problem(tile("for (;;) {}"), RunTimeout))
        assertEquals(TileProblem.Timeout, problem("for (;;) {}", RunTimeout))
    }

    @Test
    fun aProgramThatEatsMemoryIsStopped() = runTest {
        // Which limit a slow filler meets first depends on the machine.
        val stopped = problem(tile("const all = []; for (;;) all.push(new Array(100000).fill(1.5));"))
        assertTrue(stopped in setOf(TileProblem.Memory, TileProblem.Timeout), stopped.toString())
    }

    @Test
    fun endlessRecursionStopsTheEngine() = runTest {
        assertIs<TileProblem.Crashed>(problem(tile("const f = () => f(); f();")))
    }

    @Test
    fun aSceneOverABoundIsAProblem() = runTest {
        val nodes = tile("return { nodes: range(500, i => shape('circle', i, 0, 4)) };")
        assertEquals(TileProblem.OverBound(SceneBound.NODES), problem(nodes))
        val huge = tile("return { nodes: [text('x'.repeat(1000000), 0, 0, 12)] };")
        assertEquals(TileProblem.OverBound(null), problem(huge))
    }

    @Test
    fun randomIsSeededByTheTileId() = runTest {
        val code = "const at = Math.random();\n" + tile("return { nodes: [shape('circle', at * 100, Math.random() * 100, 4)] };")
        assertEquals(scene(code, "one"), scene(code, "one"))
        assertNotEquals(scene(code, "one"), scene(code, "two"))
    }

    @Test
    fun theOnlyClockIsTheOneGiven() = runTest {
        assertEquals("$NOW $NOW $NOW", words("Date.now() + ' ' + new Date().getTime() + ' ' + new (new Date(0).constructor)().getTime()"))
        assertEquals("0 true", words("new Date(0).getTime() + ' ' + (new Date() instanceof Date)"))
        assertEquals("undefined", words("typeof performance"))
    }

    @Test
    fun thereIsNoFileNetworkOrModuleAccess() = runTest {
        assertEquals("undefined,undefined,undefined,undefined,undefined", words("[typeof require, typeof fetch, typeof std, typeof os, typeof XMLHttpRequest]"))
        assertIs<TileProblem>(problem("import * as os from 'os';"))
    }

    @Test
    fun blendOfTwoColoursIsAColourLikeMix() = runTest {
        assertEquals("true", words("[blend('primary', 'error', 0.5) === mix('primary', 'error', 0.5)]"))
    }

    @Test
    fun aDateIsCountedInWholeDaysAndComesBackEveryYear() = runTest {
        assertEquals("0,9,364,-22", words("[daysTo(22, 12), daysTo(31, 12), daysTo(21, 12), daysTo(30, 11, 2025)]"))
    }

    private fun program(view: String = "", source: String = "") =
        TileRunner("a", "tile({ $view${if (view.isEmpty()) "" else ", "}render: () => [] })", if (source.isEmpty()) "" else "source({ $source });")

    private suspend fun described(view: String = "", source: String = ""): TileResult<TileDeclaration> = program(view, source).describe(NOW)

    private suspend fun declared(view: String, source: String = ""): TileDeclaration = assertIs<TileResult.Ok<TileDeclaration>>(described(view, source)).value

    @Test
    fun aProgramTellsWhatItNeeds() = runTest {
        val shell = declared("name: 'GPU'", "every: '90s', shell: 'gpu', app: ['cpu', 'media']")
        assertEquals(listOf("GPU", 90L, "gpu", null, listOf("cpu", "media"), false), with(shell) { listOf(name, every, this.shell, url, app, flat) })

        val counter = declared("state: { n: 0 }, reset: 'day', on: { cheer: { label: 'Cheer', friends: true } }", "app: 'steps'")
        assertEquals(listOf(null, listOf("steps"), true, true, true), with(counter) { listOf(every, app, flat, stateful, daily) })
        assertEquals("Cheer" to true, counter.acts.getValue("cheer").let { it.label to it.friends })
    }

    @Test
    fun aSourceNobodyShouldAskIsAProblem() = runTest {
        val bad = listOf(
            "every: 'often'",
            "url: 'http://a.example'",
            "app: ['steps', 'heartbeat']",
            "url: 'file:///etc/passwd'",
            "shell: 'a', url: 'https://a.example'",
        )
        for (source in bad) assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(described(source = source), source).problem)
        assertIs<TileResult.Failed>(described("every: 'often'"))
        assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(TileRunner("a", "const a = 1;").describe(NOW)).problem)
    }

    @Test
    fun aKeyInTheWrongTextIsRefusedWithWhereItBelongs() = runTest {
        val view = "tile({ render: () => [] });"
        val part = "source({ shell: 'a' });"
        val refused = mapOf(
            program("source: { shell: 'a' }") to "source: belongs in source.js",
            program("read: printed => ({})") to "read: belongs in source.js",
            TileRunner("a", "$part\n$view") to "source(): belongs in source.js",
            program(source = "render: () => []") to "render: belongs in tile.js",
            program(source = "on: {}") to "on: belongs in tile.js",
            program(source = "knobs: {}") to "knobs: belongs in tile.js",
            program(source = "request: 'x'") to "source: no \"request\"",
            TileRunner("a", view, "$view\n$part") to "tile(): belongs in tile.js",
            TileRunner("a", view, "const a = 1;") to "source.js has no source",
            program("every: '1m'", "shell: 'a'") to "every: with a source.js the pace goes there",
        )

        for ((program, line) in refused) {
            val problem = assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(program.describe(NOW), line).problem)
            assertTrue(line in problem.message, "$line: ${problem.message}")
        }
    }

    @Test
    fun aFaultOfTheSourcePartNamesItsFileAndLine() = runTest {
        val broken = TileRunner("a", "tile({ render: () => [] });", "const a = 1;\nconst = 2;").describe(NOW)

        val problem = assertIs<TileProblem.Syntax>(assertIs<TileResult.Failed>(broken).problem)
        assertEquals("source.js" to 2, problem.file to problem.line)
    }

    @Test
    fun theViewAndTheSourcePartSeeNothingOfEachOther() = runTest {
        val view = """
            const WORD = 'view';
            globalThis.mark = 'view';
            tile({ sample: { load: 1 }, render: () => [text([typeof ADDRESS, typeof globalThis.leak, String(__src)].join(), 0, 0, 12)] });
        """.trimIndent()
        val part = """
            const ADDRESS = 'https://a.example';
            globalThis.leak = ADDRESS;
            source({ url: ADDRESS, read: () => ({ load: [typeof WORD, typeof globalThis.mark, String(__def)].join() }) });
        """.trimIndent()
        val runner = TileRunner("a", view, part)

        val drawn = assertIs<TileResult.Ok<Scene>>(runner.render(TileInput(2, 1, NOW))).value
        val read = assertIs<TileResult.Ok<JsonObject>>(runner.read("1", listOf("load"), NOW)).value

        assertEquals("undefined,undefined,null", drawn.nodes.single().text!!.text)
        assertEquals("""{"load":"undefined,undefined,null"}""", read.toString())
    }

    private suspend fun read(printed: String, sample: String = "{ load: 1, temp: 2 }", source: String = ""): String {
        val runner = program("sample: $sample", source)
        val keys = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW)).value.keys
        return when (val read = runner.read(printed, keys, NOW)) {
            is TileResult.Ok -> read.value.toString()
            is TileResult.Failed -> assertIs<TileProblem.Thrown>(read.problem).message
        }
    }

    @Test
    fun theOutputOfASourceIsReadInTheFormItComes() = runTest {
        assertEquals("""{"load":34,"temp":48}""", read("34, 48\n"))
        assertEquals("""{"load":34,"name":"RTX 4070","on":true}""", read("load=34\nname = RTX 4070\non=true\n"))
        assertEquals("""{"load":34,"more":[1]}""", read("""{"load":34,"more":[1]}"""))
        assertEquals("""{"load":"idle now"}""", read("idle now", "{ load: 'x' }"))
        assertEquals("""{"last":3}""", read("""{"prices":[[0,1],[1,3]]}""", source = "read: r => ({ last: r.prices.at(-1)[1] })"))
        for (useless in listOf(" \n", "no such device")) assertTrue("the source printed" in read(useless), useless)
    }

    private fun mixed(source: String) =
        TileRunner("a", "tile({ sample: { gpu: { load: 1, temp: 2 }, power: { level: 3 } }, render: () => [] });", "source({ $source });")

    @Test
    fun namedInputsAreDeclaredEachWithItsPace() = runTest {
        val needs = "gpu: { shell: 'gpu', every: '30s' }, rate: { url: 'https://a.example' }, " +
            "power: { app: 'battery', label: 'Power' }, walk: { app: 'steps', optional: true }"
        val runner = mixed("needs: { $needs }")
        val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW)).value

        assertEquals(
            mapOf(
                "gpu" to TileNeed(shell = "gpu", every = 30),
                "rate" to TileNeed(url = "https://a.example"),
                "power" to TileNeed(app = "battery", label = "Power"),
                "walk" to TileNeed(app = "steps", optional = true),
            ),
            declared.needs,
        )
        assertEquals(listOf("gpu"), declared.lines)
        assertEquals(listOf("battery"), declared.app)
        assertEquals(setOf("battery", "steps"), declared.readings)
        val read = assertIs<TileResult.Ok<JsonObject>>(runner.readPrinted("34, 48", declared, NOW)).value
        assertEquals("""{"gpu":{"load":34,"temp":48}}""", read.toString())
    }

    @Test
    fun aWrongInputIsRefusedByItsName() = runTest {
        val wrong = mapOf(
            "needs: { a: { shell: 'x', url: 'https://a.example' } }" to "needs.a: takes exactly one",
            "needs: { a: { shell: ['x'] } }" to "needs.a: takes exactly one",
            "needs: { a: { shell: 'x', of: 'all' } }" to "needs.a.of: only \"this\" or \"any\"",
            "needs: { a: { url: 'https://a.example', of: 'any' } }" to "needs.a.of: only \"this\" or \"any\"",
            "needs: { a: { url: 'http://a.example' } }" to "needs.a.url: only https://",
            "needs: { a: { app: 'battery', from: 'phone' } }" to "needs.a.from: only \"many\"",
            "needs: { a: { shell: 'x', from: 'many' } }" to "needs.a.from: only \"many\"",
            "needs: { a: { app: 'weather', from: 'many' } }" to "needs.a.from: weather is the same",
            "needs: { a: { app: 'battery', accessories: true } }" to "needs.a.accessories",
            "needs: { a: { shell: 'x', optional: true } }" to "needs.a.optional",
            "needs: { a: { app: 'tides' } }" to "no tides",
            "needs: { a: { app: 'battery' } }, every: '1m'" to "needs stands alone",
            "needs: {}" to "needs: takes 1 to 8",
        )
        for ((source, said) in wrong) {
            val failed = assertIs<TileResult.Failed>(mixed(source).describe(NOW), source)
            assertTrue(said in assertIs<TileProblem.Thrown>(failed.problem).message, "$source: ${failed.problem}")
        }
    }

    @Test
    fun aMissingValueIsNotFilledFromTheSample() = runTest {
        val code = "tile({ sample: { load: 9, name: 'x' }, render: ({ data }) => [text(data.load + '/' + data.name, 0, 0, 12)] });"
        val shown = listOf(null, JsonObject(mapOf("load" to JsonPrimitive(7)))).map { data ->
            assertIs<TileResult.Ok<Scene>>(draw(code, input = TileInput(2, 1, NOW, data))).value.nodes.single().text!!.text
        }
        assertEquals(listOf("9/x", "7/undefined"), shown)
    }

    @Test
    fun aTapAndABackReachTheSceneAsTheProgramSaysThem() = runTest {
        fun acting(render: String) = "tile({ on: { cup: { run: () => ({}) }, wave: { friends: true, run: () => ({}) } }, render() { $render } });"

        val tapped =
            scene(
                acting("return { tap: 'cup', nodes: [shape('circle', 0, 0, 48, { tap: ['wave', 'hi'] }), shape('circle', 60, 0, 48, { tap: ['cup', 2] })] };"),
            )
        val turned = scene(acting("return { plate: 'primary', nodes: [], back: { nodes: [group(0, 0, [shape('circle', 0, 0, 48, { tap: 'cup' })])] } };"))

        assertEquals(Tap(act = "cup"), tapped.tap)
        assertEquals(listOf(Tap(act = "wave", text = "hi", friends = true), Tap(act = "cup", number = 2.0)), tapped.nodes.map { it.tap })
        assertEquals("primary", turned.back?.plate)
        assertEquals(Tap(act = "cup"), turned.back!!.nodes.single().group!!.children.single().tap)
        assertTrue("\"gone\"" in assertIs<TileProblem.Thrown>(problem(acting("return { tap: 'gone', nodes: [] };"))).message)
        assertTrue("not both" in assertIs<TileProblem.Thrown>(problem(acting("return { tap: 'cup', nodes: [], back: { nodes: [] } };"))).message)
        assertEquals(TileProblem.OverBound(SceneBound.TAP), problem(acting("return { tap: ['cup', 'x'.repeat(65)], nodes: [] };")))
    }

    @Test
    fun theCountersAmongTheExamplesCountATap() = runTest {
        val counted = listOf("coffee", "water").associateWith { name ->
            val runner = TileRunner(name, checkNotNull(TileGuide.example(name, newApi = false)))
            suspend fun drawn(state: TileState) = assertIs<TileResult.Ok<Scene>>(runner.render(TileInput(4, 1, NOW, remembered = state))).value
            val tap = checkNotNull(drawn(TileState()).tap) { "$name does not take a tap" }
            val turn = assertIs<TileResult.Ok<TileTurn>>(runner.act(TileState(), TileAct(tap.act, NOW))).value
            drawn(TileState()).nodes.toString() to drawn(turn.after).nodes.toString()
        }

        assertTrue(counted.values.none { (before, after) -> before == after }, "a tap changed nothing")
    }

    @Test
    fun theCountdownAmongTheExamplesMovesWithTheDate() = runTest {
        val runner = TileRunner("trip", checkNotNull(TileGuide.example("trip", newApi = false)))
        val shown = listOf(NOW, NOW + 86_400_000L).map { now ->
            assertIs<TileResult.Ok<Scene>>(runner.render(TileInput(2, 1, now))).value.nodes.toString()
        }

        assertEquals(2, shown.toSet().size)
    }

    @Test
    fun aSourceTheAppDoesNotKnowIsRefusedByName() = runTest {
        val refused = assertIs<TileResult.Failed>(described(source = "tap: { cups: 1 }")).problem

        assertTrue("\"tap\"" in assertIs<TileProblem.Thrown>(refused).message)
    }

    private val counter = """
        tile({ sample: { cups: 9 }, state: { cups: 0, last: "" }, reset: "day",
          on: {
            cup: { label: "+1", run: (state, event) => ({ cups: state.cups + 1, last: event.who }) },
            pick: { label: "Pick", run: (state, event) => ({ cups: event.value }) },
            typo: { label: "Typo", run: () => ({ cupz: 1 }) },
            endless: { label: "Endless", run: () => { for (;;) {} } },
            hoard: { label: "Hoard", run: () => ({ last: "a".repeat(3000) }) },
          },
          render: ({ data }) => ({ nodes: [text(data.cups + "/" + data.last, 0, 0, 12)] }) });
    """.trimIndent()

    private suspend fun tapped(state: TileState, act: TileAct) = assertIs<TileResult.Ok<TileTurn>>(TileRunner("a", counter).act(state, act)).value.after

    private suspend fun refused(name: String) = assertIs<TileResult.Failed>(TileRunner("a", counter).act(TileState(), TileAct(name, NOW))).problem

    private suspend fun shown(state: TileState?, now: Long = NOW, zoneMinutes: Int = 0, code: String = counter): String = assertIs<TileResult.Ok<Scene>>(
        draw(code, input = TileInput(2, 1, now, remembered = state, zoneMinutes = zoneMinutes)),
    ).value.nodes.single().text!!.text

    @Test
    fun anActChangesWhatTheTileRemembersAndShows() = runTest {
        val once = tapped(TileState(), TileAct("cup", NOW))
        val twice = tapped(once, TileAct("cup", NOW + 1, who = "Bob"))
        val picked = tapped(twice, TileAct("pick", NOW + 2, value = JsonPrimitive(5)))

        assertEquals(listOf("9/undefined", "0/", "1/", "2/Bob", "5/Bob"), listOf(null, TileState(), once, twice, picked).map { shown(it) })
    }

    @Test
    fun aDailyTileStartsAgainAtTheOwnersMidnight() = runTest {
        val midnight = 1_766_448_000_000L
        val evening = tapped(TileState(), TileAct("cup", midnight - 3_600_000))

        assertEquals(listOf("1/", "0/"), listOf(midnight - 1, midnight).map { shown(evening, it) })
        assertEquals(listOf("1/", "0/"), listOf(-120, 0).map { zone -> shown(evening, midnight, zone) })
        assertEquals("1/", shown(tapped(evening, TileAct("cup", midnight)), midnight))
    }

    @Test
    fun aTileStartsAgainWithTheWeekTheMonthOrTheYearItCounts() = runTest {
        val starts = mapOf("week" to "2025-12-22", "month" to "2026-01-01", "year" to "2026-01-01")
        for ((period, day) in starts) {
            val start = java.time.Instant.parse("${day}T00:00:00Z").toEpochMilli()
            val code = counter.replace("reset: \"day\"", "reset: \"$period\"")
            val act = TileAct("cup", start - 5 * 86_400_000L)
            val acted = assertIs<TileResult.Ok<TileTurn>>(TileRunner("a", code).act(TileState(), act)).value.after
            assertEquals(listOf("1/", "0/"), listOf(start - 1, start).map { shown(acted, it, code = code) }, period)
        }
    }

    @Test
    fun aNewVersionKeepsOnlyTheKeysItDeclares() = runTest {
        val old = TileState(keys = mapOf("cups" to 3.0, "gone" to "x"), acted_at = java.time.Instant.ofEpochMilli(NOW))

        assertEquals(setOf("cups", "last"), tapped(old, TileAct("cup", NOW)).keys?.keys)
    }

    @Test
    fun aBadActIsAProblemAndNotAState() = runTest {
        assertTrue("no act \"toString\"" in assertIs<TileProblem.Thrown>(refused("toString")).message)
        assertTrue("cupz" in assertIs<TileProblem.Thrown>(refused("typo")).message)
        assertEquals(TileProblem.Timeout, refused("endless"))
        assertEquals(TileProblem.StateTooLarge, refused("hoard"))
    }
}
