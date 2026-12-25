package app.fresence.archtest

import java.io.File

private val logSources = listOf(
    "screens" to "src",
    "design" to "src",
    "media" to "src",
    "core" to "src/main",
    "desktopApp" to "src/main",
    "androidApp" to "src/main",
    "androidApp" to "src/dev",
)

private val TEST_SOURCES = Regex("""Test/|/(?:frameProbe|twitchy)/""")

// `this(` is how clipPlaybackFailed calls the LogError it extends.
private val LOG_CALL = Regex(
    """(?:\b\w*[lL]og\w*\??\.(?:debug|info|warn|error|failure)|\blog(?:Error|Warn)|\breport|\bthis|\bval fields = arrayOf)\(""",
)

internal fun logFiles(): List<File> = logSources
    .flatMap { (module, path) -> ktFiles(File(moduleDir(module), path)) }
    .filterNot { TEST_SOURCES.containsMatchIn(it.invariantSeparatorsPath) }

internal fun logCalls(text: String): List<String> = LOG_CALL.findAll(text).map { argumentsAt(text, it.range.last + 1) }.toList()

internal fun argumentsAt(text: String, start: Int): String {
    var depth = 1
    var end = start
    while (depth > 0 && end < text.length) {
        when (text[end]) {
            '(' -> depth++
            ')' -> depth--
        }
        end++
    }
    return text.substring(start, end)
}
