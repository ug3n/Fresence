package app.fresence.client.tiles

import fresence.content.v1.Scene
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)

/** Add a version here when it ships; a line is never taken out. */
private val released = listOf("material@1")

private fun tile(style: String?, layout: String = "side"): String {
    val named = style?.let { "style: '$it'," }.orEmpty()
    return "tile({ name: 'T', $named render: t => widget(t, { layout: '$layout', icon: 'flight', label: 'Trip', value: '12', unit: 'days', foot: 'pack' }) });"
}

private fun runner(code: String, source: String = "") = TileRunner("a", code, source, runBudget = 10.seconds)

private suspend fun scene(code: String, cols: Int, rows: Int): Scene =
    assertIs<TileResult.Ok<Scene>>(runner(code).render(TileInput(cols, rows, NOW)), code).value

private suspend fun refusal(code: String, source: String = ""): String {
    val failed = assertIs<TileResult.Failed>(runner(code, source).describe(NOW), code)
    return assertIs<TileProblem.Thrown>(failed.problem).message
}

class TileStylesTest {
    @Test
    fun aMaterialTileDrawsAsTheSameTileWithNoStyle() = runTest {
        for (layout in listOf("side", "poster", "split", "center", "cut")) {
            for ((cols, rows) in sizes) {
                assertEquals(scene(tile(null, layout), cols, rows), scene(tile("material@1", layout), cols, rows), "$layout ${cols}x$rows")
            }
        }
    }

    @Test
    fun anUnknownStyleOrVersionIsRefused() = runTest {
        for (style in listOf("manga@1", "material@2", "material", "constructor")) {
            assertContains(refusal(tile(style)), "style: no \"$style\", there is ${TileStyles.ids.joinToString()}")
        }
    }

    @Test
    fun aStyleSaidInTheSourceIsSentToTheTile() = runTest {
        assertContains(refusal(tile(null), "source({ style: 'material@1' });"), "style: belongs in tile.js")
    }

    @Test
    fun everyReleasedPackIsStillThereWithItsChapter() = runTest {
        for (style in released) {
            assertIs<TileResult.Ok<TileDeclaration>>(runner(tile(style)).describe(NOW), style)
            assertContains(TileGuide.text(), "### `$style`")
        }
    }
}
