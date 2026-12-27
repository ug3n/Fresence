
package app.fresence.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ClientError
import app.fresence.protocol.HIDE_PACKS
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.PageLoading
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SwitchItem
import app.fresence.ui.groupPosition
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.platform.AppCategory
import app.fresence.ui.platform.BackgroundSharing
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.Platform
import app.fresence.ui.reasonOr
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.friends_see_music
import app.fresence.ui.resources.friends_see_nothing
import app.fresence.ui.resources.friends_see_title
import app.fresence.ui.resources.hide_add
import app.fresence.ui.resources.hide_add_placeholder
import app.fresence.ui.resources.hide_apps
import app.fresence.ui.resources.hide_apps_clear_all
import app.fresence.ui.resources.hide_apps_pick
import app.fresence.ui.resources.hide_apps_search
import app.fresence.ui.resources.hide_apps_select_all
import app.fresence.ui.resources.hide_apps_summary
import app.fresence.ui.resources.hide_category_all
import app.fresence.ui.resources.hide_category_audio
import app.fresence.ui.resources.hide_category_games
import app.fresence.ui.resources.hide_category_image
import app.fresence.ui.resources.hide_category_maps
import app.fresence.ui.resources.hide_category_news
import app.fresence.ui.resources.hide_category_other
import app.fresence.ui.resources.hide_category_productivity
import app.fresence.ui.resources.hide_category_social
import app.fresence.ui.resources.hide_category_video
import app.fresence.ui.resources.hide_how_title
import app.fresence.ui.resources.hide_pack_dating
import app.fresence.ui.resources.hide_pack_dating_about
import app.fresence.ui.resources.hide_pack_rules_hint
import app.fresence.ui.resources.hide_pack_rules_hint_desktop
import app.fresence.ui.resources.hide_pack_social
import app.fresence.ui.resources.hide_pack_social_about
import app.fresence.ui.resources.hide_pack_summary
import app.fresence.ui.resources.hide_pack_sussy
import app.fresence.ui.resources.hide_pack_sussy_about
import app.fresence.ui.resources.hide_packs
import app.fresence.ui.resources.hide_remove
import app.fresence.ui.resources.hide_rules
import app.fresence.ui.resources.hide_title
import app.fresence.ui.resources.hide_window_title
import app.fresence.ui.resources.settings_background_sharing
import app.fresence.ui.resources.settings_background_sharing_hint
import app.fresence.ui.resources.settings_detect_dnd
import app.fresence.ui.resources.settings_detect_dnd_hint
import app.fresence.ui.resources.settings_failed_added
import app.fresence.ui.resources.settings_failed_changed
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FilterChip
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.IconButton
import app.fresence.uikit.InputChip
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SectionTitle
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.steadyKeyboard
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal val ChipCorner = 8.dp
internal const val CHIP_ALPHA = 0.12f
internal const val HIDE_SELECT_ALL_TAG = "hide_select_all"
private const val SWITCHED_OFF_ALPHA = 0.7f
private const val ROW_ICONS = 2
private const val ROW_NAMES = 2
private val RowIconsBox = 40.dp
private val RowIcon = 28.dp
private val RowIconStep = 12.dp

class HidePackLabel(val icon: String, val name: StringResource, val about: StringResource)

val HidePackLabels: Map<String, HidePackLabel> = mapOf(
    "sussy" to HidePackLabel("local_fire_department", Res.string.hide_pack_sussy, Res.string.hide_pack_sussy_about),
    "dating" to HidePackLabel("favorite", Res.string.hide_pack_dating, Res.string.hide_pack_dating_about),
    "social" to HidePackLabel("groups", Res.string.hide_pack_social, Res.string.hide_pack_social_about),
)

private val CategoryLabels: Map<AppCategory, StringResource> = mapOf(
    AppCategory.SOCIAL to Res.string.hide_category_social,
    AppCategory.GAMES to Res.string.hide_category_games,
    AppCategory.VIDEO to Res.string.hide_category_video,
    AppCategory.AUDIO to Res.string.hide_category_audio,
    AppCategory.IMAGE to Res.string.hide_category_image,
    AppCategory.NEWS to Res.string.hide_category_news,
    AppCategory.MAPS to Res.string.hide_category_maps,
    AppCategory.PRODUCTIVITY to Res.string.hide_category_productivity,
    AppCategory.OTHER to Res.string.hide_category_other,
)

