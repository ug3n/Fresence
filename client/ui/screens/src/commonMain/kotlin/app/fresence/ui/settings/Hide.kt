
package app.fresence.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.elementName
import app.fresence.card.tile.elementSymbol
import app.fresence.model.ClientError
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.PageLoading
import app.fresence.ui.RetryAction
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
import app.fresence.ui.resources.friends_see_add_app
import app.fresence.ui.resources.friends_see_add_music
import app.fresence.ui.resources.friends_see_always
import app.fresence.ui.resources.friends_see_music
import app.fresence.ui.resources.friends_see_not_on_card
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
import app.fresence.ui.resources.hide_remove
import app.fresence.ui.resources.hide_rules
import app.fresence.ui.resources.hide_window_title
import app.fresence.ui.resources.settings_background_sharing
import app.fresence.ui.resources.settings_background_sharing_hint
import app.fresence.ui.resources.settings_detect_dnd
import app.fresence.ui.resources.settings_detect_dnd_hint
import app.fresence.ui.resources.settings_failed_added
import app.fresence.ui.resources.settings_failed_changed
import app.fresence.ui.resources.status_online
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.FilterChip
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.IconButton
import app.fresence.uikit.InputChip
import app.fresence.uikit.SectionTitle
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.failedTint
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.steadyKeyboard
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Element
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal val ChipCorner = 8.dp
internal const val CHIP_ALPHA = 0.12f
internal const val HIDE_SELECT_ALL_TAG = "hide_select_all"
private val ZoneCorner = 32.dp
private val SourceWidth = 72.dp
private val SourceSize = 64.dp
private val SourceIcon = 56.dp
private val SourceSymbol = 28.dp
private val SourceCorner = 16.dp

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

@Stable
class HideEvents(
    val addRule: (String) -> Unit = {},
    val removeRule: (String) -> Unit = {},
    val setApps: (List<String>, Boolean) -> Unit = { _, _ -> },
    val setDetectDnd: (Boolean) -> Unit = {},
    val setPlayers: (List<String>, Boolean) -> Unit = { _, _ -> },
    val setShownApps: (List<String>, Boolean) -> Unit = { _, _ -> },
    val leave: () -> Unit = {},
)

private fun HideState.events() = HideEvents(::addRule, ::removeRule, ::setApps, ::setDetectDnd, ::setPlayers, ::setShownApps, ::leave)

@Composable
fun HidePage(state: HideState, platform: Platform, onBack: (() -> Unit)?) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    HideContent(ui, remember(state) { state.events() }, platform, onBack)
}

@Composable
fun HideContent(ui: HideUiState, events: HideEvents, platform: Platform, onBack: (() -> Unit)?) {
    val view = ui.view
    HideBody(view.rules, view.apps, ui, platform, events, onBack) { DetectDnd(ui, events, platform) }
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
                IconTone.PRIMARY,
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
        "sync",
        IconTone.PRIMARY,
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
        SettingsColumn(Modifier.padding(padding).consumeWindowInsets(padding)) {
            PickedZone(
                stringResource(Res.string.friends_see_music),
                "music_note",
                stringResource(Res.string.friends_see_add_music),
                players,
                loaded != null,
                view.musicOnCard,
                ui.failure(HideRow.MUSIC),
                ui.retry(HideRow.MUSIC),
            ) { open = ShareSheet.MUSIC }
            PickedZone(
                stringResource(Res.string.hide_apps),
                "apps",
                stringResource(Res.string.friends_see_add_app),
                apps,
                loaded != null,
                view.appOnCard,
                ui.failure(HideRow.APPS),
                ui.retry(HideRow.APPS),
            ) { open = ShareSheet.APPS }
            AlwaysZone(view.readings)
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

private data class ZoneNote(val text: String, val failed: Boolean = false, val retry: (() -> Unit)? = null)

@Composable
private fun PickedZone(
    title: String,
    icon: String,
    add: String,
    apps: List<InstalledApp>,
    loaded: Boolean,
    onCard: Boolean,
    failure: ClientError?,
    retry: (() -> Unit)?,
    onPick: () -> Unit,
) {
    val note = when {
        failure != null -> ZoneNote(roomErrorText(failure), failed = true, retry)
        !onCard -> ZoneNote(stringResource(Res.string.friends_see_not_on_card))
        loaded && apps.isEmpty() -> ZoneNote(stringResource(Res.string.friends_see_nothing))
        else -> null
    }
    Zone(title, note) {
        apps.forEach { app ->
            key(app.id) {
                Source(app.label, onPick) { app.icon?.let { AppIcon(it, SourceIcon) } ?: SourceDisc(icon) }
            }
        }
        AddSource(add, onPick)
    }
}

@Composable
private fun AlwaysZone(readings: List<Element>) = Zone(stringResource(Res.string.friends_see_always), note = null) {
    readings.forEach { element ->
        key(element.id) {
            Source(elementName(element)) { SourceDisc(elementSymbol(element)) }
        }
    }
    Source(stringResource(Res.string.status_online)) { SourceDisc("circle") }
}

@Composable
private fun Zone(title: String, note: ZoneNote?, sources: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val fill = scheme.surfaceContainer
    val color = if (note?.failed == true) scheme.failedTint(fill) else fill
    Surface(shape = RoundedCornerShape(ZoneCorner), color = color, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Disclosed(note) { NoteLine(it) }
            }
            FlowRow(
                Modifier.fillMaxWidth().animateContentSize(Motion.panel(IntSize.VisibilityThreshold)),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { sources() }
        }
    }
}

@Composable
private fun NoteLine(note: ZoneNote) = Row(verticalAlignment = Alignment.CenterVertically) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (note.failed) scheme.onSurface else scheme.onSurfaceVariant
    Text(note.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = ink)
    note.retry?.let { RetryAction(it) }
}

