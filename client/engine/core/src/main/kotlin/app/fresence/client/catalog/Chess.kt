package app.fresence.client.catalog

import app.fresence.client.crypto.wireOf
import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.Element
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.time.Instant

const val CHESS_API = "https://api.chess.com/pub"

private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404
private const val HISTORY_LEN = 40
private const val MAX_MONTHS = 6
private const val CHESS_RULES = "chess"
private const val WIN = "win"
private val drawCodes = setOf("agreed", "repetition", "stalemate", "insufficient", "50move", "timevsinsufficient")
private val endings = mapOf(
    "checkmated" to ChessEnding.CHESS_ENDING_CHECKMATE,
    "resigned" to ChessEnding.CHESS_ENDING_RESIGN,
    "timeout" to ChessEnding.CHESS_ENDING_TIMEOUT,
    "abandoned" to ChessEnding.CHESS_ENDING_ABANDON,
)

private val chessModes = mapOf(
    "rapid" to ChessMode.CHESS_MODE_RAPID,
    "blitz" to ChessMode.CHESS_MODE_BLITZ,
    "bullet" to ChessMode.CHESS_MODE_BULLET,
    "daily" to ChessMode.CHESS_MODE_DAILY,
)

private val json = Json { ignoreUnknownKeys = true }

private class ChessCom(private val http: OkHttpClient, private val version: String, private val log: Logger, private val api: String) {
    fun playerUrl(user: String, vararg tail: String): String {
        val url = api.toHttpUrl().newBuilder().addPathSegment("player").addPathSegment(user.trim().lowercase())
        tail.forEach { url.addPathSegment(it) }
        return url.build().toString()
    }

    suspend fun stats(user: String): Stats = get(playerUrl(user, "stats"), Stats.serializer())

    suspend fun <T> get(url: String, deserializer: DeserializationStrategy<T>): T {
        val body = text(url)
        return parsed { json.decodeFromString(deserializer, body) }
    }

    fun busiestMode(stats: Stats): Pair<ChessMode, ModeRecord>? = listOf(
        ChessMode.CHESS_MODE_RAPID to stats.rapid,
        ChessMode.CHESS_MODE_BLITZ to stats.blitz,
        ChessMode.CHESS_MODE_BULLET to stats.bullet,
        ChessMode.CHESS_MODE_DAILY to stats.daily,
    )
        .filter { (_, record) -> record.games > 0 }
        .maxByOrNull { (_, record) -> record.games }

    private suspend fun text(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "fresence/$version").build()
        return http.newCall(request).await().use { response ->
            when (response.code) {
                HTTP_OK -> response.body.string()
                HTTP_NOT_FOUND -> throw ClientError.NotFound("chess_user")
                else -> throw fromHttp(response)
            }
        }
    }

    private fun <T> parsed(block: () -> T): T = try {
        block()
    } catch (e: SerializationException) {
        unreadable(e)
    } catch (e: IllegalArgumentException) {
        unreadable(e)
    }

    private fun unreadable(e: Exception): Nothing {
        log.error("catalog_chess_answer_unreadable", cause = e)
        throw ClientError.Failed("chess_answer")
    }
}

// The chess element of one player: the busiest mode, the rated games of the last six monthly archives. A closed
// month never changes, so it is kept while the same player is fetched.
class ChessFetcher(http: OkHttpClient, version: String, log: Logger, api: String = CHESS_API) {
    private val chessCom = ChessCom(http, version, log, api)
    private val closedMonths = mutableMapOf<String, List<ArchiveGame>>()
    private var cachedUser: String? = null

    suspend fun fetch(user: String): Element {
        if (user.isBlank()) throw ClientError.NotFound("chess_user")
        val name = user.trim().lowercase()
        if (cachedUser != name) closedMonths.clear()
        cachedUser = name
        val (mode, record) = chessCom.busiestMode(chessCom.stats(name)) ?: throw ClientError.Failed("chess_no_rated_games")
        val rating = record.last?.rating ?: throw ClientError.Failed("chess_no_rated_games")
        val archives = chessCom.get(chessCom.playerUrl(name, "games", "archives"), Archives.serializer()).archives
        val games = recentGames(name, timeClassOf(mode), archives)
        return Element(
            id = "chess",
            chess = Chess(
                user = name,
                mode = mode,
                rating = rating.toInt(),
                best = record.best?.rating?.toInt() ?: 0,
                history = games.map { it.mine(name).rating.toInt() },
                last = games.lastOrNull()?.let { lastGame(name, it, games.getOrNull(games.lastIndex - 1)) },
            ),
        )
    }

