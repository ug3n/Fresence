package app.fresence.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.fresence.FresenceApplication
import app.fresence.platform.haptic.HapticProfile
import app.fresence.platform.haptic.HapticRendering
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import app.fresence.uikit.Haptics
import app.fresence.uikit.rememberCopy
import kotlin.math.roundToInt

private const val MAX_STEPS = 5
private const val SCRUB_STOPS = 20
private const val NEXT_DELAY_MS = 50
private const val MAX_DELAY_MS = 200f
private const val MIN_SCALE = 0.05f
private const val MIN_ENVELOPE_MS = 100f
private const val MAX_ENVELOPE_MS = 600f
private const val FALL_MS = 30L

@Composable
internal fun PixelLabScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val compose = LocalHapticFeedback.current
    val profile = remember { pixelProfile(context) }
    val answers = remember { PixelAnswers(context, profile) }
    val player = remember { LabPlayer(context, Haptics((context.applicationContext as FresenceApplication).haptics, compose)) }
    val copy = rememberCopy()
    DisposableEffect(player) { onDispose(player::close) }
    BackHandler(onBack = onBack)
    Scaffold(
        modifier.imePadding(),
        topBar = { FresenceTopBar(onBack) { Text("Vibration, Pixel") } },
        bottomBar = {
            Button(
                onClick = { copy(answers.report(), false) },
                modifier = Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth(),
            ) { Text("Copy report") }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Text("Turn on touch vibration in system settings. Pick the closest variant, then tune it: the last pick goes into the report.")
            PixelEvent.entries.forEach { event -> PixelRow(event, answers.picked(event), profile, player) { answers.pick(event, it) } }
            OutlinedTextField(answers.note, answers::write, Modifier.fillMaxWidth(), label = { Text("Note") })
        }
    }
}

private fun PixelSound.playsOn(profile: HapticProfile): Boolean = when (this) {
    is PixelSound.Steps -> profile.supports(steps)
    is PixelSound.Envelope -> profile.envelopes != null
    PixelSound.App, PixelSound.None, is PixelSound.System -> true
}

private fun LabPlayer.play(event: PixelEvent, sound: PixelSound) {
    val rendering = when (sound) {
        PixelSound.App -> null
        PixelSound.None -> HapticRendering.Silent
        is PixelSound.System -> HapticRendering.Predefined(sound.effect.id)
        is PixelSound.Steps -> HapticRendering.Composed(sound.steps)
        is PixelSound.Envelope -> sound.rendering(FALL_MS)
    }
    play(rendering?.let { LabSound.Android(it) } ?: LabSound.App(event.now), Strength.MEDIUM)
}

@Composable
private fun PixelRow(event: PixelEvent, picked: PixelSound?, profile: HapticProfile, player: LabPlayer, onPick: (PixelSound) -> Unit) {
    val current = picked ?: PixelSound.App
    val presets = event.presets.filter { it.playsOn(profile) }
    val choose = { sound: PixelSound ->
        onPick(sound)
        if (event.control != PixelControl.HOLD) player.play(event, sound)
    }
    LabBlock(event.title) {
        Text(event.hint)
        Chips {
            presets.forEachIndexed { index, preset ->
                val label = when (preset) {
                    PixelSound.App -> "1 now"
                    PixelSound.None -> "None"
                    else -> "${index + 1}"
                }
                PickChip(label, picked == preset) { choose(preset) }
            }
            if (picked != null && picked !in presets) PickChip("Tuned", selected = true) { choose(picked) }
        }
        when (current) {
            is PixelSound.Steps -> StepKnobs(current.steps, profile.primitives) { choose(PixelSound.Steps(it)) }
            is PixelSound.Envelope -> EnvelopeKnobs(current, choose)
            is PixelSound.System -> Text("System effect ${current.effect.name.lowercase()}, nothing to tune")
            PixelSound.App, PixelSound.None -> Unit
        }
        if (current !is PixelSound.Steps && HapticPrimitive.CLICK in profile.primitives) {
            TextButton(onClick = { choose(PixelSound.Steps(listOf(HapticStep(HapticPrimitive.CLICK)))) }) { Text("Build my own") }
        }
        val play = { player.play(event, current) }
        when (event.control) {
            PixelControl.BUTTON -> Button(onClick = play) { Text("Play") }
            PixelControl.SCRUB -> Scrub(play)
            PixelControl.HOLD -> TryCharge("Hold here", player, play)
        }
    }
}

@Composable
private fun ColumnScope.StepKnobs(steps: List<HapticStep>, primitives: Set<HapticPrimitive>, onChange: (List<HapticStep>) -> Unit) {
    steps.forEachIndexed { index, step ->
        val change = { changed: HapticStep -> onChange(steps.toMutableList().also { it[index] = changed }) }
        if (steps.size > 1) Text("Step ${index + 1}", style = MaterialTheme.typography.titleSmall)
        Chips {
            HapticPrimitive.entries.filter { it in primitives }.forEach { primitive ->
                PickChip(primitive.name.lowercase(), step.primitive == primitive) { change(step.copy(primitive = primitive)) }
            }
        }
        Knob("Strength", step.scale, MIN_SCALE..1f, { "${it.hundredths()}" }) { change(step.copy(scale = it.hundredths())) }
        if (index > 0) {
            Knob("Pause before", step.delayMs.toFloat(), 0f..MAX_DELAY_MS, { "${it.roundToInt()} ms" }) {
                change(step.copy(delayMs = it.roundToInt()))
            }
        }
    }
    Chips {
        if (steps.size < MAX_STEPS) TextButton(onClick = { onChange(steps + steps.last().copy(delayMs = NEXT_DELAY_MS)) }) { Text("Add step") }
        if (steps.size > 1) TextButton(onClick = { onChange(steps.dropLast(1)) }) { Text("Remove step") }
    }
}

@Composable
private fun ColumnScope.EnvelopeKnobs(envelope: PixelSound.Envelope, onChange: (PixelSound) -> Unit) {
    Knob("Sharpness", envelope.sharpness, 0f..1f, { "${it.hundredths()}" }) { onChange(envelope.copy(sharpness = it.hundredths())) }
    Knob("Peak", envelope.peak, MIN_SCALE..1f, { "${it.hundredths()}" }) { onChange(envelope.copy(peak = it.hundredths())) }
    Knob("Length", envelope.ms.toFloat(), MIN_ENVELOPE_MS..MAX_ENVELOPE_MS, { "${it.roundToInt()} ms" }) {
        onChange(envelope.copy(ms = it.roundToInt()))
    }
}

/** Reports the value when the finger lifts, so a drag plays the result once. */
@Composable
private fun ColumnScope.Knob(title: String, value: Float, range: ClosedFloatingPointRange<Float>, label: (Float) -> String, onChange: (Float) -> Unit) {
    var dragged by remember(value) { mutableFloatStateOf(value) }
    Text("$title: ${label(dragged)}")
    Slider(dragged, { dragged = it }, valueRange = range, onValueChangeFinished = { onChange(dragged) })
}

@Composable
private fun ColumnScope.Scrub(onStep: () -> Unit) {
    var stop by remember { mutableIntStateOf(0) }
    Text("Drag to feel it repeat")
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
