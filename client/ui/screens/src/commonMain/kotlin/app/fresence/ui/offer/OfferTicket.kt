@file:Suppress("ktlint:compose:multiple-emitters-check", "ktlint:compose:param-order-check")

package app.fresence.ui.offer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.fresence.ui.avatar.initial
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_copy_link
import app.fresence.ui.resources.action_copy_qr
import app.fresence.ui.resources.action_share
import app.fresence.ui.resources.demo_app_only
import app.fresence.ui.resources.offer_no_picture
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.attempt
import app.fresence.uikit.clipEntryOf
import app.fresence.uikit.on
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.QrInk
import app.fresence.uikit.theme.QrPlate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import app.fresence.uikit.resources.Res as KitRes

private val TicketCorner = 28.dp
private val TicketNotch = 16.dp
private val TicketWidth = 312.dp
private val WideInfoWidth = 320.dp
internal val WideTicketMin = WideInfoWidth + 248.dp
private val QrSize = 200.dp
private val QrPadding = 16.dp
private val ShareMargin = 24.dp
private val ActionHeight = 56.dp
private const val PROBLEM_HINT_ALPHA = 0.7f
private const val PENDING_INK_FROM = 0.04f
private const val PENDING_INK_TO = 0.12f
private val TicketOutline = 1.dp
private val FaceSize = 32.dp
private val FaceOverlap = 8.dp
private const val MAX_FACES = 4
private const val FACE_TINT = 0.16f

private val LocalTicketColor = staticCompositionLocalOf { Color.Unspecified }

private enum class ImageAction { SHARE, COPY }

@Composable
@Suppress("ktlint:standard:max-line-length")
fun OfferTicket(
    link: String?,
    platform: Platform,
    label: String,
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPass: () -> Unit = {},
    problem: TicketProblem? = null,
    locked: Boolean = false,
    details: @Composable () -> Unit,
) {
    val clipboard = LocalClipboard.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(KitRes.string.action_copied)
    val background = MaterialTheme.colorScheme.surface
    val layer = rememberGraphicsLayer()
    val frame = rememberGraphicsLayer()
    val ready = enabled && link != null
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BoxWithConstraints(
            Modifier.drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            },
        ) {
            TicketColors(platform) { paint ->
                val info = ticketInfo(label, title) { details() }
                if (maxWidth >= WideTicketMin) WideTicket(paint, link, problem, info) else TallTicket(paint, link, problem, info)
            }
        }
        var answer by remember { mutableStateOf<TicketAnswer?>(null) }
        answer?.let { shown ->
            LaunchedEffect(shown) {
                delay(shown.kind.hold)
                answer = null
            }
        }
        val kind = answer?.kind
        Row(
            Modifier.fillMaxWidth().semantics {
                liveRegion = LiveRegionMode.Polite
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (locked) {
                val appOnly = Answered(Face.TONAL, "lock", stringResource(Res.string.demo_app_only))
                AnswerButton(appOnly, listOf(appOnly), enabled = false, Modifier.weight(1f)) {}
                return@Row
            }
            val copy = {
                scope.launch {
                    onPass()
                    link?.let { clipboard.setClipEntry(clipEntryOf(it, sensitive = true)) }
                    answer = TicketAnswer(AnswerKind.LINK_COPIED)
                }
            }
            suspend fun image() = framed(layer, frame, background, with(density) { ShareMargin.roundToPx() }, density)
            fun withImage(action: ImageAction, use: suspend (ImageBitmap) -> Unit) {
                scope.launch {
                    attempt { use(image()) }.onFailure { e ->
                        platform.logWarn("ui_offer_image_failed", "action" to action.name.lowercase(), cause = e)
                        answer = TicketAnswer(AnswerKind.NO_PICTURE)
                    }
                }
            }
            val copyLink = Answered(Face.TONAL, "content_copy", stringResource(Res.string.action_copy_link))
            val linkCopied = Answered(Face.DONE, "check", copied)
            val noPicture = Answered(Face.FAILED, "error", stringResource(Res.string.offer_no_picture))
            val linkShown = when (kind) {
                AnswerKind.LINK_COPIED -> linkCopied
                AnswerKind.NO_PICTURE -> if (platform.sharing != null) noPicture else copyLink.copy(face = Face.LEAD)
                else -> copyLink
            }
            if (platform.sharing != null) {
                ShareButton(ready) {
                    onPass()
                    withImage(ImageAction.SHARE) { link?.let { text -> platform.sharing?.share(text, it) } }
                }
            }
            AnswerButton(linkShown, listOfNotNull(copyLink, linkCopied, noPicture.takeIf { platform.sharing != null }), ready, Modifier.weight(1f)) { copy() }
            if (platform.sharing == null && platform.imageClipboard != null) {
                val copyQr = Answered(Face.TONAL, "qr_code", stringResource(Res.string.action_copy_qr))
                val qrCopied = Answered(Face.DONE, "check", copied)
                val qrShown = when (kind) {
                    AnswerKind.QR_COPIED -> qrCopied
                    AnswerKind.NO_PICTURE -> noPicture
                    else -> copyQr
                }
                AnswerButton(qrShown, listOf(copyQr, qrCopied, noPicture), ready, Modifier.weight(1f)) {
                    onPass()
                    withImage(ImageAction.COPY) {
                        platform.imageClipboard?.copy(it)
                        answer = TicketAnswer(AnswerKind.QR_COPIED)
                    }
                }
            }
        }
    }
}

