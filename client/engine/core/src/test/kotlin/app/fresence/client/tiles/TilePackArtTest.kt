package app.fresence.client.tiles

import app.fresence.client.tiles.drawings.merged
import app.fresence.protocol.CANVAS_DEPTH_MAX
import app.fresence.protocol.CANVAS_OPS_MAX
import app.fresence.protocol.CANVAS_SEGMENTS_MAX
import fresence.content.v1.CanvasOp
import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private const val SUN = "c.fill(circle(10, 10, 8), '#ffb01f'); c.ribbon('M0 20L20 20', [1, 2], '#14110f');"
private const val DOTS = "c.fill(rect(0, 0, 20, 20), c.pattern(4, 4, p => p.fill(circle(2, 2, 1), '#14110f')));"

private fun canvases(vararg drawings: Pair<String, String>, style: String = "glass@1") =
    drawings.joinToString(prefix = "tile({ name: 'T', style: '$style', look: 'own', sample: {}, render: t => [", postfix = "] });") { (id, commands) ->
        "canvas(0, 0, t.w, t.h, c => { $commands }, { id: '$id' })"
    }

private fun runner(code: String) = TileRunner("a", code, runBudget = 10.seconds)

private suspend fun drawn(code: String): TileArt = assertIs<TileResult.Ok<TileArt>>(runner(code).draw(TileInput(4, 2, NOW)), code).value

private suspend fun pack(vararg drawings: Pair<String, String>) = PackArt("glass@1", drawn(canvases(*drawings)))

private suspend fun placed(pack: PackArt, commands: String, style: String = "glass@1"): TileResult<TileArt> {
    val printed = assertIs<TileResult.Ok<*>>(runner(canvases("live" to commands, style = style)).printed(TileInput(4, 2, NOW)), commands).value
    return tileArt(printed.toString(), 4, 2, packs = { pack.takeIf { pack -> pack.style == it } })
}

private suspend fun art(pack: PackArt, commands: String): TileArt = assertIs<TileResult.Ok<TileArt>>(placed(pack, commands), commands).value

private suspend fun refusal(pack: PackArt, commands: String, style: String = "glass@1"): String {
    val failed = assertIs<TileResult.Failed>(placed(pack, commands, style), commands)
    return assertIs<TileProblem.Thrown>(failed.problem).message
}

private fun TileArt.ops(): List<CanvasOp> = sizes.single().scene!!.nodes.single().canvas!!.ops

class TilePackArtTest {
    @Test
    fun aPlacedDrawingIsTheSameArtAsOneDrawnInTheRun() = runTest {
        for (commands in listOf(SUN, DOTS)) {
            val under = "c.fill(rect(0, 0, 9, 9), 'primary');"
            val live = drawn(canvases("live" to "$under c.group(() => { c.translate(5, 6); $commands });"))
            val pack = pack("first" to "c.fill('M0 0L3 3L0 3Z', 'primary');", "ready" to commands)

            val placed = art(pack, "$under c.art('ready', 5, 6);")

            assertEquals(live.ops().last().group!!.dx, placed.ops().last().group!!.dx)
            assertEquals(merged(listOf(live)).shape(), placed.shape(), commands)
        }
    }

    private fun TileArt.shape(): List<Any?> {
        fun List<CanvasOp>.verbs(): List<Any?> = map { op ->
            val index = op.fill?.outline ?: op.ribbon?.outline
            val paint = op.fill?.paint
            listOf(index?.let(outlines::get), op.ribbon?.widths, paint?.color, paint?.pattern?.ops?.verbs(), op.group?.dy, op.group?.ops?.verbs())
        }
        return ops().verbs()
    }

    @Test
    fun aPlaceCarriesItsScaleAndItsColours() = runTest {
        val art = art(pack("sun" to SUN), "c.art('sun', 1, 2, { scale: 0.5, paints: { '#ffb01f': 'tertiary' } });")

        val group = art.ops().single().group!!
        assertEquals(listOf<Float?>(1f, 2f, 0.5f, 0.5f), listOf(group.dx, group.dy, group.scale_x, group.scale_y))
        assertEquals("tertiary", group.ops.first().fill!!.paint!!.color)
        assertEquals("#14110f", group.ops.last().ribbon!!.paint!!.color)
    }

