package app.fresence.client.tiles

import app.fresence.client.store.bundledBytes
import app.fresence.client.tiles.drawings.merged
import app.fresence.client.tiles.drawings.shownAt
import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private const val STYLES = "app/fresence/client/tiles/styles"
private const val REPORT = "TEST-app.fresence.client.tiles.TilePackBakeTest.xml"

/** `art.js` stands after the helpers of the kit of its pack, in place of what the kit returns, and gives a canvas per drawing. */
private suspend fun baked(style: String, drawings: String): ByteArray {
    val helpers = resource("styles/$style/kit.js").substringBeforeLast("return {")
    val code = "tile({ name: 'T', look: 'own', sample: {}, render: t => {\n$helpers\n$drawings\n} });"
    val runner = TileRunner("a", code, runBudget = 30.seconds)
    val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2).map { (cols, rows) ->
        assertIs<TileResult.Ok<TileArt>>(runner.draw(TileInput(cols, rows, NOW)), "$style ${cols}x$rows").value
    }
    return TileArt.ADAPTER.encode(merged(sizes).shownAt(0))
}

class TilePackBakeTest {
    @Test
    fun theReadyDrawingsOfAPackAreWhatItsKitDraws() = runTest(timeout = 2.minutes) {
        val stale = TileStyles.ids.mapNotNull { style ->
            val drawings = javaClass.getResource("/$STYLES/$style/art.js")?.readText() ?: return@mapNotNull null
            val baked = baked(style, drawings)
            if (baked.contentEquals(bundledBytes("tiles/styles/$style/art.pb"))) return@mapNotNull null
            // A build on another host brings back only the reports of its tests.
            println("BAKED $style ${Base64.getEncoder().encodeToString(baked)}")
            "rg -o 'BAKED $style [A-Za-z0-9+/=]+' $REPORT | cut -d' ' -f3 | base64 -d > client/engine/core/src/main/resources/$STYLES/$style/art.pb"
        }
        if (stale.isNotEmpty()) fail("the kit draws differently from its art.pb, take the new one from the report:\n${stale.joinToString("\n")}")
    }
}
