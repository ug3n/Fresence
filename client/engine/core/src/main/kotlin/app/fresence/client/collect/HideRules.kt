package app.fresence.client.collect

import app.fresence.protocol.HIDE_PACKS
import fresence.content.v1.HideSettings
import fresence.content.v1.Media

private const val WORD_WILDCARD = "*"

private val UNSPACED_SCRIPTS = setOf(
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.THAI,
    Character.UnicodeScript.LAO,
    Character.UnicodeScript.KHMER,
    Character.UnicodeScript.MYANMAR,
)

private fun Int.isWordCodePoint() = (Character.isLetter(this) || Character.isDigit(this)) && Character.UnicodeScript.of(this) !in UNSPACED_SCRIPTS

private fun foldCase(text: String): String = buildString {
    text.codePoints().forEach { appendCodePoint(Character.toLowerCase(it)) }
}

private class HideRule(rule: String) {
    private val openStart = rule.startsWith(WORD_WILDCARD)
    private val openEnd = rule.endsWith(WORD_WILDCARD)
    val text = foldCase(rule).removePrefix(WORD_WILDCARD).removeSuffix(WORD_WILDCARD)

    fun matches(field: String): Boolean {
        var at = field.indexOf(text)
        while (at >= 0) {
            val end = at + text.length
            val startsWord = openStart || at == 0 || !field.codePointBefore(at).isWordCodePoint()
            val endsWord = openEnd || end == field.length || !field.codePointAt(end).isWordCodePoint()
            if (startsWord && endsWord) return true
            at = field.indexOf(text, at + 1)
        }
        return false
    }
}

class HideRules(val ruleTexts: List<String>, val apps: Set<String> = emptySet()) {
    private val rules = ruleTexts.map(::HideRule).filter { it.text.isNotEmpty() }

    fun hides(vararg fields: String?): Boolean = fields.any { field -> field != null && foldCase(field).let { lower -> rules.any { it.matches(lower) } } }

    fun hidesApp(packageName: String?): Boolean = !packageName.isNullOrEmpty() && packageName in apps

    fun hidesPackage(name: String?, packageName: String?): Boolean = hidesApp(packageName) || hides(name, packageName)

    fun hidesMedia(media: Media): Boolean = hidesApp(media.player) || hides(media.player, media.title, media.artist, media.album, media.url)

    fun hidesGame(name: String, id: String?): Boolean = hidesApp(id) || hides(name, id)
}

fun hideRulesOf(hide: HideSettings?, apps: Set<String> = hide?.apps.orEmpty().toSet()): HideRules {
    val settings = hide ?: HideSettings()
    val off = settings.pack_off.toSet()
    return HideRules(settings.rules + settings.packs.flatMap { HIDE_PACKS[it].orEmpty() - off }, apps)
}
