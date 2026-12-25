package app.fresence.model

import fresence.content.v1.ComputerTile
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComputerTileTest {
    private fun tile(vararg elements: String, device: String = "pc") = ComputerTile(device = device.encodeUtf8(), elements = elements.toList())

    @Test
    fun `two or three elements in the fixed order are valid`() {
        assertNull(computerIssue(tile("cpu", "memory")))
        assertNull(computerIssue(tile("memory", "disk")))
        assertNull(computerIssue(tile("cpu", "memory", "disk")))
    }

    @Test
    fun `fewer than two or more than three elements are refused`() {
        assertEquals(ComputerIssue.Count, computerIssue(tile("cpu")))
        assertEquals(ComputerIssue.Count, computerIssue(tile()))
        assertEquals(ComputerIssue.Count, computerIssue(tile("cpu", "memory", "disk", "cpu")))
    }

    @Test
    fun `only cpu, memory and disk are allowed`() {
        assertEquals(ComputerIssue.Unknown, computerIssue(tile("cpu", "battery")))
        assertEquals(ComputerIssue.Unknown, computerIssue(tile("cpu", "uptime")))
    }

    @Test
    fun `an element appears once`() {
        assertEquals(ComputerIssue.Duplicate, computerIssue(tile("cpu", "cpu")))
    }

    @Test
    fun `elements keep the registry order`() {
        assertEquals(ComputerIssue.Order, computerIssue(tile("memory", "cpu")))
    }

    @Test
    fun `a computer belongs to a device`() {
        assertEquals(ComputerIssue.NoDevice, computerIssue(ComputerTile(elements = listOf("cpu", "memory"))))
    }
}
