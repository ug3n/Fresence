package app.fresence.client.tiles

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TileEndsTest {
    private val line = "rect(8, 8, 56 * part, 8, 0, { id: 'line', fill: 'primary' })"

    private suspend fun TestScope.findings(declared: String, drawn: String = line, part: String = "1", source: String? = null): List<TileFinding> {
        TileApi.builtAs("0-dev")
        val code = "tile({ api: 2, $declared, render: t => { const part = $part; return { nodes: [$drawn] }; } });"
        val put = Workbench(this).bench.put("cups", code, source = source)
        return assertIs<TilePut.Added>(put, "$put".take(300)).findings
    }

    private fun List<TileFinding>.idle() = map { it.problem }.filterIsInstance<TileLook.UnchangedByOption>().map { it.node }

    private fun List<TileFinding>.broken() = filter { it.problem is TileProblem.Thrown }.flatMap { found -> found.seen.map { it.state } }.distinct()

    @Test
    fun aKnobOrASettingThatTheDrawingNeverReadsIsToldAsANote() = runTest {
        val knobs = "knobs: { hot: { label: 'Hot', min: 0, max: 10, value: 5 }, used: { label: 'Used', min: 1, max: 9, value: 5 } }"
        val settings = "settings: { goal: { type: 'number', value: 8 }, dark: { type: 'switch', value: true }, nick: { type: 'text', value: 'a' } }"

        val found = findings("$knobs, $settings", part = "t.knobs.used / 9")

        assertEquals(listOf("knob hot", "setting goal", "setting dark", "setting nick"), found.idle())
        assertEquals(listOf(false), found.filter { it.problem is TileLook.UnchangedByOption }.map { it.fault }.distinct())
        assertContains(found.first { it.problem is TileLook.UnchangedByOption }.problem.describe(), "the knob `hot` changes nothing")
    }

    @Test
    fun anOptionReadOnlyInOneSizeOrAnotherStateOrWhileStillIsUsed() = runTest {
        val declared = "living: (data, knobs) => knobs.calm === 'no', " +
            "knobs: { wide: { label: 'Wide', value: false }, calm: { label: 'Calm', choice: ['yes', 'no'], value: 'yes' } }, " +
            "settings: { goal: { type: 'number', min: 1, max: 20, value: 8 } }, sample: { cups: 0 }, states: { late: { cups: 4 } }"
        val part = "(t.cols > 2 && t.knobs.wide ? 0.5 : 1) * (t.data.cups ? t.data.cups / (t.settings.goal + 4) : 1)"

        assertEquals(emptyList(), findings(declared, "rect(8, sway(20, 4, 6), 56 * part, 8, 0, { id: 'line', fill: 'primary' })", part).idle())
    }

    @Test
    fun aSettingThatAnAddOrAnAddressReadsIsUsed() = runTest {
        val add = "settings: { glass: { type: 'number', value: 250 } }, record: { ml: { type: 'number' } }, " +
            "on: { pour: { label: 'Pour', add: t => ({ ml: t.settings.glass }) } }"
        assertEquals(emptyList(), findings(add).idle())

        val asked = "settings: { nick: { type: 'text', value: 'anna' } }"
        val source = "source({ needs: { rating: { url: s => 'https://chess.example/' + s.nick, uses: ['nick'], every: '10m', read: () => 1 } } });"
        assertEquals(emptyList(), findings(asked, source = source).idle())
    }

    @Test
    fun anEndThatBreaksTheDrawingIsNamedByWhatItWasSetTo() = runTest {
        val limit = "knobs: { rows: { label: 'Rows', min: 0, max: 4, value: 2 } }"
        assertEquals(listOf<String?>("rows is 0"), findings(limit, part = "[1, 1, 1, 1].slice(0, t.knobs.rows)[0].valueOf()").broken())

        val nick = "settings: { nick: { type: 'text', value: 'anna' } }"
        assertEquals(listOf<String?>("nick is empty"), findings(nick, part = "t.settings.nick[0].length").broken())
    }

    @Test
    fun whatRunsOffTheTileAtAnEndIsAFaultOfThatEnd() = runTest {
        val size = "knobs: { size: { label: 'Size', min: 10, max: 400, value: 20 } }"

        val off = findings(size, drawn = "text('42', 8, 30, t.knobs.size, { id: 'value' })").filter { it.problem is TileLook.OffPlate }

        assertEquals(listOf<String?>("size is 400"), off.flatMap { found -> found.seen.map { it.state } }.distinct())
    }
}
