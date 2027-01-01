package app.fresence.client.tiles

import app.fresence.model.SceneBound
import app.fresence.protocol.CANVAS_CHARS_MAX
import app.fresence.protocol.CANVAS_OPS_MAX
import fresence.content.v1.CanvasBlend
import fresence.content.v1.CanvasOp
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import fresence.content.v1.TileArt
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L

private fun program(render: String) = "tile({ name: 'T', render(input) {\n$render\n} });"

private fun drawing(commands: String) = program("return { nodes: [canvas(0, 0, 152, 72, c => {\n$commands\n}, { id: 'art' })] };")

private fun handBuilt(ops: String) = program("return { nodes: [{ k: 'canvas', id: 'art', w: 152, h: 72, ops: $ops }] };")

// These tests are about what a drawing may hold, so a loaded machine must not turn a refusal into a timeout.
private suspend fun result(code: String) = TileRunner("a", code, runBudget = 10.seconds).draw(TileInput(2, 1, NOW))

private suspend fun art(code: String): TileArt = assertIs<TileResult.Ok<TileArt>>(result(code)).value

private fun TileArt.canvas(): SceneCanvas = sizes.single().scene!!.nodes.firstNotNullOf { it.canvas }

private suspend fun ops(commands: String): List<CanvasOp> = art(drawing(commands)).canvas().ops

private suspend fun problem(code: String): TileProblem = assertIs<TileResult.Failed>(result(code), code).problem

private suspend fun thrown(code: String): TileProblem.Thrown = assertIs<TileProblem.Thrown>(problem(code), code)

class TileCanvasTest {
    @Test
    fun aProgramWithApiRunsInADevelopmentBuildOnly() = runTest {
        val code = "tile({ api: 2, name: 'T', render() { return { nodes: [] }; } });"

        val released = assertIs<TileResult.Failed>(TileRunner("a", code, newApi = false).draw(TileInput(2, 1, NOW))).problem
        assertTrue(assertIs<TileProblem.Thrown>(released).message.contains("development build"), released.toString())
        assertIs<TileResult.Failed>(TileRunner("a", code, newApi = false).describe(NOW))
        assertIs<TileResult.Ok<TileArt>>(TileRunner("a", code, newApi = true).draw(TileInput(2, 1, NOW)))
    }

    @Test
    fun trackedTextCarriesItsSpacingAndMeasureCountsOneGapLessThanTheLetters() = runTest {
        val wider = "Math.round(c.measure('abc', { letterSpacing: 4 }) - c.measure('abc'))"
        val art = art(drawing("c.text(String($wider), 0, 10, { letterSpacing: 4 });"))

        val text = art.sizes.single().scene!!.nodes.single().canvas!!.ops.single().text!!
        assertEquals("8" to 4f, text.text to text.letter_spacing)
    }

    @Test
    fun aDrawingGivesOneSizeWithItsCommandsAndOutlines() = runTest {
        val art = art(drawing("c.fill(rect(2, 3, 10, 5), 'primary');\nc.stroke('M2 3h10v5h-10z', 'outline', { width: 2, cap: 'butt' });"))

        val size = art.sizes.single()
        assertEquals(2 to 1, size.cols to size.rows)
        val node = size.scene!!.nodes.single()
        assertEquals("art", node.id)
        assertEquals(76f to 36f, node.x!!.value_ to node.y!!.value_)
        assertEquals(152f to 72f, node.canvas!!.w to node.canvas!!.h)
        assertEquals(listOf(Outline(verbs = "MLLLZ", steps = listOf(20, 30, 100, 0, 0, 50, -100, 0))), art.outlines)
        val (fill, stroke) = node.canvas!!.ops
        assertEquals("primary", fill.fill!!.paint!!.color)
        assertEquals(0, stroke.stroke!!.outline)
        assertEquals(2f, stroke.stroke!!.width)
    }

