package app.fresence.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.resources.demo_mountains
import app.fresence.card.tile.outline
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.RetryAction
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SwitchItem
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hold_hide
import app.fresence.ui.resources.settings_app_icon
import app.fresence.ui.resources.settings_app_icon_hint
import app.fresence.ui.resources.settings_cat
import app.fresence.ui.resources.settings_cat_hint
import app.fresence.ui.resources.settings_clip_lifetime
import app.fresence.ui.resources.settings_failed_saved_again
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_media_hint
import app.fresence.ui.resources.settings_photo_lifetime
import app.fresence.ui.resources.settings_quick
import app.fresence.ui.resources.settings_quick_edit
import app.fresence.ui.resources.settings_quick_hover
import app.fresence.ui.resources.settings_quick_off
import app.fresence.ui.resources.settings_quick_own
import app.fresence.ui.resources.settings_quick_own_hint
import app.fresence.ui.resources.settings_quick_own_hover_hint
import app.fresence.ui.resources.settings_quick_sticker
import app.fresence.ui.resources.settings_quick_sticker_hint
import app.fresence.ui.resources.settings_season
import app.fresence.ui.resources.settings_season_hint
import app.fresence.ui.resources.settings_view
import app.fresence.ui.resources.settings_viewfinder
import app.fresence.ui.resources.settings_viewfinder_square
import app.fresence.ui.resources.shape_circle
import app.fresence.ui.resources.shape_clover
import app.fresence.ui.resources.shape_cookie
import app.fresence.ui.room.Lifetime
import app.fresence.ui.room.clip.tileShape
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.failedTint
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.ViewfinderShape
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes
import app.fresence.model.MediaKind as WireMediaKind

private val ViewfinderThumb = 52.dp
private val ViewfinderThumbCorner = 11.dp
private const val SCRIM_ALPHA = 0.45f

@Composable
private fun LifetimeItem(
    position: GroupPosition,
    photo: Lifetime,
    clip: Lifetime,
    failure: SettingsFailure?,
    onPhoto: (Lifetime) -> Unit,
    onClip: (Lifetime) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val failed = failure != null
    val fill = if (failed) colors.failedTint(colors.surfaceContainer) else colors.surfaceContainer
    Surface(shape = position.shape, color = fill, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LifetimeRow(Res.string.settings_photo_lifetime, photo, onPhoto)
            LifetimeRow(Res.string.settings_clip_lifetime, clip, onClip)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    failure.reasonOr(stringResource(Res.string.settings_media_hint), Res.string.settings_failed_saved_again).orEmpty(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) colors.onSurface else colors.onSurfaceVariant,
                )
                failure?.retry?.let { RetryAction(it) }
            }
        }
    }
}

@Composable
private fun LifetimeRow(title: StringResource, selected: Lifetime, onSelect: (Lifetime) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        SegmentedChoice(Lifetime.entries, selected, { stringResource(it.label) }, onSelect = onSelect)
    }
}

@Stable
class ViewEdits(
    val season: (Boolean) -> Unit,
    val cat: (Boolean) -> Unit,
    val quickOwn: (OwnQuickAction) -> Unit = {},
    val quickSticker: (Boolean) -> Unit = {},
)

private fun ViewState.edits() = ViewEdits(::setSeason, ::setCat, ::setQuickOwn, ::setQuickSticker)

@Composable
fun ViewPage(state: ViewState, platform: Platform, onBack: () -> Unit) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ViewContent(ui, platform, remember(state) { state.edits() }, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewContent(ui: ViewUiState, platform: Platform, edits: ViewEdits, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_view)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            ViewGroup(ui, platform, edits, null)
            QuickGroup(ui, platform.hasHover, edits)
        }
    }
}

@Composable
fun ViewFolded(state: ViewState, platform: Platform) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ViewGroup(ui, platform, remember(state) { state.edits() }, stringResource(Res.string.settings_view))
    QuickGroup(ui, platform.hasHover, remember(state) { state.edits() })
}

