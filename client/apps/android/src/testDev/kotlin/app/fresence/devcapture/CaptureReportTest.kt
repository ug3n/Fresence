package app.fresence.devcapture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals

private const val BASE = """{"id":"20261216-101502-k7qx","kind":"capture","route":"rooms","clock":{"wall_ms":1,"mono_ns":2}}"""

private fun parse(json: String) = Json.parseToJsonElement(json).jsonObject

class CaptureReportTest {
    @Test
    fun `the report names its batch, its number and how many captures the batch holds`() {
        val json = parse(captureReportJson(BASE, null, "20261216-101500-abcd", 2, 3))
        assertEquals("20261216-101500-abcd", json["batch"]!!.jsonPrimitive.content)
        assertEquals(2, json["capture"]!!.jsonPrimitive.int)
        assertEquals(3, json["captures"]!!.jsonPrimitive.int)
    }

    @Test
    fun `everything the report already carried is kept`() {
        val json = parse(captureReportJson(BASE, null, "b", 1, 1))
        assertEquals("20261216-101502-k7qx", json["id"]!!.jsonPrimitive.content)
        assertEquals("rooms", json["route"]!!.jsonPrimitive.content)
        assertEquals(2, json["clock"]!!.jsonObject["mono_ns"]!!.jsonPrimitive.long)
    }

    @Test
    fun `a capture without a recording has a null video`() {
        assertEquals(JsonNull, parse(captureReportJson(BASE, null, "b", 1, 1))["video"])
    }

    @Test
    fun `a recorded video carries its first frame time, size, frame rate and the stop time`() {
        val video = parse(captureReportJson(BASE, VideoInfo(81_000_000_000_000, 90_000_000_000_000, false, 1080, 2400, 120), "b", 1, 1))["video"]!!.jsonObject
        assertEquals(81_000_000_000_000, video["start_ns"]!!.jsonPrimitive.long)
        assertEquals(90_000_000_000_000, video["stopped_ns"]!!.jsonPrimitive.long)
        assertEquals(listOf(1080, 2400), video["size_px"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals(120, video["frame_rate"]!!.jsonPrimitive.int)
        assertEquals(false, video["refused"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `a refused consent is reported as refused with no times and no size`() {
        val video = parse(captureReportJson(BASE, VideoInfo(null, null, true, null, null, null), "b", 1, 1))["video"]!!.jsonObject
        assertEquals(true, video["refused"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, video["start_ns"])
        assertEquals(JsonNull, video["size_px"])
    }
}
