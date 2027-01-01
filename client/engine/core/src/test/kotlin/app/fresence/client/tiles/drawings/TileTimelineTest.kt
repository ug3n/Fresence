package app.fresence.client.tiles.drawings

import app.fresence.client.store.packedArt
import app.fresence.model.factsAt
import app.fresence.model.factsFit
import app.fresence.model.scene.scenePatched
import app.fresence.protocol.TILE_MOMENTS_MAX
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.FactSet
import fresence.content.v1.FactValue
import fresence.content.v1.FieldValue
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.SceneText
import fresence.content.v1.TileArt
import fresence.content.v1.TileFact
import fresence.content.v1.TileSize
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-22T11:00:00Z")

private fun words(id: String, value: String) = SceneNode(id = id, text = SceneText(text = value))

private fun art(vararg nodes: SceneNode, cols: Int = 2, said: String? = null) = TileArt(
    sizes = listOf(TileSize(cols = cols, rows = 1, scene = Scene(nodes = nodes.toList()))),
    facts = if (said == null) emptyList() else listOf(TileFact(name = "light", label = "Light")),
    fact_sets = if (said == null) emptyList() else listOf(FactSet(listOf(FactValue(value_ = FieldValue(text = said))))),
)

private fun Timeline.sceneAt(start: Int, size: Int = 0): Scene {
    val drawn = art.sizes[size]
    val scene = checkNotNull(drawn.scene)
    if (start == 0) return scene
    val step = drawn.later[start - 1]
    return scenePatched(scene, ScenePatch(plate = step.plate, removed = step.removed, nodes = step.nodes, tap = step.tap, back = step.back))
}

private fun Timeline.said(start: Int, node: Int = 0) = sceneAt(start).nodes[node].text?.text

private suspend fun line(
    ends: Map<String, Instant>,
    at: List<Instant> = emptyList(),
    zone: TimeZone = TimeZone.UTC,
    now: Instant = NOW,
    draw: suspend (Moment) -> List<TileArt>?,
) = timeline(now, zone, ends, { at }, draw = draw)

class TileTimelineTest {
    @Test
    fun tomorrowsGoldenHourStillComesBesideABatteryThatHasDimmed() = runTest {
        val golden = listOf(NOW + 5.hours, NOW + 29.hours)
        val ends = mapOf("battery" to NOW + 30.minutes, "sun" to NOW + 48.hours, "calendar" to Instant.DISTANT_PAST)

        val line = assertNotNull(
            line(ends, golden) { moment ->
                val light = if (moment.at in golden) "golden" else "plain"
                val battery = if ("battery" in moment.stale) "old" else "87%"
                listOf(art(words("light", light), words("battery", battery), said = light))
            },
        )

        assertEquals(listOf(NOW, NOW + 30.minutes, NOW + 5.hours, NOW + 29.hours, NOW + 48.hours), line.starts)
        assertEquals(NOW + 48.hours, line.until)
        assertEquals(listOf("plain", "plain", "golden", "golden", "plain"), line.starts.indices.map { line.said(it) })
        assertEquals(listOf("87%", "old", "old", "old", "old"), line.starts.indices.map { line.said(it, node = 1) })
        assertEquals(listOf("plain", null, "golden", null, "plain"), line.art.fact_sets.map { it.values.singleOrNull()?.value_?.text })
        assertEquals("golden", line.art.factsAt(3).single().value_?.text)
        assertTrue(line.art.factsFit(line.starts.size))
    }

    @Test
    fun aMomentPastTheChangeToSummerTimeHasItsOwnZoneAndNextDay() = runTest {
        val now = Instant.parse("2027-03-27T12:00:00Z")
        val asked = mutableListOf<Moment>()

        line(mapOf("sun" to now + 30.hours), listOf(now + 24.hours), TimeZone.of("Europe/Berlin"), now) { moment ->
            asked += moment
            listOf(art(words("a", "a")))
        }

        assertEquals(listOf(60, 120, 120), asked.map { it.zoneMinutes })
        assertEquals(
            listOf("2027-03-27T23:00:00Z", "2027-03-28T22:00:00Z", "2027-03-28T22:00:00Z").map(Instant::parse),
            asked.map { it.nextDay },
        )
    }

