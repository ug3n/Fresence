package app.fresence.devreport

private const val PART_SEPARATOR = ';'
private const val VALUE_SEPARATOR = '='

object ReportState {
    const val ROUTE = "route"
    const val ROOM = "room"
    const val SCROLL = "scroll"
    const val VIEWER = "viewer"
    const val DEMO = "demo"
    const val STUDIO = "studio"

    fun encode(parts: Map<String, String>): String? =
        parts.toSortedMap().entries.joinToString(PART_SEPARATOR.toString()) { "${it.key}$VALUE_SEPARATOR${it.value}" }.ifEmpty { null }

    fun parse(text: String?): Map<String, String> = text.orEmpty().split(PART_SEPARATOR).mapNotNull { part ->
        val at = part.indexOf(VALUE_SEPARATOR)
        if (at <= 0) null else part.substring(0, at) to part.substring(at + 1)
    }.toMap()

    fun viewer(owner: String, post: String): String = "$owner/$post"

    fun viewerOf(state: Map<String, String>): Pair<String, String>? =
        state[VIEWER]?.split('/')?.takeIf { it.size == 2 && it.all(String::isNotEmpty) }?.let { it[0] to it[1] }
}