private enum class AnswerKind(val hold: Duration) { LINK_COPIED(2.seconds), QR_COPIED(2.seconds), NO_PICTURE(6.seconds) }

private class TicketAnswer(val kind: AnswerKind)

private enum class Face { TONAL, DONE, LEAD, FAILED }

private data class Answered(val face: Face, val icon: String, val text: String)

@Composable
private fun faceColors(face: Face): Pair<Color, Color> {
    val tonal = ButtonDefaults.filledTonalButtonColors()
    val filled = ButtonDefaults.buttonColors()
    return when (face) {
        Face.TONAL -> tonal.containerColor to tonal.contentColor
        Face.DONE, Face.LEAD -> filled.containerColor to filled.contentColor
        Face.FAILED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing")
private fun AnswerButton(shown: Answered, reserved: List<Answered>, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (container, content) = faceColors(shown.face)
    val containerColor by animateColorAsState(container, Motion.swapRecolor)
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = ActionHeight),
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = containerColor, contentColor = content),
    ) {
        Box(contentAlignment = Alignment.Center) {
            reserved.forEach { FaceLabel(it, Modifier.alpha(0f).clearAndSetSemantics {}) }
            AnimatedContent(shown, Modifier.matchParentSize(), transitionSpec = { swapInPlace(clip = false) }) {
                val ink = if (enabled) faceColors(it.face).second else LocalContentColor.current
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides ink) { FaceLabel(it) }
                }
            }
        }
    }
}

@Composable
private fun ShareButton(enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(Res.string.action_share)
    Tooltip(label) {
        FilledTonalIconButton(onClick, IconButtonDefaults.shapes(), Modifier.size(ActionHeight), enabled) {
            Symbol("share", contentDescription = label)
        }
    }
}

@Composable
private fun FaceLabel(label: Answered, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) { IconLabel(label.icon, label.text) }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun TicketDetail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun TicketLabel(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
}

private fun ticketInfo(label: String, title: String, details: @Composable ColumnScope.() -> Unit): @Composable ColumnScope.() -> Unit = {
    TicketLabel(label)
    Text(title, style = MaterialTheme.typography.headlineSmall)
    details()
}

// Framing stays in layers: on Android toImageBitmap returns a hardware bitmap that a software Canvas cannot draw.
internal suspend fun framed(ticket: GraphicsLayer, frame: GraphicsLayer, background: Color, margin: Int, density: Density): ImageBitmap {
    frame.record(density, LayoutDirection.Ltr, IntSize(ticket.size.width + margin * 2, ticket.size.height + margin * 2)) {
        drawRect(background)
        translate(margin.toFloat(), margin.toFloat()) { drawLayer(ticket) }
    }
    return frame.toImageBitmap()
}

@Composable
internal fun IconLabel(icon: String, label: String) {
    Symbol(icon, size = 18.dp)
    Spacer(Modifier.size(8.dp))
    Text(label)
}