@Composable
private fun ViewGroup(ui: ViewUiState, platform: Platform, edits: ViewEdits, title: String?) {
    SettingsGroup(title) {
        val catPosition = if (platform.appIcons != null) GroupPosition.MIDDLE else GroupPosition.LAST
        ViewSwitch(ui, ViewRow.SEASON, GroupPosition.FIRST, ui.view.season, edits.season)
        ViewSwitch(ui, ViewRow.CAT, catPosition, ui.view.cat, edits.cat)
        platform.appIcons?.let { AppIconItem(GroupPosition.LAST, it) }
    }
}

private val ViewRow.icon: String get() = when (this) {
    ViewRow.SEASON -> "ac_unit"
    ViewRow.CAT -> "pets"
    ViewRow.QUICK_OWN -> "edit"
    ViewRow.QUICK_STICKER -> "sticky_note_2"
}

private val ViewRow.title: StringResource get() = when (this) {
    ViewRow.SEASON -> Res.string.settings_season
    ViewRow.CAT -> Res.string.settings_cat
    ViewRow.QUICK_OWN -> Res.string.settings_quick_own
    ViewRow.QUICK_STICKER -> Res.string.settings_quick_sticker
}

private val ViewRow.hint: StringResource get() = when (this) {
    ViewRow.SEASON -> Res.string.settings_season_hint
    ViewRow.CAT -> Res.string.settings_cat_hint
    ViewRow.QUICK_OWN -> Res.string.settings_quick_own_hint
    ViewRow.QUICK_STICKER -> Res.string.settings_quick_sticker_hint
}

private fun OwnQuickAction.label(computer: Boolean): StringResource = when (this) {
    OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED -> if (computer) Res.string.settings_quick_hover else Res.string.settings_quick_off
    OwnQuickAction.OWN_QUICK_ACTION_NONE -> Res.string.settings_quick_off
    OwnQuickAction.OWN_QUICK_ACTION_EDIT -> Res.string.settings_quick_edit
    OwnQuickAction.OWN_QUICK_ACTION_HIDE -> Res.string.hold_hide
}

private fun ownQuickActions(computer: Boolean): List<OwnQuickAction> =
    if (computer) OwnQuickAction.entries else OwnQuickAction.entries - OwnQuickAction.OWN_QUICK_ACTION_NONE

@Composable
private fun QuickGroup(ui: ViewUiState, computer: Boolean, edits: ViewEdits) {
    SettingsGroup(stringResource(Res.string.settings_quick)) {
        val row = ViewRow.QUICK_OWN
        val failure = ui.failure?.takeIf { ui.failedRow == row }?.let { roomErrorText(it) }
        SettingsItem(
            GroupPosition.FIRST,
            row.icon,
            IconTone.SECONDARY,
            stringResource(row.title),
            failure ?: stringResource(if (computer) Res.string.settings_quick_own_hover_hint else row.hint),
            below = { SegmentedChoice(ownQuickActions(computer), ui.view.quick.own, { stringResource(it.label(computer)) }, onSelect = edits.quickOwn) },
            failed = failure != null,
            retry = ui.retry.takeIf { failure != null },
        )
        ViewSwitch(ui, ViewRow.QUICK_STICKER, GroupPosition.LAST, ui.view.quick.sticker, edits.quickSticker)
    }
}