    @Test
    fun equalOutlinesAreKeptOnceAndAStepAfterZGoesFromTheStartOfItsContour() = runTest {
        val paths = listOf("'M1 1h4v4z m1 0 h1'", "path('M1 1h4v4z').M(2, 1).L(3, 1)", "'M2 2h4'", "'M1 2h4'")
        val art = art(drawing(paths.joinToString("\n") { "c.fill($it, 'primary');" }))

        assertEquals(listOf("MLLZML", "ML", "ML"), art.outlines.map { it.verbs })
        assertEquals(listOf(10, 10, 40, 0, 0, 40, -30, -40, 10, 0), art.outlines.first().steps)
        assertEquals(listOf(0, 0, 1, 2), art.canvas().ops.map { it.fill!!.outline })
    }

    @Test
    fun anArcIsWrittenAsCurvesAndEveryPathCommandIsRead() = runTest {
        val art = art(drawing("c.fill(circle(10, 10, 10), 'primary');\nc.fill('m1,1l2 0 0 2q1 1 2 0t2 0c1 1 2 1 3 0s2-1 3 0a2 2 0 013 3z', 'primary');"))

        val (circle, path) = art.outlines
        assertEquals("MCCCCZ", circle.verbs)
        assertEquals(listOf(0, 100), circle.steps.take(2))
        val half = circle.steps.chunked(2).take(7).reduce { a, b -> listOf(a[0] + b[0], a[1] + b[1]) }
        assertEquals(listOf(200, 100), half)
        assertTrue(path.verbs.startsWith("MLLQQCCC"), path.verbs)
        assertTrue(path.verbs.endsWith("Z"), path.verbs)
    }

    private fun counting(nodes: String, chars: String = "0123456789:") = """
        tile({
          name: 'T',
          glyphs: {
            hand: {
              height: 10,
              draw: Object.fromEntries([...'$chars'].map(char => [char, { advance: 6, draw(c) { c.fill(rect(0, -10, 5, 10), 'primary'); } }])),
            },
          },
          render() { return { nodes: $nodes }; },
        });
    """

    @Test
    fun aTextInGlyphsBringsItsSetAndItsOutlines() = runTest {
        val art = art(counting("[group(0, 0, [text('1:05', 10, 40, 20, { glyphs: 'hand' })])]"))

        val set = art.glyphs.single()
        assertEquals("hand" to 10f, set.name to set.height)
        assertEquals("0123456789:", set.glyphs.joinToString("") { it.char })
        val glyph = set.glyphs.first()
        assertEquals(6f, glyph.advance)
        assertEquals("primary", glyph.ops.single().fill!!.paint!!.color)
        assertEquals("MLLLZ", art.outlines[glyph.ops.single().fill!!.outline].verbs)
        val node = art.sizes.single().scene!!.nodes.single().group!!.children.single()
        assertEquals("hand", node.text!!.glyphs)
        assertEquals("", art.published().nodes.single().group!!.children.single().text!!.glyphs)
        assertTrue(art.keepsBack())
    }

    private fun tapping(tap: String) = program("return { nodes: [text('a', 10, 40, 20, { tap: $tap })] };")

    @Test
    fun oneIdForTwoCanvasesFailsTheRender() = runTest {
        val two = "return { nodes: [canvas(0, 0, 72, 72, c => {}, { id: 'art' }), canvas(80, 0, 72, 72, c => {}, { id: 'art' })] };"

        assertEquals("canvas: two canvases have the id \"art\", give each its own", thrown(program(two)).message)
    }

    @Test
    fun aTapThatOpensAnythingButAWebPageOrAPhoneNumberFailsTheRender() = runTest {
        val art = art(tapping("{ open: 'https://a.example/?q=' + encodeURIComponent('é') }"))
        assertEquals("https://a.example/?q=%C3%A9", art.sizes.single().scene!!.nodes.single().tap!!.open_)

        val refused = tapping("{ open: 'http://a.example/' }")
        assertTrue(thrown(refused).message.contains("cannot open"))
        assertIs<TileResult.Failed>(TileRunner("a", refused).render(TileInput(2, 1, NOW)))
        thrown(program("return { tap: { open: 'file:///etc/hosts' }, nodes: [] };"))
        listOf("{ open: '' }", "{ open: 1 }", "{ open: 'tel:+1', act: 'a' }").forEach { thrown(tapping(it)) }
    }