@Composable
@Suppress("ktlint:compose:content-slot-reused", "ktlint:standard:max-line-length")
private fun TicketColors(platform: Platform, content: @Composable (TicketPaint) -> Unit) {
    val tint = ticketTint(platform)
    if (tint.outline != null) {
        CompositionLocalProvider(LocalTicketColor provides tint.fill) { content(TicketPaint(tint.fill, tint.outline)) }
        return
    }
    @Suppress("ktlint:standard:max-line-length")
    val scheme = MaterialTheme.colorScheme
    val tinted = remember(scheme, tint) {
        scheme.copy(primary = tint.content, onSurface = tint.content, onSurfaceVariant = tint.detail, outlineVariant = tint.perforation)
    }
    MaterialTheme(colorScheme = tinted, typography = MaterialTheme.typography) {
        CompositionLocalProvider(LocalContentColor provides tint.content, LocalTicketColor provides tint.fill) {
            content(TicketPaint(tint.fill, outline = null))
        }
    }
}

data class TicketTint(val fill: Color, val content: Color, val detail: Color, val perforation: Color, val outline: Color?)

@Composable
fun ticketTint(platform: Platform): TicketTint {
    val scheme = MaterialTheme.colorScheme
    if (platform.dynamicColors?.scheme(isSystemInDarkTheme()) == null) {
        return TicketTint(scheme.surfaceContainerHigh, LocalContentColor.current, scheme.onSurfaceVariant, scheme.outlineVariant, scheme.outlineVariant)
    }
    val on = scheme.onPrimaryContainer
    return TicketTint(scheme.primaryContainer, on, on.copy(alpha = 0.75f), on.copy(alpha = 0.35f), outline = null)
}

@Composable
private fun Qr(link: String?, problem: TicketProblem?) {
    val face = when {
        problem != null -> QrFace.Problem(problem)
        link != null -> QrFace.Code(link)
        else -> QrFace.Pending
    }
    Surface(color = QrPlate, shape = MaterialTheme.shapes.large) {
        Crossfade(face, Modifier.padding(QrPadding).size(QrSize), animationSpec = Motion.crossfade()) {
            when (it) {
                QrFace.Pending -> PendingQr()
                is QrFace.Code -> Image(rememberOfferQr(it.link), contentDescription = null, modifier = Modifier.fillMaxSize())
                is QrFace.Problem -> ProblemFace(it.problem, Modifier.fillMaxSize())
            }
        }
    }
}

data class TicketProblem(val title: String, val hint: String?, val onRetry: (() -> Unit)?, val icon: String = "cloud_off")

private sealed interface QrFace {
    data object Pending : QrFace

    data class Code(val link: String) : QrFace

    data class Problem(val problem: TicketProblem) : QrFace
}

@Composable
internal fun ProblemFace(problem: TicketProblem, modifier: Modifier = Modifier, ink: Color = QrInk, onInk: Color = QrPlate) {
    Column(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Symbol(problem.icon, size = 40.dp, tint = ink)
        Spacer(Modifier.height(12.dp))
        Text(problem.title, style = MaterialTheme.typography.titleMedium, color = ink, textAlign = TextAlign.Center)
        problem.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = PROBLEM_HINT_ALPHA), textAlign = TextAlign.Center) }
        problem.onRetry?.let { retry ->
            Spacer(Modifier.height(16.dp))
            Button(onClick = retry, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = onInk)) {
                Symbol("refresh", size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(KitRes.string.action_retry))
            }
        }
    }
}

@Composable
private fun PendingQr() {
    val pulse = rememberInfiniteTransition()
    val ink by pulse.animateFloat(PENDING_INK_FROM, PENDING_INK_TO, infiniteRepeatable(Motion.pendingPulse, RepeatMode.Reverse))
    val shape = MaterialTheme.shapes.medium
    Box(Modifier.fillMaxSize().drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), QrInk.copy(alpha = ink)) })
}

