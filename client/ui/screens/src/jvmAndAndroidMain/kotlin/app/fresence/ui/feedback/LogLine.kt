package app.fresence.ui.feedback

import kotlin.time.Instant

internal const val CONTINUATION = "\t"
private const val FRAMES_KEPT = 12
private const val CHAIN_LIMIT = 32
private const val APP_FRAMES = "app.fresence."

fun logBody(event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null, dev: Boolean = false, level: LogLevel = LogLevel.ERROR): String {
    val framed = level >= LogLevel.WARN
    return if (dev) body(event, fields.toList(), cause, framed) { it } else body(event, reportedFields(fields).toList(), cause, framed, ::scrub)
}

fun levelledLine(level: LogLevel, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null, dev: Boolean = false): String =
    "${level.name.lowercase()} " + logBody(event, fields, cause, dev, level)

internal fun logLine(at: Instant, level: LogLevel, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null): String =
    "$at ${level.name.lowercase()} " + logBody(event, fields, cause, level = level)

internal fun rootCauseOf(e: Throwable): Throwable? = generateSequence(e.cause) { it.cause }.take(CHAIN_LIMIT).lastOrNull()

private fun body(event: String, fields: List<Pair<String, Any?>>, cause: Throwable?, framed: Boolean, redact: (String) -> String): String = buildString {
    append(event)
    fields.forEach { (key, value) -> append(' ').append(key).append('=').append(logValue(value)) }
    if (cause != null) appendCause(cause, framed, redact)
}

private fun StringBuilder.appendCause(cause: Throwable, framed: Boolean, redact: (String) -> String) {
    val quoting = quotesContent(cause)
    val root = rootCauseOf(cause)
    val named = listOfNotNull(cause, root.takeUnless { framed }).joinToString("; caused by ") { describe(it, quoting, redact) }
    append(" cause=").append(logValue(named))
    if (!framed) return
    appendFrames(cause)
    if (root == null) return
    append('\n').append(CONTINUATION).append("Caused by: ").append(escaped(describe(root, quoting, redact)))
    appendFrames(root)
}

private fun StringBuilder.appendFrames(e: Throwable) {
    val trace = e.stackTrace
    trace.indices
        .sortedBy { if (it == 0 || trace[it].className.startsWith(APP_FRAMES)) 0 else 1 }
        .take(FRAMES_KEPT)
        .sorted()
        .forEach { append('\n').append(CONTINUATION).append("at ").append(trace[it]) }
}

private fun describe(e: Throwable, quoting: Boolean, redact: (String) -> String): String {
    val type = e.javaClass.name
    if (quoting || e.message == null) return type
    return redact("$type: ${e.message}").take(EXCEPTION_TEXT_LIMIT)
}

private fun logValue(value: Any?): String {
    val text = if (value is Throwable) describe(value, quotesContent(value)) { it } else value.toString()
    val bare = text.isNotEmpty() && text.none { it.isWhitespace() || it == '"' || it == '=' }
    return if (bare) escaped(text) else "\"" + escaped(text).replace("\"", "\\\"") + "\""
}

private fun escaped(text: String): String = text.replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n")
