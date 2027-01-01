package app.fresence.client.tiles

import app.fresence.model.scene.TILE_TEXT_MARGIN
import app.fresence.protocol.TILE_RECORD_TEXT_MAX_CHARS
import fresence.content.v1.Scene
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private const val SMALL_TEXT = 10.95f
private const val TOUCH = 1f
private const val COVERED = 0.15f
private const val HIDING = 0.35f
private const val READABLE = 3f
private const val UNREADABLE = 0.25f
private const val GONE = 2f
private const val OFF_STEP = 1f
private const val OFF_ROWS = 8
private const val OFF_REACH = 2f / 3
private const val OFF_SHARE = 0.02f
private const val TOLD_APART = 1.4f
private const val LIES_ON = 0.2f
private const val SOLID = 0.5f
private const val FORM_SAMPLES = 12
private const val MIN_TARGET = 48f
private const val MAX_TARGETS = 4
private const val BIG = 0.6f
private const val WIDE_TEXT = 0.3f
private const val NOTE_GAP = 10f
private const val THIN = 6f
private const val MAX_FORMS = 6
private const val MAX_TEXTS = 3
private const val NEAR_FROM = 1.5f
private const val NEAR_TO = 4f

/** Something a person would see as wrong in a drawing; a fault has to be fixed, a note is weighed. */
sealed interface TileLook : TileProblem {
    sealed interface OfTargets : TileLook

    sealed interface OfContrast : TileLook

    sealed interface OfProgram : TileLook

    val node: String
    val fault: Boolean get() = true

    /** How far off it is, to keep the worst of the drawings it was seen in. */
    val amount: Float get() = 0f

    data class OffPlate(override val node: String, val icon: Boolean, val side: String, override val amount: Float, val width: Float) : TileLook

    data class SmallText(override val node: String, val size: Float) : TileLook {
        override val amount get() = -size
    }

    data class TextOverText(override val node: String, val other: String, override val amount: Float) : TileLook

    data class Covered(override val node: String, val by: String, override val amount: Float) : TileLook

    data class LowContrast(override val node: String, val ratio: Float, val scheme: String, val halfOn: String? = null, val off: OffGround? = null) :
        OfContrast {
        override val amount get() = -ratio
    }

    /** A form that lies on another one and is told from it by the hue at best, which a viewer with a grey scheme does not have. */
    data class Merged(override val node: String, val other: String, val ratio: Float, val scheme: String) : OfContrast {
        override val fault get() = false
        override val amount get() = -ratio
    }

    data class BrokenText(override val node: String, val text: String) : TileLook

    data class SmallTarget(override val node: String, val short: Float) : OfTargets {
        override val amount get() = -short
    }

    data class TargetsOverlap(override val node: String, val other: String, override val amount: Float) : OfTargets

    data class TooManyTargets(override val node: String, val count: Int) : OfTargets

    data class UnchangedByAct(override val node: String) : OfProgram {
        override val fault get() = false
    }

    /** The knob or setting [name] draws the same at each of its ends. */
    data class UnchangedByOption(val name: String, val ofKnobs: Boolean) : OfProgram {
        override val node get() = if (ofKnobs) "knob $name" else "setting $name"
        override val fault get() = false
    }

    data class Busy(override val node: String, val texts: Int, val most: Int) : TileLook {
        override val fault get() = false
    }

    data class Crowded(override val node: String, val forms: Int) : TileLook {
        override val fault get() = false
    }

    data class NoBigForm(override val node: String, val share: Float) : TileLook {
        override val fault get() = false
    }

    data class Thin(override val node: String, val width: Float) : TileLook {
        override val fault get() = false
        override val amount get() = -width
    }

    data class LoneIcon(override val node: String) : TileLook {
        override val fault get() = false
    }

    data class NearMiss(override val node: String, val other: String, val line: String, override val amount: Float) : TileLook {
        override val fault get() = false
    }

    /** `node` tells the row and how many there are. */
    data class RowMissing(override val node: String) : OfProgram

