package app.fresence.card.builtin

import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.batterySizes
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.DeviceName
import app.fresence.model.ElementId
import app.fresence.model.ResolvedElement
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CHAR_WIDTH = 0.55f
private const val EDGE = 0.01f

private val Kinds = listOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_LAPTOP, DeviceKind.DEVICE_KIND_TABLET)

private fun row(index: Int, level: Float? = 0.72f, charging: Boolean = false, offline: Boolean = false, name: String? = "Desk"): BatteryRow {
    val id = DeviceId("battery-$index".encodeUtf8())
    val label = DeviceLabel(id, Kinds[index % Kinds.size], name?.let(::DeviceName))
    val element = level?.let {
        val battery = Element(id = "battery", battery = Battery(level = it, charging = charging))
        ResolvedElement(id, battery, Instant.fromEpochSeconds(0), offline)
    }
    return BatteryRow(label, element)
}

private fun scene(rows: List<BatteryRow>, cols: Int, lines: Int = 1, textScale: Float = 1f, rtl: Boolean = false) = batteryScene(
    rows,
    BatterySpace(cols, sceneSpan(cols), sceneSpan(lines), textScale, rtl),
    BatteryInks("surfaceContainerHighest", "primary"),
    BatteryStrings({ "Computer" }, { "3h" }),
) { text, _ -> text.length * CHAR_WIDTH }

private class Placed(val node: SceneNode, val x: Float, val y: Float)

private fun SceneNode.rest(key: String) = (nums[key] as? Num.Rest)?.value ?: 0f

private fun Scene.placed(): List<Placed> {
    fun walk(node: SceneNode, x: Float, y: Float): List<Placed> {
        val here = Placed(node, x + node.rest("x"), y + node.rest("y"))
        return listOf(here) + node.children.flatMap { walk(it, here.x, here.y) }
    }
    return nodes.flatMap { walk(it, 0f, 0f) }
}

private fun Scene.named(id: String) = placed().filter { it.node.id == id }

private fun Scene.words(id: String, key: String = "text") = named(id).map { it.node.words.getValue(key) }

class BatterySceneTest {
    @Test
    fun everySizeShowsEachDeviceInsideTheTile() {
        for (count in 1..4) {
            for (size in batterySizes(count)) {
                for (textScale in listOf(1f, 1.3f)) {
                    val rows = List(count) { row(it, charging = it == 0) }
                    val scene = scene(rows, size.cols, size.rows, textScale)
                    val case = "$count on ${size.cols}x${size.rows} at $textScale"
                    assertEquals(count, scene.named("value").size, case)
                    assertEquals(count, scene.named("device").size + scene.named("tablet").size, case)
                    for (placed in scene.placed().filter { it.node.kind == NodeKind.TEXT || it.node.kind == NodeKind.ICON }) {
                        assertTrue(placed.x in -EDGE..scene.width + EDGE, "$case: ${placed.node.id} at x ${placed.x}")
                        assertTrue(placed.y in 0f..scene.height, "$case: ${placed.node.id} at y ${placed.y}")
                    }
                }
            }
        }
    }

    @Test
    fun accessoriesOfOnePhoneAreRowsOfTheirOwnWithAGlyphByKind() {
        val phone = row(0)
        fun worn(id: String, kind: String): BatteryRow {
            val accessory = Accessory(name = kind, kind = kind, battery = Battery(level = 0.7f))
            val reading = ResolvedElement(phone.device.device, Element(id = id, accessory = accessory), Instant.fromEpochSeconds(0), stale = false)
            return BatteryRow(DeviceLabel(phone.device.device, DeviceKind.DEVICE_KIND_UNSPECIFIED, DeviceName(kind)), reading, ElementId(id))
        }
        val rows = listOf(phone, worn("accessory:1:battery", "headphones"), worn("accessory:2:battery", "mouse"), worn("accessory:3:battery", "toaster"))
        val scene = scene(rows, cols = 2, lines = 2)

        assertEquals(listOf("smartphone", "headphones", "mouse", "devices_other"), scene.words("device"))
        assertEquals(listOf("72", "70", "70", "70"), scene.words("value"))
        assertEquals(4, scene.nodes.map { it.id }.distinct().size)
    }