    @Test
    fun aLinkNotOpenedToFriendsIsNotPublished() = runTest {
        val art = art(
            program(
                """
                return {
                  nodes: [group(0, 0, [
                    text('a', 10, 40, 20, { tap: { open: 'tel:+1' } }),
                    text('b', 60, 40, 20, { tap: { open: 'tel:+2', friends: true } }),
                  ])],
                  back: { nodes: [text('c', 10, 40, 20, { tap: { open: 'tel:+3' } })] },
                };
                """,
            ),
        )

        assertEquals(listOf("tel:+2"), art.published().taps().map { it.open_ })
        assertEquals(listOf("tel:+1", "tel:+2", "tel:+3"), art.sizes.single().scene!!.taps().map { it.open_ })
        assertTrue(art.keepsBack())
        assertNull(art(program("return { tap: { open: 'tel:+4' }, nodes: [] };")).published().tap)
    }

    @Test
    fun aSetNoTextNamesIsNotSent() = runTest {
        assertEquals(emptyList(), art(counting("[text('1', 10, 40, 20)]")).glyphs)
    }

    @Test
    fun aMissingSetOrDigitIsAnErrorOfTheProgram() = runTest {
        assertTrue(thrown(counting("[text('1', 1, 1, 9, { glyphs: 'brush' })]")).message.contains("no set \"brush\""))
        assertTrue(thrown(counting("[text('1', 1, 1, 9, { glyphs: 'hand' })]", "012345678:")).message.contains("has no \"9\""))
        assertTrue(thrown(counting("[text('1', 1, 1, 9, { glyphs: 'hand' })]", "0123456789:a")).message.contains("not \"a\""))
    }

    @Test
    fun transformsNestAndEndWithTheirGroup() = runTest {
        val ops = ops(
            """
            c.group(c => {
              c.translate(5, 6);
              c.rotate(30, 10, 10);
              c.fill(rect(0, 0, 4, 4), 'primary');
              c.scale(2);
              c.clip(rect(0, 0, 4, 4), { out: true });
              c.fill(rect(0, 0, 4, 4), 'primary');
            });
            c.fill(rect(0, 0, 4, 4), 'primary');
            """,
        )

        val (moved, after) = ops
        val outer = moved.group!!
        assertEquals(Triple(15f, 16f, 30f), Triple(outer.dx, outer.dy, outer.turn))
        val back = outer.ops.single().group!!
        assertEquals(-10f to -10f, back.dx to back.dy)
        val (first, scaled) = back.ops
        assertTrue(first.fill != null)
        assertEquals(2f, scaled.group!!.scale_x)
        assertTrue(scaled.group!!.clip!!.out_)
        assertTrue(after.fill != null)
    }

    @Test
    fun whatWasDrawnBeforeAMoveStaysInTheCanvas() = runTest {
        val (before, moved) = ops("c.fill(rect(0, 0, 4, 4), 'primary');\nc.translate(1, 0);\nc.fill(rect(0, 0, 4, 4), 'primary');")

        assertTrue(before.fill != null)
        assertTrue(moved.group!!.ops.single().fill != null)
    }

    @Test
    fun anEnlargedOutlineAndOneInAPatternTakeFinerSteps() = runTest {
        val art = art(
            drawing(
                "c.scale(3);\nc.fill('M0 0L1 1', 'primary');\n" +
                    "c.fill(rect(0, 0, 9, 9), c.pattern(4, 4, p => p.fill('M0 0L1 1', 'primary')));",
            ),
        )

        assertEquals(listOf(30, 300, 30), art.outlines.map { it.per_unit })
    }

