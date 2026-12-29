package app.fresence.ui.factory

import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class TileWaitTest {
    private val start = Instant.fromEpochSeconds(0)

    private fun drawing(tile: String = "a", called: Instant? = null, looking: Boolean = false) =
        TileWaitEvent.Ran(TileRun.Drawing(tile, "Helper", start, calledAt = called, looking = looking), card = false)

    private fun made(tile: String = "a", card: Boolean = false) = TileWaitEvent.Ran(TileRun.Made(tile, "Helper", card), card = false, name = "Cups")

    private val gone = TileWaitEvent.Ran(null, card = false)

    private val failed = TileWaitEvent.Ran(TileRun.Failed("a", "Helper", outOfTime = false, signedOut = false), card = false)

    private val wait = TileWait.Drawing("a", "Helper", start, DrawStage.READING)

    private val folded = wait.copy(folded = true)

    private val ready = TileWait.Made("a", "Cups", folded = false)

    @Test
    fun everyEdgeOfTheWait() {
        val edges = listOf(
            Triple(TileWait.Quiet, drawing(), wait),
            Triple(TileWait.Quiet, made(), TileWait.Quiet),
            Triple(TileWait.Quiet, TileWaitEvent.Fold, TileWait.Quiet),
            Triple(TileWait.Quiet, TileWaitEvent.Seen, TileWait.Quiet),
            Triple(wait, drawing(called = start), wait.copy(stage = DrawStage.DRAWING)),
            Triple(wait, drawing(called = start, looking = true), wait.copy(stage = DrawStage.LOOKING)),
            Triple(wait, TileWaitEvent.Fold, folded),
            Triple(wait, TileWaitEvent.Seen, wait),
            Triple(folded, TileWaitEvent.Unfold, wait),
            Triple(folded, drawing(called = start), folded.copy(stage = DrawStage.DRAWING)),
            Triple(folded, drawing("b"), wait.copy(tile = "b")),
            Triple(wait, made(), ready),
            Triple(folded, made(), ready.copy(folded = true)),
            Triple(wait, made(card = true), TileWait.Quiet),
            Triple(wait, made("b"), TileWait.Quiet),
            Triple(wait, gone, TileWait.Quiet),
            Triple(wait, failed, TileWait.Quiet),
            Triple(wait, TileWaitEvent.Ran(drawing().run, card = true), TileWait.Quiet),
            Triple(ready, made(), ready),
            Triple(ready, gone, ready),
            Triple(ready, failed, ready),
            Triple(ready, TileWaitEvent.Fold, ready),
            Triple(ready, TileWaitEvent.Unfold, ready),
            Triple(ready, TileWaitEvent.Seen, TileWait.Quiet),
            Triple(ready, drawing("b"), wait.copy(tile = "b")),
        )
        val sketch = TileSketch(-1, -1, emptyList())
        val sketched = TileWaitEvent.Ran(TileRun.Drawing("a", "Helper", start, sketch = sketch), card = false)
        assertEquals(wait.copy(folded = true, sketch = sketch), folded.on(sketched))
        edges.forEach { (from, event, to) -> assertEquals(to, from.on(event), "$from on $event") }
    }
}
