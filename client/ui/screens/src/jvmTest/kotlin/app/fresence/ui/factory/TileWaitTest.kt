package app.fresence.ui.factory

import app.fresence.model.scene.TileRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class TileWaitTest {
    private val start = Instant.fromEpochSeconds(0)

    private fun drawing(tile: String = "a", fresh: Boolean = true) = TileWaitEvent.Ran(TileRun.Drawing(tile, "Helper", start), card = false, fresh = fresh)

    private fun made(tile: String = "a", card: Boolean = false) =
        TileWaitEvent.Ran(TileRun.Made(tile, "Helper", card), card = false, name = "Cups", fresh = false)

    private val gone = TileWaitEvent.Ran(null, card = false)

    private val failed = TileWaitEvent.Ran(TileRun.Failed("a", "Helper", outOfTime = false, signedOut = false), card = false)

    private val wait = TileWait.Drawing("a", fresh = true)

    private val ready = TileWait.Made("a", "Cups", fresh = true)

    @Test
    fun everyEdgeOfTheWait() {
        val edges = listOf(
            Triple(TileWait.Quiet, drawing(), wait),
            Triple(TileWait.Quiet, drawing(fresh = false), wait.copy(fresh = false)),
            Triple(TileWait.Quiet, made(), TileWait.Quiet),
            Triple(TileWait.Quiet, TileWaitEvent.Seen, TileWait.Quiet),
            Triple(wait, drawing(), wait),
            Triple(wait, drawing(fresh = false), wait.copy(fresh = false)),
            Triple(wait.copy(fresh = false), drawing(), wait.copy(fresh = false)),
            Triple(wait.copy(fresh = false), drawing("b"), wait.copy(tile = "b")),
            Triple(wait, TileWaitEvent.Seen, wait),
            Triple(wait, drawing("b"), wait.copy(tile = "b")),
            Triple(wait, made(), ready),
            Triple(wait.copy(fresh = false), made(), ready.copy(fresh = false)),
            Triple(wait, made(card = true), TileWait.Quiet),
            Triple(wait, made("b"), TileWait.Quiet),
            Triple(wait, gone, TileWait.Quiet),
            Triple(wait, failed, TileWait.Quiet),
            Triple(wait, TileWaitEvent.Ran(drawing().run, card = true), TileWait.Quiet),
            Triple(ready, made(), ready),
            Triple(ready, gone, ready),
            Triple(ready, failed, ready),
            Triple(ready, TileWaitEvent.Seen, TileWait.Quiet),
            Triple(ready, drawing("b"), wait.copy(tile = "b")),
        )
        edges.forEach { (from, event, to) -> assertEquals(to, from.on(event), "$from on $event") }
    }

    @Test
    fun aRequestOfNoKindTurnsNoGalleryToATileUntilItIsNamedOne() {
        val unnamed = TileWait.Quiet.on(drawing().copy(named = false))
        assertEquals(null, unnamed.newTile)
        assertEquals("a", unnamed.on(drawing()).newTile)
    }
}