    /** `node` stands while the value of `data.[source]`, read from [app], runs. */
    data class Standing(override val node: String, val source: String, val app: String, val text: Boolean) : OfProgram

    data class Moments(val wrong: MomentFault) : OfProgram {
        override val node get() = "moments ${wrong.name}"
    }

    data class ReadHere(override val node: String, val reading: String, val ofOtherDevices: Boolean = false) : OfProgram {
        override val fault get() = false
    }

    /** A fact gives the record field or the setting [label], which has no `friends`. */
    data class FriendsSee(val label: String) : OfProgram {
        override val node get() = label
        override val fault get() = false
    }

    /** No viewer draws the canvases of this size, [reason] is the bound they are over. */
    data class CostlyCanvas(val reason: String) : OfProgram {
        override val node get() = "canvas: $reason"
    }

    /** `add` of the act [node] returned [field] as the record cannot hold it. */
    data class BadAdd(override val node: String, val field: String, val wrong: AddFault) : OfProgram
}

enum class MomentFault { PAST, OUT_OF_ORDER, NOT_FINITE }

enum class AddFault { UNDECLARED, WRONG_TYPE, TOO_LONG }

/** A text that reads except where it leaves the form under it by one side. */
data class OffGround(val words: String, val side: String)

private fun Float.whole() = roundToInt().toString()

private fun Float.tenth() = ((this * 10).roundToInt() / 10f).toString()

internal fun TileLook.line(): String = when (this) {
    is TileLook.OffPlate -> placeLine()

    is TileLook.SmallText -> "text `$node` is drawn at ${size.tenth()}, make it at least 11 or give it more room"

    is TileLook.TextOverText -> "`$node` and `$other` overlap by ${amount.whole()}, move them apart"

    is TileLook.Covered -> "`$by` is drawn over ${(amount * 100).whole()}% of `$node`, draw the text after the form or move one"

    is TileLook.OfContrast -> contrastLine()

    is TileLook.BrokenText -> "text `$node` reads \"$text\", a value is missing from the data"

    is TileLook.OfTargets -> targetLine()

    is TileLook.OfProgram -> programLine()

    is TileLook.Busy -> "$texts texts, at most $most on this size"

    is TileLook.Crowded -> "$forms forms and no grid, keep one big form and at most 5 more"

    is TileLook.NoBigForm ->
        "the largest form is ${(share * 100).whole()}% of the tile's height in its biggest state, make one at least 70%"

    is TileLook.Thin -> "`$node` is ${width.tenth()} wide, make it at least 6"

    is TileLook.LoneIcon -> "icon `$node` stands alone, put it inside a form or drop it"

    is TileLook.NearMiss -> "the $line of `$node` and `$other` differ by ${amount.tenth()}, align them or set them clearly apart"
}

private fun TileLook.OffPlate.placeLine(): String = when {
    icon -> "icon `$node` is ${amount.whole()} past the $side edge of the tile, move it in"

    side == "left" || side == "right" ->
        "text `$node` is ${amount.whole()} too wide for its place at the $side edge, give it maxW ${(width - amount).toInt()} or move it in"

    else -> "text `$node` is ${amount.whole()} too close to or past the $side edge, move it in to 4 from the edge"
}

private fun TileLook.OfContrast.contrastLine(): String = when (this) {
    is TileLook.LowContrast -> off?.let { offLine(it) } ?: faintLine()

    is TileLook.Merged ->
        "`$node` melts into `$other`, ${ratio.tenth()}:1 in the $scheme scheme: set its fill apart from that form, apart(fill, fill of `$other`, 0.25)"
}

private fun TileLook.LowContrast.faintLine(): String = "`$node` has contrast ${ratio.tenth()}:1 in the $scheme scheme, at least 3:1: " + if (halfOn == null) {
    "use `on` or apart(ink, back, 0.42)"
} else {
    "it lies half on `$halfOn` and half off it, and no one colour reads on both. " +
        "Keep `$halfOn` clear of the text, or fill it close to the plate with `soft` as its lightest tone"
}

