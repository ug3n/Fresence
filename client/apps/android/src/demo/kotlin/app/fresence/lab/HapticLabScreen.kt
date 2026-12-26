package app.fresence.lab

import android.content.Context
import android.content.Intent
import android.os.VibratorManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fresence.FresenceApplication
import app.fresence.platform.haptic.HapticProfile
import app.fresence.platform.haptic.HapticRendering
import app.fresence.platform.haptic.VendorHaptics
import app.fresence.platform.haptic.code
import app.fresence.platform.haptic.readHapticProfile
import app.fresence.platform.settings.startFirst
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import app.fresence.uikit.Haptics
import app.fresence.uikit.OplusEffect
import app.fresence.uikit.rememberCopy

private const val MAX_STEPS = 3
private val PrimitiveStrengths = listOf("слабо" to SOFT, "средне" to MEDIUM, "сильно" to STRONG)
private val Gaps = listOf("слитно" to 0, "пауза 50 мс" to GAP, "пауза 100 мс" to 100)

@Composable
internal fun HapticLabScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val compose = LocalHapticFeedback.current
    val motor = remember { if (VendorHaptics(context).available) LabMotor.OPLUS else LabMotor.PIXEL }
    val profile = remember {
        readHapticProfile(context.getSystemService(VibratorManager::class.java).defaultVibrator, vendor = motor == LabMotor.OPLUS)
    }
    val answers = remember { LabAnswers(context, profile, motor) }
    val player = remember { LabPlayer(context, Haptics((context.applicationContext as FresenceApplication).haptics, compose)) }
    DisposableEffect(player) { onDispose(player::close) }
    val page = answers.page
    val last = LabPage.entries.size + 1
    val back = { if (page == 0) onBack() else answers.page = page - 1 }
    BackHandler(onBack = back)
    Scaffold(
        modifier.imePadding(),
        topBar = { FresenceTopBar(back) { Text("Вибрация: шаг ${page + 1} из ${last + 1}") } },
        bottomBar = {
            Row(
                Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (page > 0) OutlinedButton(onClick = back, Modifier.weight(1f)) { Text("Назад") }
                if (page < last) Button(onClick = { answers.page = page + 1 }, Modifier.weight(1f)) { Text("Дальше") }
            }
        },
    ) { padding ->
        key(page) {
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TouchVibrationWarning(context)
                when (page) {
                    0 -> Glossary(context, motor, profile, player)
                    last -> Summary(context, answers)
                    else -> MomentPage(LabPage.entries[page - 1], motor, answers, profile, player)
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun TouchVibrationWarning(context: Context) {
    val focused = LocalWindowInfo.current.isWindowFocused
    val off = remember(focused) { Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0 }
    if (!off) return
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("В телефоне выключена вибрация при касании, поэтому здесь ничего не завибрирует.")
            Button(onClick = { context.startFirst(Intent(Settings.ACTION_SOUND_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }) { Text("Открыть настройки") }
        }
    }
}

@Composable
private fun ColumnScope.Glossary(context: Context, motor: LabMotor, profile: HapticProfile, player: LabPlayer) {
    Text("Из чего выбирать", style = MaterialTheme.typography.headlineSmall)
    Text(
        when (motor) {
            LabMotor.PIXEL -> "Телефон умеет несколько базовых ощущений. Потрогай каждое, чтобы понимать названия дальше."
            LabMotor.OPLUS -> "В телефоне есть готовые эффекты от производителя. Потрогай несколько, чтобы представить, что бывает."
        } +
            " Здесь ничего выбирать не надо.\n\n" +
            "Дальше на каждом шаге один момент из приложения: сверху сам жест, ниже варианты вибрации для него. " +
            "Выбери вариант и повтори жест. Если разницы не чувствуешь или все равно - оставь первый, он с пометкой \"советую\".",
    )
    when (motor) {
        LabMotor.PIXEL -> Primitives(context, profile, player)
        LabMotor.OPLUS -> {
            var effect by remember { mutableStateOf(LabSound.Vendor(OplusEffect.TOUCH, Strength.MEDIUM)) }
            var touched by remember { mutableStateOf(false) }
            CatalogPicker(effect, touched) {
                effect = it
                touched = true
                player.play(it, Haptic.MENU_PICKED)
            }
        }
    }
}

@Composable
private fun ColumnScope.Primitives(context: Context, profile: HapticProfile, player: LabPlayer) {
    val vibrator = remember { context.getSystemService(VibratorManager::class.java).defaultVibrator }
    HapticPrimitive.entries.filter { it in profile.primitives }.forEach { primitive ->
        val ms = remember(primitive) { vibrator.getPrimitiveDurations(primitive.code).single() }
        Column {
            Text(primitive.title, style = MaterialTheme.typography.titleMedium)
            Text("${primitive.feel}, $ms мс")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimitiveStrengths.forEach { (title, scale) ->
                    OutlinedButton(onClick = { player.play(HapticRendering.Composed(listOf(HapticStep(primitive, scale)))) }) { Text(title) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CatalogPicker(current: LabSound.Vendor, selected: Boolean, onPick: (LabSound.Vendor) -> Unit) {
    Text("Сила")
    Chips { Strength.entries.forEach { PickChip(it.title, current.strength == it) { onPick(current.copy(strength = it)) } } }
    CatalogGroup.entries.forEach { group ->
        Text(group.title, style = MaterialTheme.typography.titleSmall)
        Chips {
            group.effects.forEach {
                PickChip(catalogTitle(it.id), selected && current.id == it.id) { onPick(current.copy(id = it.id)) }
            }
        }
    }
}

@Composable
private fun ColumnScope.MomentPage(page: LabPage, motor: LabMotor, answers: LabAnswers, profile: HapticProfile, player: LabPlayer) {
    val play = { event: LabEvent -> player.play(answers.picked(event) ?: event.variants(motor).first().sound, event.now) }
    Text(page.title, style = MaterialTheme.typography.headlineSmall)
    Text(page.moment)
    LabTryOut(page.control, play, player::stop)
    page.events.forEach { event ->
        EventChoice(event, motor, answers.picked(event), profile) { sound ->
            answers.pick(event, sound)
            player.play(sound, event.now)
        }
    }
    OutlinedTextField(
        answers.note(page),
        { answers.write(page, it) },
        Modifier.fillMaxWidth(),
        label = { Text("Что не так, своими словами (не обязательно)") },
    )
}

private fun LabSound.playsOn(profile: HapticProfile): Boolean = when (this) {
    is LabSound.Steps -> profile.supports(steps)
    is LabSound.Envelope -> profile.envelopes != null
    LabSound.App, LabSound.None, is LabSound.System, is LabSound.Vendor -> true
}

@Composable
private fun ColumnScope.EventChoice(event: LabEvent, motor: LabMotor, picked: LabSound?, profile: HapticProfile, onPick: (LabSound) -> Unit) {
    val variants = event.variants(motor).filter { it.sound.playsOn(profile) }
    var editing by remember {
        mutableStateOf((picked is LabSound.Steps || picked is LabSound.Vendor) && variants.none { it.sound == picked })
    }
    val choose = { sound: LabSound ->
        editing = false
        onPick(sound)
    }
    val isChosen = { sound: LabSound -> !editing && picked == sound }
    Column {
        Text(event.title, style = MaterialTheme.typography.titleMedium)
        Text(event.wanted, color = MaterialTheme.colorScheme.onSurfaceVariant)
        variants.forEachIndexed { index, variant ->
            val title = if (index == 0) "${variant.title} - советую" else variant.title
            Choice(title, variant.hint, isChosen(variant.sound)) { choose(variant.sound) }
        }
        Choice("Как сейчас в приложении", "чтобы сравнить", isChosen(LabSound.App)) { choose(LabSound.App) }
        Choice("Без вибрации", "здесь она не нужна", isChosen(LabSound.None)) { choose(LabSound.None) }
        val start = picked ?: variants.first().sound
        when (motor) {
            LabMotor.PIXEL -> {
                Choice("Собрать самому", "из базовых ощущений с первого шага", editing) {
                    editing = true
                    val steps = (start as? LabSound.Steps)?.steps?.take(MAX_STEPS)
                    onPick(LabSound.Steps(steps ?: listOf(HapticStep(HapticPrimitive.CLICK, MEDIUM))))
                }
                val own = picked as? LabSound.Steps
                if (editing && own != null) Editor(own.steps, profile.primitives) { onPick(LabSound.Steps(it)) }
            }
            LabMotor.OPLUS -> {
                Choice("Другой эффект", "любой из всех с первого шага", editing) {
                    editing = true
                    onPick(start as? LabSound.Vendor ?: LabSound.Vendor(OplusEffect.TOUCH, Strength.MEDIUM))
                }
                val own = picked as? LabSound.Vendor
                if (editing && own != null) CatalogPicker(own, selected = true, onPick)
            }
        }
    }
}

@Composable
private fun Choice(title: String, hint: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected, onClick = null)
        Column {
            Text(title)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ColumnScope.Editor(steps: List<HapticStep>, primitives: Set<HapticPrimitive>, onChange: (List<HapticStep>) -> Unit) {
    steps.forEachIndexed { index, step ->
        val change = { changed: HapticStep -> onChange(steps.toMutableList().also { it[index] = changed }) }
        Text("Удар ${index + 1}: ${step.primitive.title.lowercase()}, ${step.primitive.feel}", style = MaterialTheme.typography.titleSmall)
        Chips {
            HapticPrimitive.entries.filter { it in primitives }.forEach {
                PickChip(it.title, step.primitive == it) { change(step.copy(primitive = it)) }
            }
        }
        Text("Сила")
        Chips { PrimitiveStrengths.forEach { (title, scale) -> PickChip(title, step.scale == scale) { change(step.copy(scale = scale)) } } }
        if (index > 0) {
            Text("Перед ним")
            Chips { Gaps.forEach { (title, ms) -> PickChip(title, step.delayMs == ms) { change(step.copy(delayMs = ms)) } } }
        }
    }
    Chips {
        if (steps.size < MAX_STEPS) TextButton(onClick = { onChange(steps + steps.last().copy(delayMs = GAP)) }) { Text("Добавить удар") }
        if (steps.size > 1) TextButton(onClick = { onChange(steps.dropLast(1)) }) { Text("Убрать последний") }
    }
}

@Composable
private fun ColumnScope.Summary(context: Context, answers: LabAnswers) {
    val copy = rememberCopy()
    Text("Готово", style = MaterialTheme.typography.headlineSmall)
    Text("Проверь выбор и отправь отчет. Нажми на строку, чтобы вернуться к шагу.")
    LabPage.entries.forEachIndexed { index, page ->
        page.events.forEach { event ->
            TextButton(onClick = { answers.page = index + 1 }) { Text("${page.title}, ${event.title.lowercase()}: ${answers.describe(event)}") }
        }
    }
    Button(
        onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, answers.report())
            context.startActivity(Intent.createChooser(send, null))
        },
        Modifier.fillMaxWidth(),
    ) { Text("Отправить отчет") }
    OutlinedButton(onClick = { copy(answers.report(), false) }, Modifier.fillMaxWidth()) { Text("Скопировать") }
}
