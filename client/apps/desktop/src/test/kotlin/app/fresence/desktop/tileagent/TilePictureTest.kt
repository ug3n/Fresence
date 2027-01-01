package app.fresence.desktop.tileagent

import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.scene.tapTargets
import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileDrawing
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileLook
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.tapBoxes
import app.fresence.desktop.api.SilentLog
import app.fresence.model.AccountContent
import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.Tap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Of 765, the sum of the three channels: paper alone with its grain differs by less. */
private const val INK_ON_PAPER = 250

private fun drawings(code: String): List<TileDrawing> = added(code).drawings

private fun added(code: String): TilePut.Added = runBlocking {
    val account = MutableStateFlow<AccountContent?>(AccountContent())
    val bench = TileBench(
        CoreEnv(CoroutineScope(SupervisorJob()), CoreDispatchers.of(Dispatchers.Default), TestClock(TestCoroutineScheduler()), SilentLog),
        account,
        { emptySet() },
        { null },
        { block -> account.update { block(it!!) } },
    )
    val put = bench.put("cups", code, schemes = tilePalettes)
    checkNotNull(put as? TilePut.Added) { "$put" }
}

class TilePictureTest {
    @Test
    fun everyCellIsDrawnInItsSchemeAndTheSmallestIsBigEnoughToJudge() = runBlocking {
        val picture = offscreenPainter.paint(drawings(TileGuide.example("gpu")!!))

        val image = ImageIO.read(picture.png.inputStream())
        assertTrue(maxOf(image.width, image.height) <= 1536, "${image.width}x${image.height}")
        assertTrue(picture.png.size <= 1024 * 1024)
        assertTrue(picture.cells.minOf { it.width } >= 80, "a 1x1 is ${picture.cells.minOf { it.width }} wide")
        for (cell in picture.cells) {
            val around = image.getRGB(cell.left - 2, cell.top + cell.height / 2)
            assertNotEquals(around, image.getRGB(cell.left + cell.width / 2, cell.top + cell.height / 2), "$cell is blank")
        }
        val (light, dark) = picture.cells.chunked(5).withIndex().partition { it.index % 2 == 0 }
        assertEquals(light.size, dark.size)
        for ((one, other) in light.flatMap { it.value }.zip(dark.flatMap { it.value })) {
            assertNotEquals(image.getRGB(one.left + 4, one.top + one.height / 2), image.getRGB(other.left + 4, other.top + other.height / 2))
        }
    }

    @Test
    fun whatATileDrawsOnItsCanvasIsInThePicture() = runBlocking {
        val code = """tile({ sample: { n: 0 }, render: () => ({ plate: "surfaceContainerHighest",
            nodes: [canvas(16, 16, 40, 40, c => c.fill(rect(0, 0, 40, 40), "primary"), { id: "art" })] }) });"""

        val picture = offscreenPainter.paint(drawings(code))

        val image = ImageIO.read(picture.png.inputStream())
        val unit = picture.cells.minOf { it.height } / sceneSpan(1)
        for (cell in picture.cells) {
            fun at(x: Int, y: Int) = image.getRGB(cell.left + (x * unit).toInt(), cell.top + (y * unit).toInt())
            assertNotEquals(at(8, 36), at(36, 36), "$cell has no canvas")
        }
    }

    @Test
    fun aTileWrittenInTheFontsOfItsStylePackIsNotBlank() = runBlocking {
        val code = """tile({ style: "glass@1", look: "own", sample: {},
            render: t => glass(t, { layout: "hour", phase: "now", share: 0.4, start: "15:12", left: "28 мин", label: "Сейчас" }) });"""

        val picture = offscreenPainter.paint(drawings(code))

        val image = ImageIO.read(picture.png.inputStream())
        for (cell in picture.cells) {
            val colours = image.getRGB(cell.left + cell.width / 4, cell.top + cell.height / 4, cell.width / 2, cell.height / 2, null, 0, cell.width / 2)
            assertTrue(colours.distinct().size > 1, "$cell is only its plate")
        }
    }

