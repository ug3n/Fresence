package app.fresence.lab

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.fresence.FresenceApplication
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.rememberCopy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NONE_FITS = "none"
private const val CHARGE_DELAY_MS = 180L
private const val CHARGE_MS = 320L

@Composable
internal fun HapticLabScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val compose = LocalHapticFeedback.current
    val answers = remember { LabAnswers(context) }
    val player = remember { LabPlayer(context, Haptics((context.applicationContext as FresenceApplication).haptics, compose)) }
    val copy = rememberCopy()
    DisposableEffect(player) { onDispose(player::close) }
    BackHandler(onBack = onBack)
    Scaffold(
        modifier.imePadding(),
        topBar = { FresenceTopBar(onBack) { Text("Vibration, round 2") } },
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
            LabEvent.entries.forEach { event -> LabRow(event, answers.picked(event), player) { answers.pick(event, it) } }
            Catalog(player, answers::pick)
            OutlinedTextField(answers.note, answers::write, Modifier.fillMaxWidth(), label = { Text("Note") })
        }
    }
}

@Composable
private fun LabRow(event: LabEvent, picked: LabPick?, player: LabPlayer, onPick: (LabPick) -> Unit) {
    val current = picked ?: LabPick(event.variants.first().name, Strength.MEDIUM)
    val sound = event.sound(current.variant)
    val names = event.variants.map { it.name }
    val borrowed = current.variant.takeIf { it !in names && it != NONE_FITS }
    val choose = { pick: LabPick ->
        onPick(pick)
        if (event.control == LabControl.BUTTON) event.sound(pick.variant)?.let { player.play(it, pick.strength) }
    }
    LabBlock(event.title) {
        Chips {
            names.forEachIndexed { index, name ->
                PickChip(if (index == 0) "1 now" else "${index + 1}", picked?.variant == name) { choose(current.copy(variant = name)) }
            }
            borrowed?.let { PickChip("Catalog ${it.substringAfter('_')}", selected = true) { choose(current) } }
            PickChip("None", picked?.variant == NONE_FITS) { onPick(current.copy(variant = NONE_FITS)) }
        }
        StrengthChips(current.strength, enabled = sound is LabSound.Oplus) { choose(current.copy(strength = it)) }
        val play = { sound?.let { player.play(it, current.strength) } }
        when (event.control) {
            LabControl.BUTTON -> Button(onClick = { play() }) { Text(event.action) }
            LabControl.HOLD -> TryCharge(event.action, player) { play() }
        }
    }
}

@Composable
private fun Catalog(player: LabPlayer, onUse: (LabEvent, LabPick) -> Unit) {
    var strength by remember { mutableStateOf(Strength.MEDIUM) }
    var chosen by remember { mutableStateOf<CatalogEffect?>(null) }
    val play = { effect: CatalogEffect -> player.play(LabSound.Oplus(effect.id), strength) }
    LabBlock("OnePlus catalog") { Text("Tap an effect to feel it, then set its strength and where to use it") }
    CatalogGroup.entries.forEach { group ->
        LabBlock(group.title) {
            Chips {
                group.effects.forEach { effect ->
                    PickChip("${effect.id} ${effect.title}", chosen == effect) {
                        chosen = effect
                        play(effect)
                    }
                }
            }
            chosen?.takeIf { it in group.effects }?.let { effect ->
                StrengthChips(strength, enabled = true) {
                    strength = it
                    play(effect)
                }
                UseFor(effect, strength) { onUse(it, LabPick(oplusName(effect.id), strength)) }
            }
        }
    }
}

@Composable
private fun UseFor(effect: CatalogEffect, strength: Strength, onUse: (LabEvent) -> Unit) {
    var used by remember(effect, strength) { mutableStateOf(emptySet<LabEvent>()) }
    LabBlock("Use ${effect.id} ${strength.title.lowercase()} for") {
        Chips {
            LabEvent.entries.forEach { event ->
                PickChip(event.title, event in used) {
                    used = used + event
                    onUse(event)
                }
            }
        }
    }
}

@Composable
internal fun LabBlock(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
internal fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun PickChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    FilterChip(selected = selected, enabled = enabled, onClick = onClick, label = { Text(label) })
}

@Composable
private fun StrengthChips(picked: Strength, enabled: Boolean, onPick: (Strength) -> Unit) {
    Chips {
        Strength.entries.forEach { PickChip(it.title, enabled && picked == it, enabled) { onPick(it) } }
    }
}

@Composable
internal fun TryCharge(label: String, player: LabPlayer, onCharge: () -> Unit) {
    val charge by rememberUpdatedState(onCharge)
    val scope = rememberCoroutineScope()
    Surface(
        Modifier.fillMaxWidth().height(72.dp).pointerInput(player) {
            awaitEachGesture {
                awaitFirstDown()
                val held = scope.launch {
                    delay(CHARGE_DELAY_MS)
                    charge()
                    delay(CHARGE_MS)
                    player.stop()
                    player.play(LabSound.App(Haptic.HOLD_DONE), Strength.MEDIUM)
                }
                waitForUpOrCancellation()
                if (held.isActive) {
                    held.cancel()
                    player.stop()
                }
            }
        },
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.large,
    ) {
        Box(contentAlignment = Alignment.Center) { Text(label) }
    }
}