private fun TileLook.LowContrast.offLine(off: OffGround): String {
    val id = if (node.startsWith("/")) "" else "`$node` "
    return "text $id\"${off.words}\" runs off its ground by the ${off.side} side, it cannot be read there " +
        "in the $scheme scheme: size the shape under it to the text or shorten it"
}

private fun TileLook.OfProgram.programLine(): String = when (this) {
    is TileLook.UnchangedByAct -> "the act `$node` changes nothing in the drawing, show its result in the form"
    is TileLook.UnchangedByOption -> "the ${if (ofKnobs) "knob" else "setting"} `$name` changes nothing from one end to the other, use it or leave it out"

    is TileLook.FriendsSee ->
        "friends will see: $label. A fact gives it: take it out of `facts`, and write `friends: true` " +
            "on the field only when the user asked to show it"

    is TileLook.CostlyCanvas -> "the canvases are not drawn, they ask for $reason"
    is TileLook.RowMissing -> "$node is not drawn: its value changes and the drawing does not, show every row the user chose"
    is TileLook.ReadHere -> "the shell line runs `$node`, `source(${source()})` already reads $reading " +
        "of ${if (ofOtherDevices) "the user's devices" else "this device"} with no line to approve"

    is TileLook.Standing -> "`$node` stands while `data.$source` runs, move it with ${mover()}"

    is TileLook.BadAdd -> "add of the act `$node` returns `$field`, " + when (wrong) {
        AddFault.UNDECLARED -> "which record does not declare: declare it or leave it out"
        AddFault.WRONG_TYPE -> "a value its type in record does not take"
        AddFault.TOO_LONG -> "a text over $TILE_RECORD_TEXT_MAX_CHARS characters"
    }

    is TileLook.Moments -> wrong.line()
}

private fun MomentFault.line(): String = when (this) {
    MomentFault.PAST -> "moments(t) gives a time that has passed, give only later ones"
    MomentFault.OUT_OF_ORDER -> "moments(t) is out of order, sort the times"
    MomentFault.NOT_FINITE -> "moments(t) gives a value that is not a finite time in ms"
}

private fun TileLook.Standing.mover(): String = when {
    app == "game" -> "`elapsed(data.$source)`"
    text -> "`since(data.$source.positionAt - data.$source.position)`"
    else -> "`progress(data.$source)`"
}

private fun TileLook.ReadHere.source(): String {
    val named = "app: \"$reading\""
    return if (ofOtherDevices) "{ needs: { $reading: { $named, from: \"many\" } } }" else "{ $named }"
}

private fun TileLook.OfTargets.targetLine(): String = when (this) {
    is TileLook.SmallTarget -> "the tap target `$node` is ${short.whole()} on its short side, make it at least 48"
    is TileLook.TargetsOverlap -> "the tap targets `$node` and `$other` overlap by ${amount.whole()}, move them apart"
    is TileLook.TooManyTargets -> "$count tap targets, at most 4"
}

private val missing = Regex("""\b(undefined|NaN|null)\b""")

private class Side(val scene: Scene, val name: String)

private fun Scene.sides(): List<Side> = listOfNotNull(
    Side(this, ""),
    back?.let { Side(copy(plate = it.plate.ifEmpty { plate }, nodes = it.nodes, back = null), " (back)") },
)

