package app.fresence.client

import app.fresence.client.runtime.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal fun requireNoThrowableFields(event: String, fields: Array<out Pair<String, Any?>>) {
    val thrown = fields.filter { it.second is Throwable }.map { it.first }
    require(thrown.isEmpty()) { "$event passes an exception as a field $thrown, pass it as cause" }
}

private class RecordedLine(val level: String, val event: String, val fields: Map<String, Any?>, val cause: Throwable?) {
    override fun toString(): String {
        val values = fields.entries.joinToString { "${it.key}=${it.value}" }
        val causes = generateSequence(cause) { it.cause }.joinToString("") { " <- $it" }
        return "$level $event $values$causes"
    }
}

class RecordingLog(private val name: String) : Logger {
    private val recorded = MutableStateFlow<List<RecordedLine>>(emptyList())

    val events: List<String> get() = recorded.value.map { it.event }
    val errors: List<String> get() = recorded.value.filter { it.level == "ERROR" }.map { it.event }
    val lines: List<String> get() = recorded.value.map { it.toString() }

    private fun record(level: String, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) {
        requireNoThrowableFields(event, fields)
        val line = RecordedLine(level, event, fields.toMap(), cause)
        recorded.update { it + line }
        if (level == "DEBUG" || level == "INFO") return
        println("$name $line")
    }

    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("DEBUG", event, fields, cause)
    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("INFO", event, fields, cause)
    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("WARN", event, fields, cause)
    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("ERROR", event, fields, cause)

    fun has(event: String) = event in events

    fun count(event: String) = events.count { it == event }

    fun fields(event: String): List<Map<String, Any?>> = recorded.value.filter { it.event == event }.map { it.fields }

    fun causes(event: String): List<Throwable?> = recorded.value.filter { it.event == event }.map { it.cause }
}
