package app.fresence.model

import app.fresence.model.canvas.canvasCost
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasBlend
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasImage
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasLens
import fresence.content.v1.CanvasLinear
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRadial
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.CanvasShade
import fresence.content.v1.CanvasStop
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasSweep
import fresence.content.v1.CanvasText
import fresence.content.v1.CanvasTextPath
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.test.Test

private val WANTS = listOf(
    "commands" to " commands",
    "segments" to " segments",
    "depth" to "nested deeper",
    "layers" to "layers over",
    "blurs" to " blurs",
    "blur-radius" to "a blur over",
    "noise" to "noise over",
    "octaves" to "noise takes",
    "pattern-cells" to "cells of a pattern",
    "pattern-in-pattern" to "a pattern inside",
    "dashes" to " dashes",
    "dash-pairs" to "pairs of on and off",
    "bitmap-cells" to "cells of bitmaps",
    "bitmap-rows" to "whole rows",
    "palette" to "colours in the palette",
    "palette-index" to "no colour ",
    "colour" to "a colour over",
    "chars" to " characters",
    "side" to "a canvas over",
    "grid" to "over the grid",
    "finite" to "not finite",
    "range" to "out of range",
    "zero" to "has to be over 0",
    "negative" to "is below 0",
    "outline" to "no outline",
    "outline-steps" to "do not fit",
    "outline-start" to "begin with M",
    "outline-verb" to "unknown verb",
    "picture" to "no picture",
    "font" to "no font",
    "newer" to "newer version",
    "paint" to "no paint",
    "drop" to "no drop",
    "widths" to "no widths",
    "stops" to "two colours",
    "sweep" to "a sweep has to end",
    "dispersion" to "dispersion of a lens",
)

class CanvasCostCasesTest {
    @Test
    fun `every viewer reckons the same cost of a size`() = listOf("bounds", "counting", "refused").forEach { file ->
        cases("tile-canvas/$file") { c ->
            (c.getValue("want").jsonPrimitive.contentOrNull to c.optional("ribbons")) to reckoned(c)
        }
    }

    private fun reckoned(c: JsonObject): Pair<String?, Float?> {
        val scene = Scene(
            width = c.float("width"),
            height = c.float("height"),
            nodes = c.repeated("canvases", ::canvas).map { SceneNode(canvas = it) } + c.each("texts") { SceneNode(text = nodeText(it)) },
        )
        val cost = canvasCost(scene, c.each("outlines", ::outline), c.int("pictures"), c.each("glyphs", ::glyphSet))
        val want = cost.refusal?.let { reason -> WANTS.firstOrNull { it.second in reason }?.first ?: reason }
        return want to cost.ribbons.takeIf { "ribbons" in c }
    }

    private fun outline(o: JsonObject): Outline {
        val verbs = o.string("verbs")
        val steps = o.getValue("steps").jsonArray.map { it.jsonPrimitive.int }
        val times = o.int("times", 1)
        return Outline(
            verbs = verbs.take(1) + verbs.drop(1).repeat(times),
            steps = steps.take(2) + List(times) { steps.drop(2) }.flatten(),
            per_unit = o.int("per_unit"),
        )
    }

    private fun glyphSet(o: JsonObject) = GlyphSet(
        name = o.string("name"),
        height = o.float("height"),
        glyphs = o.each("glyphs") { Glyph(char = it.string("char"), advance = it.float("advance"), ops = it.ops("ops")) },
    )

    private fun nodeText(o: JsonObject) =
        SceneText(text = o.string("text"), size = o.part("size") { Num(value_ = it.float("value")) }, glyphs = o.string("glyphs"))

    private fun canvas(o: JsonObject) = SceneCanvas(w = o.float("w"), h = o.float("h"), ops = o.ops("ops"))

    private fun op(o: JsonObject): CanvasOp {
        var op = CanvasOp(
            group = o.part("group", ::group),
            layer = o.part("layer", ::layer),
            mask = o.part("mask") { CanvasMask(it.ops("content"), it.ops("mask"), invert = it.flag("invert"), luma = it.flag("luma")) },
            fill = o.part("fill") {
                CanvasFill(it.int("outline"), it.part("paint", ::paint), it.part("effects", ::effects), even_odd = it.flag("even_odd"))
            },
            stroke = o.part("stroke", ::stroke),
            ribbon = o.part("ribbon") {
                CanvasRibbon(it.int("outline"), it.part("paint", ::paint), it.part("effects", ::effects), widths = it.floats("widths"))
            },
            shade = o.part("shade") { CanvasShade(it.int("outline"), it.part("drop", ::drop), inner_ = it.flag("inner")) },
            text = o.part("text", ::text),
            bitmap = o.part("bitmap", ::bitmap),
            image = o.part("image", ::image),
        )
        repeat(o.int("nested")) { op = CanvasOp(group = CanvasGroup(ops = listOf(op))) }
        return op
    }

    private fun group(o: JsonObject) = CanvasGroup(
        dx = o.float("dx"),
        dy = o.float("dy"),
        turn = o.float("turn"),
        scale_x = o.optional("scale_x"),
        scale_y = o.optional("scale_y"),
        clip = o.part("clip", ::clip),
        ops = o.ops("ops"),
    )

    private fun clip(o: JsonObject) = CanvasClip(o.int("outline"), even_odd = o.flag("even_odd"), out_ = o.flag("out"))

    private fun layer(o: JsonObject) = CanvasLayer(
        effects = o.part("effects", ::effects),
        clip = o.part("clip", ::clip),
        backdrop = o.part("backdrop", ::backdrop),
        ops = o.ops("ops"),
    )

