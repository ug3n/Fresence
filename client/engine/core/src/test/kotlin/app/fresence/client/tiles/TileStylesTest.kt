package app.fresence.client.tiles

import fresence.content.v1.Scene
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val layouts = listOf("side", "poster", "split", "center", "cut")
private val looks = listOf(null, "bold", "soft", "grow", "fill", "stack", "band")
private val subjects = listOf(
    "icon: 'flight', label: 'Trip', value: '12', unit: 'days', foot: 'pack'",
    "icon: 'cat', color: 'tertiary', shape: 'burst', label: 'Cups of water today', value: '1 250', share: 0.4, count: 3",
    "icon: 'dog', color: 'blue', shape: 'circle', value: '7', foot: 'walk the dog', share: 0",
)

/** By released version, the hash of what it draws. A line is never taken out and a hash never changes: a new look is a new version. */
private val released = mapOf(
    "material@1" to "ba4720a034abd3a784913cd908a7375b276ef51496227c7b9e2cd593f74fa311",
    "glass@1" to "aeb7f14716d75388ea3ea85c5cf3cb088b234f01b2aec87a0686e015501790ef",
)

private fun tile(style: String?, layout: String = "side", look: String? = null, subject: String = subjects.first()): String {
    val named = style?.let { "style: '$it'," }.orEmpty()
    val looked = look?.let { "look: '$it'," }.orEmpty()
    return "tile({ name: 'T', $named render: t => widget(t, { layout: '$layout', $looked $subject }) });"
}

private fun runner(code: String, source: String = "") = TileRunner("a", code, source, runBudget = 10.seconds)

private suspend fun TileRunner.scene(cols: Int, rows: Int): Scene = assertIs<TileResult.Ok<Scene>>(render(TileInput(cols, rows, NOW)), code).value

private suspend fun refusal(code: String, source: String = ""): String {
    val failed = assertIs<TileResult.Failed>(runner(code, source).describe(NOW), code)
    return assertIs<TileProblem.Thrown>(failed.problem).message
}

private fun hashedTiles(style: String): List<String> = when (style) {
    "glass@1" -> glassFacts.map(::glassTile)
    else -> layouts.flatMap { layout -> looks.flatMap { look -> subjects.map { tile(style, layout, look, it) } } }
}

private suspend fun drawnHash(style: String): String {
    val drawn = ByteArrayOutputStream()
    for (code in hashedTiles(style)) {
        val runner = runner(code)
        for ((cols, rows) in sizes) drawn.write(Scene.ADAPTER.encode(runner.scene(cols, rows)))
    }
    return drawn.toByteArray().toByteString().sha256().hex()
}

class TileStylesTest {
    @Test
    fun aMaterialTileDrawsAsTheSameTileWithNoStyle() = runTest {
        for (layout in layouts) {
            for ((cols, rows) in sizes) {
                assertEquals(runner(tile(null, layout)).scene(cols, rows), runner(tile("material@1", layout)).scene(cols, rows), "$layout ${cols}x$rows")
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
        for (style in released.keys) {
            assertIs<TileResult.Ok<TileDeclaration>>(runner(tile(style)).describe(NOW), style)
            assertContains(TileGuide.text(), "### `$style`")
        }
    }

    @Test
    fun aReleasedPackDrawsAsItWasReleased() = runTest {
        for ((style, hash) in released) {
            assertEquals(hash, drawnHash(style), "$style draws differently and tiles that stand name it: make the new look a new version")
        }
    }

    @Test
    fun aNewTileIsToldTheStyleOfItsCard() {
        assertContains(TileGuide.cardStyle("material@1"), "style: \"material@1\"")
    }

    @Test
    fun aCardWithNoStyleOrOneOfANewerAppIsMaterial() {
        for (style in listOf(null, "", "material@2")) assertContains(TileGuide.cardStyle(style), "style: \"material@1\"", message = "$style")
    }
}
