package app.fresence.uikit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.uikit.theme.MonoFamily
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val NoticeShape = RoundedCornerShape(28.dp)
private val NoticeMinHeight = 48.dp
private val CompactHeight = 40.dp
private val CompactButtonHeight = 32.dp
private val CodeSize = 11.sp

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:standard:max-line-length")
fun NoticePill(notice: Notice, modifier: Modifier = Modifier, remaining: (() -> Duration)? = null, compact: Boolean = false, onAction: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier.heightIn(min = if (compact) CompactHeight else NoticeMinHeight),
        shape = NoticeShape,
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Column(verticalArrangement = Arrangement.Center) {
            Row(
                Modifier.padding(start = 16.dp, end = if (notice.actionLabel == null) 16.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val window = notice.window
                if (window != null && remaining != null) Countdown(window, remaining) else Symbol(notice.kind.symbol, size = 20.dp)
                Text(
                    notice.message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f, fill = false).padding(vertical = if (compact) 10.dp else 12.dp),
                )
                notice.actionLabel?.let {
                    TextButton(
                        onClick = onAction,
                        shapes = ButtonDefaults.shapes(),
                        modifier = if (compact) Modifier.height(CompactButtonHeight) else Modifier,
                        contentPadding = if (compact) PaddingValues(horizontal = 12.dp) else ButtonDefaults.TextButtonContentPadding,
                    ) {
                        Text(it, color = scheme.inversePrimary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            notice.code?.let { CodeLine(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeLine(code: String, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily, fontSize = CodeSize)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        code.split(' ').forEach { Text(it, style = style, softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Countdown(window: Duration, remaining: () -> Duration) {
    val ink = MaterialTheme.colorScheme.inverseOnSurface
    val accent = MaterialTheme.colorScheme.inversePrimary
    val seconds by remember(remaining) { derivedStateOf { ceil(remaining().inWholeMilliseconds / 1000.0).toInt() } }
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.dp.toPx()
            val inset = stroke / 2
            val ring = Size(size.width - stroke, size.height - stroke)
            drawArc(ink.copy(alpha = 0.25f), 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = ring, style = Stroke(stroke))
            val left = (remaining() / window).toFloat().coerceIn(0f, 1f)
            drawArc(accent, -90f, 360f * left, useCenter = false, topLeft = Offset(inset, inset), size = ring, style = Stroke(stroke))
        }
        Text("$seconds", style = MaterialTheme.typography.labelSmall)
    }
}
