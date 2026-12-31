package app.fresence.model.scene

private const val MAX_LINK_CHARS = 2048
private const val MAX_HOST_CHARS = 253
private val SENT_AS_WRITTEN = '!'..'~'
private const val NEVER_IN_AN_ADDRESS = "\"<>\\^`{|}"
private val TEL = Regex("tel:\\+[0-9]+")
private val HOST_LABEL = Regex("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val PORT = Regex("[0-9]{1,5}")
private val BROKEN_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

/**
 * Whether a tap of a tile may open [address]: `https` with a punycode host and no user part, or `tel:` with a plus and
 * digits. All of it is ASCII, so what is shown is what is opened.
 */
fun opensLink(address: String): Boolean {
    if (address.length > MAX_LINK_CHARS || !address.all { it in SENT_AS_WRITTEN && it !in NEVER_IN_AN_ADDRESS }) return false
    if (TEL.matches(address)) return true
    if (!address.startsWith("https://") || BROKEN_ESCAPE.containsMatchIn(address)) return false
    val authority = address.removePrefix("https://").takeWhile { it !in "/?#" }
    val host = authority.substringBefore(':')
    if (':' in authority && !PORT.matches(authority.substringAfter(':'))) return false
    return host.length <= MAX_HOST_CHARS && host.split('.').all(HOST_LABEL::matches)
}
