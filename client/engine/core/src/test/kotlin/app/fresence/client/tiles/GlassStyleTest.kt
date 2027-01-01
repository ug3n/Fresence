package app.fresence.client.tiles

import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val hour = "layout: 'hour', start: '15:12', end: '15:58', left: '2 h 10 min', lead: 'in', place: 'Kazan', label: 'gold hour'"
private val rows = "rows: [['Monday', '12'], ['Tuesday', '9'], ['Wednesday', '15'], ['Thursday', '4']]"
internal val glassFacts = listOf(
    "layout: 'number', value: '1 250', unit: 'cups', label: 'Water today', foot: 'keep going', share: 0.6",
    "layout: 'number', value: 7, sky: 'day'",
    "layout: 'number', value: 'Done', label: 'A label far too long for any tile of a card', sky: 'night'",
    "layout: 'list', label: 'This week', $rows",
    "layout: 'list', $rows, sky: 'day'",
    "layout: 'list', rows: []",
    "$hour, phase: 'before', share: 0.4",
    "$hour, phase: 'now', share: 0.4",
    "$hour, phase: 'after', short: 'tomorrow'",
)

internal fun glassTile(facts: String) = "tile({ name: 'T', style: 'glass@1', look: 'own', sample: {}, render: t => glass(t, { $facts }) });"

class GlassStyleTest {
    @Test
    fun everyGlassCompositionIsDrawnInEverySizeAndPassesTheCheck() = runTest {
        val bench = Workbench(this).bench
        for (facts in glassFacts) {
            val runner = TileRunner("a", glassTile(facts), "", runBudget = 10.seconds)
            for ((cols, rows) in sizes) assertIs<TileResult.Ok<TileArt>>(runner.draw(TileInput(cols, rows, NOW)), "$facts ${cols}x$rows")
            val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW), facts).value
            assertEquals(emptyList(), bench.check(runner, declared, NOW).findings.filter { it.fault }, facts)
        }
    }

    @Test
    fun theAgentIsToldOfTheGlassPack() {
        assertContains(TileStyles.ids, "glass@1")
        assertContains(TileGuide.text(), "### `glass@1`")
    }
}