@Composable
private fun TallTicket(paint: TicketPaint, link: String?, problem: TicketProblem?, info: @Composable ColumnScope.() -> Unit) =
    TicketHalves(paint, Modifier.width(TicketWidth), info) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Qr(link, problem) }
    }

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun TicketHalves(paint: TicketPaint, modifier: Modifier, info: @Composable ColumnScope.() -> Unit, stub: @Composable ColumnScope.() -> Unit) {
    val content = LocalContentColor.current
    Column(modifier) {
        Surface(
            shape = NotchedShape(Notch.BOTTOM),
            color = paint.fill,
            contentColor = content,
            modifier = Modifier.fillMaxWidth().outline(Notch.BOTTOM, paint.outline),
        ) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = info)
        }
        Surface(
            shape = NotchedShape(Notch.TOP),
            color = paint.fill,
            contentColor = content,
            modifier = Modifier.fillMaxWidth().outline(Notch.TOP, paint.outline).perforation(Notch.TOP, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = stub)
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun WideTicket(paint: TicketPaint, link: String?, problem: TicketProblem?, info: @Composable ColumnScope.() -> Unit) {
    val content = LocalContentColor.current
    Row(Modifier.height(IntrinsicSize.Min)) {
        Surface(
            shape = NotchedShape(Notch.END),
            color = paint.fill,
            contentColor = content,
            modifier = Modifier.width(WideInfoWidth).fillMaxHeight().outline(Notch.END, paint.outline),
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                info()
            }
        }
        Surface(
            shape = NotchedShape(Notch.START),
            color = paint.fill,
            contentColor = content,
            modifier = Modifier.outline(Notch.START, paint.outline).perforation(Notch.START, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(Modifier.padding(24.dp)) { Qr(link, problem) }
        }
    }
}

private class TicketPaint(val fill: Color, val outline: Color?)

internal enum class Notch { TOP, BOTTOM, START, END, NONE }

internal class NotchedShape(private val edge: Notch) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val corner = with(density) { TicketCorner.toPx() }
        val notch = with(density) { TicketNotch.toPx() }
        val body = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(corner))) }
        val (squareSide, notchCenters) = when (edge) {
            Notch.TOP -> Rect(0f, 0f, size.width, corner) to listOf(Offset(0f, 0f), Offset(size.width, 0f))
            Notch.BOTTOM -> Rect(0f, size.height - corner, size.width, size.height) to listOf(Offset(0f, size.height), Offset(size.width, size.height))
            Notch.START -> Rect(0f, 0f, corner, size.height) to listOf(Offset(0f, 0f), Offset(0f, size.height))
            Notch.END -> Rect(size.width - corner, 0f, size.width, size.height) to listOf(Offset(size.width, 0f), Offset(size.width, size.height))
            Notch.NONE -> Rect.Zero to emptyList()
        }
        val squared = Path().apply { op(body, Path().apply { addRect(squareSide) }, PathOperation.Union) }
        val cuts = Path().apply { notchCenters.forEach { addOval(Rect(it, notch)) } }
        return Outline.Generic(Path().apply { op(squared, cuts, PathOperation.Difference) })
    }
}

internal fun Modifier.outline(joint: Notch, color: Color?) = drawWithContent {
    drawContent()
    if (color == null) return@drawWithContent
    val stroke = TicketOutline.toPx()
    val path = (NotchedShape(joint).createOutline(size, layoutDirection, this) as Outline.Generic).path
    val (left, top, right, bottom) = when (joint) {
        Notch.TOP -> listOf(-stroke, stroke, size.width + stroke, size.height + stroke)
        Notch.BOTTOM -> listOf(-stroke, -stroke, size.width + stroke, size.height - stroke)
        Notch.START -> listOf(stroke, -stroke, size.width + stroke, size.height + stroke)
        Notch.END -> listOf(-stroke, -stroke, size.width - stroke, size.height + stroke)
        Notch.NONE -> listOf(-stroke, -stroke, size.width + stroke, size.height + stroke)
    }
    clipRect(left, top, right, bottom) { drawPath(path, color, style = Stroke(stroke)) }
}

internal fun Modifier.perforation(edge: Notch, color: Color) = drawWithContent {
    drawContent()
    val inset = (TicketNotch + 8.dp).toPx()
    val effect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
    val stroke = 1.5.dp.toPx()
    when (edge) {
        Notch.TOP -> drawLine(color, Offset(inset, 0f), Offset(size.width - inset, 0f), stroke, pathEffect = effect)
        Notch.START -> drawLine(color, Offset(0f, inset), Offset(0f, size.height - inset), stroke, pathEffect = effect)
        Notch.BOTTOM, Notch.END, Notch.NONE -> {}
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun TicketFaces(names: List<String>, caption: String?) {
    val ring = LocalTicketColor.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(-FaceOverlap)) {
            names.take(MAX_FACES).forEach { name ->
                Box(
                    Modifier.size(
                        FaceSize,
                    ).background(ring, CircleShape).padding(2.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = FACE_TINT), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name.initial().orEmpty(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