    private fun backdrop(o: JsonObject) = CanvasBackdrop(
        blur = o.float("blur"),
        saturate = o.optional("saturate"),
        brightness = o.optional("brightness"),
        lens = o.part("lens") {
            CanvasLens(
                x = it.float("x"),
                y = it.float("y"),
                w = it.float("w"),
                h = it.float("h"),
                radius = it.float("radius"),
                depth = it.float("depth"),
                bend = it.float("bend"),
                dispersion = it.float("dispersion"),
            )
        },
    )

    private fun stroke(o: JsonObject) = CanvasStroke(
        outline = o.int("outline"),
        paint = o.part("paint", ::paint),
        effects = o.part("effects", ::effects),
        width = o.float("width"),
        dash = o.floats("dash"),
        phase = o.float("phase"),
    )

    private fun text(o: JsonObject) = CanvasText(
        text = o.string("text"),
        x = o.float("x"),
        y = o.float("y"),
        font = o.string("font"),
        size = o.float("size"),
        paint = o.part("paint", ::paint),
        effects = o.part("effects", ::effects),
        max = o.float("max"),
        rim = o.string("rim"),
        rim_width = o.float("rim_width"),
        path = o.part("path") { CanvasTextPath(it.int("outline"), offset = it.float("offset"), dy = it.float("dy")) },
    )

    private fun bitmap(o: JsonObject) = CanvasBitmap(
        x = o.float("x"),
        y = o.float("y"),
        cell = o.float("cell"),
        cols = o.int("cols"),
        cells = o["cells"]?.let(::bytes) ?: ByteString.EMPTY,
        palette = o["palette"]?.jsonArray.orEmpty().flatMap { entry ->
            if (entry is JsonObject) List(entry.int("times")) { entry.string("color") } else listOf(entry.jsonPrimitive.content)
        },
    )

    private fun image(o: JsonObject) = CanvasImage(
        picture = o.int("picture"),
        x = o.float("x"),
        y = o.float("y"),
        w = o.float("w"),
        h = o.float("h"),
        focus_x = o.optional("focus_x"),
        focus_y = o.optional("focus_y"),
        effects = o.part("effects", ::effects),
    )

    private fun effects(o: JsonObject) = CanvasEffects(
        alpha = o.optional("alpha"),
        blend = o["blend"]?.let { CanvasBlend.valueOf(it.jsonPrimitive.content) } ?: CanvasBlend.CANVAS_BLEND_UNSPECIFIED,
        blur = o.float("blur"),
        shadow = o.part("shadow", ::drop),
    )

    private fun drop(o: JsonObject) = CanvasDrop(dx = o.float("dx"), dy = o.float("dy"), blur = o.float("blur"), color = o.string("color"))

    private fun paint(o: JsonObject) = CanvasPaint(
        color = o["color"]?.let { o.string("color") },
        gradient = o.part("gradient", ::gradient),
        pattern = o.part("pattern") {
            CanvasPattern(
                w = it.float("w"),
                h = it.float("h"),
                x = it.float("x"),
                y = it.float("y"),
                turn = it.float("turn"),
                scale = it.optional("scale"),
                ops = it.ops("ops"),
            )
        },
        noise = o.part("noise") {
            CanvasNoise(
                size = it.float("size"),
                octaves = it.int("octaves"),
                seed = it.int("seed"),
                color = it.string("color"),
                gain = it.float("gain"),
            )
        },
    )

    private fun gradient(o: JsonObject) = CanvasGradient(
        linear = o.part("linear") { CanvasLinear(it.float("x0"), it.float("y0"), it.float("x1"), it.float("y1")) },
        radial = o.part("radial") { CanvasRadial(it.float("cx"), it.float("cy"), it.float("r")) },
        sweep = o.part("sweep") { CanvasSweep(it.float("cx"), it.float("cy"), it.float("from"), it.float("to")) },
        stops = o.each("stops") { CanvasStop(it.float("at"), it.string("color")) },
    )

    private fun JsonObject.ops(name: String) = repeated(name, ::op)

    private fun <T> JsonObject.each(name: String, read: (JsonObject) -> T): List<T> = this[name]?.jsonArray.orEmpty().map { read(it.jsonObject) }

    private fun <T> JsonObject.repeated(name: String, read: (JsonObject) -> T): List<T> =
        this[name]?.jsonArray.orEmpty().flatMap { sent -> read(sent.jsonObject).let { one -> List(sent.jsonObject.int("times", 1)) { one } } }

    private fun <T> JsonObject.part(name: String, read: (JsonObject) -> T): T? = (this[name] as? JsonObject)?.let(read)

    private fun JsonObject.int(name: String, absent: Int = 0): Int = this[name]?.jsonPrimitive?.int ?: absent

    private fun JsonObject.flag(name: String): Boolean = this[name]?.jsonPrimitive?.boolean ?: false

    private fun JsonObject.optional(name: String): Float? = this[name]?.jsonPrimitive?.content?.toFloat()

    private fun JsonObject.float(name: String): Float = optional(name) ?: 0f

    private fun JsonObject.floats(name: String): List<Float> = this[name]?.jsonArray.orEmpty().map { it.jsonPrimitive.content.toFloat() }

    private fun JsonObject.string(name: String): String = when (val sent = this[name]) {
        null -> ""
        is JsonPrimitive -> sent.content
        else -> sent.jsonObject.let { it.string("repeat").repeat(it.int("times")) }
    }

    private fun bytes(sent: JsonElement): ByteString {
        if (sent is JsonPrimitive) return sent.content.decodeBase64()!!
        val one = sent.jsonObject.string("repeat").decodeBase64()!!
        return ByteArray(one.size * sent.jsonObject.int("times")) { one[it % one.size] }.toByteString()
    }
}