/** What one drawing gets wrong, colours aside; `own` is a style the user named, which keeps only the faults. */
fun lookAtScene(scene: Scene, one: Boolean, own: Boolean = false): List<TileLook> = scene.sides().flatMap { side ->
    val items = side.scene.items(side.name)
    val written = items.filter { !it.isForm }
    val found = mutableListOf<TileLook>()
    for (item in written) {
        offPlate(item, scene)?.let(found::add)
        if (!item.isText) continue
        if (missing.containsMatchIn(item.written)) found += TileLook.BrokenText(item.name, item.written)
        val size = item.fontSize()
        if (size < SMALL_TEXT) found += TileLook.SmallText(item.name, size)
    }
    written.forEachIndexed { index, first ->
        for (second in written.drop(index + 1)) {
            val deep = min(first.box.overlapX(second.box), first.box.overlapY(second.box))
            if (deep > TOUCH) found += TileLook.TextOverText(first.name, second.name, deep)
        }
    }
    items.forEachIndexed { index, item ->
        if (!item.isForm) covered(item, items.drop(index + 1))?.let(found::add)
    }
    found += taps(side.scene.targets(side.name))
    if (!own) found += composition(scene, items, one)
    found
}

private fun taps(targets: List<Pair<String, Box>>): List<TileLook> {
    val found = mutableListOf<TileLook>()
    targets.forEachIndexed { index, (name, box) ->
        val short = min(box.width, box.height)
        if (short < MIN_TARGET - 0.5f) found += TileLook.SmallTarget(name, short)
        for ((other, second) in targets.drop(index + 1)) {
            val deep = min(box.overlapX(second), box.overlapY(second))
            if (deep > TOUCH) found += TileLook.TargetsOverlap(name, other, deep)
        }
    }
    if (targets.size > MAX_TARGETS) found += TileLook.TooManyTargets("", targets.size)
    return found
}

private fun offPlate(item: Item, scene: Scene): TileLook? {
    val margin = if (item.isText) TILE_TEXT_MARGIN else 0f
    val past = listOf(
        "left" to margin - item.box.left,
        "right" to item.box.right - (scene.width - margin),
        "top" to margin - item.box.top,
        "bottom" to item.box.bottom - (scene.height - margin),
    ).maxBy { it.second }
    if (past.second <= 0.5f) return null
    return TileLook.OffPlate(item.name, !item.isText, past.first, past.second, item.box.width)
}

private fun covered(item: Item, later: List<Item>): TileLook? {
    val samples = item.samples()
    val over = later.filter { it.isForm && it.alpha >= HIDING }
    val worst = over.map { form -> form to samples.count { (x, y) -> form.covers(x, y) } / samples.size.toFloat() }
        .maxByOrNull { it.second } ?: return null
    if (worst.second <= COVERED) return null
    return TileLook.Covered(item.name, worst.first.name, worst.second)
}

private fun Item.thickness(): Float? {
    node.line?.let { line ->
        if (line.floor != null) return null
        val first = line.width?.rest(4f) ?: 4f
        return max(first, line.width2?.rest(first) ?: first)
    }
    val shape = node.shape ?: return null
    return if (node.fill.invisible()) shape.width?.rest(2f) ?: 2f else null
}

private fun grid(forms: List<Item>): Boolean {
    val shapes = forms.filter { it.kind == Drawn.SHAPE }
    return shapes.any { one -> shapes.count { abs(it.box.width - one.box.width) <= one.box.width * 0.35f } >= 3 }
}

private fun composition(scene: Scene, items: List<Item>, one: Boolean): List<TileLook> {
    val found = mutableListOf<TileLook>()
    val texts = items.filter { it.isText }
    val forms = items.filter { it.isForm }
    val most = if (one) 1 else MAX_TEXTS
    val read = texts.count { text -> texts.none { text.isNoteOf(it) } }
    if (read > most) found += TileLook.Busy("", read, most)
    if (forms.size > MAX_FORMS && !grid(forms)) found += TileLook.Crowded("", forms.size)
    for (form in forms) {
        val thick = form.thickness() ?: continue
        if (thick < THIN) found += TileLook.Thin(form.name, thick)
    }
    val solid = setOf(Drawn.TEXT, Drawn.SHAPE, Drawn.PATH)
    return found + loneIcons(items, forms) + nearMisses(scene, items.filter { !it.grouped && it.kind in solid })
}

