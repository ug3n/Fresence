package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.BATTERY_SOURCE
import app.fresence.card.tile.CPU_SOURCE
import app.fresence.card.tile.STEPS_SOURCE
import app.fresence.card.tile.UPTIME_SOURCE
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.batterySizes
import app.fresence.card.tile.cols
import app.fresence.card.tile.computerSizes
import app.fresence.card.tile.figureOf
import app.fresence.card.tile.fits
import app.fresence.card.tile.forms
import app.fresence.card.tile.formsFor
import app.fresence.card.tile.kind
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.source
import app.fresence.model.computerElements
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget

fun formsOffered(kind: WidgetKind, source: String?, shape: ValueShape): List<Form> = when (kind) {
    WidgetKind.CLOCK -> formsFor(kind).sortedByDescending { it == Form.FORM_FACE }
    WidgetKind.MEASURE -> if (source == BATTERY_SOURCE) {
        emptyList()
    } else {
        (ReadingForms[source] ?: shape.forms).filter { offered(it, source) }
            .filterNot { hidden(Hiding.UNLISTED, kind, it, source) }
            .sortedByDescending { it == source?.let(LeadingForms::get) }
    }
    else -> formsFor(kind)
}.filter { form -> preferredSizes(kind, form, source).any { offers(kind, form, source, it) } }

private val LeadingForms = mapOf(CPU_SOURCE to Form.FORM_CHIP)

private val ReadingForms = mapOf(UPTIME_SOURCE to listOf(Form.FORM_TEXT))

private fun offered(form: Form, source: String?): Boolean = when (form) {
    Form.FORM_FIGURE -> figureOf(source) != null && source != CPU_SOURCE && source != BATTERY_SOURCE
    Form.FORM_CHIP -> source == CPU_SOURCE
    else -> true
}

private fun sizes(vararg pairs: Pair<Int, Int>) = pairs.map { (cols, rows) -> GridSize(cols, rows) }

private val WideRingSources = setOf("sleep")
private val StorageSources = setOf("memory", "disk")

private val Wide = sizes(2 to 2, 4 to 1)

private val MAX_PARTS = computerElements.size

fun preferredSizes(kind: WidgetKind, form: Form?, source: String? = null, deviceCount: Int = 1): List<GridSize> = when (kind) {
    WidgetKind.CLOCK -> when (form) {
        Form.FORM_DAY -> sizes(2 to 1, 2 to 2, 4 to 1, 4 to 2, 2 to 4, 3 to 4)
        Form.FORM_FACE -> sizes(1 to 1, 2 to 2)
        else -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
    }
    WidgetKind.BATTERY -> batterySizes(deviceCount)
    WidgetKind.COMPUTER -> computerSizes(deviceCount).ifEmpty { (MIN_COMPUTER_PARTS..MAX_PARTS).flatMap(::computerSizes) }
    WidgetKind.IMAGE -> sizes(1 to 1, 2 to 1, 3 to 1, 1 to 2, 2 to 2)
    WidgetKind.AIR -> sizes(1 to 1, 2 to 1, 2 to 2)
    WidgetKind.FLIGHT -> sizes(2 to 1, 2 to 2, 4 to 1)
    WidgetKind.SCENE -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
    WidgetKind.SEASON -> if (form == Form.FORM_FIR) sizes(3 to 3) else sizes(2 to 2)
    else -> formSizes(form, source)
}

