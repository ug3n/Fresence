package app.fresence.client.tiles

import fresence.content.v1.CanvasOp
import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private const val MANGA_ART_BYTES = 64 * 1024
private const val LONG_NAME = "Достопримечательности Екатеринбурга"
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val hour = "layout: 'hour', start: '15:12', left: '2 h 10 min', lead: 'in', place: 'Kazan', label: 'gold hour'"
internal val mangaFacts = listOf(
    "layout: 'number', value: '1 250', unit: 'cups', label: 'Water today', foot: 'keep going'",
    "layout: 'number', value: 7",
    "layout: 'list', label: 'This week', rows: [['Monday', '12'], ['Tuesday', '9'], ['Wednesday', '15'], ['Thursday', '4']]",
    "layout: 'list', rows: []",
    "$hour, phase: 'before'",
    "$hour, phase: 'now', share: 0.4, sound: 'click!'",
    "$hour, phase: 'after'",
)
private val longMangaFacts = listOf(
    "layout: 'number', value: '1 234 567', unit: 'километров', label: '$LONG_NAME', foot: '$LONG_NAME'",
    "layout: 'list', label: '$LONG_NAME', rows: [['$LONG_NAME', '1 234 567'], ['Église', '12:30'], ['Ёж', '-3°'], ['東京', '42 %']]",
    "$hour, phase: 'now', label: '$LONG_NAME', place: '$LONG_NAME', sound: '$LONG_NAME'",
)

internal fun mangaTile(facts: String) = "tile({ name: 'T', style: 'manga@1', look: 'own', sample: {}, render: t => manga(t, { $facts }) });"

private fun lettered(words: String) =
    "tile({ name: 'T', style: 'manga@1', look: 'own', sample: {}, render: t => [canvas(0, 0, t.w, t.h, c => ink(c, 5, p => p.word('$words', 4, 40, 9)), { id: 'word' })] });"

private fun runner(code: String) = TileRunner("a", code, "", runBudget = 10.seconds)

class MangaStyleTest {
    @Test
    fun everyMangaCompositionIsDrawnInEverySizeAndPassesTheCheck() = runTest {
        val bench = Workbench(this).bench
        for (facts in mangaFacts + longMangaFacts) {
            val runner = runner(mangaTile(facts))
            var bytes = 0
            for ((cols, rows) in sizes) {
                bytes += TileArt.ADAPTER.encodedSize(assertIs<TileResult.Ok<TileArt>>(runner.draw(TileInput(cols, rows, NOW)), "$facts ${cols}x$rows").value)
            }
            assertTrue(bytes < MANGA_ART_BYTES, "$facts takes $bytes bytes in all sizes")
            val declared = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW), facts).value
            assertEquals(emptyList(), bench.check(runner, declared, NOW).findings.filter { it.fault }, facts)
        }
    }

    @Test
    fun aWordIsDrawnInStrokesAndOneWithAnUnknownLetterInTheFontOfThePack() = runTest {
        suspend fun ops(words: String): List<CanvasOp> {
            val art = assertIs<TileResult.Ok<TileArt>>(runner(lettered(words)).draw(TileInput(4, 2, NOW)), words).value
            return art.sizes.single().scene!!.nodes.firstNotNullOf { it.canvas }.ops
        }
        for (words in listOf("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ", "0123456789.,:;!?-+%/()", "église", "Қазан", "ғылым")) {
            assertEquals(listOf(true), ops(words).map { it.ribbon != null }, words)
        }
        assertEquals(listOf("東京"), ops("15 東京").mapNotNull { it.text?.text })
    }

    @Test
    fun theAgentIsToldOfTheMangaPack() {
        assertContains(TileStyles.ids, "manga@1")
        assertContains(TileGuide.text(), "### `manga@1`")
    }
}
