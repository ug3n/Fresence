package app.fresence.client.tiles

import app.fresence.client.testEnv
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TileCostTest {
    private val over = "a canvas over 640.0 units"

    private suspend fun TestScope.costly(code: String, source: String? = null): List<TileFinding> {
        TileApi.builtAs("0-dev")
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("wide", code, source = source))
        return put.findings.filter { it.problem is TileLook.CostlyCanvas }
    }

    private fun List<TileFinding>.reasons() = map { (it.problem as TileLook.CostlyCanvas).reason }

    private fun wideWhen(condition: String) = "({ nodes: [canvas(0, 0, $condition ? 700 : 72, 72, c => {}, { id: 'art' })] })"

    @Test
    fun aCanvasNoViewerDrawsIsReportedToTheAuthor() = runTest {
        assertEquals(listOf(over), costly("tile({ api: 2, render: () => ${wideWhen("true")} });").reasons())
    }

    @Test
    fun aCanvasThatCostsTooMuchOnlyWithAnInputGoneIsReported() = runTest {
        val code = "tile({ api: 2, sample: { gpu: { load: 3 } }, render: ({ data }) => ${wideWhen("data.gpu?.load === undefined")} });"

        val found = costly(code, source = "source({ needs: { gpu: { shell: 'gpu' } } });")

        assertEquals(listOf(over), found.reasons())
        assertEquals(setOf("without gpu"), found.flatMap { it.seen }.map { it.state }.toSet())
    }

    @Test
    fun aCanvasThatCostsTooMuchOnlyLaterInATrackIsReported() = runTest {
        val now = testEnv().clock.now().toEpochMilliseconds()
        val track = "{ playing: true, title: 'Song', length: 7200000, position: 60000, positionAt: $now }"
        val code = "tile({ api: 2, sample: { media: $track }, render: ({ data }) => ${wideWhen("data.media.position > 3600000")} });"

        assertEquals(listOf(over), costly(code, source = "source({ needs: { media: { app: 'media' } } });").reasons())
    }
}