    @Test
    fun theOutlinesOfADrawingPlacedTwiceAreSentOnceAndOnlyTheOnesInUse() = runTest {
        val art = art(pack("moon" to "c.fill(circle(3, 3, 3), '#000000');", "sun" to SUN), "c.art('sun'); c.art('sun', 40);")

        assertEquals(2, art.outlines.size)
    }

    @Test
    fun readyLinesJoinedIntoOnePathLieWhereAGroupWouldPutThem() = runTest {
        val pack = pack("letters" to "c.ribbon('M0 0L10 0', [1], '#14110f'); c.fill('M0 0L0 10Z', '#14110f');")

        val word = "const word = c.joined('letters', [1, 5, 6, 1, 2, 0, 0, 20, 30, 2, 1, 90]);"
        val art = art(pack, "$word c.stroke(word, 'primary'); c.ribbon(word, [2], 'primary');")

        val outline = art.outlines.single()
        assertEquals("MLZML", outline.verbs)
        assertEquals(listOf(50, 60, 0, 200, 150, 40, 0, 200), outline.steps)
        assertEquals(listOf(0, 0), listOf(art.ops()[0].stroke!!.outline, art.ops()[1].ribbon!!.outline))
    }

    @Test
    fun aJoinedPathOfWhatIsNotReadyOrTooLongIsRefused() = runTest {
        val pack = pack("letters" to "c.fill('M0 0L0 10Z', '#14110f');")
        fun joined(name: String, parts: String) = "c.fill(c.joined('$name', $parts), 'primary');"

        assertContains(refusal(pack, joined("signs", "[0, 0, 0, 1, 1, 0]")), "no ready drawing \"signs\"")
        assertContains(refusal(pack, joined("letters", "[1, 0, 0, 1, 1, 0]")), "no outline 1 in the ready drawing")
        assertContains(refusal(pack, joined("letters", "[0, 0, 0, 1]")), "a part is 6 numbers")
        assertContains(refusal(pack, joined("letters", "[0, 1e9, 0, 1, 1, 0]")), "too far")
        assertContains(refusal(pack, joined("letters", "Array.from({ length: 6 * $CANVAS_SEGMENTS_MAX }, () => 0)")), "segments")
    }

    @Test
    fun anUnknownNameIsRefusedWithTheNamesThereAre() = runTest {
        val message = refusal(pack("sun" to SUN, "moon" to SUN), "c.art('sea');")

        assertContains(message, "no ready drawing \"sea\" in glass@1, there is sun, moon")
    }

    @Test
    fun aTileCannotPlaceADrawingOfAnotherPack() = runTest {
        val pack = pack("sun" to SUN)

        for (name in listOf("sun", "glass@1/sun", "../glass@1/sun")) {
            assertContains(refusal(pack, "c.art('$name');", style = "material@1"), "no ready drawing \"$name\", the style of the tile has none")
        }
    }

    @Test
    fun aPlacedDrawingCountsInTheBoundsOfACanvas() = runTest {
        val many = "for (let i = 0; i < ${CANVAS_OPS_MAX / 2}; i++) c.fill(rect(0, 0, 1, 1), 'primary');"
        val long = "const d = path().M(0, 0); for (let i = 0; i < ${CANVAS_SEGMENTS_MAX / 2 - 2}; i++) d.L(i % 50, 1); c.fill(d, 'primary');"
        val deep = "for (let i = 0; i < ${CANVAS_DEPTH_MAX / 2}; i++) { c.translate(1, 0); c.fill(rect(0, 0, 1, 1), 'primary'); }"
        val pack = pack("many" to many, "long" to long, "deep" to deep, "dots" to DOTS)

        art(pack, "c.art('many');")
        assertContains(refusal(pack, "c.art('many'); c.art('many');"), "commands")
        art(pack, "c.art('long');")
        assertContains(refusal(pack, "c.art('long'); c.art('long'); c.art('long');"), "segments")
        art(pack, "c.art('deep');")
        assertContains(refusal(pack, "$deep c.art('deep');"), "nested deeper")
        assertContains(refusal(pack, "c.fill(rect(0, 0, 9, 9), c.pattern(4, 4, p => p.art('dots')));"), "a pattern inside a pattern")
    }
}
