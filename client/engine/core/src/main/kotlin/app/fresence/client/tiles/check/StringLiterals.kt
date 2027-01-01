package app.fresence.client.tiles.check

private val SETTING_TYPES = setOf("number", "date", "time", "text", "place", "choice", "switch", "key", "picture")
private val BEFORE_REGEX = setOf("return", "typeof", "case", "in", "of", "delete", "void", "throw", "new", "else", "do", "yield", "await")
private val AFTER_VALUE = setOf(")", "]", "}")

/** What the author of a program wrote in it: comments and string literals, no object key and no type of a setting. */
internal fun writtenTexts(code: String): List<String> {
    val scanner = Scanner(code)
    val tokens = scanner.tokens()
    fun at(index: Int) = tokens.getOrNull(index)?.takeUnless { it.literal }?.text
    return scanner.comments + tokens.indices.filter { index ->
        val key = at(index + 1) == ":" && (at(index - 1) == "{" || at(index - 1) == ",")
        val type = at(index - 1) == ":" && at(index - 2) == "type" && tokens[index].text in SETTING_TYPES
        tokens[index].literal && !key && !type
    }.map { tokens[it].text }
}

private class Token(val text: String, val literal: Boolean = false)

/** Splits JavaScript far enough to tell its string literals from names, comments and regular expressions. */
private class Scanner(private val source: String) {
    private val found = mutableListOf<Token>()
    private var at = 0
    private val noted = mutableListOf<String>()
    val comments: List<String> get() = noted

    fun tokens(): List<Token> {
        code(inTemplate = false)
        return found
    }

    /** Reads to the end, or inside a template to the brace that closes `${`. */
    private fun code(inTemplate: Boolean) {
        var open = 0
        while (at < source.length) {
            val char = source[at]
            if (char == '{') open++
            if (char == '}') {
                if (inTemplate && open == 0) {
                    at++
                    return
                }
                open--
            }
            next(char)
        }
    }

    private fun next(char: Char) {
        when {
            char == '"' || char == '\'' || char == '`' -> quoted(char)
            source.startsWith("//", at) -> comment("\n")
            source.startsWith("/*", at) -> comment("*/")
            char == '/' && regexMayStart() -> regex()
            char.isWord() -> word()
            else -> {
                if (!char.isWhitespace()) found += Token(char.toString())
                at++
            }
        }
    }

    private fun quoted(quote: Char) {
        val text = StringBuilder()
        at++
        while (at < source.length && source[at] != quote) {
            if (quote == '`' && source.startsWith("\${", at)) {
                found += Token(text.toString(), literal = true)
                text.clear()
                at += 2
                code(inTemplate = true)
                continue
            }
            if (source[at] == '\\') at++
            if (at < source.length) text.append(source[at++])
        }
        at++
        found += Token(text.toString(), literal = true)
    }

    private fun word() {
        val start = at
        while (at < source.length && source[at].isWord()) at++
        found += Token(source.substring(start, at))
    }

    private fun comment(end: String) {
        val closed = source.indexOf(end, at + 2)
        val stop = if (closed < 0) source.length else closed
        noted += source.substring(at + 2, stop)
        at = stop + end.length
    }

    private fun regexMayStart(): Boolean {
        val last = found.lastOrNull() ?: return true
        if (last.literal) return false
        return if (last.text.first().isWord()) last.text in BEFORE_REGEX else last.text !in AFTER_VALUE
    }

    private fun regex() {
        var inClass = false
        at++
        while (at < source.length && source[at] != '\n' && (inClass || source[at] != '/')) {
            if (source[at] == '[') inClass = true
            if (source[at] == ']') inClass = false
            if (source[at] == '\\') at++
            at++
        }
        at++
        // A slash after a regular expression divides, as after a bracket.
        found += Token(")")
    }

    private fun Char.isWord() = isLetterOrDigit() || this == '_' || this == '$'
}
