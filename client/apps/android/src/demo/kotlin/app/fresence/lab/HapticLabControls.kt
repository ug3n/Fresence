package app.fresence.lab

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SCRUB_STOPS = 20
private const val CHOICES = 4
private const val CHARGE_DELAY_MS = 180L
private const val CHARGE_MS = 320L
private const val ARM_AT = 0.6f
private val HandleSize = 72.dp

/** The moment of the app in miniature, so a variant is judged by the gesture it answers. */
@Composable
internal fun ColumnScope.LabTryOut(control: LabTry, play: (LabEvent) -> Unit, stop: () -> Unit) {
    when (control) {
        LabTry.CHOICES -> Choices { play(LabEvent.TICK_STEP) }
        LabTry.SCRUB -> Scrubber { play(LabEvent.SCRUB) }
        LabTry.TAP -> Button(onClick = { play(LabEvent.CLICKED) }, Modifier.fillMaxWidth().height(HandleSize)) { Text("Нажми") }
        LabTry.HOLD -> Hold(play, stop)
        LabTry.SWIPE -> Drag(
            "Тяни вправо и назад",
            onCross = { play(if (it) LabEvent.ARMED else LabEvent.DISARMED) },
            onRelease = {},
        )
        LabTry.SWITCH -> Toggle { play(if (it) LabEvent.ON else LabEvent.OFF) }
        LabTry.SEND -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { play(LabEvent.SENT) }) { Text("Отправить") }
            OutlinedButton(onClick = { play(LabEvent.FAILED) }) { Text("Отправить без сети") }
        }
        LabTry.DROP -> Drag("Перетащи плитку и отпусти", onCross = {}, onRelease = { play(LabEvent.LAND) })
        LabTry.PEEL -> Drag("Оторви стикер вправо", onCross = { if (it) play(LabEvent.TORN) }, onRelease = {})
    }
}

@Composable
internal fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun PickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun Choices(onPick: () -> Unit) {
    var picked by remember { mutableIntStateOf(0) }
    Chips {
        repeat(CHOICES) { index ->
            PickChip("Пункт ${index + 1}", picked == index) {
                picked = index
                onPick()
            }
        }
    }
}

@Composable
private fun ColumnScope.Scrubber(onStep: () -> Unit) {
    var stop by remember { mutableIntStateOf(0) }
    Text("Веди по ползунку медленно и быстро")
    Slider(
        stop.toFloat(),
        {
            val next = it.roundToInt()
            if (next != stop) {
                stop = next
                onStep()
            }
        },
        valueRange = 0f..SCRUB_STOPS.toFloat(),
    )
}

@Composable
private fun Toggle(onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Switch(
            on,
            {
                on = it
                onChange(it)
            },
        )
        Text(if (on) "Включено" else "Выключено")
    }
}

@Composable
private fun Hold(play: (LabEvent) -> Unit, stop: () -> Unit) {
    val onPlay by rememberUpdatedState(play)
    val onStop by rememberUpdatedState(stop)
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth().height(HandleSize).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                open = false
                val held = scope.launch {
                    delay(CHARGE_DELAY_MS)
                    onPlay(LabEvent.CHARGE)
                    delay(CHARGE_MS)
                    open = true
                    onPlay(LabEvent.HEAVY)
                }
                waitForUpOrCancellation()
                if (held.isActive) {
                    held.cancel()
                    onStop()
                }
            }
        },
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.large,
    ) {
        Box(contentAlignment = Alignment.Center) { Text(if (open) "Открылось" else "Держи палец здесь") }
    }
}

/** A handle dragged along a track: [onCross] reports passing the threshold either way, [onRelease] the finger lifting. */
@Composable
private fun ColumnScope.Drag(label: String, onCross: (past: Boolean) -> Unit, onRelease: () -> Unit) {
    val cross by rememberUpdatedState(onCross)
    var offset by remember { mutableFloatStateOf(0f) }
    var past by remember { mutableStateOf(false) }
    Text(label)
    BoxWithConstraints(Modifier.fillMaxWidth().height(HandleSize)) {
        val travel = with(LocalDensity.current) { (maxWidth - HandleSize).toPx() }
        val drag = rememberDraggableState { delta ->
            offset = (offset + delta).coerceIn(0f, travel)
            val now = offset >= travel * ARM_AT
            if (now != past) {
                past = now
                cross(now)
            }
        }
        Surface(
            Modifier.fillMaxWidth().height(HandleSize),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shape = MaterialTheme.shapes.large,
        ) {}
        Surface(
            Modifier
                .offset { IntOffset(offset.roundToInt(), 0) }
                .size(HandleSize)
                .draggable(
                    drag,
                    Orientation.Horizontal,
                    onDragStopped = {
                        onRelease()
                        offset = 0f
                        past = false
                    },
                ),
            color = if (past) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            shape = MaterialTheme.shapes.large,
        ) {}
    }
}
