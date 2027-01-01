package app.fresence.ui.factory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.geometry.GridKind
import app.fresence.media.LogError
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSize
import app.fresence.model.tiles.TileJournal
import app.fresence.uikit.attempt
import fresence.content.v1.AllowedHost
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Scene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private val TUNE_WRITTEN_AFTER = 500.milliseconds

/** A cell of the card a tile was dropped on. */
class TileDrop(val grid: GridKind, val col: Int, val row: Int, val id: String? = null)

/** A tile that waits for the user to confirm its removal. */
class TileRemoval(val tile: String, val name: String)

/**
 * A tile card `on` has to take: a new one, or the new look of the one in widget `from`.
 * `lookOf` is as in [CustomTiles.lookOf], `programName` as in [CustomTiles.programName].
 */
class TileArrival(
    val on: String,
    val ref: ElementRef,
    val size: TileSize,
    val from: String? = null,
    val undoable: Boolean = false,
    val lookOf: String? = null,
    val programName: String? = null,
)

/** The shell line of a tile the user asked to read before approving it, and those asked about after it. */
class LineReview(val tile: String, val line: String, val next: List<String> = emptyList())

/** A look the user chose that the card may not draw yet; `written` once the account holds it, `drawn` what it looked like where it was chosen. */
data class LookAhead(val look: TileLook, val written: Boolean, val drawn: Map<TileSize, Scene> = emptyMap())

class VersionPut(val tile: String, val from: Int, val to: Int)

fun List<CustomTile>.stillOn(put: VersionPut): Boolean = any { it.id == put.tile && it.onCard == put.to }

