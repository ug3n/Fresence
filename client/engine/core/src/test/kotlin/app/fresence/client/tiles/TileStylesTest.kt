package app.fresence.client.tiles

import fresence.content.v1.Outline
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.net.JarURLConnection
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private const val PACK_BYTES = 300_000L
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
    "glass@1" to "f9c8edd5b979ad8d44de958669928051d677f0d084428c375694031f54884eb9",
    "drawn@1" to "ea34fadc237eff0fff9de5abbbcf40b3ce22d72b73ad10dbe32c9068b127099c",
    "manga@1" to "71531743fe1fc1b35cf844cc5a3eba9092d41cc4c71fafcf4687b875897d1718",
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
    "drawn@1" -> drawnFacts.map(::drawnTile)
    "manga@1" -> mangaFacts.map(::mangaTile)
    else -> layouts.flatMap { layout -> looks.flatMap { look -> subjects.map { tile(style, layout, look, it) } } }
}

private suspend fun drawnHash(style: String): String {
    val drawn = ByteArrayOutputStream()
    for (code in hashedTiles(style)) {
        val runner = runner(code)
        for ((cols, rows) in sizes) {
            val art = assertIs<TileResult.Ok<TileArt>>(runner.draw(TileInput(cols, rows, NOW)), code).value
            drawn.write(Scene.ADAPTER.encode(art.sizes.single().scene!!))
            art.outlines.forEach { drawn.write(Outline.ADAPTER.encode(it)) }
        }
    }
    return drawn.toByteArray().toByteString().sha256().hex()
}

class TileStylesTest {
    @Test
    fun aPackIsSmallEnoughToShipWithTheApp() {
        for (style in TileStyles.ids) {
            val folder = "app/fresence/client/tiles/styles/$style/"
            val jar = (checkNotNull(javaClass.getResource("/${folder}kit.js")) { style }.openConnection() as JarURLConnection).jarFile
            val bytes = jar.entries().asSequence().filter { it.name.startsWith(folder) }.sumOf { it.compressedSize }
            println("PACK $style $bytes")
            assertTrue(bytes <= PACK_BYTES, "$style takes $bytes bytes packed, over $PACK_BYTES")
        }
    }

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
        for (style in listOf("manga@2", "material@2", "material", "constructor")) {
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
    fun aProgramFindsNoPackAndNoHostFunctionThatGivesOne() = runTest {
        val found = "[typeof __packs, Object.keys(host).sort().join(' ')].join()"
        val nothing = "undefined,ask fail measure put"
        for (style in listOf(null, "glass@1")) {
            val named = style?.let { "style: '$it'," }.orEmpty()
            assertContains(refusal("tile({ $named }); throw new Error($found);"), nothing, message = "$style at load")
            val run = runner("tile({ name: 'T', $named render: () => { throw new Error($found); } });").draw(TileInput(2, 2, NOW))
            assertContains(assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(run).problem).message, nothing, message = "$style in a run")
        }
    }

    @Test
    fun anErrorThroughAKitNamesTheLineOfTheProgram() = runTest {
        for (style in TileStyles.ids) {
            val run = runner("tile({ name: 'T', style: '$style', render: t =>\n  widget(t, null) });").draw(TileInput(2, 2, NOW))
            assertEquals(2, assertIs<TileProblem.Thrown>(assertIs<TileResult.Failed>(run, style).problem).line, style)
        }
    }

    @Test
    fun anErrorWhileAKitIsPutOnNamesNoLineOfTheProgram() = runTest {
        val failed = assertIs<TileResult.Failed>(runner("tile({ style: 'glass@1' });\nObject.entries = null;").describe(NOW))
        assertEquals(null, assertIs<TileProblem.Thrown>(failed.problem).line)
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