    @Test
    fun aLowDeviceTurnsItsNumberAndFillToTheErrorColour() {
        val low = scene(listOf(row(0, level = 0.12f), row(1)), cols = 2)
        assertEquals(listOf("error", "primary"), low.words("value", "fill"))
        assertTrue("error" in low.words("fill", "fill").first())
        assertEquals(listOf("primary"), scene(listOf(row(0, level = 0.12f, charging = true)), cols = 1).words("value", "fill"))
    }

    @Test
    fun onlyAChargingDeviceHasABolt() {
        assertEquals(1, scene(listOf(row(0, charging = true), row(1)), cols = 2).named("bolt").size)
        assertEquals(0, scene(listOf(row(0)), cols = 1).named("bolt").size)
    }

    @Test
    fun anOfflineDeviceSaysWhenItWasSeenAndFadesAsAWhole() {
        val scene = scene(listOf(row(0, offline = true)), cols = 2)
        assertEquals(listOf("Desk · 3h"), scene.words("name"))
        for (id in listOf("track", "fill", "name", "value", "device")) {
            assertTrue(scene.words(id, "fill").single().startsWith("mix(surfaceContainerHighest,"), id)
        }
        assertEquals(listOf("primary"), scene(listOf(row(0)), cols = 2).words("value", "fill"))
    }

    @Test
    fun aDeviceWithoutDataShowsADashAndNoFill() {
        val scene = scene(listOf(row(0, level = null, name = null), row(1)), cols = 2)
        assertEquals(listOf("-", "72"), scene.words("value"))
        assertEquals(listOf("Computer", "Desk"), scene.words("name"))
        assertEquals(1, scene.named("fill").size)
    }

    @Test
    fun aLongNameKeepsAReadableSizeAndEndsWithAnEllipsis() {
        val long = "The old laptop from the kitchen table 🧑‍💻🧑‍💻🧑‍💻"
        for (textScale in listOf(1f, 1.3f)) {
            val name = scene(listOf(row(0, name = long), row(1)), cols = 2, textScale = textScale).named("name").first().node
            val shown = name.words.getValue("text")
            assertTrue(shown.endsWith("…"), shown)
            assertTrue(name.rest("size") >= 8f, "size ${name.rest("size")}")
            assertTrue(shown.length * CHAR_WIDTH * name.rest("size") <= name.rest("maxW") + EDGE, shown)
        }
    }

    @Test
    fun textGrowsWithTheTextScaleNoFurtherThanOnePointThree() {
        fun size(textScale: Float) = scene(listOf(row(0)), cols = 2, textScale = textScale).named("value").single().node.rest("size")
        assertEquals(size(1f) * 1.3f, size(1.3f), EDGE)
        assertEquals(size(1.3f), size(2f))
    }

    @Test
    fun rightToLeftMirrorsTheRowsAndFillsFromTheRight() {
        val rows = listOf(row(0, charging = true), row(1))
        val straight = scene(rows, cols = 2)
        val mirrored = scene(rows, cols = 2, rtl = true)
        for (id in listOf("badge", "name", "value", "bolt")) {
            val expected = straight.named(id).map { straight.width - it.x }
            assertTrue(expected.isNotEmpty(), "no $id node")
            assertEquals(expected.size, mirrored.named(id).size, id)
            mirrored.named(id).map { it.x }.zip(expected).forEach { (got, want) -> assertEquals(want, got, EDGE, id) }
        }
        val fill = mirrored.named("fill").first()
        val reach = fill.node.lists.getValue("points").map { (it as Num.Rest).value }[2] + fill.node.rest("width") / 2
        assertEquals(mirrored.width - 16f, reach, EDGE)
        assertEquals("end", mirrored.words("name", "align").first())
    }

    @Test
    fun aDeviceKeepsItsNodeWhenAnotherOneComesBeforeIt() {
        val alone = scene(listOf(row(1), row(2)), cols = 2, lines = 2).nodes.map { it.id }
        val joined = scene(listOf(row(0), row(1), row(2)), cols = 2, lines = 2).nodes.map { it.id }
        assertContentEquals(alone, joined.drop(1))
        assertNotEquals(scene(listOf(row(1)), cols = 2).nodes.single().id, alone.first())
    }
}