private sealed interface HideSheet {
    data object Apps : HideSheet
    data class Pack(val id: String) : HideSheet
}

@Stable
class HideEvents(
    val addRule: (String) -> Unit = {},
    val removeRule: (String) -> Unit = {},
    val setPack: (String, Boolean) -> Unit = { _, _ -> },
    val setPackRule: (String, Boolean) -> Unit = { _, _ -> },
    val setApps: (List<String>, Boolean) -> Unit = { _, _ -> },
    val setDetectDnd: (Boolean) -> Unit = {},
    val setPlayers: (List<String>, Boolean) -> Unit = { _, _ -> },
    val setShownApps: (List<String>, Boolean) -> Unit = { _, _ -> },
    val leave: () -> Unit = {},
)

private fun HideState.events() = HideEvents(::addRule, ::removeRule, ::setPack, ::setPackRule, ::setApps, ::setDetectDnd, ::setPlayers, ::setShownApps, ::leave)

@Composable
fun HidePage(state: HideState, platform: Platform, onBack: () -> Unit) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    HideContent(ui, remember(state) { state.events() }, platform, onBack)
}

@Composable
fun HideContent(ui: HideUiState, events: HideEvents, platform: Platform, onBack: () -> Unit) {
    val view = ui.view
    HideBody(view.rules, view.packs, view.packOff, view.apps, ui, platform, events, onBack) { DetectDnd(ui, events, platform) }
    LeaveEffect(events.leave)
}

@Composable
private fun DetectDnd(ui: HideUiState, events: HideEvents, platform: Platform) {
    val background = platform.backgroundSharing
    val count = listOf(platform.detectsDnd, background != null).count { it }
    if (count == 0) return
    SettingsGroup {
        var index = 0
        if (platform.detectsDnd) {
            SwitchItem(
                groupPosition(index++, count),
                "bedtime",
                IconTone.TERTIARY,
                stringResource(Res.string.settings_detect_dnd),
                ui.failure(HideRow.DND)?.let { roomErrorText(it) } ?: stringResource(Res.string.settings_detect_dnd_hint),
                ui.view.detectDnd,
                onCheckedChange = events.setDetectDnd,
                failed = ui.failure(HideRow.DND) != null,
                retry = ui.retry(HideRow.DND),
            )
        }
        if (background != null) BackgroundSharingItem(groupPosition(index, count), background)
    }
}

@Composable
private fun BackgroundSharingItem(position: GroupPosition, setting: BackgroundSharing) {
    val enabled by setting.enabled.collectAsStateWithLifecycle()
    SwitchItem(
        position,
        "cloud_sync",
        IconTone.NEUTRAL,
        stringResource(Res.string.settings_background_sharing),
        stringResource(Res.string.settings_background_sharing_hint),
        enabled,
        onCheckedChange = setting::set,
    )
}

private enum class ShareSheet { MUSIC, APPS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsSeePage(state: HideState, platform: Platform, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    FriendsSeeContent(ui, remember(state) { state.events() }, platform, onBack, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
fun FriendsSeeContent(ui: HideUiState, events: HideEvents, platform: Platform, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val view = ui.view
    val loaded by produceState<List<InstalledApp>?>(null) { value = platform.installedApps?.list().orEmpty() }
    val installed = loaded.orEmpty()
    val players = installed.filter(view::sharesPlayer)
    val apps = installed.filter { it.id in view.shownApps }
    var open by remember { mutableStateOf<ShareSheet?>(null) }
    PageLoading(loaded == null)
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.friends_see_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding).consumeWindowInsets(padding), gap = 24.dp) {
            SettingsGroup {
                SharedAppsRow(
                    GroupPosition.FIRST,
                    "music_note",
                    stringResource(
                        Res.string.friends_see_music,
                    ),
                    players,
                    ui.failure(HideRow.MUSIC),
                    ui.retry(HideRow.MUSIC),
                    onClick = {
                        open =
                            ShareSheet.MUSIC
                    },
                )
                SharedAppsRow(
                    GroupPosition.LAST,
                    "apps",
                    stringResource(
                        Res.string.hide_apps,
                    ),
                    apps,
                    ui.failure(HideRow.APPS),
                    ui.retry(HideRow.APPS),
                    onClick = {
                        open =
                            ShareSheet.APPS
                    },
                )
            }
            DetectDnd(ui, events, platform)
        }
    }
    val close = { open = null }
    when (open) {
        null -> {}
        ShareSheet.MUSIC -> AppPicker(installed, players.mapTo(HashSet()) { it.id }, ui.failure(HideRow.MUSIC), close, events.setPlayers)
        ShareSheet.APPS -> AppPicker(pickable(installed, view.shownApps), view.shownApps.toSet(), ui.failure(HideRow.APPS), close, events.setShownApps)
    }
    LeaveEffect(events.leave)
}