    @Test
    fun aDrawnTileHasInkOnItsPaperInEverySizeAndScheme() = runBlocking {
        val code = """tile({ style: "drawn@1", look: "own", sample: {},
            render: t => drawn(t, { layout: "hour", phase: "after", start: "15:12", place: "Kazan", label: "gold hour" }) });"""

        val picture = offscreenPainter.paint(drawings(code))

        val image = ImageIO.read(picture.png.inputStream())
        for (cell in picture.cells) {
            val light = image.getRGB(cell.left, cell.top, cell.width, cell.height, null, 0, cell.width)
                .map { (it shr 16 and 0xff) + (it shr 8 and 0xff) + (it and 0xff) }.sorted()
            val contrast = light[light.size * 99 / 100] - light[light.size / 100]
            assertTrue(contrast > INK_ON_PAPER, "$cell has no ink on its paper: $contrast")
        }
    }

    @Test
    fun anActThatChangesOnlyACanvasIsAChange() {
        val code = """tile({ sample: { cups: 0 }, state: { cups: 0 }, on: { drink: { run: s => ({ cups: s.cups + 1 }) } },
            render: ({ data }) => ({ plate: "surfaceContainerHighest", tap: "drink",
              nodes: [canvas(16, 16, 40, 40, c => c.fill(rect(0, 0, 8 + 8 * data.cups, 40), "primary"), { id: "art" })] }) });"""

        val found = added(code).findings.map { it.problem }

        assertTrue(found.none { it is TileLook.UnchangedByAct }, "$found")
    }

    @Test
    fun ofManyStatesTheTwoFarthestFromTheSampleStayWithTheActs() = runBlocking {
        val code = """tile({ sample: { n: 0, cups: 0 }, states: { a: { n: 1 }, b: { n: 2 }, c: { n: 0 }, d: { n: 0 }, e: { n: 0 } },
            state: { cups: 0 }, on: { drink: { run: s => ({ cups: s.cups + 1 }) } },
            render: ({ data }) => ({ plate: "surfaceContainerHighest", tap: "drink",
              nodes: [...Array(1 + data.n + data.cups).keys()].map(i => shape("circle", 16 + i * 14, 36, 12, { id: "c" + i, fill: "primary" })) }) });"""

        val picture = offscreenPainter.paint(drawings(code))

        assertEquals(listOf("state c", "state d", "state e"), picture.leftOut)
    }

    @Test
    fun theTargetsOfTheViewerAndOfTheCheckAreTheSameBoxes() {
        fun num(value: Float) = Num(value_ = value)
        fun dot(id: String, x: Float, y: Float, side: Float, tap: Tap? = null) =
            SceneNode(id = id, x = num(x), y = num(y), fill = "primary", shape = SceneShape(shape = "circle", w = num(side)), tap = tap)
        val turned = SceneNode(
            id = "group",
            x = num(80f),
            y = num(36f),
            rotate = num(30f),
            scale = num(1.5f),
            tap = Tap(act = "b"),
            group = SceneGroup(listOf(dot("left", -10f, 0f, 12f), dot("right", 14f, 4f, 8f))),
        )
        val scene = Scene(nodes = listOf(dot("one", 24f, 36f, 30f, Tap(act = "a")), turned, dot("small", 140f, 8f, 10f, Tap(act = "c"))))

        val viewer = sceneOf(scene)!!.tapTargets({ _, _ -> 0f }, 0).associate { it.id to it.box.run { listOf(left, top, right, bottom) } }
        val check = tapBoxes(scene)

        assertEquals(setOf("one", "group", "small"), viewer.keys)
        assertEquals(viewer.keys, check.keys)
        for ((id, box) in viewer) box.zip(check.getValue(id)).forEach { (mine, theirs) -> assertEquals(mine, theirs, 0.01f, id) }
    }
}
