package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.usedBackground
import app.fresence.model.holdsDate
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.problem_background_url
import app.fresence.ui.resources.problem_chess_missing
import app.fresence.ui.resources.problem_chess_user
import app.fresence.ui.resources.problem_command
import app.fresence.ui.resources.problem_image_url
import app.fresence.ui.resources.problem_value_empty
import app.fresence.ui.resources.problem_value_id
import app.fresence.ui.resources.problem_value_source
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import fresence.local.v1.Command
import org.jetbrains.compose.resources.StringResource

enum class Problem { VALUE_SOURCE, IMAGE_URL, BACKGROUND_URL, BACKGROUND_EMPTY, VALUE_ID, VALUE_EMPTY, COMMAND, CHESS_USER, CHESS_MISSING }

internal val ImageUrl = Regex("""^https://\S+$""")
private val ValueId = Regex("^[a-z][a-z0-9_]*$")
private val ChessUser = Regex("^[A-Za-z0-9_-]{3,25}$")

fun isValueId(id: String): Boolean = ValueId.matches(id)

fun isChessUser(name: String): Boolean = ChessUser.matches(name)

data class TileProblem(val grid: GridKind?, val index: Int?, val problem: Problem, val key: String? = null, val commandId: String? = null)

fun List<TileProblem>.concerning(grid: GridKind, index: Int, key: String): Set<Problem> =
    filter { it.grid == null || (it.grid == grid && if (it.key == null) it.index == index else it.key == key) }
        .mapTo(mutableSetOf()) { it.problem }

fun Layout.problems(commands: List<Command>, chessUser: String, keyed: Boolean = false): List<TileProblem> {
    val tiles = GridKind.entries.flatMap { grid ->
        val widgets = when (grid) {
            GridKind.ROW -> row
            GridKind.DETAIL -> detail
        }
        widgets.flatMapIndexed { index, widget -> widget.problems().map { TileProblem(grid, index, it, widget.id.takeIf { keyed }) } }
    }
    val values = commands.flatMap { command ->
        listOfNotNull(
            Problem.VALUE_ID.takeIf { !isValueId(command.id) },
            Problem.COMMAND.takeIf { command.interval_s < 1 },
        ).map { TileProblem(null, null, it, commandId = command.id.takeIf { keyed }) }
    }
    val chess = if (chessUser.isNotEmpty() && !isChessUser(chessUser)) listOf(TileProblem(null, null, Problem.CHESS_USER)) else emptyList()
    return tiles + values + chess
}

internal fun Widget.problems(): List<Problem> = listOfNotNull(
    Problem.IMAGE_URL.takeIf { image?.let { !ImageUrl.matches(it.url) } == true },
    Problem.BACKGROUND_URL.takeIf { usedBackground?.url?.let { it.isNotEmpty() && !ImageUrl.matches(it) } == true },
    Problem.BACKGROUND_EMPTY.takeIf { background?.url?.isEmpty() == true },
    Problem.VALUE_SOURCE.takeIf { measure?.let { it.ref?.element.isNullOrEmpty() && !it.holdsDate } == true },
    Problem.VALUE_EMPTY.takeIf { text?.let { it.text.isBlank() } == true },
)

val Problem.shown: Boolean get() = this != Problem.BACKGROUND_EMPTY

val Problem.label: StringResource
    get() = when (this) {
        Problem.VALUE_SOURCE -> Res.string.problem_value_source
        Problem.IMAGE_URL -> Res.string.problem_image_url
        Problem.BACKGROUND_URL, Problem.BACKGROUND_EMPTY -> Res.string.problem_background_url
        Problem.VALUE_ID -> Res.string.problem_value_id
        Problem.VALUE_EMPTY -> Res.string.problem_value_empty
        Problem.COMMAND -> Res.string.problem_command
        Problem.CHESS_USER -> Res.string.problem_chess_user
        Problem.CHESS_MISSING -> Res.string.problem_chess_missing
    }
