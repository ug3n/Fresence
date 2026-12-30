package app.fresence.model.scene

import com.squareup.wire.durationOfSeconds
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Accessory
import fresence.content.v1.App
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Bytes
import fresence.content.v1.ComputerTile
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fraction
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Sleep
import fresence.content.v1.Steps
import fresence.content.v1.Storage
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.Uptime
import fresence.content.v1.Value
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val NOON = 1_800_000_000L
private const val VALID = 600L

class LookValuesTest {
    private val laptop = ElementRef(element = "battery", device = "laptop".encodeUtf8())
    private val mouse = ElementRef(element = "accessory:m:battery", device = "laptop".encodeUtf8())
    private val now = Instant.fromEpochSeconds(NOON + 60)

    private fun charge(level: Float, charging: Boolean = false, at: Long = NOON) = Element(
        id = "battery",
        observed_at = ofEpochSecond(at, 0),
        valid_for = durationOfSeconds(VALID, 0),
        battery = Battery(level = level, charging = charging),
    )

    private fun values(element: Element, at: Instant = now) = assertNotNull(lookRows(listOf(laptop), at) { element }).values

    @Test
    fun theSameChargeTakenAgainHasTheSameValues() {
        assertEquals(values(charge(0.5f)), values(charge(0.5f, at = NOON + 30)))
        assertEquals(values(charge(0.501f)), values(charge(0.503f)))
    }

    @Test
    fun aChargeAPlugAndADeviceGoneOffChangeTheValues() {
        val off = Instant.fromEpochSeconds(NOON + VALID)
        val all = listOf(values(charge(0.5f)), values(charge(0.51f)), values(charge(0.5f, charging = true)), values(charge(0.5f), off))
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun anAccessoryThatWentAwayIsOff() {
        val here = charge(0.5f).copy(battery = null, accessory = Accessory(battery = Battery(level = 0.5f)))
        val away = here.copy(accessory = Accessory(battery = Battery(level = 0.5f), seen_at = ofEpochSecond(NOON, 0)))
        assertEquals(values(charge(0.5f)), values(here))
        assertNotEquals(values(here), values(away))
    }

    @Test
    fun aRowWithNoReadingHasNoValues() {
        assertNull(lookRows(listOf(laptop, mouse), now) { ref -> charge(0.5f).takeIf { ref == laptop } })
    }

    @Test
    fun theHashIsTheOneOfTheWire() {
        assertEquals("50:0:0".encodeUtf8().sha256().hex().take(16), values(charge(0.5f)).toULong().toString(16).padStart(16, '0'))
    }

    private fun hashOf(line: String) = line.encodeUtf8().sha256().hex().take(16)

    private fun hash(element: Element, at: Instant = now) = values(element, at).toULong().toString(16).padStart(16, '0')

    @Test
    fun theHashOfALoadIsTheOneOfTheWire() {
        val cpu = charge(0f).copy(id = "cpu", battery = null, load = Load(fraction = 0.346f))
        val disk = charge(0f).copy(id = "disk", battery = null, storage = Storage(used_bytes = 3, total_bytes = 4))
        assertEquals(hashOf("35:0"), hash(cpu))
        assertEquals(hashOf("75:0"), hash(disk))
        assertEquals(hashOf("0:0"), hash(disk.copy(storage = Storage())))
        assertEquals(hashOf("35:1"), hash(cpu, Instant.fromEpochSeconds(NOON + VALID)))
    }

    @Test
    fun aTileHasTheRowsItShows() {
        val battery = Widget(battery = BatteryTile(devices = listOf(laptop.device), accessories = listOf(mouse)))
        assertEquals(listOf(laptop, mouse), battery.lookRefs)
        assertEquals("battery", battery.lookRefs?.lookOf)
        val computer = Widget(computer = ComputerTile(device = laptop.device, elements = listOf("cpu", "disk")))
        assertEquals(listOf("cpu", "disk").map { ElementRef(element = it, device = laptop.device) }, computer.lookRefs)
        assertEquals("computer", computer.lookRefs?.lookOf)
        assertNull(Widget(computer = ComputerTile(elements = listOf("cpu", "disk"))).lookRefs)
        assertNull(Widget(measure = MeasureTile(ref = laptop)).lookRefs)
        val steps = Widget(measure = MeasureTile(ref = ElementRef(element = "steps")))
        assertEquals(listOf(ElementRef(element = "steps")), steps.lookRefs)
        assertEquals("measure", steps.lookRefs?.lookOf)
        assertEquals("measure", Widget(measure = MeasureTile(ref = ElementRef(element = "cpu"))).lookRefs?.lookOf)
        assertNull(Widget(measure = MeasureTile(ref = ElementRef(element = "time_zone"))).lookRefs)
        assertNull(Widget(measure = MeasureTile(ref = ElementRef(element = "steps"), day = "2027-01-01")).lookRefs)
    }

    @Test
    fun theHashOfOneValueIsTheOneOfTheWire() {
        fun read(element: Element) = hash(element.copy(observed_at = ofEpochSecond(NOON, 0), valid_for = durationOfSeconds(VALID, 0)))
        val bytes = Bytes(fraction = Fraction(label = TextValue(text = "Backup", subtext = "home"), fill = 0.257f), used_bytes = 5, total_bytes = 20)

        assertEquals(hashOf("1799990000:0"), read(Element(uptime = Uptime(since = ofEpochSecond(1_799_990_000, 7)))))
        assertEquals(hashOf("4200:8000:0,300,3900:0"), read(Element(steps = Steps(count = 4200, goal = 8000, per_hour = listOf(0, 300, 3900)))))
        assertEquals(hashOf("431:400,395:0"), read(Element(sleep = Sleep(duration = durationOfSeconds(431 * 60 + 59, 0), past_minutes = listOf(400, 395)))))
        assertEquals(hashOf("Krita:0"), read(Element(app = App(name = "Krita"))))
        assertEquals(hashOf(":0"), read(Element(dnd = Dnd())))
        assertEquals(hashOf("${NOON + 30}:1"), read(Element(dnd = Dnd(until = ofEpochSecond(NOON + 30, 0)))))
        assertEquals(hashOf("Backup:home:26:5:20:::3:9:0"), read(Element(value_ = Value(bytes = bytes, count = 3, max = 9))))
        val point = TimePoint(time = ofEpochSecond(NOON - 60, 0), since = ofEpochSecond(NOON - 90, 0))
        assertEquals(hashOf(":::::${NOON - 60}:${NOON - 90}:0:0:0"), read(Element(value_ = Value(time = point))))
    }

    @Test
    fun aRowWithNoDeviceTakesADrawingOfAnyAndAChosenOneOnlyItsOwn() {
        val anySteps = listOf(ElementRef(element = "steps"))
        val onPhone = listOf(ElementRef(element = "steps", device = "phone".encodeUtf8()))
        assertTrue(anySteps.covers(onPhone))
        assertFalse(onPhone.covers(listOf(ElementRef(element = "steps", device = "laptop".encodeUtf8()))))
        assertFalse(anySteps.covers(listOf(laptop)))
        assertFalse(anySteps.covers(null))
    }
}
