package app.fresence.model.scene

import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneSizes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun sizes(vararg held: Pair<Int, Int>) =
    SceneSizes(held.map { (cols, rows) -> SceneDrawing(tile = "gpu", cols = cols, rows = rows, scene = Scene(plate = "${cols}x$rows")) })

class SceneSizesTest {
    private fun SceneSizes.picked(cols: Int, rows: Int) = sceneFor(TileSize(cols, rows))?.plate

    @Test
    fun aWidgetDrawsTheSceneOfItsOwnSize() {
        assertEquals("4x2", sizes(2 to 1, 4 to 2, 4 to 1).picked(4, 2))
    }

    @Test
    fun aResizedWidgetDrawsTheClosestWidthUntilItsOwnArrives() {
        assertEquals("4x1", sizes(1 to 1, 4 to 1).picked(3, 2))
        assertEquals("2x1", sizes(2 to 1, 4 to 2).picked(1, 1))
        assertEquals("4x2", sizes(2 to 2, 4 to 2).picked(3, 2))
        assertNull(sizes().picked(2, 1))
    }
}
