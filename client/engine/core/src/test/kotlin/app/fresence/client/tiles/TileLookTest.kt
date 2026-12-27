package app.fresence.client.tiles

import app.fresence.client.tiles.TileLook.BrokenText
import app.fresence.client.tiles.TileLook.Covered
import app.fresence.client.tiles.TileLook.LowContrast
import app.fresence.client.tiles.TileLook.OffPlate
import app.fresence.client.tiles.TileLook.SmallTarget
import app.fresence.client.tiles.TileLook.TargetsOverlap
import app.fresence.client.tiles.TileLook.TextOverText
import app.fresence.client.tiles.TileLook.TooManyTargets
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private fun scene(nodes: String, more: String = "") = wireScene("""{"w":152,"h":72,"plate":"#000000",$more"nodes":[$nodes]}""")!!

private fun text(id: String, x: Int, value: String = "12", y: Int = 44, fill: String = "#ffffff") =
    """{"k":"text","id":"$id","text":"$value","x":$x,"y":$y,"size":20,"fill":"$fill"}"""

private fun square(id: String, x: Int, size: Int, more: String = "") =
    """{"k":"shape","id":"$id","shape":"square","x":$x,"y":36,"w":$size,"h":$size,"fill":"#202020"$more}"""

private val hex = TilePalette { java.lang.Long.parseLong(it.drop(1), 16).toInt() or (0xFF shl 24) }

private val bubble = square("bubble", 44, 60).replace("#202020", "#ffffff")

private fun faults(nodes: String, more: String = "") = lookAtScene(scene(nodes, more), one = false).filter { it.fault }

private inline fun <reified T : TileLook> assertFault(nodes: String, node: String, more: String = "") {
    assertEquals(node, assertIs<T>(faults(nodes, more).single()).node)
}

class TileLookTest {
    @Test
    fun textPastAnEdgeIsAFaultThatNamesTheRoomItHas() {
        assertEquals(emptyList(), faults(text("load", 16)))
        assertFault<OffPlate>(text("load", 140), "load")
        assertEquals(true, "maxW" in faults(text("load", 140)).single().describe())
    }

    @Test
    fun aTurnedGroupIsMeasuredWhereItLands() {
        val turned = """{"k":"group","x":76,"y":36,"rotate":90,"children":[${text("load", 30, y = 0)}]}"""
        assertFault<OffPlate>(turned, "load")
    }

    @Test
    fun textOverTextIsAFault() {
        assertEquals(emptyList(), faults(text("a", 16) + "," + text("b", 80)))
        assertFault<TextOverText>(text("a", 16) + "," + text("b", 24), "a")
    }

    @Test
    fun aFormDrawnOverATextIsAFaultAndOneUnderItIsNot() {
        assertEquals(emptyList(), faults(square("form", 28, 40) + "," + text("load", 16)))
        assertFault<Covered>(text("load", 16) + "," + square("form", 28, 40), "load")
        assertEquals(emptyList(), faults(text("load", 16) + "," + square("form", 28, 40).replace("#202020", "transparent")))
    }

    @Test
    fun aPathCoversOnlyWhatItPaints() {
        fun path(d: String) = """{"k":"path","id":"form","d":"$d","x":0,"y":0,"fill":"#202020"}"""

        assertFault<Covered>(text("load", 16) + "," + path("M4 20 H70 V60 H4 Z"), "load")
        assertEquals(emptyList(), faults(text("load", 16) + "," + path("M4 4 H70 V16 H4 Z M4 60 H70 V70 H4 Z")))
        assertEquals(emptyList(), faults(text("load", 16) + "," + path("M4 4 C60 4 110 10 110 36 C110 62 60 70 4 70 C70 66 90 60 90 36 C90 12 70 8 4 4 Z")))
    }

    @Test
    fun aMissingValueInATextIsAFault() {
        assertFault<BrokenText>(text("load", 16, "undefined %"), "load")
    }

    @Test
    fun targetsAreBigApartAndAtMostFour() {
        val tap = ""","tap":{"act":"add"}"""
        assertEquals(emptyList(), faults(square("a", 30, 48, tap) + "," + square("b", 100, 48, tap)))
        assertFault<SmallTarget>(square("a", 30, 40, tap), "a")
        assertFault<TargetsOverlap>(square("a", 30, 48, tap) + "," + square("b", 60, 48, tap), "a")
        val five = (0..4).joinToString(",") { square("n$it", 30, 48, tap) }
        assertEquals(1, faults(five).count { it is TooManyTargets })
    }