private fun formSizes(form: Form?, source: String?): List<GridSize> = when (form) {
    Form.FORM_DIAL, Form.FORM_NUMBER -> sizes(1 to 1)
    Form.FORM_CHIP -> sizes(1 to 1, 2 to 1, 2 to 2)
    Form.FORM_SUN -> sizes(1 to 1, 2 to 1, 3 to 1, 2 to 2, 4 to 1)
    Form.FORM_MOON -> sizes(1 to 1, 2 to 1, 1 to 2, 2 to 2, 4 to 1)
    Form.FORM_TEMP -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
    Form.FORM_FIGURE -> sizes(1 to 1, 2 to 1) + Wide.takeIf { source in StorageSources }.orEmpty()
    Form.FORM_RING -> if (source == STEPS_SOURCE) sizes(1 to 1) else sizes(1 to 1, 2 to 1) + Wide.takeIf { source in WideRingSources }.orEmpty()
    Form.FORM_TEXT -> sizes(1 to 1, 2 to 1)
    Form.FORM_CLOCK -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 1)
    Form.FORM_TIMER -> sizes(2 to 1) + Wide
    Form.FORM_BANNER -> sizes(2 to 1, 4 to 1, 4 to 2)
    Form.FORM_PLAYER -> sizes(2 to 1, 2 to 2, 3 to 1, 4 to 1, 4 to 2)
    Form.FORM_POSTER, Form.FORM_WAVE -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
    Form.FORM_HERO -> sizes(4 to 2, 4 to 1)
    Form.FORM_SKY -> sizes(2 to 1, 2 to 2, 4 to 1, 4 to 2)
    Form.FORM_RATING -> sizes(1 to 1, 2 to 1, 2 to 2, 4 to 2)
    Form.FORM_COVER -> sizes(1 to 1, 2 to 2)
    Form.FORM_VINYL, Form.FORM_SLEEVE -> sizes(1 to 1, 2 to 1, 2 to 2)
    else -> sizes(1 to 1, 2 to 1, 2 to 2)
}

private val Cut = setOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER)

private enum class Hiding { RETIRED, PARKED, UNLISTED }

private class HiddenLook(
    val kind: WidgetKind? = null,
    val form: Form? = null,
    val shapes: Set<TileShape>? = null,
    val sizes: List<GridSize>? = null,
    val sources: Set<String>? = null,
    val except: WidgetKind? = null,
) {
    fun matches(kind: WidgetKind, form: Form?, source: String?, size: GridSize?, shape: TileShape?): Boolean =
        (this.kind == null || kind == this.kind) && kind != except && (this.form == null || form == this.form) &&
            (sources == null || source in sources) && (sizes == null || size in sizes) && (shapes == null || shape in shapes)
}

private val HiddenLooks = mapOf(
    Hiding.RETIRED to listOf(
        HiddenLook(WidgetKind.MEASURE, Form.FORM_NUMBER),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_CLOCK, sources = setOf(UPTIME_SOURCE)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_TIMER, sources = setOf(UPTIME_SOURCE)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_CLOCK, setOf(TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER), sizes(1 to 1)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_CHIP, sizes = sizes(2 to 2)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_CHIP, setOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_CLOVER)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_TEXT, sizes = sizes(1 to 1)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_TEXT, Cut),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_FIGURE, Cut),
        HiddenLook(WidgetKind.CLOCK, Form.FORM_CLOCK, Cut),
        HiddenLook(WidgetKind.CLOCK, Form.FORM_DAY, Cut),
        HiddenLook(WidgetKind.CLOCK, Form.FORM_FACE, sizes = sizes(2 to 1)),
        HiddenLook(
            WidgetKind.CLOCK,
            Form.FORM_FACE,
            setOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_HEART),
            sizes(2 to 2),
        ),
        HiddenLook(WidgetKind.CLOCK, Form.FORM_FACE, setOf(TileShape.TILE_SHAPE_COOKIE)),
        HiddenLook(WidgetKind.WEATHER, Form.FORM_SKY, setOf(TileShape.TILE_SHAPE_CIRCLE)),
        HiddenLook(WidgetKind.WEATHER, Form.FORM_TEMP, Cut),
        HiddenLook(WidgetKind.WEATHER, Form.FORM_MOON, setOf(TileShape.TILE_SHAPE_CLOVER)),
        HiddenLook(WidgetKind.WEATHER, Form.FORM_SUN, setOf(TileShape.TILE_SHAPE_CIRCLE)),
        HiddenLook(WidgetKind.MEDIA, Form.FORM_PLAYER, setOf(TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER)),
        HiddenLook(WidgetKind.MEDIA, Form.FORM_PLAYER, setOf(TileShape.TILE_SHAPE_CIRCLE), sizes(1 to 1, 3 to 1, 4 to 2)),
        HiddenLook(WidgetKind.GAME, Form.FORM_COVER),
        HiddenLook(WidgetKind.GAME, Form.FORM_BANNER, sizes = sizes(2 to 1)),
        HiddenLook(WidgetKind.GAME, Form.FORM_HERO),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_RING, sizes = sizes(2 to 1), sources = setOf(CPU_SOURCE)),
    ),
    Hiding.PARKED to listOf(
        HiddenLook(WidgetKind.CLOCK, Form.FORM_DAY),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_RING, sources = setOf(CPU_SOURCE)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_CHIP, sources = setOf(CPU_SOURCE)),
        HiddenLook(WidgetKind.MEASURE, Form.FORM_FIGURE, sources = setOf("memory")),
        HiddenLook(shapes = Cut, except = WidgetKind.PHOTOS),
        HiddenLook(shapes = setOf(TileShape.TILE_SHAPE_HEART)),
    ),
    Hiding.UNLISTED to listOf(HiddenLook(WidgetKind.MEASURE, Form.FORM_DIAL)),
)

