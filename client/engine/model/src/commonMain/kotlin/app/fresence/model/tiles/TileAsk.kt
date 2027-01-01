package app.fresence.model.tiles

enum class TileAskType { TEXT, NUMBER, DATE, TIME, CHOICE, PLACE }

data class TileAskChoice(val key: String, val title: String)

data class TileAsk(
    val type: TileAskType,
    val label: String,
    val hint: String = "",
    val unit: String = "",
    val min: Double? = null,
    val max: Double? = null,
    val choices: List<TileAskChoice> = emptyList(),
    /** The longest text a record holds, in code points. */
    val maxChars: Int = 0,
)

sealed interface TileAnswered {
    data object Added : TileAnswered

    data object Empty : TileAnswered

    data object TooLong : TileAnswered

    /** A value of another type, no such choice, or a number out of its bounds. */
    data object Invalid : TileAnswered

    /** The tile, the act or its program is gone, or the program failed. */
    data object Unavailable : TileAnswered

    data class Refused(val why: JournalRefusal) : TileAnswered
}
