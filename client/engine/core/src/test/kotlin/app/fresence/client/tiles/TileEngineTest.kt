package app.fresence.client.tiles

import app.fresence.model.tiles.HeldTouches
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.foldTouches
import app.fresence.model.tiles.shownState
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Scene
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.AfterClass
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val NOW = 1_766_400_000_000L
private val OWNER = "maya".encodeUtf8()
private val FRIEND = "sasha".encodeUtf8()

private val probe = """
    let top = 0;
    const seen = [];
    tile({
      state: { out: "", all: [], n: 0 },
      on: {
        leak: { friends: true, run: s => {
          top++; seen.push(1); globalThis.mark = (globalThis.mark || 0) + 1;
          const before = [].last;
          Array.prototype.last = 1;
          const floor = Math.floor(1.5);
          Math.floor = () => 99;
          return { out: [top, seen.length, globalThis.mark, before, floor].join() };
        } },
        roll: { friends: true, run: (s, e) => ({ all: [...s.all, [Math.random(), Date.now(), new Date().getTime(), e.now, e.who]] }) },
        add: { friends: true, run: (s, e) => ({ n: s.n + 1, out: s.out + (e.value ?? "") }) },
        own: { run: s => ({ n: s.n + 100 }) },
        zone: { friends: true, run: () => ({ out: [new Date(2026, 0, 1).getTime(), new Date(0).getHours(), typeof performance, typeof Javy, typeof console].join() }) },
        keys: { friends: true, run: () => ({ out: "", all: [{ b: 1e21, a: 0.1 + 0.2 }] }) },
        spin: { friends: true, run: () => { for (;;) {} } },
        guarded: { friends: true, run: () => { for (;;) { try { for (;;) {} } catch (e) {} finally {} } } },
        sort: { friends: true, run: () => ({ n: [3, 2, 1].sort(() => { for (;;) {} }).length }) },
        regex: { friends: true, run: () => ({ n: /^(a+)+$/.test("a".repeat(40) + "b") }) },
        recurse: { friends: true, run: () => { const f = () => f(); return { n: f() }; } },
        promises: { friends: true, run: () => { const f = () => Promise.resolve().then(f); f(); return {}; } },
        grow: { friends: true, run: () => { const a = []; for (;;) a.push(new Uint8Array(1e6)); } },
        string: { friends: true, run: () => { let s = "x"; for (let i = 0; i < 40; i++) s += s; return { n: s.length }; } },
        array: { friends: true, run: () => ({ n: new Array(2e8).fill(1).length }) },
        typed: { friends: true, run: () => ({ n: new Uint8Array(1.5e9).length }) },
        join: { friends: true, run: () => ({ n: new Array(4e8).join("ab").length }) },
        chatter: { friends: true, run: () => { for (let i = 0; i < 1e9; i++) host.put("y".repeat(1000)); } },
        heavy: { friends: true, run: (s, e) => ({ n: new Uint8Array(4e6).length + e.value }) },
        big: { friends: true, run: () => ({ out: "x".repeat(3000) }) },
        boom: { friends: true, run: () => {
          throw new Error("boom");
        } },
      },
      render: ({ data }) => [text(data.n + " " + Math.random().toFixed(6), 8, 8, 20, { id: "v" })],
    });
""".trimIndent()

private val vandal = """
    const taint = () => {
      globalThis.mark = "left";
      Object.prototype.left = 1;
      String.prototype.trim = () => "left";
      Math.floor = () => 99;
    };
    const spoil = () => {
      taint();
      Array.prototype.map = () => ["left"];
      JSON.stringify = () => "left";
      Date.now = () => 5;
      for (const name of ["text", "__render", "__describe", "__act", "__start", "__measure"]) globalThis[name] = () => "left";
      host.put = host.ask = host.fail = () => "left";
    };
    tile({
      state: { n: 0 },
      on: {
        taint: { run: () => { taint(); return { n: 1 }; } },
        spoil: { run: () => { spoil(); return { n: 1 }; } },
        spin: { run: () => { spoil(); for (;;) {} } },
        fill: { run: () => { spoil(); const all = []; for (;;) all.push(new Uint8Array(1e6).fill(7)); } },
        grow: { run: () => { spoil(); return { n: new Uint8Array(8e6).fill(7).length }; } },
        recurse: { run: () => { spoil(); const f = () => f(); return { n: f() }; } },
      },
      render: () => { spoil(); return []; },
    });
    LOAD
""".trimIndent()

