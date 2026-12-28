package app.fresence.ui.layer

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

private const val STEPS = 20

private class Node : LayoutCoordinates {
    var x = 0f
    override var isAttached = true
    override val size = IntSize(10, 10)
    override val providedAlignmentLines = emptySet<AlignmentLine>()
    override val parentLayoutCoordinates: LayoutCoordinates? = null
    override val parentCoordinates: LayoutCoordinates? = null

    override fun windowToLocal(relativeToWindow: Offset) = relativeToWindow - Offset(x, 0f)

    override fun localToWindow(relativeToLocal: Offset) = relativeToLocal + Offset(x, 0f)

    override fun localToRoot(relativeToLocal: Offset) = localToWindow(relativeToLocal)

    override fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset) = error("no other node")

    override fun localBoundingBoxOf(sourceCoordinates: LayoutCoordinates, clipBounds: Boolean): Rect = error("no other node")

    override fun get(alignmentLine: AlignmentLine) = AlignmentLine.Unspecified
}

class NodePlaceTest {
    private val node = Node()
    private var reads = 0
    private val place = NodePlace(-1f) {
        reads++
        it.positionInRoot().x
    }

    private fun moveTo(x: Float) {
        node.x = x
        place.placed(node)
    }

    private fun writesWhile(block: () -> Unit): Int {
        var writes = 0
        val observer = Snapshot.registerGlobalWriteObserver { writes++ }
        block()
        observer.dispose()
        return writes
    }

    @Test
    fun aPlaceNobodyReadsIsNeitherWorkedOutNorWritten() {
        val writes = writesWhile { repeat(STEPS) { moveTo(it + 1f) } }
        assertEquals(0 to 0, reads to writes, "reads to writes")
        assertEquals(STEPS.toFloat(), place.value)
    }

    @Test
    fun aReaderIsToldOfEveryMove() {
        val follower by derivedStateOf { place.value }
        assertEquals(-1f, follower)
        repeat(STEPS) {
            moveTo(it + 1f)
            assertEquals(it + 1f, follower)
        }
    }

    @Test
    fun aReaderOfANodePlacedWhereItStoodIsLeftAlone() {
        moveTo(5f)
        assertEquals(5f, place.value)
        assertEquals(0, writesWhile { repeat(STEPS) { moveTo(5f) } })
    }

    @Test
    fun aClearedPlaceIsNowhereUntilTheNodeIsPlacedAgain() {
        moveTo(5f)
        val follower by derivedStateOf { place.value }
        assertEquals(5f, follower)
        place.clear()
        assertEquals(-1f, follower)
        moveTo(5f)
        assertEquals(5f, follower)
    }

    @Test
    fun aPlaceKeepsWhereItsNodeWasLastReadOnceTheNodeIsGone() {
        moveTo(5f)
        assertEquals(5f, place.value)
        moveTo(6f)
        node.isAttached = false
        assertEquals(6f, place.value)
    }
}
