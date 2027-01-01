package app.fresence.client.tiles

import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileSize
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO

private const val OLD_CUPS = "tile({ name: 'Cups', sample: {}, render: () => ({ nodes: [] }) });"
private const val LOOK = "sample: { rows: [{ name: 'Laptop', kind: 'laptop', level: 62, charging: false, stale: false }] }, " +
    "render: ({ data, w, h }) => ({ nodes: data.rows.map((row, i) => text(row.level, 16, (i + 0.5) * h / data.rows.length, 14, { id: `r\${i}`, base: 'mid' })) })"

class NewApiGuideTest {
    @BeforeTest
    fun openTheNewApi() = TileApi.builtAs("0-dev")

    private fun TestScope.newOnly() = Workbench(this, newOnly = true)

    private suspend fun Workbench.faultsOf(tile: String, code: String, source: String = ""): List<String> =
        assertIs<TilePut.Added>(bench.put(tile, code, source = source), code).findings.filter { it.fault }.map { it.problem.describe() }

    @Test
    fun aProgramWithoutApiIsRefusedUnlessItIsALookOfABuiltInTile() = runTest {
        val held = newOnly()

        assertContains(assertIs<TilePut.Refused>(held.bench.put("cups", OLD_CUPS)).reason, "`api: 2`")
        assertContains(assertIs<TilePut.Refused>(held.bench.paste("cups", OLD_CUPS, null)).reason, "`api: 2`")
        for ((at, head) in listOf("", "api: 2, ").withIndex()) {
            assertIs<TilePut.Added>(held.bench.put("look$at", "tile({ $head$LOOK });", source = "source({ look: 'battery' });"))
        }
    }

    @Test
    fun aTileOfACardWithoutApiIsRefused() = runTest {
        val held = newOnly()
        held.bench.cards.ask("c1", "my day", CardMakeup.MIX)
        held.bench.wishes(ZERO, "run")

        val put = held.bench.cards.putTile("c1", "cups", TileSize(1, 1), OLD_CUPS, "", session = "run")
        assertContains(assertIs<TilePut.Refused>(put).reason, "`api: 2`")
    }

    @Test
    fun aReleaseBuildTakesAProgramWithoutApi() = runTest {
        assertIs<TilePut.Added>(Workbench(this).bench.put("cups", OLD_CUPS))
    }

    @Test
    fun aReleaseBuildIsTaughtTheOldFormat() {
        for (name in TileGuide.examples) assertFalse("api: 2" in checkNotNull(TileGuide.example(name, newApi = false)), name)
        assertFalse("api: 2" in TileGuide.chatText(newApi = false))
        assertContains(TileGuide.text(newApi = false), "leave it out unless the user asks for it")
    }

    @Test
    fun theExamplesOfTheNewApiHaveNoFaults() = runTest {
        val held = newOnly()
        for (name in TileGuide.examples) {
            val code = checkNotNull(TileGuide.example(name, newApi = true))
            assertEquals(emptyList(), held.faultsOf(name, code, TileGuide.exampleSource(name, newApi = true)), name)
        }
    }

    @Test
    fun theProgramsOfTheGuideAndTheChatHaveNoFaults() = runTest {
        val held = newOnly()
        val blocks = Regex("```js\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val guide = blocks.findAll(TileGuide.text(newApi = true)).map { it.groupValues[1] }.filter { it.startsWith("// tile.js") }.toList()
        val chat = blocks.findAll(TileGuide.chatText(newApi = true)).map { it.groupValues[1] }.toList()
        assertEquals(2 to 3, guide.size to chat.size)

        for ((at, program) in (guide + chat).withIndex()) {
            val (code, source) = program.split("// source.js\n").let { it.first() to it.getOrElse(1) { "" } }
            assertEquals(emptyList(), held.faultsOf("shown$at", code, source), program)
        }
    }

    @Test
    fun aTapOverACanvasOfTheGuideIsAnUnfilledShape() = runTest {
        val tap = checkNotNull(Regex("`(shape\\([^`]*tap: \"cup\"[^`]*)`").find(TileGuide.text(newApi = true))).groupValues[1]
        val code = "tile({ api: 2, look: 'own', record: { n: { type: 'number', label: 'Cups', value: 1 } }, on: { cup: { label: '+1', add: () => ({}) } }, " +
            "facts: {}, render: t => ({ nodes: [canvas(0, 0, t.w, t.h, c => c.fill('M8 8 L64 8 L36 64 Z', 'primary'), { id: 'art' }), $tap] }) });"
        assertEquals(emptyList(), newOnly().faultsOf("canvas", code))
    }

    @Test
    fun bothMakeupsOfACardNameWhatAPlanIsSketchedFrom() {
        for (makeup in CardMakeup.entries) {
            val text = TileGuide.card(makeup, newApi = true)
            for (word in listOf("`shows`", "`icon`", "`act`", "`style`")) assertTrue(word in text, "$makeup $word")
        }
        assertTrue("{kinds}" in TileGuide.card(CardMakeup.MIX, newApi = true))
        assertFalse("{kinds}" in TileGuide.card(CardMakeup.OWN, newApi = true))
    }
}