private fun hidden(why: Hiding, kind: WidgetKind, form: Form?, source: String?, size: GridSize? = null, shape: TileShape? = null): Boolean =
    HiddenLooks.getValue(why).any { it.matches(kind, form, source, size, shape) }

fun retired(kind: WidgetKind, form: Form?, source: String?, size: GridSize, shape: TileShape? = null): Boolean =
    hidden(Hiding.RETIRED, kind, form, source, size, shape)

fun offers(kind: WidgetKind, form: Form?, source: String?, size: GridSize, shape: TileShape? = null): Boolean =
    !(kind == WidgetKind.MEASURE && source == BATTERY_SOURCE) && !retired(kind, form, source, size, shape) &&
        !hidden(Hiding.PARKED, kind, form, source, size, shape)

fun Widget.offers(shape: TileShape): Boolean = fits(shape) && offers(kind, shownForm, source, GridSize(cols, rows), shape)

fun Widget.looksOffered(): Boolean {
    val shown = shape.takeIf { it != TileShape.TILE_SHAPE_UNSPECIFIED }
    val size = GridSize(cols, rows)
    return if (kind == WidgetKind.TEXT) offers(WidgetKind.MEASURE, Form.FORM_TEXT, "text", size, shown) else offers(kind, shownForm, source, size, shown)
}

fun Widget.withOfferedShape(): Widget {
    val shown = shape.takeIf { it != TileShape.TILE_SHAPE_UNSPECIFIED } ?: return this
    return if (offers(kind, shownForm, source, GridSize(cols, rows), shown)) this else copy(shape = TileShape.TILE_SHAPE_UNSPECIFIED)
}

data class TileVariant(val form: Form?, val size: GridSize, val source: String? = null, val fits: Boolean = true, val shape: TileShape? = null)

private fun sizesIn(kind: WidgetKind, form: Form?, source: String?, grid: GridKind, deviceCount: Int = 1): List<GridSize> =
    preferredSizes(kind, form, source, deviceCount).filter { it.rows <= grid.rows && offers(kind, form, source, it) }.sortedByDescending { it.cols * it.rows }

fun offeredVariants(kind: WidgetKind, forms: List<Form>, grid: GridKind, source: String? = null, deviceCount: Int = 1): List<TileVariant> =
    if (kind == WidgetKind.MEASURE && source == BATTERY_SOURCE) {
        emptyList()
    } else if (kind == WidgetKind.BATTERY || kind == WidgetKind.COMPUTER) {
        sizesIn(kind, null, null, grid, deviceCount).map { TileVariant(null, it) }
    } else {
        forms.ifEmpty { listOf(null) }.mapNotNull { form -> sizesIn(kind, form, source, grid).firstOrNull()?.let { TileVariant(form, it, source) } }
    }

fun TileVariant.inRow(kind: WidgetKind): TileVariant = sizesIn(kind, form, source, GridKind.ROW).firstOrNull()?.let { copy(size = it) } ?: this

fun TileVariant.fallbacks(kind: WidgetKind, grid: GridKind): List<GridSize> = (listOf(size) + sizesIn(kind, form, source, grid)).distinct()

fun fallbackVariants(kind: WidgetKind, variant: TileVariant, grid: GridKind, shape: ValueShape): List<TileVariant> {
    val forms = if (kind == WidgetKind.MEASURE && variant.source == null) emptyList() else formsOffered(kind, variant.source, shape)
    val others = forms.filter { it != variant.form }.flatMap { form -> sizesIn(kind, form, variant.source, grid).map { TileVariant(form, it, variant.source) } }
    return variant.fallbacks(kind, grid).map { variant.copy(size = it) } + others
}

