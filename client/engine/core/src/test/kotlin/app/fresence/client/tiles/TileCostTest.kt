package app.fresence.client.tiles

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TileCostTest {
    @Test
    fun aCanvasNoViewerDrawsIsReportedToTheAuthor() = runTest {
        TileApi.builtAs("0-dev")
        val code = "tile({ api: 2, render: () => ({ nodes: [canvas(0, 0, 700, 72, c => {}, { id: 'art' })] }) });"

        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("wide", code))

        assertEquals(
            listOf("a canvas over 640.0 units"),
            put.findings.map { it.problem }.filterIsInstance<TileLook.CostlyCanvas>().map { it.reason },
        )
    }
}