@Composable
fun ShownAppsSheet(state: HideState, platform: Platform, onClose: () -> Unit) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ShownAppsContent(ui, remember(state) { state.events() }, platform, onClose)
}

@Composable
fun ShownAppsContent(ui: HideUiState, events: HideEvents, platform: Platform, onClose: () -> Unit) {
    val installed by produceState<List<InstalledApp>?>(null) { value = platform.installedApps?.list().orEmpty() }
    val shown = ui.view.shownApps
    installed?.let { AppPicker(pickable(it, shown), shown.toSet(), ui.failure(HideRow.APPS), onClose, events.setShownApps) }
    LeaveEffect(events.leave)
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun SharedAppsRow(
    position: GroupPosition,
    icon: String,
    title: String,
    apps: List<InstalledApp>,
    failure: ClientError?,
    retry: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val icons = apps.mapNotNull { it.icon }.take(ROW_ICONS)
    val more = apps.size - ROW_NAMES
    val names = apps.take(ROW_NAMES).joinToString { it.label } + if (more > 0) " +$more" else ""
    val summary = failure?.let { roomErrorText(it) } ?: names.ifEmpty { stringResource(Res.string.friends_see_nothing) }
    val failed = failure != null
    if (icons.isEmpty()) {
        SettingsItem(position, icon, IconTone.NEUTRAL, title, summary, onClick = onClick, navigates = true, failed = failed, retry = retry)
    } else {
        val leading = @Composable {
            Box(Modifier.size(RowIconsBox)) {
                icons.forEachIndexed { i, it -> AppIcon(it, RowIcon, Modifier.align(Alignment.CenterStart).offset(x = RowIconStep * i)) }
            }
        }
        SettingsItem(position, leading, title, summary, onClick = onClick, failed = failed, retry = retry) {
            Symbol("chevron_right", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
private fun HideBody(
    rules: List<String>,
    packs: List<String>,
    packOff: Set<String>,
    chosen: List<String>,
    ui: HideUiState,
    platform: Platform,
    edits: HideEvents,
    onBack: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val loaded by produceState<List<InstalledApp>?>(null) { value = platform.installedApps?.list().orEmpty() }
    val installed = loaded.orEmpty()
    var open by remember { mutableStateOf<HideSheet?>(null) }
    val focus = LocalFocusManager.current
    fun show(sheet: HideSheet) {
        focus.clearFocus()
        open = sheet
    }
    Scaffold(
        topBar = {
            FresenceTopBar(onBack) { Text(stringResource(Res.string.hide_title)) }
        },
    ) { padding ->
        SettingsColumn(Modifier.padding(padding).consumeWindowInsets(padding).windowInsetsPadding(steadyKeyboard()), gap = 24.dp) {
            Text(
                stringResource(Res.string.hide_window_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Packs(packs, ui, onOpen = { show(HideSheet.Pack(it)) }, onToggle = edits.setPack)
            val reveal = rememberDisclosure()
            AnimatedVisibility(chosen.isNotEmpty() || loaded?.isEmpty() != true, enter = reveal.enter, exit = reveal.exit) {
                HiddenApps(chosen, ui.failure(HideRow.HIDDEN_APPS), ui.retry(HideRow.HIDDEN_APPS)) { show(HideSheet.Apps) }
            }
            Words(
                rules,
                onAdd = edits.addRule,
                onRemove = edits.removeRule,
                failure =
                ui.failure(HideRow.WORDS).reasonOr(null, Res.string.settings_failed_added)
                    ?: ui.failure(HideRow.WORD_REMOVE).reasonOr(null, Res.string.settings_failed_changed),
            )
            extra()
        }
    }
    val close = { open = null }
    when (val shown = open) {
        null -> {}
        HideSheet.Apps -> AppPicker(pickable(installed, chosen), chosen.toSet(), ui.failure(HideRow.HIDDEN_APPS), close, edits.setApps)
        is HideSheet.Pack -> HidePackLabels[shown.id]?.let {
            PackRules(it, HIDE_PACKS[shown.id].orEmpty(), packOff, ui.failure(HideRow.PACK, shown.id), platform.hasHover, close, edits.setPackRule)
        }
    }
}

private fun pickable(installed: List<InstalledApp>, chosen: List<String>): List<InstalledApp> {
    val known = installed.mapTo(HashSet()) { it.id }
    return installed + chosen.filterNot { it in known }.map { InstalledApp(it, it, icon = null) }
}

@Composable
private fun Packs(on: List<String>, ui: HideUiState, onOpen: (String) -> Unit, onToggle: (String, Boolean) -> Unit) =
    SettingsGroup(stringResource(Res.string.hide_packs)) {
        HidePackLabels.entries.forEachIndexed { i, (id, label) ->
            val enabled = id in on
            val rules = HIDE_PACKS[id].orEmpty()
            val failure = ui.failure(HideRow.PACK, id)
            SwitchItem(
                groupPosition(i, HidePackLabels.size),
                label.icon,
                if (enabled) IconTone.TERTIARY else IconTone.NEUTRAL,
                stringResource(label.name),
                failure.reasonOr(
                    pluralStringResource(Res.plurals.hide_pack_summary, rules.size, stringResource(label.about), rules.size),
                    Res.string.settings_failed_changed,
                ),
                enabled,
                onCheckedChange = { onToggle(id, it) },
                onClick = { onOpen(id) },
                failed = failure != null,
                retry = ui.retry(HideRow.PACK, id),
            )
        }
    }

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun PackRules(
    label: HidePackLabel,
    rules: List<String>,
    off: Set<String>,
    failure: ClientError?,
    desktop: Boolean,
    onDismiss: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
) = FresenceSheet(onDismiss) {
    val colors = MaterialTheme.colorScheme
    Text(stringResource(label.name), style = MaterialTheme.typography.titleLarge)
    Text(
        failure?.let {
            roomErrorText(it)
        } ?: stringResource(if (desktop) Res.string.hide_pack_rules_hint_desktop else Res.string.hide_pack_rules_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = if (failure !=
            null
        ) {
            colors.error
        } else {
            colors.onSurfaceVariant
        },
        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
    )
    FlowRow(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rules.forEach { rule ->
            val hidden = rule !in off
            PressSurface(
                onClick = { onToggle(rule, !hidden) },
                shape = RoundedCornerShape(ChipCorner),
                color = if (hidden) colors.onSurface.copy(alpha = CHIP_ALPHA) else Color.Transparent,
                border = if (hidden) null else BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Text(
                    rule,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (hidden) colors.onSurface else colors.onSurfaceVariant.copy(alpha = SWITCHED_OFF_ALPHA),
                    textDecoration = if (hidden) null else TextDecoration.LineThrough,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
internal fun HiddenApps(chosen: List<String>, failure: ClientError? = null, retry: (() -> Unit)? = null, onPick: () -> Unit) = SettingsGroup {
    val summary = if (chosen.isEmpty()) {
        stringResource(Res.string.hide_apps_pick)
    } else {
        pluralStringResource(Res.plurals.hide_apps_summary, chosen.size, chosen.size)
    }
    SettingsItem(
        GroupPosition.SINGLE,
        "apps",
        IconTone.NEUTRAL,
        stringResource(Res.string.hide_apps),
        failure?.let { roomErrorText(it) } ?: summary,
        onClick = onPick,
        navigates = true,
        failed = failure != null,
        retry = retry,
    )
}

@Composable
private fun AppIcon(icon: ImageBitmap?, size: Dp, modifier: Modifier = Modifier) {
    if (icon != null) Image(icon, contentDescription = null, modifier = modifier.size(size)) else Symbol("apps", modifier, size = size)
}

@Composable
internal fun Words(rules: List<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit, failure: String? = null) {
    var helped by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(Res.string.hide_rules), Modifier.weight(1f).padding(horizontal = 12.dp))
                val how = stringResource(Res.string.hide_how_title)
                Tooltip(how) {
                    IconButton(onClick = { helped = !helped }, shapes = IconButtonDefaults.shapes()) {
                        Symbol("help", size = 20.dp, tint = colors.onSurfaceVariant, contentDescription = how)
                    }
                }
            }
            Disclosed(Unit.takeIf { helped }) { HowWordsWork(Modifier.padding(horizontal = 16.dp)) }
        }
        AddRule(failure, onAdd)
        Disclosed(rules.takeIf { it.isNotEmpty() }) { shown ->
            FlowRow(Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { rule ->
                    InputChip(
                        selected = false,
                        onClick = { onRemove(rule) },
                        label = { Text(rule, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Symbol("close", size = 18.dp, contentDescription = stringResource(Res.string.hide_remove)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AddRule(failure: String?, onAdd: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (input.isNotBlank()) {
            onAdd(input)
            input = ""
        }
    }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text(stringResource(Res.string.hide_add_placeholder)) },
        trailingIcon = {
            val add = stringResource(Res.string.hide_add)
            AnimatedVisibility(
                input.isNotBlank(),
                enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                label = "hide_add_rule",
            ) {
                Tooltip(add) {
                    IconButton(onClick = submit, shapes = IconButtonDefaults.shapes()) { Symbol("add", contentDescription = add) }
                }
            }
        },
        isError = failure != null,
        supportingText = failure?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        shape = FieldShape,
        modifier = Modifier.fillMaxWidth(),
    )
}

internal fun List<InstalledApp>.checkedFirst(checked: Set<String>): List<InstalledApp> =
    sortedWith(compareByDescending<InstalledApp> { it.id in checked }.thenBy { it.label.lowercase() })

@Composable
internal fun AppPicker(apps: List<InstalledApp>, hidden: Set<String>, failure: ClientError?, onDismiss: () -> Unit, onSet: (List<String>, Boolean) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<AppCategory?>(null) }
    val needle = query.trim()
    val checkedAtQuery = remember(needle, category) { hidden }
    val categories = AppCategory.entries.filter { c -> apps.any { it.category == c } }
    val shown = apps.filter { app ->
        (category == null || app.category == category) && (app.label.contains(needle, ignoreCase = true) || app.id.contains(needle, ignoreCase = true))
    }.checkedFirst(checkedAtQuery)
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val reveal = rememberDisclosure()
    FresenceSheet(onDismiss, padding = PaddingValues(horizontal = 16.dp), spacing = 8.dp, withKeyboard = true) {
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.id }) { app ->
                val on = app.id in hidden
                val place = Modifier.animateItem(fadeInSpec = effects, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = fastEffects)
                PickRow(app, on, { onSet(listOf(app.id), !on) }, place)
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                failure?.let { roomErrorText(it) } ?: pluralStringResource(Res.plurals.hide_apps_summary, shown.size, shown.size),
                style = MaterialTheme.typography.bodyMedium,
                color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            val allHidden = lastWhile(shown.all { it.id in hidden }, shown.isNotEmpty())
            AnimatedVisibility(shown.isNotEmpty(), enter = fadeIn(effects), exit = fadeOut(fastEffects)) {
                TextButton(
                    onClick = { onSet(shown.map { it.id }, !allHidden) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.testTag(HIDE_SELECT_ALL_TAG),
                ) {
                    Text(stringResource(if (allHidden) Res.string.hide_apps_clear_all else Res.string.hide_apps_select_all))
                }
            }
        }
        AnimatedVisibility(categories.size > 1, enter = reveal.enter, exit = reveal.exit) {
            val scroll = rememberScrollState()
            Row(Modifier.horizontalScrollWithWheel(scroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = category == null, onClick = { category = null }, label = { Text(stringResource(Res.string.hide_category_all)) })
                categories.forEach { c ->
                    FilterChip(selected = category == c, onClick = { category = c }, label = { Text(stringResource(CategoryLabels.getValue(c))) })
                }
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(Res.string.hide_apps_search)) },
            leadingIcon = { Symbol("search") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = leaveOnDone(),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PickRow(app: InstalledApp, hidden: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onToggle).heightIn(min = 56.dp).padding(start = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.icon, 36.dp)
        Text(app.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Checkbox(hidden, onCheckedChange = { onToggle() })
    }
}