private val victim = """
    const words = ["a", "b"].map(x => x + x);
    const at = Math.floor(1.5);
    tile({
      sample: { n: 1 },
      render: ({ data, now }) => [text([typeof mark, {}.left, words, at, " x ".trim(), Date.now() - now, data.n].join(), 0, 0, measure("ab", 10))],
    });
""".trimIndent()

private val daily = """
    tile({
      reset: "day",
      state: { cups: 0, at: 0 },
      on: { cup: { friends: true, run: (s, e) => ({ cups: s.cups + 1, at: e.now }) } },
      render: () => [],
    });
""".trimIndent()

private fun touch(act: String, n: Long, author: ByteString = FRIEND, at: Long = NOW + n * 1000, value: String? = null, round: Int = 1) = OrderedTouch(
    author,
    author,
    TileTouch(n = n, at = ofEpochSecond(at / 1000, 0), round = round, act = act, text = value),
    n,
)

private fun <T> ok(result: TileResult<T>): T = assertIs<TileResult.Ok<T>>(result, result.toString()).value

private suspend fun TileEngine.after(vararg touches: OrderedTouch, state: TileState = TileState(), zone: Int = 0) =
    ok(replay(state, touches.toList(), OWNER, zone))

private fun TileState.out() = keys?.get("out") as String

private fun TileState.n() = (keys?.get("n") as Double).toInt()

private fun TileState.bytes() = TileState.ADAPTER.encode(this)

class TileEngineTest {
    companion object {
        private val engine = TileEngine("probe", probe)
        private val other = TileEngine("probe", probe)

        @JvmStatic
        @AfterClass
        fun close() {
            engine.close()
            other.close()
        }
    }

    private suspend fun problem(act: String) = assertIs<TileResult.Failed>(engine.act(TileState(), TileAct(act, NOW)), act).problem

    // Not a replay, which could answer from the runs it has kept.
    private suspend fun answers() = assertEquals(1, ok(engine.act(TileState(), TileAct("add", NOW))).after.n())

    @Test
    fun `a program that never ends is stopped and the next run works`() = runTest {
        listOf("spin", "guarded", "sort", "regex", "promises", "chatter").map { act ->
            async(Dispatchers.Default) {
                TileEngine("probe", probe, thread = Dispatchers.IO.limitedParallelism(1)).use {
                    assertEquals(TileProblem.Timeout, assertIs<TileResult.Failed>(it.act(TileState(), TileAct(act, NOW)), act).problem, act)
                    assertEquals(1, ok(it.act(TileState(), TileAct("add", NOW))).after.n(), act)
                }
            }
        }.awaitAll()
    }

    @Test
    fun `a program cannot take more memory than its cap`() = runTest {
        for (act in listOf("grow", "typed")) {
            assertEquals(TileProblem.Memory, problem(act), act)
            answers()
        }
        // Which limit a slow filler meets first depends on the machine.
        for (act in listOf("array", "join")) {
            assertTrue(problem(act) in setOf(TileProblem.Memory, TileProblem.Timeout), act)
            answers()
        }
        assertIs<TileProblem.Thrown>(problem("string"))
        assertIs<TileProblem.Crashed>(problem("recurse"))
        answers()
    }

    @Test
    fun `nothing one run changes is seen by the next`() = runTest {
        val first = engine.after(touch("leak", 1))
        assertEquals("1,1,1,,1", first.out())
        assertEquals("1,1,1,,1", engine.after(touch("leak", 2)).out())
        assertEquals("1,1,1,,1", engine.after(touch("leak", 1), touch("leak", 2)).out())
        assertEquals("1,1,1,,1", ok(engine.act(TileState(), TileAct("leak", NOW))).after.out())
    }

    @Test
    fun `a run that needed more memory leaves the next one as a fresh engine has it`() = runTest {
        val heavy = touch("heavy", 1).let { OrderedTouch(it.author, it.device, it.touch.copy(number = 2.0, text = null), 1) }
        assertEquals(4_000_002, engine.after(heavy).n())
        assertEquals(4_000_002, engine.after(heavy, zone = 60).n())
        answers()
    }

    @Test
    fun `the same touches give the same bytes in a kept engine, a fresh one and two threads`() = runTest {
        val touches = arrayOf(touch("roll", 1), touch("add", 2, OWNER, value = "a"), touch("keys", 3), touch("roll", 4, OWNER))
        val expected = engine.after(*touches).bytes()
        engine.after()
        assertContentEquals(expected, engine.after(*touches).bytes())
        assertContentEquals(expected, TileEngine("probe", probe).use { it.after(*touches) }.bytes())
        val alongside = TileEngine("probe", probe, thread = Dispatchers.IO.limitedParallelism(1)).use { second ->
            listOf(engine, second).map { async(Dispatchers.Default) { it.after(*touches).bytes() } }.awaitAll()
        }
        alongside.forEach { assertContentEquals(expected, it) }
    }

