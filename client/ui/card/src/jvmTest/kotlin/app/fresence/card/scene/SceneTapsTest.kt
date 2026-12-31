package app.fresence.card.scene

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import fresence.content.v1.Num
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Tap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import fresence.content.v1.Scene as WireScene

private fun num(value: Float) = Num(value_ = value)

private val TILE = Size(152f, 72f)

class SceneTapsTest {
    private fun boxes(vararg nodes: SceneNode): List<Rect> =
        checkNotNull(sceneOf(WireScene(nodes = nodes.toList()))).tapTargets({ text, _ -> text.length * 0.5f }, 0).map { it.box }

    private fun dot(x: Float, y: Float, side: Float, tap: Tap? = Tap(act = "a")) =
        SceneNode(x = num(x), y = num(y), shape = SceneShape(w = num(side)), tap = tap)

    @Test
    fun aSmallNodeGetsTheLeastAreaAroundItsCentre() {
        val box = boxes(dot(76f, 36f, 10f)).single()
        assertEquals(Rect(71f, 31f, 81f, 41f), box)
        assertEquals(Rect(52f, 12f, 100f, 60f), hitBox(box, 48f, TILE))
    }

    @Test
    fun aTextTooLongForTheTileIsFittedAndNotCutAtTheEdge() {
        fun long(x: Float, align: String) =
            SceneNode(x = num(x), y = num(60f), tap = Tap(act = "a"), text = SceneText(text = "1234567890123", size = num(40f), align = align))
        val all = boxes(long(16f, ""), long(100f, "center"), long(140f, "end"))
        assertEquals(listOf(16f to 148f, 52f to 148f, 4f to 140f), all.map { it.left to it.right })
    }

    @Test
    fun aLinkTheViewerDoesNotOpenTakesNoTap() {
        fun targets(tap: Tap) = boxes(dot(76f, 36f, 10f, tap)).size
        assertEquals(1, targets(Tap(open_ = "https://a.example/")))
        assertEquals(0, targets(Tap(open_ = "http://a.example/")))
        assertEquals(0, targets(Tap(act = "a", open_ = "https://a.example/")))
        assertNull(checkNotNull(sceneOf(WireScene(tap = Tap(open_ = "javascript:x")))).tap)
    }

    @Test
    fun aNodeAtTheEdgeKeepsItsAreaInsideTheTile() {
        assertEquals(Rect(104f, 0f, 152f, 48f), hitBox(boxes(dot(148f, 4f, 8f)).single(), 48f, TILE))
    }

    @Test
    fun aRotatedGroupTakesTheBoundsOfWhatItHolds() {
        val group = SceneNode(x = num(50f), y = num(30f), rotate = num(90f), tap = Tap(act = "a"), group = SceneGroup(listOf(dot(20f, 0f, 10f, null))))
        val box = boxes(group).single()
        assertEquals(listOf(45f, 45f, 55f, 55f), listOf(box.left, box.top, box.right, box.bottom).map { kotlin.math.round(it) })
    }
}