class Landing(val variant: TileVariant, val placement: Placement)

fun landing(
    kind: WidgetKind,
    variant: TileVariant,
    widgets: List<Widget>,
    grid: GridKind,
    cell: Pair<Int, Int>?,
    shape: ValueShape,
    makeRoom: Boolean = false,
): Landing? {
    val options = fallbackVariants(kind, variant, grid, shape)
    fun TileVariant.landedIn(placement: Placement?) = placement?.let { Landing(this, it) }
    if (cell != null) {
        for (group in options.groupBy { it.form }.values) {
            group.firstNotNullOfOrNull { it.landedIn(widgets.placementAt(it.size, grid, cell)) }?.let { return it }
            val smallest = group.minBy { it.size.cols * it.size.rows }
            smallest.landedIn(widgets.placementByPushing(smallest.size, grid, cell))?.let { return it }
            if (makeRoom) group.firstNotNullOfOrNull { it.landedIn(widgets.placementByMakingRoom(it.size, grid, cell)) }?.let { return it }
        }
    }
    options.firstNotNullOfOrNull { it.landedIn(widgets.placementFree(it.size, grid)) }?.let { return it }
    if (!makeRoom || cell == null) return null
    return options.firstNotNullOfOrNull { it.landedIn(widgets.placementByPushingOut(it.size, grid, cell)) }
}

internal fun tileLook(form: Form?, cols: Int) = TileVariant(form, GridSize(cols, 1))

private val SourceLooks = mapOf(
    "disk" to tileLook(Form.FORM_RING, 1),
    "memory" to tileLook(Form.FORM_RING, 1),
    UPTIME_SOURCE to tileLook(Form.FORM_TEXT, 2),
    "app" to tileLook(Form.FORM_TEXT, 2),
    "steps" to tileLook(Form.FORM_RING, 1),
    "sleep" to tileLook(Form.FORM_RING, 2),
)

internal val SourceOrder = listOf("cpu", "disk", "memory", BATTERY_SOURCE, "uptime", "app", "steps", "sleep")
    .withIndex().associate { (i, source) -> source to i }

private val ShapeLooks = mapOf(
    ValueShape.TEXT to tileLook(Form.FORM_TEXT, 2),
    ValueShape.FILL to tileLook(Form.FORM_RING, 2),
    ValueShape.TIME to tileLook(Form.FORM_TIMER, 2),
)

private val KindLooks = mapOf(
    WidgetKind.BATTERY to tileLook(null, 1),
    WidgetKind.COMPUTER to tileLook(null, MAX_PARTS),
    WidgetKind.PHOTOS to tileLook(null, 1),
    WidgetKind.CLOCK to tileLook(Form.FORM_CLOCK, 2),
    WidgetKind.WEATHER to tileLook(Form.FORM_SKY, 2),
    WidgetKind.MEDIA to tileLook(Form.FORM_PLAYER, 4),
    WidgetKind.GAME to tileLook(Form.FORM_BANNER, 4),
    WidgetKind.CHESS to tileLook(Form.FORM_RATING, 2),
    WidgetKind.IMAGE to tileLook(null, 1),
    WidgetKind.AIR to tileLook(null, 2),
    WidgetKind.FLIGHT to tileLook(null, 2),
    WidgetKind.SEASON to TileVariant(Form.FORM_GLOBE, GridSize(2, 2)),
)

internal fun TileVariant.within(kind: WidgetKind, grid: GridKind): TileVariant? {
    val sizes = sizesIn(kind, form, source, grid)
    return (size.takeIf { it in sizes } ?: sizes.firstOrNull())?.let { copy(size = it) }
}

fun galleryVariant(kind: WidgetKind, source: String?, grid: GridKind, shape: ValueShape): TileVariant? {
    val forms = formsOffered(kind, source, shape)
    if (kind == WidgetKind.MEASURE && forms.isEmpty()) return null
    val wanted = if (kind == WidgetKind.MEASURE) SourceLooks[source] ?: ShapeLooks.getValue(shape) else KindLooks[kind]
    return wanted?.takeIf { it.form in forms || forms.isEmpty() }?.copy(source = source)?.within(kind, grid)
        ?: offeredVariants(kind, forms, grid, source).firstOrNull()
}