    @Test
    fun `a fold in the middle changes nothing`() = runTest {
        val touches = listOf(touch("roll", 1), touch("add", 2, value = "a"), touch("roll", 3))
        val whole = engine.after(*touches.toTypedArray())
        val folded = other.after(*touches.drop(2).toTypedArray(), state = other.after(*touches.take(2).toTypedArray()))
        assertContentEquals(whole.bytes(), folded.bytes())
    }

    @Test
    fun `random and the clock come from the touch`() = runTest {
        val rolls = engine.after(touch("roll", 1), touch("roll", 2, OWNER), touch("roll", 3, at = NOW - 60_000))
            .keys!!.getValue("all") as List<*>
        val (first, second, third) = rolls.map { it as List<*> }
        assertNotEquals(first[0], second[0])
        assertEquals(listOf((NOW + 1000).toDouble(), (NOW + 1000).toDouble(), (NOW + 1000).toDouble(), FRIEND.hex()), first.drop(1))
        assertEquals("", second[4])
        assertEquals(second[3], third[3], "now went back")
        suspend fun rolled(round: Int) = ((engine.after(touch("roll", 1, round = round), zone = 60).keys!!["all"] as List<*>)[0] as List<*>)[0]
        assertEquals(first[0], rolled(1))
        assertNotEquals(first[0], rolled(2))
    }

    @Test
    fun `no clock, zone or console of the device is within reach`() = runTest {
        assertEquals("1767225600000,0,undefined,undefined,undefined", engine.after(touch("zone", 1), zone = 360).out())
    }

    @Test
    fun `an act closed to friends does nothing for them`() = runTest {
        val state = engine.after(touch("own", 1), touch("add", 2), touch("gone", 3), touch("own", 4, OWNER), touch("__proto__", 5))
        assertEquals(101, state.n())
        assertEquals(TileState(), engine.after(touch("own", 1)))
    }

    @Test
    fun `a value over the bound has no effect and a state over it is a problem`() = runTest {
        assertEquals("", engine.after(touch("add", 1, value = "x".repeat(65))).keys?.get("out") ?: "")
        assertEquals(TileProblem.StateTooLarge, problem("big"))
        TileEngine("probe", probe, drag = true).use {
            assertEquals(3000, it.after(touch("big", 1)).out().length)
            assertEquals(65, it.after(touch("add", 1, value = "x".repeat(65))).out().length)
        }
    }

    @Test
    fun `a touch that fails the same way everywhere has no effect and the replay goes on`() = runTest {
        val touches = arrayOf(touch("add", 1), touch("boom", 2), touch("big", 3), touch("own", 4), touch("string", 5), touch("add", 6))
        val seen = engine.after(*touches)
        assertEquals(2, seen.n())
        TileEngine("probe", probe, atOwner = true).use { assertContentEquals(seen.bytes(), it.after(*touches).bytes()) }
    }

    @Test
    fun `a touch that only this device may fail stops a viewer and not the owner`() = runTest {
        TileEngine("probe", probe, atOwner = true).use { atOwner ->
            for (act in listOf("spin", "grow", "recurse")) {
                val touches = arrayOf(touch("add", 1), touch(act, 2), touch("add", 3))
                assertIs<TileResult.Failed>(engine.replay(TileState(), touches.toList(), OWNER, 0), act)
                assertEquals(2, atOwner.after(*touches).n(), act)
            }
        }
    }

    @Test
    fun `an engine closed while it replays finishes the replay`() = runTest {
        val closing = TileEngine("probe", probe)
        var asked = 0

        val after = closing.replay(TileState(), listOf(touch("add", 1), touch("add", 2)), OWNER, 0) {
            if (++asked == 2) closing.close()
            true
        }

        assertEquals(2, ok(after).n())
    }