    @Test
    fun paintsLayersMasksTextAndBitmapsReachTheWire() = runTest {
        val ops = ops(
            """
            c.background(c.linear(0, 0, 0, 72, ['#000000', '#ffffff']));
            c.layer({ alpha: 0.5, blend: 'soft-light', backdrop: { blur: 4, lens: { x: 0, y: 0, w: 9, h: 9, r: 2 } } }, c => {
              c.shadow(rect(1, 1, 5, 5), { blur: 3 });
              c.innerShadow(rect(1, 1, 5, 5), { dy: 2 });
            });
            c.mask(c => c.ribbon('M0 0L9 9', [1, 3], c.radial(1, 1, 5, ['primary', 'error'])), c => c.fill(ellipse(4, 4, 3, 2), c.noise()));
            c.text('hi', 4, 20, { size: 12, align: 'center', base: 'middle', outline: { color: 'surface', width: 2 } });
            c.textOnPath('round', poly([0, 0, 9, 0, 9, 9], false), { offset: 2 });
            c.bitmap(0, 0, 2, ['0.', '.1'], ['primary', 'error']);
            c.fill(path().add('M0 0L9 9'), c.sweep(4, 4, [[0, 'primary'], [1, 'error']]));
            """,
        )

        assertEquals(listOf(0f, 1f), ops[0].fill!!.paint!!.gradient!!.stops.map { it.at })
        val layer = ops[1].layer!!
        assertEquals(CanvasBlend.CANVAS_BLEND_SOFT_LIGHT, layer.effects!!.blend)
        assertEquals(2f, layer.backdrop!!.lens!!.radius)
        assertEquals(listOf(false, true), layer.ops.map { it.shade!!.inner_ })
        val mask = ops[2].mask!!
        assertEquals(listOf(1f, 3f), mask.content.single().ribbon!!.widths)
        assertEquals(1.5f, mask.mask.single().fill!!.paint!!.noise!!.size)
        assertEquals("surface", ops[3].text!!.rim)
        assertEquals(2f, ops[4].text!!.path!!.offset)
        assertEquals(listOf<Byte>(1, 0, 0, 2), ops[5].bitmap!!.cells.toByteArray().toList())
        assertTrue(ops[6].fill!!.paint!!.gradient!!.sweep != null)
    }

    @Test
    fun aDrawingOverTheByteBoundOfASceneStillPasses() = runTest {
        val art = art(drawing("for (let i = 0; i < 300; i++) c.fill(rect(i % 150, i % 70, 3, 3, 1), 'primary');"))

        assertEquals(300, art.canvas().ops.size)
        assertTrue(TileArt.ADAPTER.encodedSize(art) > app.fresence.protocol.SCENE_MAX_BYTES)
    }

    @Test
    fun theSameRenderGivesTheSameOutlinesAgain() = runTest {
        val runner = TileRunner("a", drawing("c.fill(rect(0, 0, 4, 4), 'primary');"))

        val first = runner.draw(TileInput(2, 1, NOW))

        assertEquals(first, runner.draw(TileInput(2, 1, NOW)))
        assertEquals(1, assertIs<TileResult.Ok<TileArt>>(first).value.outlines.size)
    }

    @Test
    fun rectAndPathKeepMakingNodesOutsideACanvas() = runTest {
        val art = art(
            program(
                "return { nodes: [canvas(0, 0, 9, 9, c => c.fill(rect(0, 0, 1, 1), 'primary'), { id: 'art' })," +
                    " rect(0, 0, 9, 9), path('M0 0L1 1', 0, 0)] };",
            ),
        )

        val (_, shape, path) = art.sizes.single().scene!!.nodes
        assertTrue(shape.shape != null)
        assertEquals("M0 0L1 1", path.path!!.d)
    }

    @Test
    fun aRenderIgnoresACanvas() = runTest {
        val scene = TileRunner("a", drawing("c.fill(rect(0, 0, 4, 4), 'primary');")).render(TileInput(2, 1, NOW))

        assertTrue(assertIs<TileResult.Ok<fresence.content.v1.Scene>>(scene).value.nodes.isEmpty())
    }

    @Test
    fun anErrorOfTheRecorderNamesItsLine() = runTest {
        val broken = thrown(drawing("c.translate(1, 1);\nc.fill(rect(0, 0, 0 / 0, 4), 'primary');"))

        assertEquals(4, broken.line, broken.message)
    }

