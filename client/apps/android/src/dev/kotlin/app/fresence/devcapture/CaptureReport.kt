package app.fresence.devcapture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal class VideoInfo(val startNs: Long?, val stoppedNs: Long?, val refused: Boolean, val widthPx: Int?, val heightPx: Int?, val frameRate: Int?)

internal fun captureReportJson(base: String, video: VideoInfo?, batch: String, capture: Int, captures: Int): String {
    val report = Json.parseToJsonElement(base).jsonObject
    val extra = buildJsonObject {
        put("video", video?.let(::videoJson) ?: JsonNull)
        put("batch", batch)
        put("capture", capture)
        put("captures", captures)
    }
    return Json.encodeToString(JsonObject.serializer(), JsonObject(report + extra))
}

private fun videoJson(video: VideoInfo): JsonElement = buildJsonObject {
    put("start_ns", video.startNs?.let(::JsonPrimitive) ?: JsonNull)
    put("stopped_ns", video.stoppedNs?.let(::JsonPrimitive) ?: JsonNull)
    put("refused", video.refused)
    val size = if (video.widthPx == null || video.heightPx == null) JsonNull else JsonArray(listOf(JsonPrimitive(video.widthPx), JsonPrimitive(video.heightPx)))
    put("size_px", size)
    put("frame_rate", video.frameRate?.let(::JsonPrimitive) ?: JsonNull)
}
