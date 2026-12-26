package app.fresence.ui.room

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.FitText
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.model.roomLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_notify
import app.fresence.ui.resources.photo_send
import app.fresence.ui.resources.send_failed
import app.fresence.ui.resources.send_offline
import app.fresence.ui.viewmodel.Refusal
import app.fresence.ui.viewmodel.refusal
import app.fresence.uikit.Answer
import app.fresence.uikit.Button
import app.fresence.uikit.Haptic
import app.fresence.uikit.Symbol
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.error_room_gone
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import app.fresence.uikit.resources.Res as KitRes

private val ToggleGap = 8.dp
private val ToggleHeight = 40.dp
private val TogglePadding = 8.dp
private val BellSize = 56.dp
private val CheckGap = 6.dp
private val CheckSize = 18.dp
private val CheckSlide = Motion.panel(Motion.RestFraction)

interface SendChoice {
    val targets: List<RoomChoice>
    val chosen: Set<RoomId>
    val notify: Boolean
    val canPost: Boolean
}

interface ClipSender {
    val uiState: StateFlow<SendChoice>
    val sendFailure: Answer<ClientError>
    fun toggle(target: RoomId)
    fun toggleNotify()
    fun resetChoice()
    suspend fun deliver(file: LocalFile, kind: MediaKind, cover: ImageBitmap? = null): Boolean
}

@Composable
fun RoomToggles(
    rooms: List<RoomChoice>,
    chosen: Set<RoomId>,
    onToggle: (RoomId) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stretch: Boolean = true,
) {
    val gap = with(LocalDensity.current) { ToggleGap.roundToPx() }
    val haptics = rememberHaptics()
    val checks = rooms.map { room -> key(room.id) { animateFloatAsState(if (room.id in chosen) 1f else 0f, CheckSlide) } }
    Layout(
        content = {
            rooms.forEachIndexed { index, room ->
                val checked = room.id in chosen
                ToggleButton(
                    checked = checked,
                    onCheckedChange = {
                        haptics.play(if (it) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
                        onToggle(room.id)
                    },
                    enabled = enabled && room.ready,
                    colors = ToggleButtonDefaults.toggleButtonColors(),
                    contentPadding = PaddingValues(horizontal = TogglePadding),
                    modifier = Modifier.height(ToggleHeight),
                    hover = false,
                ) {
                    Symbol("check", CheckSlot { checks[index].value }, size = CheckSize)
                    Text(roomLabel(room.name), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val slot = CheckSize.roundToPx() + CheckGap.roundToPx()
        val checkedWidths = measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val rows = rowsOf(checkedWidths, width, gap)
        val placed = rows.map { row ->
            val shown = row.map { (index, checkedWidth) -> index to checkedWidth - slot + (slot * checks[index].value).roundToInt() }
            val spare = (width - shown.sumOf { it.second } - gap * (row.size - 1)).coerceAtLeast(0)
            shown.mapIndexed { i, (index, natural) ->
                val extra = if (stretch) spare / row.size + if (i < spare % row.size) 1 else 0 else 0
                measurables[index].measure(Constraints.fixedWidth((natural + extra).coerceAtMost(width)))
            }
        }
        val height = placed.sumOf { row -> row.maxOf { it.height } } + gap * (placed.size - 1).coerceAtLeast(0)
        layout(width, height) {
            var y = 0
            placed.forEach { row ->
                var x = 0
                row.forEach {
                    it.place(x, y)
                    x += it.width + gap
                }
                y += row.maxOf { it.height } + gap
            }
        }
    }
}

// The intrinsic width is the checked one whatever is drawn, so choosing a room never moves a toggle to another line.
private class CheckSlot(private val shown: () -> Float) : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val amount = shown()
        val gap = CheckGap.roundToPx()
        val icon = measurable.measure(constraints.copy(minWidth = 0))
        val slot = ((icon.width + gap) * amount).roundToInt()
        return layout(slot, icon.height) {
            icon.placeWithLayer(((slot - gap * amount) - icon.width).roundToInt() / 2, 0) {
                scaleX = amount
                scaleY = amount
                alpha = amount
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = maxIntrinsicWidth(measurable, height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) =
        measurable.maxIntrinsicWidth(height) + CheckGap.roundToPx()
}

// Greedy lines by each toggle's checked width; the leftover of a line is shared by its toggles.
private fun rowsOf(widths: List<Int>, max: Int, gap: Int): List<List<Pair<Int, Int>>> {
    val rows = mutableListOf<MutableList<Pair<Int, Int>>>()
    var used = 0
    widths.forEachIndexed { index, natural ->
        val row = rows.lastOrNull()
        if (row == null || used + gap + natural > max) {
            rows += mutableListOf(index to natural)
            used = natural
        } else {
            row += index to natural
            used += gap + natural
        }
    }
    return rows
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:lambda-param-event-trailing")
internal fun SendBar(
    notify: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onNotify: () -> Unit,
    modifier: Modifier = Modifier,
    sendModifier: Modifier = Modifier,
    restModifier: Modifier = Modifier,
    enabled: Boolean = true,
    held: Boolean = false,
    contentFade: () -> Float = { 1f },
    failure: Answer<ClientError>? = null,
) {
    failure?.Expires()
    val failed = failure?.value
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = { if (enabled) onSend() },
            enabled = enabled && canSend || held,
            modifier = Modifier.weight(1f).then(sendModifier).height(56.dp),
            shapes = ButtonDefaults.shapes(),
            colors = if (failed != null) {
                ButtonDefaults.buttonColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer)
            } else {
                ButtonDefaults.buttonColors()
            },
        ) {
            if (failed != null) {
                SendFailedLabel(failed, Modifier.graphicsLayer { alpha = contentFade() })
            } else {
                SendLabel(Modifier.graphicsLayer { alpha = contentFade() })
            }
        }
        ToggleButton(
            checked = notify,
            onCheckedChange = {
                haptics.play(if (it) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
                onNotify()
            },
            enabled = enabled,
            colors = ToggleButtonDefaults.tonalToggleButtonColors(),
            contentPadding = PaddingValues(0.dp),
            modifier = restModifier.size(BellSize),
        ) {
            Symbol(if (notify) "notifications_active" else "notifications", contentDescription = stringResource(Res.string.media_notify))
        }
    }
}

@Composable
private fun SendFailedLabel(error: ClientError, modifier: Modifier = Modifier) {
    Row(modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Symbol("error", size = 20.dp)
        val text = when (error.refusal()) {
            Refusal.Offline -> Res.string.send_offline
            Refusal.RoomGone -> KitRes.string.error_room_gone
            else -> Res.string.send_failed
        }
        FitText(stringResource(text), Modifier.padding(start = 8.dp), maxLines = 2)
    }
}

@Composable
internal fun SendLabel(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Symbol("send", size = 20.dp)
        Text(stringResource(Res.string.photo_send), Modifier.padding(start = 8.dp))
    }
}
