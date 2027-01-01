package app.fresence.model.scene

import app.fresence.model.toInstant
import com.squareup.wire.Instant
import com.squareup.wire.durationOfSeconds
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.ProgramTile
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneSizes
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

const val TILE_PREFIX = "tile_"
const val TILE_TEXT_MARGIN = 4f

/** The element of the program that draws the widget: an own tile's, or that of the look over a built-in one. */
val Widget.programRef: ElementRef? get() = scene?.ref ?: program?.ref ?: drawn?.ref

val Widget.programTile: String? get() = programRef?.element?.takeIf { it.startsWith(TILE_PREFIX) }?.removePrefix(TILE_PREFIX)

fun Card.programTiles(): Set<String> = layout?.let { it.row + it.detail }.orEmpty().mapNotNullTo(HashSet()) { it.program?.tile }

private val ProgramTile.ref: ElementRef get() = ElementRef(element = TILE_PREFIX + tile)

/** Takes the tile of the changed ref and drops its device: any device of the owner draws a [ProgramTile]. */
internal fun ProgramTile.withRef(change: (ElementRef) -> ElementRef): ProgramTile = copy(tile = change(ref).element.removePrefix(TILE_PREFIX))

fun Widget.withProgramRef(change: (ElementRef) -> ElementRef): Widget = when {
    scene?.ref != null -> copy(scene = scene.copy(ref = change(scene.ref)))
    program != null -> copy(program = program.withRef(change))
    drawn?.ref != null -> copy(drawn = drawn.copy(ref = change(drawn.ref)))
    else -> this
}

/** The element of the own tile the widget is; null for a built-in tile, also for one under a look. */
val Widget.ownTileRef: ElementRef? get() = scene?.ref ?: program?.ref

/** The widget as own tile `ref`: a program one labelled with `programName`, or a scene one when that is null. */
fun Widget.asOwnTile(ref: ElementRef, programName: String?): Widget = if (programName == null) {
    copy(scene = SceneTile(ref = ref), program = null, drawn = null, label = if (program == null) label else "")
} else {
    copy(scene = null, program = ProgramTile(tile = ref.element.removePrefix(TILE_PREFIX)), drawn = null, label = programName)
}

/** False while a card has the tile as another kind of widget, or as a program one under another name. */
fun Layout.holdsAs(tile: String, programName: String?): Boolean = (row + detail)
    .filter { it.ownTileRef?.element == TILE_PREFIX + tile }
    .all { if (programName == null) it.program == null else it.program != null && it.label == programName }

// A scene with no validity stands until it is withdrawn, so its element does not expire in practice.
private val SCENE_STANDS = 3650.days

data class TileSize(val cols: Int, val rows: Int)

/** The sizes a tile takes on the card. */
val TILE_SIZES = listOf(TileSize(1, 1), TileSize(2, 1), TileSize(4, 1), TileSize(2, 2), TileSize(4, 2))

val SceneDrawing.size: TileSize get() = TileSize(cols, rows)

/** The element of one tile from the drawings held of it; null when none can be drawn. */
fun sceneElement(tile: String, drawings: List<SceneDrawing>): Element? {
    val drawn = drawings.filter { it.scene != null && it.observed_at != null }.sortedWith(compareBy({ it.cols }, { it.rows }))
    val observedAt: Instant = drawn.mapNotNull { it.observed_at }.maxWithOrNull(compareBy({ it.getEpochSecond() }, { it.getNano() })) ?: return null
    val validFor = drawn.map { it.valid_until?.toInstant()?.minus(observedAt.toInstant()) ?: SCENE_STANDS }.max()
    return Element(id = TILE_PREFIX + tile, observed_at = observedAt, valid_for = validFor.toWire(), scene = SceneSizes(drawn))
}

private fun Duration.toWire() = coerceIn(Duration.ZERO, SCENE_STANDS).toComponents { seconds, nanoseconds -> durationOfSeconds(seconds, nanoseconds.toLong()) }

/** The scene of the widget's own size, else of the closest width, which the viewer scales. */
fun SceneSizes.sceneFor(size: TileSize): Scene? = drawingFor(size)?.scene

internal fun SceneSizes.drawingFor(size: TileSize): SceneDrawing? = drawings
    .filter { it.scene != null }
    .minWithOrNull(compareBy({ abs(it.cols - size.cols) }, { abs(it.rows - size.rows) }, { -it.cols }, { -it.rows }))