    @Test
    fun theBackIsCheckedAsItsOwnSide() {
        val back = """"back":{"plate":"#000000","nodes":[${text("week", 140)}]},"""
        assertFault<OffPlate>(text("load", 16), "week (back)", back)
    }

    @Test
    fun contrastUnderThreeToOneIsAFaultInTheSchemeThatHasIt() {
        val palette = TilePalette { java.lang.Long.parseLong(it.drop(1), 16).toInt() or (0xFF shl 24) }
        assertEquals(emptyList(), lookAtColours(scene(text("load", 16)), "dark", palette))
        val dim = lookAtColours(scene(text("load", 16, fill = "#333333")), "dark", palette).single()
        assertEquals("load" to "dark", assertIs<LowContrast>(dim).let { it.node to it.scheme })
    }

    @Test
    fun aTextOnTheEdgeOfARisenLiquidIsToldToMoveTheLiquidAndNotToChangeItsInk() {
        val palette = TilePalette { java.lang.Long.parseLong(it.drop(1), 16).toInt() or (0xFF shl 24) }
        val lava = square("lava", 40, 28).replace("#202020", "#eeeeee")

        val edge = assertIs<LowContrast>(lookAtColours(scene(lava + "," + text("load", 16)), "dark", palette).single())

        assertEquals("lava", edge.halfOn)
        assertEquals(false, "apart(" in edge.describe(), edge.describe())
    }

    @Test
    fun aTextHalfOffItsBubbleIsNamedWithTheSideAndOneInsideItIsNot() {
        fun found(x: Int) = lookAtColours(scene(bubble + "," + text("say", x, "MM", fill = "#000000")), "light", hex)

        val off = assertIs<LowContrast>(found(58).single())

        assertEquals("right", off.off?.side)
        assertEquals(
            "text `say` \"MM\" runs off its ground by the right side, it cannot be read there in the light scheme: " +
                "size the shape under it to the text or shorten it",
            off.describe(),
        )
        assertEquals(emptyList(), found(24))
    }

    @Test
    fun stripesUnderATextAreNotATextRunningOff() {
        val stripes = (0..4).joinToString(",") { square("s$it", 20 + it * 12, 4).replace("#202020", "#000000") }
        val plate = square("back", 40, 72).replace("#202020", "#ffffff")

        val found = lookAtColours(scene("$plate,$stripes," + text("say", 16, "MMMM", fill = "#000000")), "light", hex)

        assertEquals(emptyList(), found.filterIsInstance<LowContrast>().filter { it.off != null })
    }

    @Test
    fun theMangaBubbleThatCutsTheFirstLetterIsNoted() = runTest {
        val code = """tile({ sample: {}, render: () => ({ plate: "#101014", nodes: [
            shape("oval", 55, 55, [106, 90], { fill: "#101014" }), shape("oval", 55, 55, [101, 85], { fill: "#fffefa" }),
            text("Ещё одну", 54, 44, 17, { fill: "#101014", align: "center", base: "mid", face: "hero" })] }) });"""

        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("manga", code, schemes = mapOf("light" to hex, "dark" to hex)))

