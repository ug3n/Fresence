package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.Layout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 481L
private const val DROPS = 300

class EditorStaleDropTest : MainClockTest() {
    private fun TestScope.state(layout: Layout): EditorState {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = layout.row, detail = layout.detail) }
        return closing(EditorState(agent, emptyList(), null)).also { runCurrent() }
    }

    private class Seen(layout: Layout) {
        val shown = layout.fitted()
    }

    private fun EditorState.seen() = Seen(ui.layout)

    private fun fuzz(layout: Layout, seed: Long) = runTestOnMain {
        val editor = state(layout)
        val random = Random(seed)
        val views = mutableListOf(editor.seen())
        repeat(DROPS) {
            val view = views[random.nextInt(maxOf(0, views.size - 3), views.size)]
            val tiles = view.shown.row
            if (tiles.isEmpty()) return@repeat
            val index = random.nextInt(tiles.size)
            val next = tiles.resized(index, GridSize(random.nextInt(1, 5), random.nextInt(1, 3)), GridKind.ROW) ?: return@repeat
            val after = view.shown.copy(row = next)
            editor.submit(EditorEdit.Tiles(view.shown, after))
            if (random.nextInt(3) > 0) views += editor.seen()
            val ids = editor.ui.layout.ids
            assertTrue(ids.none { it.isEmpty() })
            assertEquals(ids.size, ids.toSet().size)
        }
    }

    @Test
    fun quickRepeatedResizeDropsOnTheOnlyTileDoNotCrashTheEditor() = repeat(20) { fuzz(Layout(row = listOf(clockTile(cols = 4, rows = 2))), SEED + it) }

    @Test
    fun quickRepeatedResizeDropsWithAHiddenTileDoNotCrashTheEditor() = repeat(20) {
        val hidden = clockTile(label = "hidden").copy(place = null)
        fuzz(Layout(row = listOf(clockTile(cols = 2, rows = 1), clockTile(col = 2, label = "b"), hidden)), SEED + it)
    }

    @Test
    fun quickRepeatedResizeDropsWithAnOverflowingTileDoNotCrashTheEditor() = repeat(20) {
        val over = clockTile(col = 3, row = 0, cols = 2, rows = 1, label = "over")
        fuzz(Layout(row = listOf(clockTile(cols = 2, rows = 1), clockTile(col = 2, label = "b"), over)), SEED + it)
    }
}
