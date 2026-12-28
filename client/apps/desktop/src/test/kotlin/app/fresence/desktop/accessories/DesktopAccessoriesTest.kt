package app.fresence.desktop.accessories

import app.fresence.client.RecordingLog
import app.fresence.client.collect.NearbyAccessory
import app.fresence.desktop.tempDir
import app.fresence.ui.platform.AccessorySearch
import fresence.content.v1.Element
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SERIAL = "c5-47-aa-bb"

class DesktopAccessoriesTest {
    private val dir = tempDir("fresence-accessories")
    private val log = RecordingLog("accessories")
    private var nearby = listOf(mouse(42))

    private fun mouse(percent: Int?, key: String = SERIAL, name: String = "Studio Mouse") = NearbyAccessory(key, name, percent)

    private fun started() = DesktopAccessories.of(dir, log) { nearby }

    private suspend fun DesktopAccessories.offers() = assertIs<AccessorySearch.Found>(find()).offers

    private suspend fun DesktopAccessories.addsTheOnlyMouse(): String = offers().single().add().value

    private fun Element.level() = assertNotNull(accessory?.battery).level

    @Test
    fun `a mouse asleep after a restart keeps its last charge and the time it was seen`() = runTest {
        val id = started().addsTheOnlyMouse()
        nearby = listOf(mouse(null))

        val read = started().read(setOf(id)).single()

        assertEquals("Studio Mouse", read.accessory?.name)
        assertEquals("mouse", read.accessory?.kind)
        assertEquals(0.42f, read.level())
        assertNotNull(read.accessory?.seen_at)
    }

    @Test
    fun `a mouse added before the restart is not offered again`() = runTest {
        started().addsTheOnlyMouse()

        assertEquals(0, started().offers().size)
    }

    @Test
    fun `two mice are both kept`() = runTest {
        val first = started()
        val ids = mutableSetOf(first.addsTheOnlyMouse())
        nearby += mouse(80, key = "second", name = "Travel Mouse")
        ids += first.addsTheOnlyMouse()

        assertEquals(setOf("Studio Mouse", "Travel Mouse"), started().read(ids).map { it.accessory?.name }.toSet())
    }

    @Test
    fun `only the asked mouse is read and its serial number is in no published byte`() = runTest {
        val accessories = started()
        val id = accessories.addsTheOnlyMouse()

        assertEquals(emptyList(), accessories.read(setOf("accessory:other:battery")))
        val read = accessories.read(setOf(id)).single()
        assertEquals(-1, read.encodeByteString().indexOf(SERIAL.encodeUtf8()))
        assertNull(read.accessory?.seen_at)
    }

    @Test
    fun `a dropped account leaves no mouse and the next one gets another id`() = runTest {
        val accessories = started()
        val before = accessories.addsTheOnlyMouse()
        accessories.forget()

        assertEquals(emptyMap(), accessories.known.first())
        assertEquals(emptyMap(), started().known.first())
        assertNotEquals(before, accessories.addsTheOnlyMouse())
    }

    @Test
    fun `a broken file is empty and its contents stay out of the log`() = runTest {
        Files.writeString(dir.resolve("accessories"), "$SERIAL\naccessory:1:battery=$SERIAL|not base64")

        assertEquals(emptyMap(), started().known.first())
        assertEquals(listOf("accessories_file_broken"), log.events)
        assertTrue(log.lines.none { SERIAL in it })
    }
}