@Composable
private fun ViewSwitch(ui: ViewUiState, row: ViewRow, position: GroupPosition, on: Boolean, onChange: (Boolean) -> Unit) {
    val failure = ui.failure?.takeIf { ui.failedRow == row }?.let { roomErrorText(it) }
    SwitchItem(
        position,
        row.icon,
        IconTone.SECONDARY,
        stringResource(row.title),
        failure ?: stringResource(row.hint),
        on,
        onCheckedChange = onChange,
        failed = failure != null,
        retry = ui.retry.takeIf { failure != null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifetimesPage(state: SettingsState, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    LifetimesContent(ui, remember(state) { state.events() }, onBack, modifier)
}

@Composable
fun LifetimesContent(ui: SettingsUiState, events: SettingsEvents, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val view = ui.view ?: return
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_media)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            SettingsGroup {
                LifetimeItem(
                    GroupPosition.FIRST,
                    view.photo,
                    view.clip,
                    ui.failed[SettingsRow.LIFETIME],
                    { events.setLifetime(WireMediaKind.KIND_PHOTO, it) },
                    { events.setLifetime(WireMediaKind.KIND_CLIP, it) },
                )
                ViewfinderItem(GroupPosition.LAST, view.viewfinder, ui.failed[SettingsRow.VIEWFINDER], events.setViewfinder)
            }
        }
    }
    SettingsNotices(events)
}

@Composable
private fun ViewfinderItem(position: GroupPosition, selected: ViewfinderShape, failure: SettingsFailure?, onSelect: (ViewfinderShape) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill = if (failure != null) colors.failedTint(colors.surfaceContainer) else colors.surfaceContainer
    Surface(shape = position.shape, color = fill, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.settings_viewfinder), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ViewfinderShape.entries.forEach { shape -> ViewfinderChoice(shape, shape == selected) { onSelect(shape) } }
            }
            failure?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        it.reasonOr(null, Res.string.settings_failed_saved_again).orEmpty(),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    it.retry?.let { retry -> RetryAction(retry) }
                }
            }
        }
    }
}

@Composable
private fun ViewfinderChoice(shape: ViewfinderShape, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(
        when (shape) {
            ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE -> Res.string.shape_circle
            ViewfinderShape.VIEWFINDER_SHAPE_COOKIE -> Res.string.shape_cookie
            ViewfinderShape.VIEWFINDER_SHAPE_CLOVER -> Res.string.shape_clover
            ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED -> Res.string.settings_viewfinder_square
        },
    )
    Box(
        Modifier
            .size(ViewfinderThumb)
            .clip(shape.tileShape?.outline() ?: RoundedCornerShape(ViewfinderThumbCorner))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(CardRes.drawable.demo_mountains), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(
            Modifier.fillMaxSize().fadedAlpha(if (selected) 1f else 0f).background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA)),
            contentAlignment = Alignment.Center,
        ) {
            Symbol("check", tint = Color.White)
        }
    }
}

@Composable
private fun AppIconItem(position: GroupPosition, icons: AppIcons) {
    val current by icons.current
    val seasonIcon = LocalSeason.current?.icon
    val choices = AppIcon.entries.filter { icon -> Season.entries.none { it.icon == icon } || icon == seasonIcon || icon == current }
    SettingsItem(
        position,
        "apps",
        IconTone.TERTIARY,
        stringResource(Res.string.settings_app_icon),
        stringResource(Res.string.settings_app_icon_hint),
        below = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                choices.forEach { icon ->
                    AppIconChoice(icons, icon, selected = icon == current) { icons.select(icon) }
                }
            }
        },
    )
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun RowScope.AppIconChoice(icons: AppIcons, icon: AppIcon, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val preview by produceState<ImageBitmap?>(null, icons, icon) { value = icons.preview(icon) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val card by animateColorAsState(if (selected) colors.secondaryContainer else colors.surfaceContainerHigh, effects, label = "app_icon_card")
    val label by animateColorAsState(if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant, effects, label = "app_icon_label")
    PressSurface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = card,
        modifier = Modifier.weight(1f),
    ) {
        Column(
            Modifier.padding(vertical = 16.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(72.dp)) {
                preview?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .fadedAlpha(if (selected) 1f else 0f)
                        .background(colors.secondaryContainer, CircleShape)
                        .padding(2.dp)
                        .background(colors.primary, CircleShape),
                ) {
                    Symbol("check", Modifier.padding(1.dp), size = 16.dp, tint = colors.onPrimary)
                }
            }
            Text(
                stringResource(icon.label),
                style = MaterialTheme.typography.labelLarge,
                color = label,
            )
        }
    }
}