        val told = put.findings.map { it.problem }.filterIsInstance<LowContrast>().single()
        assertEquals("left", told.off?.side)
        assertEquals("light and dark", told.scheme)
        assertEquals(true, told.describe().startsWith("text \"Ещё одну\" runs off"), told.describe())
    }

    @Test
    fun aTextTooCloseToItsFormIsOneFaultOfThePutThatNamesTheScheme() = runTest {
        val code = """tile({ sample: {}, render: () => ({ plate: "#000000", nodes: [
            shape("square", 36, 36, 60, { id: "sun", fill: "ink" }), text("42", 36, 44, 24, { id: "load", fill: "#777777" })] }) });"""
        fun palette(ink: Int) = TilePalette { if (it == "ink") ink else (0xFF000000 or it.drop(1).toLong(16)).toInt() }
        val schemes = mapOf("light" to palette(0xFF000000.toInt()), "dark" to palette(0xFF666666.toInt()))

        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code, schemes = schemes))

        val low = assertIs<LowContrast>(put.findings.single { it.fault }.problem)
        assertEquals("load" to "dark", low.node to low.scheme)
    }

    @Test
    fun aFlowerOfTheSameLightnessAsTheCactusItSitsOnIsNoted() {
        val palette = TilePalette { java.lang.Long.parseLong(it.drop(1), 16).toInt() or (0xFF shl 24) }
        fun notes(flower: String, x: Int = 40) = lookAtColours(
            scene(square("cactus", 40, 40).replace("#202020", "#8a8a8a") + "," + square("flower", x, 20).replace("#202020", flower)),
            "grey",
            palette,
        )

        val merged = assertIs<TileLook.Merged>(notes("#959595").single())
        assertEquals("flower" to "cactus", merged.node to merged.other)
        assertEquals(false, merged.fault)
        assertEquals(emptyList(), notes("#ffffff"))
        assertEquals(emptyList(), notes("#8a8a8a"), "one form drawn in two parts")
        assertEquals(emptyList(), notes("#959595", x = 120), "a form of its own")
    }

    @Test
    fun textUnderElevenIsAFault() {
        assertFault<TileLook.SmallText>(text("load", 16).replace("\"size\":20", "\"size\":9"), "load")
    }

    @Test
    fun aTileWithNoBigFormIsNotedAndOneWithItIsNot() = runTest {
        suspend fun notes(size: Int) = assertIs<TilePut.Added>(
            Workbench(this).bench.put(
                "cups",
                """tile({ sample: {}, render: ({ h }) => ({ plate: "#000000",
                    nodes: [shape("circle", 36, h / 2, h * $size / 100, { id: "cup", fill: "#ffffff" })] }) });""",
            ),
        ).findings.map { it.problem }.filterIsInstance<TileLook.NoBigForm>()

        assertEquals(1, notes(30).size)
        assertEquals(emptyList(), notes(80))
    }

    @Test
    fun textsThatAlmostLineUpAreNoted() {
        fun near(x: Int) = lookAtScene(scene(text("a", 16, y = 24) + "," + text("b", x, y = 60)), one = false)

        assertEquals("a" to "b", assertIs<TileLook.NearMiss>(near(19).single()).let { it.node to it.other })
        assertEquals(emptyList(), near(16))
        assertEquals(emptyList(), near(40))
    }

    @Test
    fun formsOfOnePictureThatAlmostLineUpAreNotNoted() {
        val lower = square("ear", 60, 20).replace("\"y\":36", "\"y\":39")

        assertEquals(emptyList(), lookAtScene(scene(square("head", 30, 20) + "," + lower), one = false).filterIsInstance<TileLook.NearMiss>())
    }

    @Test
    fun compositionIsOnlyNotedAndAStyleOfTheUsersIsLeftAlone() {
        val busy = scene((0..3).joinToString(",") { text("t$it", 16 + it * 34) })
        assertEquals(listOf(false), lookAtScene(busy, one = false).map { it.fault })
        assertEquals(emptyList(), lookAtScene(busy, one = false, own = true))
    }

    @Test
    fun aTileWithACoveredTextSaysSoInThePut() = runTest {
        val code = """tile({ sample: {}, render: () => ({ plate: "#000000", nodes: [
            text("42", 16, 44, 24, { id: "load", fill: "#ffffff" }), shape("circle", 30, 36, 60, { id: "sun", fill: "#202020" })] }) });"""
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code))

        val covered = put.findings.single { it.fault }
        assertEquals("sun" to "load", assertIs<Covered>(covered.problem).let { it.by to it.node })
        assertEquals(10, put.drawings.size)
    }

    @Test
    fun everyActIsDrawnAfterItRunsAndOneThatShowsNothingIsNoted() = runTest {
        val code = """tile({ sample: {}, state: { cups: 0, hidden: 0 },
            on: { drink: { run: s => ({ cups: s.cups + 1 }) }, hide: { run: s => ({ hidden: s.hidden + 1 }) } },
            render: ({ data }) => ({ plate: "#000000", tap: "drink",
              nodes: [shape("circle", 36, 36, 56 + data.cups * 4, { id: "cup", fill: "#ffffff" })] }) });"""
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code))

        assertEquals(setOf(null, "after drink", "after hide"), put.drawings.map { it.place.state }.toSet())
        assertEquals(listOf("hide"), put.findings.map { it.problem }.filterIsInstance<TileLook.UnchangedByAct>().map { it.node })
    }
}