/** What the card editor does with the user's own tiles. */
@OptIn(FlowPreview::class)
class CardTiles(
    val tiles: CustomTiles,
    val cards: CustomCards,
    val journal: TileJournal,
    val clock: Clock,
    val open: () -> String,
    private val scope: CoroutineScope,
    private val tuneRefused: (Throwable) -> Unit,
    private val dropFromCards: (tile: String) -> Boolean,
    private val tookTile: (tile: String) -> Unit,
    private val logWarn: LogError,
) {
    val shownPreviews = mutableMapOf<String, TilePreview>()

    internal fun journalPage(tile: String) = TileJournalState(
        journal,
        tile,
        scope,
        clock,
        name = { tiles.view.value.tiles.firstOrNull { it.id == tile }?.name.orEmpty() },
    ) { TimeZone.currentSystemDefault() }

    private var arrivals by mutableStateOf(emptyList<TileArrival>())

    val arrival: TileArrival? get() = open().let { card -> arrivals.firstOrNull { it.on == card } }

    /** A tile that left the open card for good. */
    var removed by mutableStateOf<String?>(null)
        private set

    var removal by mutableStateOf<TileRemoval?>(null)
        private set

    var review by mutableStateOf<LineReview?>(null)
        private set

    /** The tiles just placed or being tuned, one look of each, until the card draws it so. */
    var ahead by mutableStateOf(emptyList<LookAhead>())
        private set

    private val userRemoved = MutableStateFlow(emptySet<String>())

    /** The tiles and requests the user removed here; the account alone does not tell a removal from a refusal. */
    val letGo: StateFlow<Set<String>> = userRemoved.asStateFlow()

    fun forgotten(removed: Set<String>) = userRemoved.update { it - removed }

    private val beingRemoved = MutableStateFlow(emptySet<String>())

    /** The tiles and requests whose removal the account has not answered yet. */
    val leaving: StateFlow<Set<String>> = beingRemoved.asStateFlow()

    private suspend fun letGo(subject: String, ask: suspend () -> Unit): Result<Unit> {
        beingRemoved.update { it + subject }
        try {
            return attempt { ask() }.onSuccess { userRemoved.update { it + subject } }
        } finally {
            beingRemoved.update { it - subject }
        }
    }

    private val unwritten = MutableStateFlow<TileLook?>(null)
    private val writes = Mutex()

    init {
        scope.launch { unwritten.debounce(TUNE_WRITTEN_AFTER).collect { flush() } }
    }

    /** Throws when the account did not take the tile. */
    suspend fun place(tile: MadeTile, approvedLines: List<String>, from: String? = null, undoable: Boolean = false) {
        val on = open()
        val lookOf = tiles.lookOf(tile.look)
        val programName = tiles.programName(tile.look)
        val ref = writeLook(tile, approvedLines).getOrThrow()
        arrivals += TileArrival(on, ref, tile.look.size, from, undoable, lookOf, programName)
    }

    /** Writes a tile the card already shows; throws when the account did not take it. */
    suspend fun write(tile: MadeTile) {
        writeLook(tile, approvedLines = emptyList()).getOrThrow()
    }

    private suspend fun writeLook(tile: MadeTile, approvedLines: List<String>) = attempt { tiles.placeTile(tile.look, approvedLines) }
        .onSuccess {
            tookTile(tile.look.tile)
            drawAhead(LookAhead(tile.look.copy(version = null, state = null), written = true, drawn = tile.drawings))
        }
        .onFailure { failed("tile_place_failed", tile.look.tile, it) }

    fun aheadOf(tile: String): LookAhead? = ahead.firstOrNull { it.look.tile == tile }

    fun putVersion(look: TileLook) {
        flush()
        scope.launch { writes.withLock { writeLook(MadeTile("", look, emptyMap()), approvedLines = emptyList()) } }
    }

    /** Draws the tile by its newest version as it is set up now; throws when the account did not take it. */
    suspend fun putNewest(id: String): VersionPut? {
        val tile = tiles.view.value.tiles.firstOrNull { it.id == id } ?: return null
        val before = tile.onCard
        val newest = tile.versions.last().number
        write(MadeTile(tile.name, asSetUp(id, newest) ?: return null, emptyMap()))
        return before?.takeIf { it != newest }?.let { VersionPut(id, it, newest) }
    }

    fun putBack(put: VersionPut) {
        if (tiles.view.value.tiles.stillOn(put)) asSetUp(put.tile, put.from)?.let(::putVersion)
    }

    private fun asSetUp(id: String, version: Int): TileLook? {
        val setup = aheadOf(id)?.look?.setup ?: tiles.view.value.tiles.firstOrNull { it.id == id }?.setup
        return setup?.let { TileLook(id, version, MadeTileSize, state = null, setup = it) }
    }

    fun reviewLines(tile: String, lines: List<String>) {
        review = lines.firstOrNull()?.let { LineReview(tile, it, lines.drop(1)) }
    }

    /** Only the user's own press on the sheet gets here with `approved`. */
    fun answerLine(asked: LineReview, approved: Boolean) {
        if (review === asked) reviewLines(asked.tile, asked.next)
        if (!approved) return tiles.leaveTileLine(asked.tile, asked.line)
        scope.launch { attempt { tiles.approveTileLine(asked.tile, asked.line) }.onFailure { failed("tile_approve_failed", asked.tile, it) } }
    }

    private fun drawAhead(next: LookAhead) {
        ahead = ahead.filterNot { it.look.tile == next.look.tile } + next
    }

    fun askToRemove(tile: String, name: String) {
        removal = TileRemoval(tile, name)
    }

    fun keepTile() {
        removal = null
    }

    /** A card that was only asked for loses nothing but the words, so nothing is asked first. */
    fun takeBack(card: String) {
        scope.launch {
            letGo(card) { tiles.stopAsking(card) }
                .onFailure { failed("card_take_back_failed", card, it) }
        }
    }

    /** Takes the tile off the cards once the account let it go; throws when the account kept it. */
    suspend fun remove(tile: String) {
        letGo(tile) { tiles.removeCustomTile(tile) }.onFailure { failed("tile_remove_failed", tile, it) }.getOrThrow()
        if (unwritten.value?.tile == tile) unwritten.value = null
        ahead = ahead.filterNot { it.look.tile == tile }
        if (dropFromCards(tile)) removed = tile
    }

    fun left(tile: String) {
        if (removed == tile) removed = null
    }

    fun arrived(taken: TileArrival) {
        arrivals = arrivals.filterNot { it === taken }
    }

    /** A remake that is no look goes beside its tile by design; a look there means the tile refused it or is gone. */
    fun wentBeside(arrival: TileArrival) {
        if (arrival.lookOf == null) return
        logWarn("tile_look_went_beside", arrayOf("tile" to arrival.ref.element, "kind" to arrival.lookOf), null)
    }

    fun tune(look: TileLook) {
        if (unwritten.value?.tile != look.tile) flush()
        unwritten.value = look
        val drawn = aheadOf(look.tile)?.drawn.orEmpty()
        drawAhead(LookAhead(look, written = false, drawn = drawn))
    }

    /** Writes what is tuned and not yet in the account, without waiting for the pause. */
    fun flush() {
        val look = unwritten.getAndUpdate { null } ?: return
        scope.launch {
            withContext(NonCancellable) {
                val written = writes.withLock { attempt { tiles.tuneTile(look) } }.onFailure {
                    failed("tile_tune_failed", look.tile, it)
                    tuneRefused(it)
                }.isSuccess
                ahead = ahead.mapNotNull { if (it.look === look) it.copy(written = true).takeIf { written } else it }
            }
        }
    }

    /** Writes a setting the user filled; null takes it back. A tile that is gone by then keeps nothing. */
    fun setSetting(tile: String, name: String, value: FieldValue?) = writeOn(tile, "tile_setting_failed") { tiles.setTileSetting(tile, name, value) }

    fun setTapAdds(tile: String, amount: Double?) = writeOn(tile, "tile_setting_failed") { tiles.setTileTapAdds(tile, amount) }

    fun setDayStart(tile: String, minutes: Int) = writeOn(tile, "tile_setting_failed") { tiles.setTileDayStart(tile, minutes) }

    fun allowHosts(tile: String, hosts: List<AllowedHost>) = writeOn(tile, "tile_hosts_not_allowed") { tiles.allowTileHosts(tile, hosts) }

    private fun writeOn(tile: String, failure: String, write: suspend () -> Unit) {
        scope.launch {
            withContext(NonCancellable) {
                writes.withLock {
                    if (tiles.view.value.tiles.none { it.id == tile }) return@withLock
                    attempt { write() }.onFailure {
                        failed(failure, tile, it)
                        tuneRefused(it)
                    }
                }
            }
        }
    }

    fun caughtUp(shown: LookAhead) {
        ahead = ahead.filterNot { it === shown }
    }

    private fun failed(event: String, tile: String, error: Throwable) = logWarn(event, arrayOf("tile" to tile), error)
}

data class EditorTiles(val card: CardTiles, val field: AskState?, val openJournal: ((tile: String) -> Unit)? = null) {
    val goOn: ((String) -> Unit)? = field?.let { asked ->
        { tile -> asked.agents.drawers.value.starter()?.id?.let { asked.goOn(tile, it) } }
    }
}
