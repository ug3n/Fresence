package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LoopTime
import app.fresence.model.canvas.glyphPlaces
import app.fresence.uikit.theme.Motion
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private const val CELL_MISMATCH = 0.04f
private const val LINE_POINTS = 96
private const val CLOCK_EASE_S = 0.5f
private const val CLOCK_REST = 0.02f
private const val ENTER_SCALE = 0.6f
private const val KICK_PER_UNIT = 0.16f
private const val MAX_KICK = 9f
private const val KICK_DECAY = 1.1f
private const val MS = 1000f
private const val SPAN_TICK_MS = 1000L
private const val MAX_SHRINK = 0.1f
private const val CANVAS_FILE = "canvas:"
private val PressInset = 3.dp

internal class ScenePlayer(private val texts: SceneTexts, private val shared: LoopTime? = null, private val newPrint: () -> GlyphPrint? = texts.prints) :
    RememberObserver {
    private var sets: List<GlyphSet> = emptyList()
    private var outlines: List<Outline> = emptyList()
    private val prints = mutableSetOf<GlyphPrint>()
    private var forgotten = false
    internal val time = SceneTime()
    internal var moves = true
    private var paused = false
    private var ownClock = false
    internal var roots: List<LiveNode> = emptyList()
        private set
    private var plate = LiveColor("")
    private var rate = 0f
    private var shown = false
    private var spanX = Lag()
    private var spanY = Lag()
    private val pictures = mutableMapOf<String, LivePicture>()
    private var wide = 1f
    private var high = 1f
    private var resized = false
    private val width: Float get() = wide + spanX.value
    private val height: Float get() = high + spanY.value

    val extent: Size get() = Size(width, height)

    var settling = false
        private set

    val loops: Boolean get() = roots.any { it.loops }
    val clockTurns: Boolean get() = rate > 0f

    fun tickMs(): Long? = roots.mapNotNull { it.tickMs(time) }.minOrNull()

    fun tell(wallMs: Long) {
        time.wallMs = wallMs
    }

    fun show(scene: Scene, colors: ColorScheme, wallMs: Long, animate: Boolean = true) {
        time.wallMs = wallMs
        if (!animate) forget()
        resized = shown && (wide != scene.width || high != scene.height)
        if (shown) {
            spanX.add(wide - scene.width)
            spanY.add(high - scene.height)
        }
        wide = scene.width
        high = scene.height
        plate.aim(scene.plate, colors, shown)
        sets = scene.glyphs
        outlines = scene.outlines
        roots = merge(roots, scene.nodes, colors, shown)
        releasePrintsOfGoneNodes()
        settling = shown
        shown = true
    }

    private fun releasePrintsOfGoneNodes() {
        if (prints.isEmpty()) return
        val drawn = mutableSetOf<GlyphPrint>()
        fun walk(node: LiveNode) {
            node.print?.let(drawn::add)
            node.children.forEach(::walk)
        }
        roots.forEach(::walk)
        prints.filterNot { it in drawn }.forEach { it.release() }
        prints.retainAll(drawn)
    }

    override fun onRemembered() = Unit

    // The pictures stay with their nodes, so a tile on its way out is drawn as it was.
    override fun onForgotten() {
        forgotten = true
        prints.forEach { it.release() }
        prints.clear()
    }

    override fun onAbandoned() = onForgotten()

    /** [canvases] are by the way of ids to their node. */
    fun hang(images: Map<String, Painter?>, animate: Boolean, canvases: Map<String, Painter> = emptyMap()) {
        val held = mutableSetOf<String>()
        fun walk(node: LiveNode, path: String) {
            if (node.kind == NodeKind.PICTURE) {
                held += path
                val picture = pictures.getOrPut(path, ::LivePicture)
                node.picture = picture
                val canvas = canvases[path]
                val file = if (canvas != null) CANVAS_FILE else node.file
                if (canvas == null && (node.isCanvas || file != null && file !in images)) {
                    picture.expect()
                } else if (picture.aim(file, canvas ?: file?.let(images::get), animate)) {
                    settling = true
                }
            }
            node.children.forEach { walk(it, "$path/${it.id}") }
        }
        roots.forEach { walk(it, it.id) }
        pictures.keys.retainAll(held)
    }

    private fun forget() {
        shown = false
        settling = false
        roots = emptyList()
        plate = LiveColor("")
        spanX = Lag()
        spanY = Lag()
    }

    private fun merge(before: List<LiveNode>, nodes: List<SceneNode>, colors: ColorScheme, animate: Boolean): List<LiveNode> {
        val byId = before.associateByTo(mutableMapOf()) { it.id }
        val next = nodes.map { node ->
            val known = byId[node.id]?.takeIf { it.kind == node.kind }?.also { byId.remove(node.id) }
            known?.stay()
            (known ?: LiveNode(node.id, node.kind, enters = animate)).also { it.aim(node, colors, animate && known != null) }
        }
        if (!animate) return next
        val left = before.filter { old -> next.none { it === old } }
        left.forEach { it.leave() }
        return left + next
    }

    private fun LiveNode.aim(node: SceneNode, colors: ColorScheme, animate: Boolean) {
        take(node, colors, animate, time)
        children = merge(children, node.children, colors, animate)
        clip = node.clip?.let { shape -> (clip ?: LiveNode(shape.id, shape.kind, enters = false)).also { it.take(shape, colors, animate, time) } }
    }

    fun step(dt: Float, awake: Boolean, wallMs: Long, frameMs: Long = 0L) {
        time.wallMs = wallMs
        paused = !awake
        if (paused) rest()
        val loop = shared?.takeUnless { ownClock }
        if (loop != null && awake) {
            rate = 1f
            loop.advance(frameMs - ceil(dt * MS).toLong(), frameMs)
            follow()
        } else {
            rate = if (awake) min(1f, rate + dt / CLOCK_EASE_S) else (rate - rate * dt * 2f).let { if (it < CLOCK_REST) 0f else it }
            time.seconds += dt * rate
        }
        plate.step(dt)
        spanX.step(dt, Motion.sceneShape, rest = 0.05f)
        spanY.step(dt, Motion.sceneShape, rest = 0.05f)
        var busy = !plate.resting || !spanX.resting || !spanY.resting
        for (node in roots) if (node.step(dt)) busy = true
        roots = roots.filterNot { it.gone }
        if (settling && !busy) {
            dropPicturesOfGoneNodes()
            releasePrintsOfGoneNodes()
        }
        settling = busy
    }

    private fun dropPicturesOfGoneNodes() {
        val drawn = mutableSetOf<LivePicture>()
        fun walk(node: LiveNode) {
            node.picture?.let(drawn::add)
            node.children.forEach(::walk)
        }
        roots.forEach(::walk)
        pictures.values.retainAll(drawn)
    }

    fun plateColor(): Color = plate.now()

    fun rest() {
        if (rate > 0f) ownClock = true
    }

    private fun follow() {
        val loop = shared ?: return
        if (moves && !paused && !ownClock && loops) time.seconds = Snapshot.withoutReadObservation { loop.elapsed.longValue } / MS
    }

    fun draw(scope: DrawScope, pressing: Pressing? = null) = with(scope) {
        follow()
        val across = size.width / width
        val down = size.height / height
        val unit = min(across, down)
        val fills = abs(across - down) <= unit * CELL_MISMATCH
        val wide = if (fills) across / unit else 1f
        val tall = if (fills) down / unit else 1f
        scale(wide, tall, Offset.Zero) {
            translate((size.width / wide - width * unit) / 2, (size.height / tall - height * unit) / 2) {
                pressed(pressing, WHOLE_TILE, unit) { for (node in roots) drawNode(node, unit, 1f, pressing) }
            }
        }
    }

    private inline fun DrawScope.pressed(pressing: Pressing?, id: String, unit: Float, draw: DrawScope.() -> Unit) {
        val press = pressing?.of(id)
        if (press == null) {
            draw()
            return
        }
        val tint = pressing.tint
        if (tint == null) {
            val shrink = (2 * PressInset.toPx() / (press.width * unit).coerceAtLeast(1f)).coerceAtMost(MAX_SHRINK)
            scale(1f - press.depth * shrink, press.pivot * unit) { draw() }
        } else {
            val paint = Paint().apply { colorFilter = ColorFilter.tint(tint.copy(alpha = tint.alpha * press.depth), BlendMode.SrcAtop) }
            val reach = size.maxDimension
            drawContext.canvas.saveLayer(Rect(-reach, -reach, reach * 2, reach * 2), paint)
            draw()
            drawContext.canvas.restore()
        }
    }

    // A turn inherited through groups stays off the canvas until something draws: Android uploads a mask on every frame
    // for a path clip cut under a turned matrix, and a circle about the pivot is the same cut before the turn.
    private fun DrawScope.drawNode(node: LiveNode, unit: Float, alpha: Float, pressing: Pressing?, turn: Float = 0f) {
        val seen = (alpha * node.num("alpha", 1f, time) * node.presence).coerceIn(0f, 1f)
        if (seen <= 0f) return
        val offPivot = node.num("x", 0f, time) != 0f || node.num("y", 0f, time) != 0f || pressing?.of(node.id) != null
        if (turn != 0f && offPivot) {
            rotate(turn, Offset.Zero) { drawNode(node, unit, alpha, pressing) }
        } else {
            pressed(pressing, node.id, unit) { drawPlaced(node, unit, seen, pressing, turn) }
        }
    }

    private fun DrawScope.drawPlaced(node: LiveNode, unit: Float, seen: Float, pressing: Pressing?, inherited: Float) {
        val x = node.num("x", 0f, time) * unit
        val y = node.num("y", 0f, time) * unit
        val scale = node.num("scale", 1f, time) * node.enterScale
        val turn = inherited + node.num("rotate", 0f, time)
        withTransform({
            translate(x, y)
            if (scale != 1f) scale(scale, scale, Offset.Zero)
        }) {
            val clip = node.clip
            if (clip == null) {
                drawTurned(node, unit, seen, pressing, turn)
            } else {
                val shape = Path().apply { addPath(clip.shapePath(unit, time), Offset(clip.num("x", 0f, time) * unit, clip.num("y", 0f, time) * unit)) }
                val op = if (clip.word("out") == "true") ClipOp.Difference else ClipOp.Intersect
                if (turn == 0f || clip.isCircleAboutOrigin(unit, time)) {
                    clipPath(shape, op) { drawTurned(node, unit, seen, pressing, turn) }
                } else {
                    rotate(turn, Offset.Zero) { clipPath(shape, op) { drawBody(node, unit, seen, pressing, 0f) } }
                }
            }
        }
    }

    private fun DrawScope.drawTurned(node: LiveNode, unit: Float, alpha: Float, pressing: Pressing?, turn: Float) {
        if (turn == 0f || node.kind == NodeKind.GROUP) {
            drawBody(node, unit, alpha, pressing, turn)
        } else {
            rotate(turn, Offset.Zero) { drawBody(node, unit, alpha, pressing, 0f) }
        }
    }

    private fun DrawScope.drawBody(node: LiveNode, unit: Float, alpha: Float, pressing: Pressing?, turn: Float) {
        when (node.kind) {
            NodeKind.GROUP -> node.children.forEach { drawNode(it, unit, alpha, pressing, turn) }

            NodeKind.SHAPE -> {
                node.color("fill")?.let { drawShape(node, node.brush(it, unit), unit, alpha, Fill) }
                node.color("stroke")?.let {
                    drawShape(node, SolidColor(it), unit, alpha, Stroke(node.num("width", 2f, time) * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }

            NodeKind.PATH -> node.color("fill")?.let { drawPath(node.drawing.path(unit), it, alpha) }

            NodeKind.PICTURE -> drawPicture(node, unit, alpha)

            NodeKind.LINE -> drawLine(node, unit, alpha)

            NodeKind.GOO -> drawGoo(node, unit, alpha)

            NodeKind.LIQUID -> drawLiquid(node, unit, alpha)

            NodeKind.TEXT, NodeKind.ICON -> drawWords(node, unit, alpha)
        }
    }

    private fun DrawScope.drawWords(node: LiveNode, unit: Float, alpha: Float) {
        val text = node.text ?: return
        if (!drawDigits(node, text, unit, alpha)) texts.draw(this, text, node, unit, alpha, node.color("fill") ?: Color.Unspecified, time)
    }

    private fun DrawScope.drawDigits(node: LiveNode, text: LiveText, unit: Float, alpha: Float): Boolean {
        val ink = node.ink ?: return false
        if (!(unit > 0f) || !(node.largest > 0f) || glyphPlaces(text.text) == null) return false
        val print = node.print ?: newPrint().takeUnless { forgotten }?.also {
            node.print = it
            prints += it
        } ?: return false
        val digits = print.digits(ink, node.largest, unit) ?: return false
        return texts.drawDigits(this, digits, text, node, unit, alpha, time)
    }

    private fun DrawScope.drawShape(node: LiveNode, brush: Brush, unit: Float, alpha: Float, style: DrawStyle) {
        val box = node.restingBox(time) ?: return drawPath(node.shapePath(unit, time), brush, alpha, style)
        val extent = node.extent(unit, time)
        val size = Size(abs(extent.width) * box.width, abs(extent.height) * box.height)
        val topLeft = Offset(-size.width / 2, -size.height / 2)
        if (box.oval) {
            drawOval(brush, topLeft, size, alpha, style)
        } else {
            val corner = CornerRadius(abs(extent.width) * box.radius, abs(extent.height) * box.radius)
            drawRoundRect(brush, topLeft, size, corner, alpha, style)
        }
    }

    private fun LiveNode.brush(color: Color, unit: Float): Brush {
        val second = color("fill2") ?: return SolidColor(color)
        val w = num("w", 40f, time) * unit / 2
        val h = num("h", num("w", 40f, time), time) * unit / 2
        if (word("gradient") == "radial") return Brush.radialGradient(listOf(color, second), Offset.Zero, maxOf(w, h).coerceAtLeast(1f))
        val angle = num("angle", 90f, time) * PI.toFloat() / 180f
        val end = Offset(cos(angle) * w, sin(angle) * h)
        return Brush.linearGradient(listOf(color, second), -end, end)
    }

    private fun DrawScope.drawLine(node: LiveNode, unit: Float, alpha: Float) {
        val points = node.points?.points ?: return
        val color = node.color("fill") ?: return
        val first = node.num("width", 4f, time) * unit
        val last = node.num("width2", first / unit, time) * unit
        val path = node.path
        path.rewind()
        val floor = node.nums["floor"]?.now(time)
        if (floor != null) {
            path.moveTo(points[0] * unit, floor * unit)
            for (i in 0 until points.size / 2) path.lineTo(points[i * 2] * unit, points[i * 2 + 1] * unit)
            path.lineTo(points[points.size - 2] * unit, floor * unit)
            path.close()
            drawPath(path, node.color("fill2")?.let { Brush.verticalGradient(listOf(color, it), 0f, floor * unit) } ?: SolidColor(color), alpha)
            return
        }
        if (abs(first - last) < 0.01f) {
            for (i in 0 until points.size / 2) {
                if (i == 0) path.moveTo(points[0] * unit, points[1] * unit) else path.lineTo(points[i * 2] * unit, points[i * 2 + 1] * unit)
            }
            drawPath(path, color, alpha, Stroke(first, cap = StrokeCap.Round, join = StrokeJoin.Round))
            return
        }
        path.ribbon(points, first / 2, last / 2, unit)
        drawPath(path, color, alpha)
        drawCircle(color, first / 2, Offset(points[0] * unit, points[1] * unit), alpha)
        drawCircle(color, last / 2, Offset(points[points.size - 2] * unit, points[points.size - 1] * unit), alpha)
    }

    private fun Path.ribbon(points: FloatArray, from: Float, to: Float, unit: Float) {
        val n = points.size / 2
        for (side in 0..1) {
            for (k in 0 until n) {
                val i = if (side == 0) k else n - 1 - k
                val a = maxOf(i - 1, 0)
                val b = minOf(i + 1, n - 1)
                val dx = points[b * 2] - points[a * 2]
                val dy = points[b * 2 + 1] - points[a * 2 + 1]
                val length = hypot(dx, dy).coerceAtLeast(1e-4f)
                val half = (from + (to - from) * i / (n - 1)) * if (side == 0) 1f else -1f
                val px = points[i * 2] * unit - dy / length * half
                val py = points[i * 2 + 1] * unit + dx / length * half
                if (side == 0 && k == 0) moveTo(px, py) else lineTo(px, py)
            }
        }
        close()
    }

    private fun DrawScope.drawPicture(node: LiveNode, unit: Float, alpha: Float) {
        val width = node.num("w", 40f, time)
        val box = Size(width * unit, node.num("h", width, time) * unit)
        node.picture?.draw(this, box, alpha, node.num("saturation", 1f, time))
    }

    private fun DrawScope.drawGoo(node: LiveNode, unit: Float, alpha: Float) {
        val color = node.color("fill") ?: return
        val blobs = node.lists["blobs"].orEmpty()
        val values = FloatArray(blobs.size / 3 * 3) { blobs[it].now(time) }
        val goo = node.goo ?: Goo().also { node.goo = it }
        goo.fill(
            width = width,
            height = height,
            blobs = values,
            blend = node.num("blend", 12f, time).coerceAtLeast(1f),
            floor = node.nums["floor"]?.now(time),
            wave = node.num("wave", 1.5f, time),
            phase = time.seconds * node.num("speed", 1f, time),
        )
        with(goo) {
            drawOutline(node.path, 0f, unit, color, alpha)
            drawOutline(node.path2, -node.num("inset", 6f, time), unit, node.color("fill2") ?: return, alpha)
        }
    }

    private fun DrawScope.drawLiquid(node: LiveNode, unit: Float, alpha: Float) {
        val level = node.num("level", height / 2, time)
        val amp = node.num("amp", 2.5f, time) + node.kick
        val length = node.num("length", 80f, time)
        node.color("fill2")?.let { back ->
            node.path2.wave(level - amp * 0.7f, amp, length * 1.25f, -time.seconds * 0.8f + 1.4f, unit)
            drawPath(node.path2, back, alpha)
        }
        node.path.wave(level, amp, length, time.seconds * node.num("speed", 1.2f, time), unit)
        drawPath(node.path, node.color("fill") ?: return, alpha)
    }

    private fun Path.wave(level: Float, amp: Float, length: Float, phase: Float, unit: Float) {
        rewind()
        val steps = 64
        moveTo(0f, height * unit)
        for (i in 0..steps) {
            val x = width * i / steps
            lineTo(x * unit, (level + amp * sin(x / length * 2 * PI.toFloat() + phase)) * unit)
        }
        lineTo(width * unit, height * unit)
        close()
    }

    inner class LiveNode(val id: String, val kind: NodeKind, enters: Boolean) {
        val nums = mutableMapOf<String, LiveNum>()
        val lists = mutableMapOf<String, List<LiveNum>>()
        private val colors = mutableMapOf<String, LiveColor>()
        private var words: Map<String, String> = emptyMap()
        var children: List<LiveNode> = emptyList()
        var clip: LiveNode? = null
        var points: LivePoints? = null
        var text: LiveText? = null
        var goo: Goo? = null
        var file: String? = null
        var isCanvas = false
            private set
        var lines = 0
            private set
        var lineHeight: Float? = null
            private set
        var picture: LivePicture? = null
        var ink: GlyphInk? = null
            private set
        var print: GlyphPrint? = null

        /** The largest height the digits take, so that a size in motion prints them once. */
        var largest = 0f
            private set
        val drawing = LiveDrawing()
        val path = Path()
        val path2 = Path()
        var kick = 0f
            private set
        private val arrival = Lag().apply { if (enters) add(-1f) }
        private var leaves = false
        private var waits = 0f
        private var pathKey: List<Float>? = null
        private var box: BoxOutline? = null

        val presence: Float get() = ((if (leaves) 0f else 1f) + arrival.value).coerceIn(0f, 1f)
        val enterScale: Float get() = if (kind == NodeKind.TEXT || kind == NodeKind.GOO ||
            kind == NodeKind.LIQUID
        ) {
            1f
        } else {
            ENTER_SCALE + (1 - ENTER_SCALE) * ((if (leaves) 0f else 1f) + arrival.value)
        }
        val gone: Boolean get() = leaves && arrival.resting

        val loops: Boolean get() = !leaves && (
            waves || nums.values.any { it.loops } || lists.values.any { list -> list.any { it.loops } } ||
                clip?.loops == true || children.any { it.loops }
            )

        private val waves: Boolean get() = (kind == NodeKind.LIQUID || (kind == NodeKind.GOO && "floor" in nums)) &&
            nums["speed"]?.still != true

        fun tickMs(time: SceneTime): Long? {
            if (leaves) return null
            val span = SPAN_TICK_MS.takeIf { nums.values.any { it.spanOpen(time) } }
            val own = text?.let { nextTickMs(it.text, time.wallMs) }
            return (listOfNotNull(span, own, clip?.tickMs(time)) + children.mapNotNull { it.tickMs(time) }).minOrNull()
        }

        fun stay() {
            if (!leaves) return
            leaves = false
            arrival.add(-1f)
        }

        fun leave() {
            if (leaves) return
            leaves = true
            arrival.add(1f)
        }

        fun num(key: String, default: Float, time: SceneTime): Float = nums[key]?.now(time) ?: default

        fun word(key: String): String? = words[key]

        fun color(key: String): Color? = colors[key]?.now()

        fun take(node: SceneNode, scheme: ColorScheme, animate: Boolean, time: SceneTime) {
            words = node.words
            file = node.file
            isCanvas = node.canvas != null
            lines = node.lines
            lineHeight = node.lineHeight
            takeGlyphs(node, scheme)
            waits = if (!resized && (animate || presence < 1f)) (node.nums["delay"] as? Num.Rest)?.value?.div(MS) ?: 0f else 0f
            takeNums(node, animate, time)
            takeLists(node, animate, time)
            for (key in listOf("fill", "fill2", "stroke")) {
                val spec = node.words[key]
                if (spec == null) colors.remove(key) else colors.getOrPut(key) { LiveColor("") }.aim(spec, scheme, animate)
            }
            takePoints(node, animate)
            if (kind == NodeKind.PATH) drawing.aim(node.words["d"].orEmpty(), animate)
            if (kind == NodeKind.TEXT || kind == NodeKind.ICON) {
                text = (text ?: LiveText()).also { it.aim(node.words["text"].orEmpty(), node.words["face"] ?: "strong", animate) }
            }
        }

        private fun takeGlyphs(node: SceneNode, scheme: ColorScheme) {
            val set = node.words["glyphs"]?.let { name -> sets.firstOrNull { it.name == name } }
            ink = set?.let { GlyphInk(it, outlines, scheme) }
            largest = when (val size = node.nums["size"]) {
                null -> 16f
                is Num.Rest -> size.value
                is Num.Loop -> size.keys.maxOrNull() ?: 0f
                is Num.Span -> maxOf(size.from, size.to)
            }
        }

        private fun takeNums(node: SceneNode, animate: Boolean, time: SceneTime) {
            nums.keys.retainAll(node.nums.keys)
            for ((key, value) in node.nums) {
                val known = nums[key]
                if (known == null) {
                    nums[key] = LiveNum(value)
                    continue
                }
                if (animate && kind == NodeKind.LIQUID && key == "level") {
                    kick = (kick + abs(known.now(time) - value.at(time)) * KICK_PER_UNIT).coerceAtMost(MAX_KICK)
                }
                known.aim(value, time, animate)
            }
        }

        private fun takeLists(node: SceneNode, animate: Boolean, time: SceneTime) {
            for ((key, list) in node.lists) {
                if (key == "points") continue
                val known = lists[key]
                lists[key] = list.mapIndexed { index, value -> known?.getOrNull(index)?.also { it.aim(value, time, animate) } ?: LiveNum(value) }
            }
        }

        private fun takePoints(node: SceneNode, animate: Boolean) {
            val next = when (kind) {
                NodeKind.SHAPE -> {
                    val shape = node.words["shape"] ?: "circle"
                    box = boxOutline(shape)
                    outlinePoints(shape)
                }

                NodeKind.LINE -> node.lists["points"].orEmpty().map { (it as? Num.Rest)?.value ?: 0f }.toFloatArray().let {
                    if (it.size < 4) {
                        return
                    } else if (node.words["smooth"] == "false") {
                        resample(it, LINE_POINTS, closed = false)
                    } else {
                        smoothLine(it, LINE_POINTS)
                    }
                }

                else -> return
            }
            points?.aim(next, animate) ?: run { points = LivePoints(next) }
        }

        fun step(dt: Float): Boolean {
            var left = dt
            if (waits > 0f) {
                waits -= dt
                if (waits > 0f) return true
                left = -waits
            }
            arrival.step(left, if (leaves) Motion.sceneTone else Motion.sceneShape, rest = 0.002f)
            kick = if (kick < 0.05f) 0f else kick * (1f - KICK_DECAY * left)
            var busy = !arrival.resting || kick > 0f
            if (stepNums(left)) busy = true
            if (stepLook(left)) busy = true
            for (child in children) if (child.step(left)) busy = true
            children = children.filterNot { it.gone }
            return busy || leaves
        }

        private fun stepNums(dt: Float): Boolean {
            var busy = false
            for ((key, num) in nums) {
                num.lag.step(dt, if (key in Calm) Motion.sceneTone else Motion.sceneShape, rest = if (key in Fine) 0.001f else 0.02f)
                if (!num.lag.resting) busy = true
            }
            for (list in lists.values) {
                for (num in list) {
                    num.lag.step(dt, Motion.sceneShape, rest = 0.005f)
                    if (!num.lag.resting) busy = true
                }
            }
            return busy
        }

        private fun stepLook(dt: Float): Boolean {
            var busy = false
            for (color in colors.values) {
                color.step(dt)
                if (!color.resting) busy = true
            }
            points?.let {
                it.step(dt, Motion.sceneShape)
                if (!it.resting) busy = true
            }
            if (drawing.step(dt)) busy = true
            picture?.let { if (it.step(dt)) busy = true }
            text?.let { if (it.step(dt)) busy = true }
            clip?.let { if (it.step(dt)) busy = true }
            return busy
        }

        fun restingBox(time: SceneTime): BoxOutline? = box?.takeIf { points?.resting == true && trimFrom(time) <= 0f && trimTo(time) >= 1f }

        fun isCircleAboutOrigin(unit: Float, time: SceneTime): Boolean {
            if (restingBox(time)?.oval != true || num("x", 0f, time) != 0f || num("y", 0f, time) != 0f) return false
            val extent = extent(unit, time)
            return extent.width == extent.height
        }

        fun extent(unit: Float, time: SceneTime): Size {
            val w = if (kind == NodeKind.LINE) unit else num("w", 40f, time) * unit
            return Size(w, nums["h"]?.now(time)?.times(unit) ?: w)
        }

        private fun trimFrom(time: SceneTime): Float = lists["trim"]?.getOrNull(0)?.now(time) ?: 0f

        private fun trimTo(time: SceneTime): Float = lists["trim"]?.getOrNull(1)?.now(time) ?: 1f

        fun shapePath(unit: Float, time: SceneTime): Path {
            if (kind == NodeKind.PATH) return drawing.path(unit)
            val source = points ?: return path
            val extent = extent(unit, time)
            val w = extent.width
            val h = extent.height
            val from = trimFrom(time)
            val to = trimTo(time)
            val key = listOf(w, h, from, to, source.version.toFloat())
            if (key == pathKey) return path
            pathKey = key
            path.rewind()
            val points = source.points
            val n = points.size / 2
            if (from <= 0f && to >= 1f) {
                for (i in 0 until n) if (i == 0) path.moveTo(points[0] * w, points[1] * h) else path.lineTo(points[i * 2] * w, points[i * 2 + 1] * h)
                path.close()
                return path
            }
            if (to - from <= 0f) return path
            path.partOf(points, from * n, to * n, w, h)
            return path
        }

        private fun Path.partOf(points: FloatArray, from: Float, to: Float, w: Float, h: Float) {
            val n = points.size / 2
            fun at(position: Float): Offset {
                val i = position.toInt()
                val t = position - i
                val a = ((i % n) + n) % n
                val b = (a + 1) % n
                return Offset((points[a * 2] + (points[b * 2] - points[a * 2]) * t) * w, (points[a * 2 + 1] + (points[b * 2 + 1] - points[a * 2 + 1]) * t) * h)
            }
            at(from).let { moveTo(it.x, it.y) }
            var i = from.toInt() + 1
            while (i < to) {
                at(i.toFloat()).let { lineTo(it.x, it.y) }
                i++
            }
            at(to).let { lineTo(it.x, it.y) }
        }
    }

    private companion object {
        val Calm = setOf("alpha", "speed", "saturation")
        val Fine = setOf("alpha", "scale", "saturation")
    }
}