    private fun timeClassOf(mode: ChessMode): String = chessModes.entries.first { it.value == mode }.key

    private suspend fun recentGames(user: String, timeClass: String, archives: List<String>): List<ArchiveGame> {
        val games = mutableListOf<ArchiveGame>()
        val newest = archives.lastIndex
        var i = newest
        while (i >= 0 && i > newest - MAX_MONTHS && games.size < HISTORY_LEN) {
            val picked = month(archives[i], current = i == newest)
                .filter { it.rated && it.rules == CHESS_RULES && it.timeClass == timeClass && it.plays(user) }
                .sortedBy { it.endTime }
            games.addAll(0, picked)
            i--
        }
        return games.takeLast(HISTORY_LEN)
    }

    private suspend fun month(url: String, current: Boolean): List<ArchiveGame> {
        if (!current) closedMonths[url]?.let { return it }
        val games = chessCom.get(url, Month.serializer()).games
        if (!current) closedMonths[url] = games
        return games
    }
}

private fun movesPlayed(fen: String): Int {
    val fields = fen.split(' ').filter { it.isNotEmpty() }
    val fullmove = fields.lastOrNull()?.toIntOrNull() ?: return 0
    val blackMovedLast = fields.getOrNull(1) == "w"
    return if (blackMovedLast) fullmove - 1 else fullmove
}

private fun lastGame(user: String, game: ArchiveGame, previous: ArchiveGame?): ChessGame {
    val me = game.mine(user)
    val them = game.theirs(user)
    return ChessGame(
        fen = game.fen,
        color = if (game.white.username.equals(user, ignoreCase = true)) ChessColor.CHESS_COLOR_WHITE else ChessColor.CHESS_COLOR_BLACK,
        result = resultOf(me.result),
        ending = endingOf(me.result, them.result),
        opponent = them.username,
        opponent_rating = them.rating.toInt(),
        moves = movesPlayed(game.fen),
        delta = previous?.let { (me.rating - it.mine(user).rating).toInt() } ?: 0,
        ended_at = wireOf(Instant.fromEpochSeconds(game.endTime)),
        url = game.url,
    )
}

internal fun resultOf(mine: String): ChessResult = when (mine) {
    WIN -> ChessResult.CHESS_RESULT_WIN
    in drawCodes -> ChessResult.CHESS_RESULT_DRAW
    else -> ChessResult.CHESS_RESULT_LOSS
}

internal fun endingOf(mine: String, theirs: String): ChessEnding {
    val loserCode = if (mine == WIN) theirs else mine
    return if (loserCode in drawCodes) ChessEnding.CHESS_ENDING_DRAW else endings[loserCode] ?: ChessEnding.CHESS_ENDING_UNSPECIFIED
}

@Serializable
private class Stats(
    @SerialName("chess_rapid") val rapid: ModeRecord = ModeRecord(),
    @SerialName("chess_blitz") val blitz: ModeRecord = ModeRecord(),
    @SerialName("chess_bullet") val bullet: ModeRecord = ModeRecord(),
    @SerialName("chess_daily") val daily: ModeRecord = ModeRecord(),
)

@Serializable
private class Rated(val rating: Long)

@Serializable
private class Tally(val win: Long = 0, val loss: Long = 0, val draw: Long = 0)

@Serializable
private class ModeRecord(val last: Rated? = null, val best: Rated? = null, val record: Tally = Tally()) {
    val games get() = record.win + record.loss + record.draw
}

@Serializable
private class Archives(val archives: List<String> = emptyList())

@Serializable
private class Month(val games: List<ArchiveGame> = emptyList())

@Serializable
private class Side(val username: String = "", val rating: Long = 0, val result: String = "")

@Serializable
private class ArchiveGame(
    val url: String = "",
    val fen: String = "",
    @SerialName("time_class") val timeClass: String = "",
    val rules: String = "",
    val rated: Boolean = false,
    @SerialName("end_time") val endTime: Long = 0,
    val white: Side = Side(),
    val black: Side = Side(),
) {
    fun plays(user: String) = white.username.equals(user, ignoreCase = true) || black.username.equals(user, ignoreCase = true)

    fun mine(user: String) = if (white.username.equals(user, ignoreCase = true)) white else black

    fun theirs(user: String) = if (white.username.equals(user, ignoreCase = true)) black else white
}
