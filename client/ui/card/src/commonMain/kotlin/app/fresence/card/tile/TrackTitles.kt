package app.fresence.card.tile

import app.fresence.card.media.fromVideoSite
import app.fresence.card.sky.at
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Widget

private const val IDLE_ART = "fresence:idle"
internal const val IDLE_GLYPH_FRACTION = 0.6f

internal fun idleMedia(text: String) = Media(title = text, art_url = IDLE_ART, kind = MediaKind.MEDIA_KIND_MUSIC, playing = false)

internal val Media.idle get() = art_url == IDLE_ART

internal val Media.trackKey get() = Triple(title, artist, art_url)

internal val Media.songKey get() = Triple(title, kind, idle)

internal enum class MediaSource { PLAYER, VINYL, YOUTUBE }

internal fun mediaSource(widget: Widget, media: Media): MediaSource = when {
    widget.shownForm == Form.FORM_VINYL -> MediaSource.VINYL
    media.fromVideoSite && widget.shownForm == Form.FORM_PLAYER -> MediaSource.YOUTUBE
    else -> MediaSource.PLAYER
}

private const val BRACKET_FREE_TAIL = """[^()\[\]]*"""
private const val LONGEST_SHORTENED_TITLE = 1000
private const val SUFFIX_DASH = " - "

private val FeaturingCredit = Regex("""(feat|ft|featuring)\b\.?\s.*""", RegexOption.IGNORE_CASE)
private val NoiseTitleParts = Regex(
    listOf(
        """(\d{4}\s+)?(digital\s+)?re-?master(ed)?\b$BRACKET_FREE_TAIL""",
        """official\b$BRACKET_FREE_TAIL""",
        """((music|lyrics?)\s+video|lyrics?|visuali[sz]er)""",
        """radio\s+(edit|mix|version)""",
        """(single|album|mono|stereo)\s+(version|mix)|mono|stereo""",
        """explicit|clean""",
    ).joinToString("|"),
    RegexOption.IGNORE_CASE,
)
private val RunOfSpaces = Regex("""\s{2,}""")
private val InlineFeaturing = Regex("""\s(feat\.|ft\.|featuring)(?=\s)""", RegexOption.IGNORE_CASE)
private val ArtistFeaturing = Regex("""[(\[]\s*(feat\.?|ft\.|featuring)\s|\s(feat\.|ft\.|featuring)\s""", RegexOption.IGNORE_CASE)

fun Media.shortTitle(): String = title.shortTrackTitle()

fun Media.shortArtist(): String = artist.shortArtistName()

internal fun String.shortTrackTitle(): String {
    if (length > LONGEST_SHORTENED_TITLE) return this
    val cut = withoutNoiseGroups().trimEnd().withoutNoiseSuffixes().withoutInlineFeaturing()
    return if (cut == this) this else cut.replace(RunOfSpaces, " ").trim().ifEmpty { this }
}

internal fun String.shortArtistName(): String {
    val at = ArtistFeaturing.find(this)?.range?.first ?: return this
    return substring(0, at).trim().ifEmpty { this }
}

private fun String.withoutNoiseGroups(): String {
    val kept = StringBuilder()
    var i = 0
    while (i < length) {
        val end = if (this[i] == '(' || this[i] == '[') groupEnd(i) else -1
        if (end < 0) {
            kept.append(this[i++])
            continue
        }
        if (!substring(i + 1, end).trim().isNoiseNote()) kept.append(this, i, end + 1)
        i = end + 1
    }
    return kept.toString()
}

private fun String.isNoiseNote(): Boolean = FeaturingCredit.matches(this) || NoiseTitleParts.matches(withoutNoiseGroups().trim())

private fun String.groupEnd(start: Int): Int {
    var depth = 0
    for (i in start until length) {
        when (this[i]) {
            '(', '[' -> depth++
            ')', ']' -> if (--depth == 0) return i
        }
    }
    return -1
}

private fun String.withoutNoiseSuffixes(): String {
    var rest = this
    while (true) {
        val dash = rest.lastIndexOf(SUFFIX_DASH)
        if (dash < 0) return rest
        val suffix = rest.substring(dash + SUFFIX_DASH.length)
        val groups = suffix.indexOfAny(charArrayOf('(', '[')).takeIf { it >= 0 } ?: suffix.length
        if (!suffix.substring(0, groups).trim().isNoiseNote()) return rest
        rest = "${rest.substring(0, dash)} ${suffix.substring(groups)}".trimEnd()
    }
}

private fun String.withoutInlineFeaturing(): String {
    val kept = StringBuilder()
    var from = 0
    while (true) {
        val credit = InlineFeaturing.find(this, from) ?: break
        kept.append(this, from, credit.range.first)
        from = creditEnd(credit.range.last + 1)
    }
    return kept.append(this, from, length).toString()
}

private fun String.creditEnd(from: Int): Int {
    var end = from
    while (end < length && this[end] !in "()[]" && !startsWith(SUFFIX_DASH, end)) end++
    while (end > from && this[end - 1].isWhitespace()) end--
    return end
}
