package app.fresence.desktop

import app.fresence.client.pushed.MAX_VALUE_TEXT_BYTES
import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.osCapabilities
import app.fresence.model.lookViolation
import app.fresence.protocol.ApiValueColor
import app.fresence.protocol.ApiValueMood
import app.fresence.protocol.ApiValueView
import app.fresence.protocol.ProtocolJson
import app.fresence.protocol.Rfc3339
import app.fresence.ui.platform.CommandShell
import fresence.content.v1.Bytes
import fresence.content.v1.Fraction
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.Value
import fresence.content.v1.ValueColor
import fresence.content.v1.ValueMood
import fresence.content.v1.ValueView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toJavaInstant

private val DEFAULT_COMMAND_TIMEOUT = 5.seconds
private const val MAX_LINE_BYTES = 200
private const val UTF8_CONTINUATION_MASK = 0xC0
private const val UTF8_CONTINUATION = 0x80
private const val MAX_PARTS = 256

@Serializable
internal enum class CommandFailureReason {
    @SerialName("failed")
    FAILED,

    @SerialName("timeout")
    TIMEOUT,

    @SerialName("empty")
    EMPTY,

    @SerialName("invalid")
    INVALID,
}

@Serializable
internal data class CommandValue(
    val text: String? = null,
    val subtext: String? = null,
    val fill: Double? = null,
    val parts: List<Double>? = null,
    @SerialName("used_bytes") val usedBytes: Long? = null,
    @SerialName("total_bytes") val totalBytes: Long? = null,
    @Serializable(with = Rfc3339::class) val time: Instant? = null,
    @Serializable(with = Rfc3339::class) val since: Instant? = null,
    val view: ApiValueView? = null,
    val color: ApiValueColor? = null,
    val mood: ApiValueMood? = null,
    val count: Int? = null,
    val max: Int? = null,
)

internal fun CommandValue.toElement(): Value {
    val label = TextValue(text = text.orEmpty(), subtext = subtext.orEmpty())
    val fraction = Fraction(label = label, fill = (fill ?: 0.0).toFloat(), parts = parts.orEmpty().map { it.toFloat() })
    val body = when {
        time != null || since != null -> Value(time = TimePoint(time = time?.toJavaInstant(), since = since?.toJavaInstant()))
        usedBytes != null && totalBytes != null -> Value(bytes = Bytes(fraction, used_bytes = usedBytes, total_bytes = totalBytes))
        fill != null -> Value(fraction = fraction)
        else -> Value(text = label)
    }
    return withLook(body)
}

private fun CommandValue.withLook(body: Value): Value = body.copy(
    view = view?.let { ValueView.valueOf("VALUE_VIEW_${it.name}") } ?: ValueView.VALUE_VIEW_UNSPECIFIED,
    color = color?.let { ValueColor.valueOf("VALUE_COLOR_${it.name}") } ?: ValueColor.VALUE_COLOR_UNSPECIFIED,
    mood = mood?.let { ValueMood.valueOf("VALUE_MOOD_${it.name}") } ?: ValueMood.VALUE_MOOD_UNSPECIFIED,
    count = count ?: 0,
    max = max ?: 0,
)

internal class CommandFailure(val reason: CommandFailureReason, message: String? = null) : Exception(message)

internal typealias CommandRunner = suspend (command: String, timeout: Duration) -> CommandValue