    @Test
    fun `a replay runs only what follows an equal beginning`() = runTest {
        TileEngine("probe", probe).use { viewer ->
            suspend fun runsOf(vararg touches: OrderedTouch, zone: Int = 0): Pair<Int, ByteArray> {
                val before = viewer.runs.value
                val bytes = viewer.after(*touches, zone = zone).bytes()
                return viewer.runs.value - before to bytes
            }
            val (first, last) = touch("roll", 1) to touch("roll", 3)
            val late = touch("add", 2, value = "a")
            assertEquals(2, runsOf(first, last).first)
            val (again, bytes) = runsOf(first, late, last)
            assertEquals(2, again)
            assertContentEquals(TileEngine("probe", probe).use { it.after(first, late, last) }.bytes(), bytes)
            val stamped = OrderedTouch(late.author, late.device, late.touch.copy(seq = 9), 9)
            assertEquals(0, runsOf(first, stamped, last).first)
            assertEquals(1, runsOf(first, late, last, touch("add", 4)).first)
            assertEquals(4, runsOf(first, late, last, touch("add", 4), zone = 60).first)
        }
    }

    @Test
    fun `a viewer tries a touch its device failed again and the owner does not`() = runTest {
        val touches = listOf(touch("add", 1), touch("typed", 2), touch("add", 3))
        for ((atOwner, second) in listOf(false to 1, true to 0)) {
            TileEngine("probe", probe, atOwner = atOwner).use {
                it.replay(TileState(), touches, OWNER, 0)
                val before = it.runs.value
                val again = it.replay(TileState(), touches, OWNER, 0)
                assertEquals(second, it.runs.value - before, "owner: $atOwner")
                assertEquals(atOwner, again is TileResult.Ok)
            }
        }
    }

    @Test
    fun `a program that does not load fails the replay of the owner and of a viewer`() = runTest {
        for (atOwner in listOf(true, false)) {
            TileEngine("a", "const a = ;", atOwner = atOwner).use {
                assertIs<TileResult.Failed>(it.replay(TileState(), listOf(touch("add", 1)), OWNER, 0))
            }
        }
    }

    @Test
    fun `a thrown error names the line of the program`() = runTest {
        val thrown = assertIs<TileProblem.Thrown>(problem("boom"))
        assertEquals("Error: boom", thrown.message)
        assertEquals(probe.lines().indexOfFirst { "throw new Error" in it } + 1, thrown.line)
    }

    @Test
    fun `a daily tile folded yesterday starts anew today and its clock does not go back`() = runTest {
        val day = 86_400_000L
        fun held(vararg touches: OrderedTouch) = listOf(HeldTouches(FRIEND, FRIEND, touches.map { it.touch }, 1))
        fun cup(n: Long, at: Long) = touch("cup", n, at = at)
        TileEngine("cups", daily, atOwner = true).use { cups ->
            val head = LogHead(1, Instant.fromEpochMilliseconds(NOW))
            val yesterday = held(cup(1, NOW - day), cup(2, NOW - day))
            val folded = checkNotNull(foldTouches(TileSnapshot(round = 1), yesterday, head, OWNER, cups))
            assertEquals(2.0, folded.state?.get("cups"))
            suspend fun next(at: Long) = checkNotNull(shownState(folded, held(cup(3, at)), OWNER, cups)?.keys)
            assertEquals(1.0, next(NOW)["cups"])
            val late = next(NOW - 2 * day)
            assertEquals(3.0, late["cups"])
            assertEquals((NOW - day).toDouble(), late["at"])
        }
    }

    @Test
    fun `a program that does not start says why`() = runTest {
        suspend fun start(code: String) = assertIs<TileResult.Failed>(TileEngine("a", code).use { it.act(TileState(), TileAct("x", NOW)) }).problem
        assertEquals(2, assertIs<TileProblem.Syntax>(start("\nconst a = ;")).line)
        assertIs<TileProblem.Thrown>(start("const a = 1;"))
        assertEquals(TileProblem.Timeout, start("for (;;) {}"))
    }

    @Test
    fun `cancelling the caller stops the run and leaves no interrupt`() = runTest {
        TileEngine("probe", probe, atOwner = true).use { owner ->
            val running = launch { owner.replay(TileState(), List(40) { touch("spin", it + 1L) }, OWNER, 0) }
            owner.runs.first { it == 1 }
            running.cancelAndJoin()
            assertEquals(1, owner.runs.value)
            withContext(TileEngine.wasmThread) { assertTrue(!Thread.currentThread().isInterrupted) }
            assertEquals(1, owner.after(touch("add", 1)).n())
        }
    }

    @Test
    fun `a viewer's render is the same each time and leaves the touches alone`() = runTest {
        val input = TileInput(2, 1, NOW, data = JsonObject(mapOf("n" to JsonPrimitive(7))))
        val drawn: Scene = ok(engine.render(input))
        assertEquals(drawn, ok(engine.render(input)))
        assertTrue(drawn.toString().contains("7 0."), drawn.toString())
        answers()
    }

