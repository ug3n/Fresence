package app.fresence.client.tiles

import app.fresence.model.scene.declaresTile

private val fence = Regex("```[A-Za-z]*[ \\t]*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
private val declaresSource = Regex("""\bsource\s*\(\s*\{""")
private val viewLine = Regex("""^tile\s*\(\s*\{""", RegexOption.MULTILINE)
private val sourceLine = Regex("""^source\s*\(\s*\{""", RegexOption.MULTILINE)

/** The program in the answer of an AI app; a null `source` is one the answer does not have. */
data class TileAnswer(val code: String, val source: String?) {
    companion object {
        /** Reads the whole answer, or what "Copy" of a code block gives; null when there is no program in it. */
        fun of(answer: String): TileAnswer? {
            val blocks = fence.findAll(answer).map { it.groupValues[1] }.toList()
            val code = blocks.lastOrNull(::declaresTile) ?: answer.takeIf(::declaresTile) ?: return null
            return split(code) ?: TileAnswer(code.trim(), blocks.lastOrNull { it != code && declaresSource.containsMatchIn(it) }?.trim())
        }

        private fun split(block: String): TileAnswer? {
            val view = viewLine.find(block)?.range?.first ?: return null
            val source = sourceLine.find(block)?.range?.first ?: return null
            val (first, second) = maxOf(view, source).let { block.take(it).trim() to block.drop(it).trim() }
            return if (view < source) TileAnswer(first, second) else TileAnswer(second, first)
        }
    }
}
