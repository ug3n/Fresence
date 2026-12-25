package app.fresence.card.scene

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.motion.LoopTime
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val FRAME_S = 1f / 60f
private const val WALL = 1_000_000L

class ScenePlayerTest {
    private val colors = lightColorScheme()

    private fun player(shared: LoopTime? = null) =
        ScenePlayer(SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), emptyMap()), shared)

    private fun ScenePlayer.showNodes(vararg nodes: String, animate: Boolean = true) =
        show(parseScene("""{"w":152,"h":72,"nodes":[${nodes.joinToString(",")}]}"""), colors, WALL, animate)

    private fun ScenePlayer.run(frames: Int) = repeat(frames) { step(FRAME_S, true, WALL) }

    private fun ScenePlayer.value(id: String, key: String) = roots.single { it.id == id }.num(key, 0f, time)

    private fun shape(id: String, x: Int) = """{"k":"shape","id":"$id","x":$x}"""

    private fun line(x: Int) = """{"k":"line","id":"l","smooth":false,"points":[$x,0,${x + 10},0]}"""

    @Test
    fun aThirdSceneTakesOverANumberWithItsVelocity() {
        val player = player()
        player.showNodes(shape("a", 0))
        player.showNodes(shape("a", 100))
        player.run(8)
        val before = player.value("a", "x")
        player.run(1)
        val at = player.value("a", "x")

        player.showNodes(shape("a", 0))
        assertEquals(at, player.value("a", "x"), absoluteTolerance = 0.01f)
        player.run(1)

        assertTrue(at > before)
        assertTrue(player.value("a", "x") > at, "the number turned back at once")
    }

    @Test
    fun aThirdSceneTakesOverALineWithItsVelocity() {
        val player = player()
        player.showNodes(line(0))
        player.showNodes(line(100))
        player.run(8)
        fun head() = player.roots.single().points!!.points[0]
        val before = head()
        player.run(1)
        val at = head()

        player.showNodes(line(0))
        assertEquals(at, head(), absoluteTolerance = 0.01f)
        player.run(1)

        assertTrue(at > before)
        assertTrue(head() > at, "the line turned back at once")
    }

    @Test
    fun thePartsOfOneThingKeepTogetherWhileTheTileChangesItsSize() {
        val player = player()
        fun cactus(at: Int, times: Int, w: Int) = player.show(
            parseScene(
                """{"w":$w,"h":72,"nodes":[
                {"k":"path","id":"pot","x":$at,"y":$at,"d":"M0 0H${10 * times}L${8 * times} ${20 * times}H${2 * times}Z"},
                {"k":"line","id":"body","delay":200,"smooth":false,"points":[$at,0,$at,${10 * times}],"width":${10 * times}},
                {"k":"shape","id":"flower","x":$at,"y":0,"w":${10 * times}}]}""",
            ),
            colors,
            WALL,
        )

        fun parts(): List<Float> {
            fun node(id: String) = player.roots.single { it.id == id }
            val pot = node("pot").drawing.path(1f).getBounds()
            val line = node("body").points!!.points
            val grown = listOf(pot.width / 10, pot.height / 20, player.value("body", "width") / 10, line[line.size - 1] / 10, player.value("flower", "w") / 10)
            val moved = listOf(player.value("pot", "x"), player.value("pot", "y"), line[0], player.value("flower", "x"))
            return grown.map { it - 1 } + moved.map { it / 100 }
        }

        fun together(frames: Int) = List(frames) {
            player.run(1)
            parts().also { parts -> assertTrue(parts.max() - parts.min() < 0.01f, "frame $it: $parts") }.first()
        }
        cactus(at = 0, times = 1, w = 152)
        cactus(at = 100, times = 2, w = 320)

        val out = together(12)
        assertTrue(out.last() in 0.2f..0.95f, "$out")
        cactus(at = 0, times = 1, w = 152)
        assertEquals(0f, together(200).last(), absoluteTolerance = 0.001f)
    }

    @Test
    fun aDrawingWithOtherStepsTakesOverAtOnce() {
        val player = player()
        player.showNodes("""{"k":"path","id":"p","d":"M0 0H10V10Z"}""")
        player.showNodes("""{"k":"path","id":"p","d":"M0 0H40V40H0Z"}""")
        player.run(1)
        assertEquals(40f, player.roots.single().drawing.path(1f).getBounds().width)
    }

    @Test
    fun aNodeThatLeavesFadesAndIsDropped() {
        val player = player()
        player.showNodes(shape("a", 0), """{"k":"group","id":"g","children":[${shape("c", 0)}]}""")
        player.showNodes("""{"k":"group","id":"g","children":[]}""")
        player.run(4)
        val group = player.roots.single { it.id == "g" }

        assertTrue(player.roots.single { it.id == "a" }.presence in 0.01f..0.99f)
        assertTrue(group.children.single().presence in 0.01f..0.99f, "a child left with a cut")
        assertTrue(player.settling)

        player.run(300)
        assertEquals(listOf("g"), player.roots.map { it.id })
        assertTrue(group.children.isEmpty())
        assertTrue(!player.settling)
    }

    @Test
    fun aNodeThatComesBackWhileLeavingIsTheSameNode() {
        val player = player()
        player.showNodes(shape("a", 0))
        player.showNodes()
        player.run(4)
        val leaving = player.roots.single()
        val presence = leaving.presence

        player.showNodes(shape("a", 0))

        assertSame(leaving, player.roots.single())
        assertEquals(presence, leaving.presence, absoluteTolerance = 0.01f)
    }

    @Test
    fun aChangeShownWithoutAnimationIsAlreadyOver() {
        val player = player()
        player.showNodes(shape("a", 0), shape("b", 0))
        player.showNodes(shape("a", 50), shape("b", 0))
        player.run(3)

        player.showNodes(shape("a", 100), animate = false)

        assertEquals(100f, player.value("a", "x"))
        assertEquals(listOf("a"), player.roots.map { it.id })
        assertEquals(1f, player.roots.single().presence)
        assertTrue(!player.settling)
    }

    @Test
    fun aLoopRunsOnTheSceneClockAndASpanOnTheWall() {
        val linear = Num.Loop(listOf(0f, 10f), seconds = 2f, phase = 0f, ease = LoopEase.LINEAR)
        val steps = linear.copy(ease = LoopEase.STEP)
        val wave = linear.copy(ease = LoopEase.SMOOTH)
        val span = Num.Span(from = 0f, to = 100f, startMs = 1_000, endMs = 3_000)

        assertEquals(5f, linear.at(SceneTime(seconds = 1f)))
        assertEquals(5f, linear.at(SceneTime(seconds = 3f)))
        assertEquals(0f, steps.at(SceneTime(seconds = 0.9f)))
        assertEquals(10f, steps.at(SceneTime(seconds = 1.1f)))
        assertEquals(0f, wave.at(SceneTime(seconds = 0f)), absoluteTolerance = 0.001f)
        assertEquals(10f, wave.at(SceneTime(seconds = 1f)), absoluteTolerance = 0.001f)
        assertEquals(0f, span.at(SceneTime(wallMs = 0)))
        assertEquals(50f, span.at(SceneTime(wallMs = 2_000)))
        assertEquals(100f, span.at(SceneTime(wallMs = 9_000)))
    }

    private val loop = """{"k":"shape","id":"a","x":{"loop":[0,40],"seconds":4,"ease":"linear"}}"""

    private fun ScenePlayer.frames(range: IntRange, awake: Boolean = true) = range.forEach { step(FRAME_S, awake, WALL, frameMs = it * 1000L / 60) }

    private fun ScenePlayer.drawnAt(): Float {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(ImageBitmap(152, 72)), Size(152f, 72f)) { this@drawnAt.draw(this) }
        return value("a", "x")
    }

    @Test
    fun twoDrawingsOfOneLoopShowTheSameMoment() {
        val time = LoopTime()
        val first = player(time).apply { showNodes(loop) }
        first.frames(1..60)
        val second = player(time).apply { showNodes(loop) }
        assertEquals(first.drawnAt(), second.drawnAt(), "a fresh drawing started the loop over")

        second.frames(61..61)
        first.frames(62..62)

        assertTrue(first.drawnAt() > 0f)
        assertEquals(first.drawnAt(), second.drawnAt())
    }

    @Test
    fun aPausedOrStillSceneKeepsItsMomentWhileAnotherPlays() {
        val time = LoopTime()
        val playing = player(time).apply { showNodes(loop) }
        val paused = player(time).apply { showNodes(loop) }
        val still = player(time).apply {
            moves = false
            showNodes(loop)
        }
        playing.frames(1..30)
        paused.frames(31..300, awake = false)
        val frozen = paused.drawnAt()

        playing.frames(301..360)

        assertEquals(frozen, paused.drawnAt())
        assertEquals(0f, still.drawnAt())
    }

    @Test
    fun aPausedSceneResumesFromWhereItStopped() {
        val time = LoopTime()
        val scene = player(time).apply { showNodes(loop) }
        scene.frames(1..60)
        scene.frames(61..120, awake = false)
        val alone = scene.drawnAt()

        scene.frames(121..121)

        assertTrue(scene.drawnAt() in alone..alone + 0.5f, "alone it moved from $alone to ${scene.drawnAt()}")

        scene.frames(122..122, awake = false)
        player(time).apply { showNodes(loop) }.frames(123..150)
        val beside = scene.drawnAt()

        scene.frames(151..151)

        assertTrue(scene.drawnAt() in beside..beside + 0.5f, "beside a playing one it moved from $beside to ${scene.drawnAt()}")
    }

    @Test
    fun aSceneHiddenWithoutAStepResumesFromWhereItStopped() {
        val time = LoopTime()
        val scene = player(time).apply { showNodes(loop) }
        scene.frames(1..60)
        scene.rest()
        val hidden = scene.drawnAt()
        player(time).apply { showNodes(loop) }.frames(61..90)

        scene.frames(91..91)

        assertTrue(scene.drawnAt() in hidden..hidden + 0.5f, "it moved from $hidden to ${scene.drawnAt()}")
    }

    @Test
    fun aStepOfOneSceneDoesNotRedrawAnother() {
        val time = LoopTime()
        val drawn = player(time).apply { showNodes(loop) }
        val other = player(time).apply { showNodes(loop) }
        drawn.frames(1..30)
        val read = mutableSetOf<Any>()
        val written = mutableSetOf<Any>()

        Snapshot.observe(readObserver = { read += it }) { drawn.drawnAt() }
        Snapshot.observe(writeObserver = { written += it }) { other.frames(31..60) }

        assertTrue(written.isNotEmpty())
        assertEquals(emptySet(), read intersect written)
    }

    @Test
    fun aTickingTextWakesWhenItsShownValueChanges() {
        assertEquals(501, nextTickMs("{until:10000:ms}", 7_500))
        assertEquals(500, nextTickMs("{since:7000:ms}", 7_500))
        assertEquals(30_001, nextTickMs("{until:150000:hm}", 0))
        assertEquals(45_000, nextTickMs("{since:0:hm}", 15_000))
        assertNull(nextTickMs("{until:10000:ms}", 10_000))
        assertNull(nextTickMs("42%", 0))
    }

    @Test
    fun onlyLoopsMakeASceneLive() {
        fun loops(node: String) = player().apply { showNodes(node) }.loops

        assertTrue(!loops(shape("a", 0)))
        assertTrue(loops("""{"k":"shape","id":"a","x":{"loop":[0,4]}}"""))
        assertTrue(loops("""{"k":"shape","id":"a","clip":{"k":"shape","x":{"loop":[0,4]}}}"""))
        assertTrue(loops("""{"k":"liquid","id":"w","level":30}"""))
        assertTrue(!loops("""{"k":"liquid","id":"w","level":30,"speed":0}"""))
    }

    @Test
    fun apartKeepsItsGapInEveryScheme() {
        val seeds = listOf(Color(0xFF2E7D32), Color(0xFFB3261E), Color(0xFFF2C200))
        val schemes = listOf(lightColorScheme(), darkColorScheme()) +
            seeds.flatMap { seed -> listOf(false, true).map { dynamicColorScheme(seedColor = seed, isDark = it) } }
        val backs = listOf("surfaceContainerHighest", "primaryContainer", "primary", "tertiaryContainer", "#808080")
        val colors = listOf("primary", "onPrimaryContainer", "surface", "error", "#00ff00", "#0000ff")
        fun lightness(color: Color) = color.convert(ColorSpaces.Oklab).red

        for (scheme in schemes) {
            for (back in backs) {
                for (color in colors) {
                    val own = sceneColor("apart($color,$back,0.28)", scheme)
                    val gap = abs(lightness(own) - lightness(sceneColor(back, scheme)))
                    assertTrue(gap >= 0.27f, "$color on $back is $gap apart")
                }
            }
        }
    }

    @Test
    fun aNamedHueStaysColouredAndReadableInAGreyTheme() {
        fun Color.saturation() = maxOf(red, green, blue) - minOf(red, green, blue)
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        for (dark in listOf(false, true)) {
            val grey = dynamicColorScheme(seedColor = Color.Gray, isDark = dark, style = PaletteStyle.Monochrome)
            assertTrue(sceneColor("primaryContainer", grey).saturation() < 0.02f)
            for (hue in listOf("red", "orange", "yellow", "green", "teal", "blue", "indigo", "purple", "pink") + (0..355 step 5).map { "hue$it" }) {
                val title = hue.replaceFirstChar(Char::uppercase)
                val main = sceneColor(hue, grey)
                val container = sceneColor("${hue}Container", grey)
                assertTrue(main.saturation() > 0.2f, "$hue is grey, dark $dark")
                assertTrue(container.saturation() > 0.08f, "${hue}Container is grey, dark $dark")
                assertTrue(contrast(main, container) >= 3f, "$hue on its container, dark $dark")
                assertTrue(contrast(sceneColor("on$title", grey), main) >= 4.5f, "on$title, dark $dark")
                assertTrue(contrast(sceneColor("on${title}Container", grey), container) >= 7f, "on${title}Container, dark $dark")
            }
        }
    }

    @Test
    fun twoBlobsNearEachOtherMergeIntoOneOutline() {
        fun outlines(second: Float): Int {
            val path = Path()
            Goo().apply { fill(152f, 72f, floatArrayOf(40f, 36f, 16f, second, 36f, 16f), blend = 12f, floor = null, wave = 0f, phase = 0f) }
                .trace(path, 0f, 1f)
            return path.iterator().asSequence().count { it.type == PathSegment.Type.Close }
        }

        assertEquals(2, outlines(second = 110f))
        assertEquals(1, outlines(second = 74f))
    }

    @Test
    fun aLineClipIsNotCutFortyTimesTooBig() {
        val pixels = discCutBy("""{"k":"line","smooth":false,"points":[-10,-10,10,-10,10,10,-10,10]}""")

        assertEquals(1f, pixels[76, 36].alpha, "nothing inside the line")
        assertEquals(0f, pixels[56, 36].alpha, "painted outside the line")
    }

    @Test
    fun aPathClipDoesNotCutEverything() {
        val pixels = discCutBy("""{"k":"path","x":-20,"d":"M-5-10H5V10H-5Z"}""")

        assertEquals(1f, pixels[56, 36].alpha, "nothing inside the path")
        assertEquals(0f, pixels[76, 36].alpha, "painted outside the path")
    }

    private fun discCutBy(clip: String): PixelMap {
        val player = player()
        player.showNodes("""{"k":"shape","x":76,"y":36,"w":60,"shape":"round:1:0","fill":"#000000","clip":$clip}""")
        val image = ImageBitmap(152, 72)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(152f, 72f)) { player.draw(this) }
        return image.toPixelMap()
    }

    private class TurnRecorder(private val canvas: Canvas) : Canvas by canvas {
        private val saved = mutableListOf<Float>()
        private var turn = 0f
        val cutAt = mutableListOf<Float>()
        val paintedAt = mutableListOf<Float>()

        override fun save() {
            saved += turn
            canvas.save()
        }

        override fun restore() {
            turn = saved.removeAt(saved.lastIndex)
            canvas.restore()
        }

        override fun rotate(degrees: Float) {
            turn += degrees
            canvas.rotate(degrees)
        }

        override fun clipPath(path: Path, clipOp: ClipOp) {
            cutAt += turn
            canvas.clipPath(path, clipOp)
        }

        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            paintedAt += turn
            canvas.drawOval(left, top, right, bottom, paint)
        }
    }

    private fun turnsOfADiscInATurnedGroup(clip: String, x: Int = 0): Pair<List<Float>, List<Float>> {
        val player = player()
        val disc = """{"k":"shape","x":$x,"w":60,"fill":"#000000","clip":{"k":"shape",$clip}}"""
        player.showNodes("""{"k":"group","x":76,"y":36,"rotate":30,"children":[$disc]}""")
        val recorder = TurnRecorder(Canvas(ImageBitmap(152, 72)))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, recorder, Size(152f, 72f)) { player.draw(this) }
        return recorder.cutAt to recorder.paintedAt
    }

    @Test
    fun aCircleClipInATurningGroupIsNotCutUnderTheTurn() {
        assertEquals(listOf(0f) to listOf(30f), turnsOfADiscInATurnedGroup(""""w":40"""))
    }

    @Test
    fun aClipThatTheTurnWouldMoveIsStillCutUnderIt() {
        val turned = listOf(30f) to listOf(30f)

        assertEquals(turned, turnsOfADiscInATurnedGroup(""""w":40,"h":20"""), "an ellipse")
        assertEquals(turned, turnsOfADiscInATurnedGroup(""""w":40,"shape":"round:1:0.1""""), "a square")
        assertEquals(turned, turnsOfADiscInATurnedGroup(""""w":40,"x":4"""), "a circle off the pivot")
        assertEquals(turned, turnsOfADiscInATurnedGroup(""""w":40""", x = 10), "a node off the pivot")
    }

    @Test
    fun ofThreeLivingTilesOnlyTheOneNearestTheCentrePlays() {
        val card = LivingTiles()
        val tiles = listOf(300f, 40f, 180f).map { LivingTile().apply { distance = it } }
        tiles.forEach(card::join)
        assertEquals(listOf(false, true, false), tiles.map(card::plays))

        tiles[2].distance = 10f
        assertEquals(listOf(false, false, true), tiles.map(card::plays))

        card.leave(tiles[2])
        assertEquals(listOf(false, true, false), tiles.map(card::plays))
    }
}