    @Test
    fun threeDaysOffEndTheDrawingAfterTwoOfThem() = runTest {
        val line = assertNotNull(line(mapOf("trip" to NOW + 3.days), listOf(NOW + 47.hours, NOW + 49.hours)) { listOf(art(words("a", "a"))) })

        assertEquals(listOf(NOW, NOW + 47.hours), line.starts)
        assertEquals(NOW + 48.hours, line.until)
    }

    @Test
    fun aTileWithNoInputsGetsItsNextTwoDayChanges() = runTest {
        val first = Instant.parse("2026-12-23T00:00:00Z")
        val trip = Instant.parse("2026-12-26T00:00:00Z")

        val line = assertNotNull(line(emptyMap(), listOf(first + 2.days, first + 3.days)) { listOf(art(words("a", "${(trip - it.nextDay).inWholeDays}"))) })

        assertEquals(listOf(NOW, first, first + 1.days), line.starts)
        assertEquals(first + 2.days, line.until)
        assertEquals(listOf("3", "2", "1"), line.starts.indices.map { line.said(it) })
    }

    @Test
    fun aDrawingEndsBeforeTheMomentThatTakesItPast64KiB() = runTest {
        val hourly: suspend (Moment) -> List<Instant> = { listOf(it.at + 1.hours) }
        val noise: suspend (Moment) -> List<TileArt> = { moment ->
            val random = Random(moment.at.epochSeconds)
            listOf(art(words("a", String(CharArray(8_000) { random.nextInt(33, 127).toChar() }))))
        }

        val line = assertNotNull(timeline(NOW, TimeZone.UTC, mapOf("a" to NOW + 48.hours), hourly, draw = noise))

        assertTrue(line.starts.size in 2..20, "${line.starts.size}")
        assertEquals(line.starts.last() + 1.hours, line.until)
        assertNotNull(packedArt(line.art, line.starts.size))
    }

    @Test
    fun aDrawingThatShrinksWellGoesPast64KiBUnpackedUpToTheMostMoments() = runTest {
        val often: suspend (Moment) -> List<Instant> = { listOf(it.at + 1.minutes) }

        val line = assertNotNull(
            timeline(NOW, TimeZone.UTC, mapOf("a" to NOW + 48.hours), often) { listOf(art(words("a", "${it.at}".repeat(50)))) },
        )

        assertEquals(TILE_MOMENTS_MAX, line.starts.size)
        assertEquals(line.starts.last() + 1.minutes, line.until)
        assertTrue(TileArt.ADAPTER.encodedSize(line.art) > 65_536)
    }

    @Test
    fun whatALaterMomentDrawsJoinsThePoolsAndTheFirstDrawingKeepsItsPlaces() = runTest {
        fun drawn(cols: Int, point: Float): TileArt {
            val fill = CanvasOp(fill = CanvasFill(outline = 0))
            val digits = GlyphSet(name = "digits", glyphs = listOf(Glyph(char = "0", advance = point)))
            val canvas = SceneNode(id = "c", canvas = SceneCanvas(ops = listOf(fill)))
            val time = SceneNode(id = "t", text = SceneText(text = "0", glyphs = "digits"))
            return art(canvas, time, cols = cols).copy(outlines = listOf(Outline(steps = listOf(point.toInt()))), glyphs = listOf(digits))
        }

        val line = assertNotNull(
            line(mapOf("a" to NOW + 1.hours)) {
                val point = (it.at - NOW).inWholeHours.toFloat()
                listOf(drawn(2, point), drawn(4, point + 10))
            },
        )

        assertEquals(listOf(NOW, NOW + 1.hours), line.starts)
        for (size in 0..1) {
            for (start in 0..1) {
                val nodes = line.sceneAt(start, size).nodes
                val point = start + size * 10f
                assertEquals(listOf(point.toInt()), line.art.outlines[nodes[0].canvas!!.ops.single().fill!!.outline].steps)
                assertEquals(point, line.art.glyphs.single { it.name == nodes[1].text!!.glyphs }.glyphs.single().advance)
            }
        }
    }

    @Test
    fun aMomentThatCannotBeDrawnIsWhereTheDrawingEnds() = runTest {
        val ends = mapOf("a" to NOW + 2.hours)

        val line = assertNotNull(line(ends, listOf(NOW + 1.hours)) { moment -> listOf(art(words("a", "a"))).takeIf { moment.at == NOW } })

        assertEquals(listOf(NOW) to NOW + 1.hours, line.starts to line.until)
        assertNull(line(ends) { null })
    }
}