    @Test
    fun `a view says which acts are open to friends and names the people of a room`() = runTest {
        val greeter = "tile({ sample: {}, on: { pet: { friends: true, run: s => s }, wipe: { run: s => s } }, " +
            "render: ({ people }) => [text(Object.entries(people).join(), 0, 0, 12)] });"
        TileEngine("greeter", greeter).use { viewer ->
            assertEquals(mapOf("pet" to true, "wipe" to false), ok(viewer.describe(NOW)).acts.mapValues { it.value.friends })
            val inRoom: Scene = ok(viewer.render(TileInput(2, 1, NOW, people = mapOf("ab" to "Sasha"))))
            assertEquals("ab,Sasha", inRoom.nodes.single().text!!.text)
            assertEquals("", ok(viewer.render(TileInput(2, 1, NOW))).nodes.single().text?.text.orEmpty())
        }
    }

    @Test
    fun `one program leaves nothing to another in the engine they share`() = runTest {
        suspend fun drawn(name: String) = ok(TileEngine(name, victim).render(TileInput(2, 1, NOW)))
        val alone = drawn("victim")
        assertEquals("undefined,,aa,bb,1,x,0,1", alone.nodes.single().text!!.text)
        val loaded = TileEngine("victim", victim)
        assertEquals(alone, ok(loaded.render(TileInput(2, 1, NOW))))

        for (atLoad in listOf("", "taint();", "spoil();", "spoil(); for (;;) {}")) {
            for (act in if (atLoad.isEmpty()) listOf("taint", "spoil", "spin", "fill", "grow", "recurse") else listOf("taint")) {
                TileEngine("vandal", vandal.replace("LOAD", atLoad)).use {
                    it.act(TileState(), TileAct(act, NOW))
                    it.render(TileInput(2, 1, NOW))
                }
                assertEquals(alone, drawn("victim"), "new after $act, load: $atLoad")
                assertEquals(alone, ok(loaded.render(TileInput(2, 1, NOW))), "loaded before $act, load: $atLoad")
            }
        }
    }

    @Test
    fun `an engine that was stopped, failed or grew is not used again`() = runTest {
        withContext(TileEngine.wasmThread) {
            SharedEngine.boot()
            fun taken() = SharedEngine.borrowed { it }
            val kept = taken()
            assertSame(kept, taken())
            val request = """{"call":"act","seed":1,"now":0,"input":"{\"act\":\"ACT\",\"memory\":{\"keys\":{}},\"now\":0,\"zone\":0}"}"""
            for ((act, reused) in listOf("taint" to true, "spoil" to false, "grow" to false, "fill" to false, "recurse" to false)) {
                val before = taken()
                SharedEngine.borrowed { engine ->
                    engine.run(ok(engine.load(vandal.replace("LOAD", ""), "tile.js", 1, 0)), request.replace("ACT", act))
                }
                assertEquals(reused, before === taken(), act)
            }
        }
        val before = withContext(TileEngine.wasmThread) { SharedEngine.borrowed { it } }
        assertEquals(TileProblem.Timeout, problem("spin"))
        withContext(TileEngine.wasmThread) { assertNotSame(before, SharedEngine.borrowed { it }) }
    }

    @Test
    fun `a program that read the clock while it loaded is loaded again for another time`() = runTest {
        val stamped = "const at = Date.now(); tile({ state: { at: 0 }, on: { ask: { run: () => ({ at }) } }, render: () => [text(at, 0, 0, 12)] });"
        TileEngine("clock", stamped).use {
            suspend fun shown(now: Long) = ok(it.render(TileInput(2, 1, now))).nodes.single().text!!.text
            assertEquals(listOf("$NOW", "${NOW + 1}", "$NOW"), listOf(shown(NOW), shown(NOW + 1), shown(NOW)))
            assertEquals(0.0, ok(it.act(TileState(), TileAct("ask", NOW))).after.keys?.get("at"))
        }
    }

    @Test
    fun `eight tiles keep a small part of the memory of an engine each`() = runTest {
        withContext(TileEngine.wasmThread) {
            SharedEngine.boot()
            val tiles = TileGuide.examples.associateWith { name ->
                SharedEngine.borrowed { ok(it.load(checkNotNull(TileGuide.example(name, newApi = false)), "tile.js", name.hashCode(), 0)).bytes }
            }
            assertTrue(SharedEngine.baseBytes <= 6 * 1024 * 1024, "${SharedEngine.baseBytes}")
            assertTrue(tiles.values.all { it <= 384 * 1024 }, "$tiles")
        }
    }
}