private fun loneIcons(items: List<Item>, forms: List<Item>): List<TileLook> {
    if (forms.any { it.kind == Drawn.GOO || it.kind == Drawn.LIQUID }) return emptyList()
    val alone = items.filter { it.kind == Drawn.ICON && !it.grouped }.filterNot { icon ->
        forms.any { it.covers(icon.box.centreX, icon.box.centreY) && it.box.width >= icon.box.width }
    }
    return alone.map { TileLook.LoneIcon(it.name) }
}

private fun nearMisses(scene: Scene, items: List<Item>): List<TileLook> = items.flatMapIndexed { index, first ->
    items.drop(index + 1).mapNotNull { second ->
        val whole = first.box.width >= scene.width || second.box.width >= scene.width
        val (line, off) = when {
            first.isText && second.isText && abs(first.box.centreX - second.box.centreX) <= NEAR_FROM -> return@mapNotNull null
            first.isText && second.isText -> "left edges" to abs(first.box.left - second.box.left)
            whole || (!first.isText && !second.isText) -> return@mapNotNull null
            else -> "vertical centres" to abs(first.box.centreY - second.box.centreY)
        }
        if (off > NEAR_FROM && off < NEAR_TO) TileLook.NearMiss(first.name, second.name, line, off) else null
    }
}

private fun Item.fontSize(): Float {
    val scaled = at.bounds(Box(0f, 0f, 0f, own.height / CAP))
    return max(scaled.width, scaled.height)
}

private fun Item.isNoteOf(value: Item) = fontSize() < value.fontSize() &&
    box.left - value.box.right in -TOUCH..NOTE_GAP && box.overlapY(value.box) > 0f

private fun Item.fills(scene: Scene): Boolean {
    if (isForm) return box.overlapX(scene.box) * box.overlapY(scene.box) >= scene.width * scene.height / 2f
    val tall = fontSize() / scene.height
    return isText && (tall >= BIG || (box.width >= scene.width * BIG && tall >= WIDE_TEXT))
}

private val Scene.box get() = Box(0f, 0f, width, height)

/**
 * The share of the tile's height its largest form takes; 1 for a liquid, a ribbon or a grid, which have no single form,
 * for a field over half of the tile and for a value that fills it.
 */
internal fun largestForm(scene: Scene): Float {
    val items = scene.items()
    val forms = items.filter { it.isForm }
    val spread = forms.any { it.kind == Drawn.GOO || it.kind == Drawn.LIQUID || (it.kind == Drawn.LINE && (it.thickness() ?: THIN) >= THIN) }
    if (spread || grid(forms) || items.any { it.fills(scene) }) return 1f
    return forms.maxOfOrNull { it.box.height / scene.height } ?: 0f
}

internal fun noBigForm(tallest: Float): TileLook? = if (tallest < BIG) TileLook.NoBigForm("", tallest) else null

/** A colour scheme of a viewer: what a colour of a scene is in it, as ARGB. */
fun interface TilePalette {
    fun argb(spec: String): Int
}

/** Texts and icons that cannot be read in the scheme called `name`, and forms that melt into the form under them. */
fun lookAtColours(scene: Scene, name: String, palette: TilePalette, text: Float = READABLE): List<TileLook> = scene.sides().flatMap { side ->
    val items = side.scene.items(side.name)
    val plate = Rgb.of(palette.argb(side.scene.plate), Rgb(0f, 0f, 0f), 1f)
    items.mapIndexedNotNull { index, item ->
        if (item.isForm) return@mapIndexedNotNull merged(item, items.take(index), name, palette)
        val under = items.take(index).filter { it.isForm }
        val samples = item.samples()
        fun ratio(point: Pair<Float, Float>): Float {
            val (x, y) = point
            val back = under.filter { it.covers(x, y) }.fold(plate) { back, form -> Rgb.of(palette.argb(form.fill), back, form.alpha) }
            return contrast(Rgb.of(palette.argb(item.fill.ifEmpty { "#000000" }), back, item.alpha), back)
        }
        val ratios = samples.map(::ratio).sorted()
        val bad = ratios[(ratios.size * UNREADABLE).toInt()]
        val edge = under.lastOrNull { form -> samples.count { (x, y) -> form.covers(x, y) } in 1 until samples.size }
        runsOff(item, if (item.isText) text else READABLE, ::ratio)?.let { (side, worst) ->
            return@mapIndexedNotNull TileLook.LowContrast(item.name, worst, name, edge?.name, OffGround(shownText(item.written), side))
        }
        if (bad < if (item.isText) text else READABLE) TileLook.LowContrast(item.name, bad, name, edge?.name) else null
    }
}

