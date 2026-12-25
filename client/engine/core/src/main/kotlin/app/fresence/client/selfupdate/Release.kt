package app.fresence.client.selfupdate

data class Release(val version: String, val assetUrl: String, val checksumsUrl: String, val signatureUrl: String) {
    val assetName: String get() = assetUrl.substringAfterLast('/')
}

fun isNewer(latest: String, current: String): Boolean {
    if (latest.isBlank()) return false
    if (current.isBlank()) return true
    if ("-dev" in current) return false
    val l = parseVersion(latest)
    val c = parseVersion(current)
    if (l == null || c == null) return latest.trim() != current.trim()
    for (i in 0 until 3) {
        if (l.numbers[i] != c.numbers[i]) return l.numbers[i] > c.numbers[i]
    }
    return c.preRelease && !l.preRelease
}

private class ParsedVersion(val numbers: IntArray, val preRelease: Boolean)

private fun parseVersion(raw: String): ParsedVersion? {
    val v = raw.trim().removePrefix("v")
    val core = v.substringBefore('-').substringBefore('+')
    val parts = core.split('.')
    if (parts.size > 3) return null
    val numbers = IntArray(3)
    parts.forEachIndexed { i, part -> numbers[i] = part.toIntOrNull()?.takeIf { it >= 0 } ?: return null }
    return ParsedVersion(numbers, preRelease = core.length < v.length)
}
