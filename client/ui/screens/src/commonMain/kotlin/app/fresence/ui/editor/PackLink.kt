package app.fresence.ui.editor

const val PACK_SCHEME = "fresence://pack/"
const val PACK_LINK_PREFIX = "https://fresence.ug3n.com/p#"

fun isPackLink(text: String): Boolean = text.trim().let { it.startsWith(PACK_SCHEME) || it.startsWith(PACK_LINK_PREFIX) }

private fun packPayload(text: String): String {
    val trimmed = text.trim()
    return when {
        trimmed.startsWith(PACK_SCHEME) -> trimmed.removePrefix(PACK_SCHEME)
        trimmed.startsWith(PACK_LINK_PREFIX) -> trimmed.removePrefix(PACK_LINK_PREFIX)
        else -> throw IllegalArgumentException("pack link without $PACK_SCHEME or $PACK_LINK_PREFIX")
    }
}

fun packCodeOf(link: String): String = packPayload(link)
