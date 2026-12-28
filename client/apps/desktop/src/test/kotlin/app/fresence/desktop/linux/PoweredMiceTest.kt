package app.fresence.desktop.linux

import app.fresence.desktop.tempDir
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SERIAL = "c5-47-aa-bb"
private const val MOUSE_AXES = "1943"

class PoweredMiceTest {
    private val sys = tempDir("fresence-power")
    private val mice = PoweredMice(sys)

    private fun write(path: String, text: String) {
        val file = sys.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text + "\n")
    }

    private fun supply(name: String, axes: String? = MOUSE_AXES, uniq: String = "", vararg values: Pair<String, String>) {
        values.forEach { (key, value) -> write("$name/$key", value) }
        if (axes != null) {
            write("$name/device/input/input13/capabilities/rel", axes)
            write("$name/device/input/input13/uniq", uniq)
        }
    }

    private fun mouse(online: String = "1", model: String = "Studio Mouse", name: String = "some_battery_0") = supply(
        name,
        values = arrayOf("scope" to "Device", "model_name" to model, "serial_number" to SERIAL, "capacity" to "42", "online" to online),
    )

    @Test
    fun `a wireless mouse has its model name and charge`() {
        mouse()

        val read = mice.read().single()

        assertEquals("Studio Mouse", read.name)
        assertEquals(42, read.percent)
    }

    @Test
    fun `a mouse on its cable is charging`() {
        mouse()
        assertFalse(mice.read().single().charging)
        write("some_battery_0/status", "Charging")

        assertTrue(mice.read().single().charging)
    }

    @Test
    fun `a mouse asleep has no charge now and is still the same mouse`() {
        mouse()
        val awake = mice.read().single()
        mouse(online = "0")

        val asleep = mice.read().single()

        assertNull(asleep.percent)
        assertEquals(awake.key, asleep.key)
    }

    @Test
    fun `a mouse plugged in again under another number is the same mouse`() {
        mouse()
        val before = mice.read().single()
        sys.resolve("some_battery_0").toFile().deleteRecursively()
        assertEquals(emptyList(), mice.read())
        mouse(name = "some_battery_3")

        assertEquals(before.key, mice.read().single().key)
    }

    @Test
    fun `the battery of the computer and a device that moves no pointer are no mice`() {
        supply("BAT0", axes = null, values = arrayOf("capacity" to "80", "model_name" to "Cell"))
        supply("pad_battery", axes = "0", values = arrayOf("scope" to "Device", "capacity" to "50", "model_name" to "Gamepad"))

        assertEquals(emptyList(), mice.read())
    }

    @Test
    fun `a mouse without a serial number is known by its address`() {
        supply("hid_battery", uniq = "aa:bb:cc:dd:ee:ff", values = arrayOf("scope" to "Device", "capacity" to "50", "model_name" to "Travel Mouse"))

        val read = mice.read().single()

        assertEquals("aa:bb:cc:dd:ee:ff", read.key)
        assertEquals("Travel Mouse", read.name)
        assertEquals(50, read.percent)
    }

    @Test
    fun `a name that carries the hardware id is dropped`() {
        mouse(model = "Mouse ${SERIAL.uppercase()}")

        val read = mice.read().single()

        assertEquals("", read.name)
        assertFalse(SERIAL in read.toString())
    }

    @Test
    fun `a computer with no power supplies has no mice`() {
        assertEquals(emptyList(), PoweredMice(sys.resolve("missing")).read())
    }
}
