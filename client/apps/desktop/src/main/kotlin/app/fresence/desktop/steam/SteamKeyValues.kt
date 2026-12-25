package app.fresence.desktop.steam

import app.fresence.desktop.next

// Valve's KeyValues text format. Both files read here are shallow, so pairs come with their depth instead of a tree.
private fun scanKeyValues(data: ByteArray, onPair: (depth: Int, key: String, value: String) -> Unit) {
    var depth = 0
    var pending: String? = null
    var i = 0
    while (i < data.size) {
        val c = data[i].toInt().toChar()
        when {
            c == '{' || c == '}' -> {
                depth += if (c == '{') 1 else -1
                pending = null
                i++
            }
            c == '/' && i + 1 < data.size && data[i + 1] == '/'.code.toByte() -> while (i < data.size && data[i] != '\n'.code.toByte()) i++
            c == '"' -> {
                val (token, next) = readQuoted(data, i) ?: return
                i = next
                val key = pending
                if (key != null) onPair(depth, key, token)
                pending = if (key == null) token else null
            }
            else -> i++
        }
    }
}

private fun readQuoted(data: ByteArray, start: Int): Pair<String, Int>? {
    val out = java.io.ByteArrayOutputStream()
    var j = start + 1
    while (j < data.size) {
        when (val b = data[j]) {
            '\\'.code.toByte() -> {
                if (j + 1 >= data.size) return null
                j++
                out.write(
                    when (data[j]) {
                        'n'.code.toByte() -> '\n'.code
                        't'.code.toByte() -> '\t'.code
                        else -> data[j].toInt()
                    },
                )
            }
            '"'.code.toByte() -> return out.toString(Charsets.UTF_8) to j + 1
            else -> out.write(b.toInt())
        }
        j++
    }
    return null
}

// KeyValues keys are case-insensitive, and an appmanifest mixes "appid" with "LastPlayed".
internal fun rootScalars(data: ByteArray): Map<String, String> = buildMap {
    scanKeyValues(data) { depth, key, value -> if (depth == 1) put(key.lowercase(), value) }
}

// Library roots sit at depth 2; the "apps" block under each holds sizes keyed by appid one level down.
internal fun libraryPaths(data: ByteArray): List<String> = buildList {
    scanKeyValues(data) { depth, key, value -> if (depth == 2 && key.equals("path", ignoreCase = true) && value.isNotEmpty()) add(value) }
}
