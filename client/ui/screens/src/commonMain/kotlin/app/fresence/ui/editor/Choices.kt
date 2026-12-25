package app.fresence.ui.editor

import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.HealthSources
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.card.tile.usedBackground
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import fresence.media.v1.Kind

private val BuiltinShapes = mapOf(
    "cpu" to ValueShape.FILL,
    "memory" to ValueShape.FILL,
    "disk" to ValueShape.FILL,
    "battery" to ValueShape.FILL,
    "steps" to ValueShape.FILL,
    "sleep" to ValueShape.FILL,
    "app" to ValueShape.TEXT,
    "uptime" to ValueShape.TIME,
)

fun Layout.valueName(id: String): String? =
    (row + detail).firstNotNullOfOrNull { w -> w.label.takeIf { w.source?.let { commandOf(it) ?: it } == id && it.isNotBlank() } }

fun offers(source: String, healthEnabled: Boolean): Boolean = source !in HealthSources || healthEnabled

fun builtinShape(source: String?): ValueShape = source?.let(BuiltinShapes::get) ?: ValueShape.FILL

val Widget.showsSampleBackdrop: Boolean
    get() = usedBackground?.let {
        it.live == Kind.KIND_PHOTO || it.live == Kind.KIND_CLIP || it.element?.element == MEDIA_ELEMENT || it.element?.element == GAME_ELEMENT
    } == true

fun Widget.withSamplePicture(): Widget =
    samplePictureUrl(kind)?.let { url -> withKind(WidgetKind.IMAGE)?.copy(image = ImageTile(url = url), forms = emptyList()) } ?: this