@Composable
private fun Source(label: String, onClick: (() -> Unit)? = null, icon: @Composable () -> Unit) {
    val tap = if (onClick == null) Modifier else Modifier.clip(RoundedCornerShape(SourceCorner)).clickable(onClick = onClick)
    Column(
        tap.width(SourceWidth).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(SourceSize), contentAlignment = Alignment.Center) { icon() }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SourceDisc(icon: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = MaterialShapes.Cookie9Sided.toShape(), color = scheme.primary, contentColor = scheme.onPrimary) {
        Box(Modifier.size(SourceSize), contentAlignment = Alignment.Center) { Symbol(icon, size = SourceSymbol) }
    }
}

@Composable
private fun AddSource(description: String, onClick: () -> Unit) = Box(Modifier.width(SourceWidth), contentAlignment = Alignment.Center) {
    val scheme = MaterialTheme.colorScheme
    Tooltip(description) {
        FilledTonalIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(SourceSize),
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = scheme.surfaceContainerHighest, contentColor = scheme.onSurface),
        ) { Symbol("add", size = SourceSymbol, contentDescription = description) }
    }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
private fun HideBody(
    rules: List<String>,
    chosen: List<String>,
    ui: HideUiState,
    platform: Platform,
    edits: HideEvents,
    onBack: (() -> Unit)?,
    extra: @Composable () -> Unit = {},
) {
    val loaded by produceState<List<InstalledApp>?>(null) { value = platform.installedApps?.list().orEmpty() }
    val installed = loaded.orEmpty()
    var picking by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Scaffold(
        topBar = {
            FresenceTopBar(onBack) { Text(stringResource(Res.string.friends_see_title)) }
        },
    ) { padding ->
        SettingsColumn(Modifier.padding(padding).consumeWindowInsets(padding).windowInsetsPadding(steadyKeyboard()), gap = 24.dp) {
            Text(
                stringResource(Res.string.hide_window_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            val reveal = rememberDisclosure()
            AnimatedVisibility(chosen.isNotEmpty() || loaded?.isEmpty() != true, enter = reveal.enter, exit = reveal.exit) {
                HiddenApps(chosen, ui.failure(HideRow.HIDDEN_APPS), ui.retry(HideRow.HIDDEN_APPS), onPick = {
                    focus.clearFocus()
                    picking = true
                })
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
    if (picking) AppPicker(pickable(installed, chosen), chosen.toSet(), ui.failure(HideRow.HIDDEN_APPS), { picking = false }, edits.setApps)
}

private fun pickable(installed: List<InstalledApp>, chosen: List<String>): List<InstalledApp> {
    val known = installed.mapTo(HashSet()) { it.id }
    return installed + chosen.filterNot { it in known }.map { InstalledApp(it, it, icon = null) }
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