    @Test
    fun aDrawingTheRecorderCannotReadFails() = runTest {
        val commands = listOf(
            "c.translate(1 / 0, 0);",
            "c.fill('M0 0 L', 'primary');",
            "c.fill('L1 1', 'primary');",
            "c.fill('M0 0 Z 1', 'primary');",
            "c.fill('M1e99 0', 'primary');",
            "c.fill(rect(0, 0, 1, 1), 5);",
            "c.text('a', 0, 0, { size: NaN });",
            "c.fill(rect(0, 0, 1, 1), c.pattern(2, 2, p => p.fill(rect(0, 0, 1, 1), p.pattern(1, 1, () => {}))));",
            "canvas(0, 0, 1, 1, () => {}, { id: 'in' });",
        )
        for (command in commands) thrown(drawing(command))
    }

    @Test
    fun aHandBuiltCanvasThatBreaksTheFormFails() = runTest {
        val broken = listOf(
            "null",
            "[null]",
            "[{ op: 'vanish' }]",
            "[{ op: 'group', dx: NaN, ops: [] }]",
            "[{ op: 'group', dx: '1', ops: [] }]",
            "[{ op: 'group', ops: {} }]",
            "[{ op: 'fill', outline: 0, paint: 'primary' }]",
            "[{ op: 'fill', outline: -1, paint: 'primary' }]",
            "[{ op: 'text', text: 7, x: 0, y: 0, size: 1, paint: 'primary' }]",
            "[{ op: 'bitmap', x: 0, y: 0, cell: 1, cols: 0, cells: [1], palette: ['primary'] }]",
            "[{ op: 'bitmap', x: 0, y: 0, cell: 1, cols: 1, cells: [2], palette: ['primary'] }]",
        )
        for (ops in broken) thrown(handBuilt(ops))
        thrown(program("return { nodes: [{ k: 'canvas', w: Infinity, h: 1, ops: [] }] };"))
        thrown(program("return { nodes: [], outlines: [] , get back() { return { nodes: [{ k: 'canvas' }] }; } };"))
    }

    @Test
    fun aDrawingOverABoundFails() = runTest {
        thrown(drawing("for (let i = 0; i < ${CANVAS_OPS_MAX + 1}; i++) c.fill(rect(0, 0, 1, 1), 'primary');"))
        thrown(drawing("c.text('x'.repeat(${CANVAS_CHARS_MAX + 1}), 0, 0);"))
        thrown(drawing("for (let i = 0; i < 20; i++) { c.translate(1, 0); c.fill(rect(0, 0, 1, 1), 'primary'); }"))
        thrown(drawing("const d = path().M(0, 0); for (let i = 0; i < 120; i++) d.L(i, 1);\nfor (let i = 0; i < 110; i++) c.fill(d, 'primary');"))
        thrown(drawing("c.bitmap(0, 0, 1, Array(200).fill('0'.repeat(100)), ['primary']);"))
        assertEquals(TileProblem.OverBound(null), problem(drawing("c.text('x'.repeat(600000), 0, 0);")))
        assertEquals(TileProblem.OverBound(SceneBound.NODES), problem(program("return { nodes: range(300, () => text('a', 0, 0, 9)) };")))
    }

    @Test
    fun deepNestingFailsAndDoesNotOverflow() = runTest {
        for (depth in listOf(40, 3_000, 100_000)) {
            val nested = "let ops = []; for (let i = 0; i < $depth; i++) ops = [{ op: 'group', ops }];"
            assertIs<TileResult.Failed>(result(program("$nested\nreturn { nodes: [{ k: 'canvas', w: 1, h: 1, ops }] };")), "$depth")
            val arrays = "let a = []; for (let i = 0; i < $depth; i++) a = [a];"
            assertIs<TileResult.Failed>(result(program("$arrays\nreturn { nodes: [{ k: 'canvas', w: 1, h: 1, ops: a }] };")), "$depth")
        }
    }
}
