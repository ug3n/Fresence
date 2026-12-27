package app.fresence.ui.feedback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.feedback_code
import app.fresence.ui.resources.feedback_sent_hint
import app.fresence.ui.resources.feedback_thanks
import app.fresence.ui.resources.feedback_thanks_idea
import app.fresence.ui.resources.reports_title
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FrameAction
import app.fresence.uikit.Haptic
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.fixedWidth
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private val ThanksShapeSize = 88.dp
private val ThanksCodeSize = 16.dp
private val ThanksButtonsGap = 8.dp
private const val THANKS_PULSE = 0.14f
private const val RISE_THRESHOLD = 0.001f
private const val LANDING_FROM = 0.8f
private const val LANDED = 0.98f
private val WordsRise = 12.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val ThanksShapes by lazy { listOf(MaterialShapes.Heart, MaterialShapes.Cookie9Sided, MaterialShapes.Gem, MaterialShapes.Puffy) }
private val SendCircle by lazy { RoundedPolygon.circle(numVertices = 12).normalized() }

private fun thanksShape(code: String): RoundedPolygon = ThanksShapes[code.hashCode().mod(ThanksShapes.size)]

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun Sent(code: String, kind: FeedbackKind, fromHeight: Int?, onDone: () -> Unit, onReports: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val morph = remember(code) { Morph(SendCircle, thanksShape(code).normalized()) }
    val start = if (fromHeight == null) 1f else 0f
    val rise = rememberSettle(start, Motion.panel(RISE_THRESHOLD))
    MarkFrames(FrameAction.FEEDBACK_SEND) { rise.running }
    val landing = { ((rise.value - LANDING_FROM) / (1f - LANDING_FROM)).coerceIn(0f, 1f) }
    val doneFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (fromHeight != null) {
            if (rise.settleTo(1f) { it >= LANDED }.arrived) haptics.play(Haptic.SENT)
        }
        doneFocus.requestFocus()
    }
    var shapeCenter by remember { mutableFloatStateOf(0f) }
    var doneCenter by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).growingFrom(fromHeight) { rise.value },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(ThanksShapeSize).onPlaced { shapeCenter = it.positionInParent().y + it.size.height / 2f }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val side = lerp(SendHeight.toPx(), size.width, rise.value) * (1 + THANKS_PULSE * sin(PI * landing()).toFloat())
                val y = lerp(doneCenter - shapeCenter, 0f, rise.value) + center.y
                drawPath(morph.pathIn(rise.value, Rect(center.x - side / 2, y - side / 2, center.x + side / 2, y + side / 2)), colors.primary)
            }
            val label = stringResource(Res.string.feedback_code, code)
            Text(
                code,
                Modifier.graphicsLayer { alpha = landing() }.semantics { contentDescription = label },
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFamily, fontSize = with(LocalDensity.current) { ThanksCodeSize.toSp() }),
                color = colors.onPrimary,
            )
        }
        Column(
            Modifier.graphicsLayer {
                alpha = landing()
                translationY = (1 - landing()) * WordsRise.toPx()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (kind == FeedbackKind.IDEA) Res.string.feedback_thanks_idea else Res.string.feedback_thanks),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            if (onReports ==
                null
            ) {
                Text(
                    stringResource(Res.string.feedback_sent_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        HalvesOrStacked(
            ThanksButtonsGap,
            Modifier.fillMaxWidth().graphicsLayer { alpha = landing() }.onPlaced { doneCenter = it.positionInParent().y + it.size.height / 2f },
        ) {
            if (onReports !=
                null
            ) {
                FilledTonalButton(onClick = onReports, modifier = Modifier.heightIn(min = SendHeight), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.reports_title))
                }
            }
            Button(onClick = onDone, modifier = Modifier.heightIn(min = SendHeight).focusRequester(doneFocus), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.action_done))
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun HalvesOrStacked(gap: Dp, modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { measurables, constraints ->
    val gapPx = gap.roundToPx()
    val share = (constraints.maxWidth - gapPx * (measurables.size - 1)) / measurables.size
    val sideBySide = measurables.all { it.maxIntrinsicWidth(constraints.maxHeight) <= share }
    val placeables = measurables.map { it.measure(Constraints.fixedWidth(if (sideBySide) share else constraints.maxWidth)) }
    val height = if (sideBySide) placeables.maxOf { it.height } else placeables.sumOf { it.height } + gapPx * (placeables.size - 1)
    layout(constraints.maxWidth, height) {
        var offset = 0
        placeables.forEach {
            if (sideBySide) it.place(offset, 0) else it.place(0, offset)
            offset += (if (sideBySide) it.width else it.height) + gapPx
        }
    }
}

private fun Modifier.growingFrom(height: Int?, progress: () -> Float): Modifier = if (height == null) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val grown = lerp(height.toFloat(), placeable.height.toFloat(), progress()).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(placeable.width, grown) { placeable.place(0, grown - placeable.height) }
    }
}

internal fun Morph.pathIn(progress: Float, bounds: Rect): Path = Path().apply {
    val cubics = asCubics(progress)
    fun x(v: Float) = bounds.left + v * bounds.width
    fun y(v: Float) = bounds.top + v * bounds.height
    cubics.firstOrNull()?.let { moveTo(x(it.anchor0X), y(it.anchor0Y)) }
    cubics.forEach { cubicTo(x(it.control0X), y(it.control0Y), x(it.control1X), y(it.control1Y), x(it.anchor1X), y(it.anchor1Y)) }
    close()
}
