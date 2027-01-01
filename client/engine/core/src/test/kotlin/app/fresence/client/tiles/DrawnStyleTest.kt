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
private val hour = "layout: 'hour', start: '15:12', left: '2 h 10 min', lead: 'in', place: 'Kazan', label: 'gold hour'"
internal val drawnFacts = listOf(
    "layout: 'number', value: '1 250', unit: 'cups', label: 'Water today', foot: 'keep going'",
    "layout: 'number', value: 7",
    "layout: 'list', label: 'This week', rows: [['Monday', '12'], ['Tuesday', '9'], ['Wednesday', '15'], ['Thursday', '4']]",
    "layout: 'list', rows: []",
    "$hour, phase: 'before'",
    "$hour, phase: 'now', share: 0.4",
    "$hour, phase: 'after'",
)

internal fun drawnTile(facts: String) = "tile({ name: 'T', style: 'drawn@1', look: 'own', sample: {}, render: t => drawn(t, { $facts }) });"

class DrawnStyleTest {
    @Test
    fun everyDrawnCompositionIsDrawnInEverySizeAndPassesTheCheck() = runTest {
        val bench = Workbench(this).bench
        for (facts in drawnFacts) {
            val runner = TileRunner("a", drawnTile(facts), "", runBudget = 10.seconds)
            for ((cols, rows) in sizes) assertIs<TileResult.Ok<TileArt>>(runner.draw(TileInput(cols, rows, NOW)), "$facts ${cols}x$rows")
            val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW), facts).value
            assertEquals(emptyList(), bench.check(runner, declared, NOW).findings.filter { it.fault }, facts)
        }
    }

    @Test
    fun theAgentIsToldOfTheDrawnPack() {
        assertContains(TileStyles.ids, "drawn@1")
        assertContains(TileGuide.text(), "### `drawn@1`")
    }
}