/** The side by which a text leaves its ground, and the worst ratio there. */
private fun runsOff(item: Item, readable: Float, ratio: (Pair<Float, Float>) -> Float): Pair<String, Float>? {
    if (!item.isText || item.clipped || item.alpha < SOLID) return null
    val columns = ceil(item.own.width / OFF_STEP).toInt().coerceAtLeast(1)
    val ratios = item.samples(columns, OFF_ROWS).map(ratio)
    val gone = ratios.indices.filter { ratios[it] < GONE }
    if (gone.size < ratios.size * OFF_SHARE) return null
    val rest = ratios.filter { it >= GONE }.sorted()
    if (rest.isEmpty() || rest[rest.size / 2] < readable) return null
    val across = Ends.of(gone.map { it / OFF_ROWS }.toSet(), columns, "left", "right")
    val along = Ends.of(gone.map { it % OFF_ROWS }.toSet(), OFF_ROWS, "top", "bottom")
    val ends = listOfNotNull(across, along).minByOrNull { it.share } ?: return null
    return ends.side to ratios.min()
}

private class Ends(val side: String, val share: Float) {
    companion object {
        /** The lines holding unreadable points, when all of them are runs from the two ends of an axis. */
        fun of(lines: Set<Int>, count: Int, first: String, last: String): Ends? {
            val head = (0 until count).takeWhile { it in lines }.size
            val tail = (0 until count).reversed().takeWhile { it in lines }.size
            if (lines.size != head + tail || lines.size > count * OFF_REACH) return null
            return Ends(if (head >= tail) first else last, lines.size / count.toFloat())
        }
    }
}

private fun merged(item: Item, before: List<Item>, name: String, palette: TilePalette): TileLook? {
    if (!item.solid(palette)) return null
    val under = before.filter { it.isForm && it.solid(palette) }
    val points = item.samples(FORM_SAMPLES, FORM_SAMPLES).filter { (x, y) -> item.covers(x, y) }
    val (other, on) = points.groupingBy { (x, y) -> under.lastOrNull { it.covers(x, y) } }.eachCount()
        .filterKeys { it != null && it.fill != item.fill }.maxByOrNull { it.value } ?: return null
    if (other == null || on < points.size * LIES_ON) return null
    val none = Rgb(0f, 0f, 0f)
    val ratio = contrast(Rgb.of(palette.argb(item.fill), none, 1f), Rgb.of(palette.argb(other.fill), none, 1f))
    return if (ratio < TOLD_APART) TileLook.Merged(item.name, other.name, ratio, name) else null
}

private fun Item.solid(palette: TilePalette) = !fill.invisible() && alpha * (palette.argb(fill) ushr 24) / 255f >= SOLID

private class Rgb(val r: Float, val g: Float, val b: Float) {
    val light: Float get() = 0.2126f * linear(r) + 0.7152f * linear(g) + 0.0722f * linear(b)

    private fun linear(value: Float) = if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

    companion object {
        fun of(argb: Int, back: Rgb, alpha: Float): Rgb {
            val share = (argb ushr 24) / 255f * alpha
            fun part(shift: Int, under: Float) = (argb shr shift and 0xFF) / 255f * share + under * (1 - share)
            return Rgb(part(16, back.r), part(8, back.g), part(0, back.b))
        }
    }
}

private fun contrast(one: Rgb, other: Rgb): Float {
    val a = one.light + 0.05f
    val b = other.light + 0.05f
    return max(a, b) / min(a, b)
}
