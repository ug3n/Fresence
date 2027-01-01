package app.fresence.desktop.tileagent

import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileWishHeld
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishOption
import fresence.content.v1.WishQuestion
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration

internal const val ASK_TOOL = "ask"
private const val QUESTIONS_MAX = 3
private val OPTIONS = 2..6
private const val ASK_LINE_MAX_CHARS = 120
private val SAMPLE = Regex("""[a-z0-9_-]+@\d+/[a-z0-9_-]+""")

internal const val STILL_ASKING = "Still waiting, stop here.\nThe questions are at the request in the app. " +
    "Make nothing: you are asked again once they answer."

internal fun JsonArrayBuilder.askTool() {
    tool(
        ASK_TOOL,
        "Ask the user up to $QUESTIONS_MAX questions, once a request and before anything is made. Only when the answers make different " +
            "tiles. The app adds an own answer and \"Decide yourself\" to each, so give no such option. Waits for the answers and returns them.",
        required = listOf("id", "questions"),
    ) {
        field("id", "string", "The id a wish gave")
        putJsonObject("questions") {
            put("type", "array")
            put(
                "description",
                "Each is {id, text, options: [{id, label, sample?, shows?, icon?}]} with ${OPTIONS.first}-${OPTIONS.last} options. " +
                    "`sample` is a style picture the app ships, only one a guide names. Without it the app sketches the option in thin " +
                    "lines: `shows` is what the tile would show, one of $PLAN_KINDS; for an option that is no tile, " +
                    "as \"the phone\", leave it out and give `icon`, a Material Symbol",
            )
        }
    }
}

private fun failed(text: String) = ToolResult(text, failed = true)

private fun JsonObject.words(name: String) = string(name)?.trim().orEmpty()

private fun objects(list: Any?): List<JsonObject> = (list as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

private fun questionsOf(arguments: JsonObject): List<WishQuestion> = objects(arguments["questions"]).map { question ->
    WishQuestion(
        id = question.words("id"),
        text = question.words("text"),
        options = objects(question["options"]).map {
            WishOption(
                id = it.words("id"),
                label = it.words("label"),
                sample = it.words("sample"),
                shows = planKind(it.words("shows")),
                icon = it.words("icon"),
            )
        },
    )
}

private fun optionSketchFaults(arguments: JsonObject): List<String> = objects(arguments["questions"]).flatMap { question ->
    objects(question["options"]).flatMap { option ->
        sketchFaults("question ${question.words("id")}, option ${option.words("id")}", option.words("shows"), option.words("icon"))
    }
}

private fun lineFault(of: String, name: String, value: String): String? = when {
    value.isEmpty() -> "$of has no `$name`"
    value.length > ASK_LINE_MAX_CHARS -> "$of: `$name` is ${value.length} characters, at most $ASK_LINE_MAX_CHARS"
    else -> null
}

private fun faults(questions: List<WishQuestion>): List<String> {
    if (questions.size !in 1..QUESTIONS_MAX) return listOf("`questions` takes 1-$QUESTIONS_MAX questions, not ${questions.size}")
    return listOfNotNull("two questions have one id".takeIf { questions.map { it.id }.toSet().size != questions.size }) +
        questions.flatMapIndexed { index, question ->
            val of = "question ${question.id.ifEmpty { "${index + 1}" }}"
            listOfNotNull(
                lineFault(of, "id", question.id),
                lineFault(of, "text", question.text),
                "$of takes ${OPTIONS.first}-${OPTIONS.last} options, not ${question.options.size}".takeIf { question.options.size !in OPTIONS },
                "$of has two options with one id".takeIf { question.options.map { it.id }.toSet().size != question.options.size },
            ) + question.options.flatMap { option ->
                listOfNotNull(
                    lineFault("$of, an option", "id", option.id),
                    lineFault("$of, option ${option.id}", "label", option.label),
                    "$of, option ${option.id}: there is no sample `${option.sample}`, leave `sample` out"
                        .takeIf { option.sample.isNotEmpty() && !SAMPLE.matches(option.sample) },
                )
            }
        }
}

private fun WishQuestion.answered(answer: WishAnswer): String {
    val words = answer.words
    val option = answer.option
    return "\n- $text " + when {
        words != null -> "In their words: $words"
        option != null -> options.firstOrNull { it.id == option }?.label ?: option
        else -> "They left it to you, decide yourself."
    }
}

/** Nothing while a question has no answer. */
internal fun TileWishHeld.answeredLines(): String {
    val lines = asked.mapNotNull { question -> answers[question.id]?.let(question::answered) }
    return if (lines.isEmpty()) "" else "\n  They were asked and answered, do not ask again:${lines.joinToString("")}"
}

internal class AskTool(private val bench: TileBench) {
    private val questions get() = bench.questions

    suspend fun ask(arguments: JsonObject, session: String?, run: RunPass?, patience: Duration): ToolResult {
        val id = arguments.string("id") ?: return failed("$ASK_TOOL needs the string `id` and the list `questions`.")
        bench.unnamed(id)?.let { return failed("$it, then $ASK_TOOL.") }
        val wish = questions.wish(id) ?: return failed("No request `$id`.")
        if (wish.asked.isNotEmpty()) {
            val answers = wish.asked.mapNotNull { question -> wish.answers[question.id]?.let(question::answered) }.joinToString("")
            return failed("$id was asked already, once a request.$answers")
        }
        if (wish.plan != null || wish.version > 0) return failed("Ask before anything of $id is made.")
        val asked = questionsOf(arguments)
        val faults = faults(asked) + optionSketchFaults(arguments)
        if (faults.isNotEmpty()) return failed("Not asked:${faults.joinToString("") { "\n- $it" }}\nNext: fix that and call $ASK_TOOL again.")
        if (!questions.ask(id, asked, session, run?.taken)) return takenBack(id)
        run.whileAsking { withTimeoutOrNull(minOf(patience, PERSON_WAIT)) { questions.awaitAnswers(id) } } ?: return ToolResult(STILL_ASKING)
        val held = questions.wish(id)?.takeIf { it.waits_since == null && it.answers.isNotEmpty() } ?: return takenBack(id)
        questions.resume(id, session)
        val answers = held.asked.mapNotNull { question -> held.answers[question.id]?.let(question::answered) }.joinToString("")
        return ToolResult("The user answered:$answers\nNext: go on with the request.")
    }

    private fun takenBack(id: String) = failed("The user took back the request for $id. Stop working on it.")
}
