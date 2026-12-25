package app.fresence.devreport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.random.Random

private const val ID_ALPHABET = "23456789abcdefghjkmnpqrstuvwxyz"
private const val ID_SUFFIX_CHARS = 4
private val ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

enum class ReportPart(val field: String, val file: String, val mime: String, val required: Boolean) {
    REPORT("report", "report.json", "application/json", true),
    EVENTS("events", "events.jsonl", "application/x-ndjson", true),
    LOG("log", "log.txt", "text/plain", true),
    SCREENSHOT("screenshot", "screenshot.jpg", "image/jpeg", false),
    SCREEN("screen", "screen.json", "application/json", false),
    VIDEO("video", "replay.mp4", "video/mp4", false),
}

enum class NavMode(val wire: String) { GESTURE("gesture"), THREE_BUTTON("three_button"), TWO_BUTTON("two_button") }

enum class DataKind(val wire: String) { DEMO("demo"), REAL("real") }

enum class DevServer(val wire: String) { UP("up"), DOWN("down"), UNKNOWN("unknown") }

class DeviceInfo(val model: String, val sdk: Int, val refreshHz: Int, val navMode: NavMode, val widthPx: Int, val heightPx: Int)

class ReportInfo(
    val id: String,
    val createdAt: OffsetDateTime,
    val kind: String,
    val text: String,
    val buildId: String,
    val appVersion: String,
    val device: DeviceInfo,
    val route: String?,
    val data: DataKind,
    val devServer: DevServer,
    val wallMs: Long,
    val monoNs: Long,
)

fun reportId(at: OffsetDateTime, random: Random = Random.Default): String =
    at.format(ID_TIME) + "-" + (1..ID_SUFFIX_CHARS).map { ID_ALPHABET[random.nextInt(ID_ALPHABET.length)] }.joinToString("")

fun reportJson(info: ReportInfo): String = Json.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
        put("id", info.id)
        put("created_at", info.createdAt.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("kind", info.kind)
        put("text", info.text)
        put("build_id", info.buildId)
        put("app_version", info.appVersion)
        put(
            "device",
            buildJsonObject {
                put("model", info.device.model)
                put("sdk", info.device.sdk)
                put("refresh_hz", info.device.refreshHz)
                put("nav_mode", info.device.navMode.wire)
                put("screen_px", JsonArray(listOf(JsonPrimitive(info.device.widthPx), JsonPrimitive(info.device.heightPx))))
            },
        )
        put("route", info.route?.let(::JsonPrimitive) ?: JsonNull)
        put("data", info.data.wire)
        put("dev_server", info.devServer.wire)
        put(
            "clock",
            buildJsonObject {
                put("wall_ms", info.wallMs)
                put("mono_ns", info.monoNs)
            },
        )
    },
)

class ReportBundle(val id: String, val wallMs: Long, val parts: Map<ReportPart, ByteArray>) {
    init {
        require(ReportPart.entries.filter { it.required }.all { it in parts }) { "report parts missing" }
    }
}