internal class CommandValues(
    private val scope: CoroutineScope,
    private val log: Logger,
    private val onChanged: () -> Unit,
    private val run: CommandRunner = ::runCommandValue,
) {
    private val caches = ConcurrentHashMap<String, CachedCommand>()

    fun value(id: String, command: String, intervalS: Long?, timeoutS: Long?): CommandValue? = caches.computeIfAbsent(id) { CachedCommand(id) }.get(
        command,
        ttl = (intervalS ?: 0).seconds,
        timeout = timeoutS?.seconds ?: DEFAULT_COMMAND_TIMEOUT,
    )

    private inner class CachedCommand(private val id: String) {
        private var command: String? = null
        private var value: CommandValue? = null
        private var at: TimeMark? = null
        private var running = false
        private var lastError: String? = null

        @Synchronized
        fun get(command: String, ttl: Duration, timeout: Duration): CommandValue? {
            if (command != this.command) {
                value = null
                at = null
            }
            this.command = command
            if (value != null && ttl > Duration.ZERO && at?.let { it.elapsedNow() < ttl } == true) return value
            if (!running) {
                running = true
                scope.launch { refresh(command, timeout) }
            }
            return value
        }

        private suspend fun refresh(command: String, timeout: Duration) {
            val result = try {
                Result.success(run(command, timeout))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (settle(command, result)) notifyChanged()
        }

        private fun notifyChanged() {
            try {
                onChanged()
            } catch (e: Exception) {
                log.error("collect_command_changed_failed", "id" to id, cause = e)
            }
        }

        @Synchronized
        private fun settle(command: String, result: Result<CommandValue>): Boolean {
            running = false
            if (command != this.command) return true
            val had = value
            result.onSuccess {
                lastError = null
                value = it
                at = TimeSource.Monotonic.markNow()
            }.onFailure {
                val reason = (it as? CommandFailure)?.reason ?: CommandFailureReason.FAILED
                val message = firstLine(it.message.orEmpty()).ifEmpty { null }
                if ("$reason $message" != lastError) {
                    lastError = "$reason $message"
                    log.warn("collect_command_failed", "id" to id, "reason" to reason.name.lowercase(), cause = it)
                }
            }
            return value != null && value != had
        }
    }
}

internal interface ScriptShell {
    val kind: CommandShell

    // The charset of output that is not UTF-8, null when the system has no such second one.
    val legacyCharset: Charset?

    val nullDevice: File

    fun command(script: String): List<String>
}

// Output goes to files rather than pipes: a background child that keeps a pipe open
// would hold the read past the command's own exit.
internal suspend fun printedBy(command: String, timeout: Duration, maxBytes: Int = Int.MAX_VALUE): String = runInterruptible(Dispatchers.IO) {
    val stdout = File.createTempFile("fresence-command", ".out")
    val stderr = File.createTempFile("fresence-command", ".err")
    try {
        val process = try {
            ProcessBuilder(osCapabilities.shell.command(command))
                .redirectInput(ProcessBuilder.Redirect.from(osCapabilities.shell.nullDevice))
                .redirectOutput(stdout)
                .redirectError(stderr)
                .start()
        } catch (e: IOException) {
            throw CommandFailure(CommandFailureReason.FAILED, e.message)
        }
        try {
            if (!process.waitFor(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
                throw CommandFailure(CommandFailureReason.TIMEOUT, timeout.toString())
            }
        } finally {
            killTree(process)
        }
        if (process.exitValue() != 0) {
            throw CommandFailure(CommandFailureReason.FAILED, lastLine(commandOutputText(stderr.readBytes())).ifEmpty { "exit status ${process.exitValue()}" })
        }
        if (stdout.length() > maxBytes) throw CommandFailure(CommandFailureReason.INVALID, "the output is over ${maxBytes / 1024} KiB")
        commandOutputText(stdout.readBytes())
    } finally {
        stdout.delete()
        stderr.delete()
    }
}

internal suspend fun runCommandValue(command: String, timeout: Duration): CommandValue = parseCommandOutput(printedBy(command, timeout))

internal fun commandOutputText(bytes: ByteArray, legacy: Charset? = osCapabilities.shell.legacyCharset): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    String(bytes, legacy ?: Charsets.UTF_8)
}

internal fun parseCommandOutput(output: String): CommandValue {
    val trimmed = output.trim()
    if (trimmed.isEmpty()) throw CommandFailure(CommandFailureReason.EMPTY)
    if (!trimmed.startsWith('{')) return CommandValue(text = firstLine(trimmed))
    val element = try {
        Json.parseToJsonElement(trimmed)
    } catch (e: SerializationException) {
        throw CommandFailure(CommandFailureReason.INVALID, e.message)
    }
    schemaViolation(element)?.let { throw CommandFailure(CommandFailureReason.INVALID, it) }
    val value = try {
        ProtocolJson.decodeFromJsonElement(CommandValue.serializer(), element)
    } catch (e: IllegalArgumentException) {
        throw CommandFailure(CommandFailureReason.INVALID, e.message)
    }
    value.toElement().lookViolation()?.let { throw CommandFailure(CommandFailureReason.INVALID, it) }
    return value
}

private val TEXT_FIELDS = listOf("text", "subtext", "fill", "parts", "used_bytes", "total_bytes", "count", "max")
private val SHOWN_FIELDS = listOf("text", "time", "count", "mood")

private val DEPENDENT_REQUIRED = mapOf(
    "subtext" to listOf("text"),
    "fill" to listOf("text"),
    "parts" to listOf("fill"),
    "used_bytes" to listOf("total_bytes", "fill"),
    "total_bytes" to listOf("used_bytes"),
    "since" to listOf("time"),
    "count" to listOf("max"),
    "max" to listOf("count"),
)

// Keep in agreement with $defs/ApiValue in protocol/json/schema/local_api.json.
private fun schemaViolation(element: JsonElement): String? {
    val value = element as? JsonObject ?: return "not an object"
    if (value.isEmpty()) return "no fields"
    return value.firstNotNullOfOrNull { (name, field) -> fieldViolation(name, field) } ?: fieldsViolation(value.keys)
}

private val FIELD_CHECKS: Map<String, (JsonElement) -> Boolean> = mapOf(
    "text" to { it.isString() },
    "subtext" to { it.isString() },
    "time" to { it.isString() },
    "since" to { it.isString() },
    "fill" to { it.fraction() != null },
    "parts" to { field -> field is JsonArray && field.size <= MAX_PARTS && field.all { it.fraction() != null } },
    "used_bytes" to { it.isWholeFrom(0, Long.MAX_VALUE) },
    "total_bytes" to { it.isWholeFrom(1, Long.MAX_VALUE) },
    "view" to { it.isOneOf(ApiValueView.entries) },
    "color" to { it.isOneOf(ApiValueColor.entries) },
    "mood" to { it.isOneOf(ApiValueMood.entries) },
    "count" to { it.isWholeFrom(0, Int.MAX_VALUE.toLong()) },
    "max" to { it.isWholeFrom(1, Int.MAX_VALUE.toLong()) },
)

private fun fieldViolation(name: String, field: JsonElement): String? {
    val fits = FIELD_CHECKS[name] ?: return "unknown field $name"
    return "invalid $name".takeIf { !fits(field) || field.isOversizedText(name) }
}

private fun fieldsViolation(names: Set<String>): String? {
    DEPENDENT_REQUIRED.forEach { (name, needs) ->
        if (name in names) needs.firstOrNull { it !in names }?.let { return "$name needs $it" }
    }
    if (SHOWN_FIELDS.none { it in names }) return "needs text, time, count or mood"
    return TEXT_FIELDS.takeIf { "time" in names }?.firstOrNull { it in names }?.let { "time excludes $it" }
}

private fun JsonElement.isString() = this is JsonPrimitive && isString

private fun JsonElement.isOneOf(entries: List<Enum<*>>) = isString() && entries.any { it.name.lowercase() == (this as JsonPrimitive).content }

private fun JsonElement.isOversizedText(name: String) =
    (name == "text" || name == "subtext") && (this as JsonPrimitive).content.encodeToByteArray().size > MAX_VALUE_TEXT_BYTES

private fun JsonElement.fraction() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it in 0.0..1.0 }

private fun JsonElement.isWholeFrom(least: Long, most: Long) = (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.let { it in least..most } == true

internal fun firstLine(text: String): String = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let(::truncate).orEmpty()

private fun lastLine(text: String): String = truncate(text.trim().substringAfterLast('\n').trim())

private fun truncate(line: String): String {
    val bytes = line.toByteArray()
    if (bytes.size <= MAX_LINE_BYTES) return line
    var cut = MAX_LINE_BYTES
    while (cut > 0 && (bytes[cut].toInt() and UTF8_CONTINUATION_MASK) == UTF8_CONTINUATION) cut--
    return String(bytes, 0, cut)
}
