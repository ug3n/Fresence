package app.fresence.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.resources.demo_mountains
import app.fresence.card.scene.LocalTileActs
import app.fresence.card.tile.outline
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.GroupPosition
import app.fresence.ui.RetryAction
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.model.PersonUi
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hold_hide
import app.fresence.ui.resources.look_cat
import app.fresence.ui.resources.look_holiday
import app.fresence.ui.resources.look_no_button
import app.fresence.ui.resources.look_page_title
import app.fresence.ui.resources.look_stickers
import app.fresence.ui.resources.settings_clip_lifetime
import app.fresence.ui.resources.settings_failed_saved_again
import app.fresence.ui.resources.settings_media
import app.fresence.ui.resources.settings_media_hint
import app.fresence.ui.resources.settings_photo_lifetime
import app.fresence.ui.resources.settings_quick_edit
import app.fresence.ui.resources.settings_quick_hover
import app.fresence.ui.resources.settings_viewfinder
import app.fresence.ui.resources.settings_viewfinder_square
import app.fresence.ui.resources.shape_circle
import app.fresence.ui.resources.shape_clover
import app.fresence.ui.resources.shape_cookie
import app.fresence.ui.room.Lifetime
import app.fresence.ui.room.clip.tileShape
import app.fresence.ui.rooms.CanvasesOnly
import app.fresence.ui.rooms.PersonCard
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.failedTint
import app.fresence.uikit.theme.Motion
import fresence.content.v1.TileArt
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
private val LookGap = 16.dp
private val PreviewButton = 48.dp
private val ToggleHeight = 112.dp
private val ToggleCornerOn = 32.dp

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
fun ViewPage(state: ViewState, platform: Platform, onBack: (() -> Unit)?) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ViewContent(ui, platform, remember(state) { state.edits() }, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewContent(ui: ViewUiState, platform: Platform, edits: ViewEdits, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.look_page_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding), gap = LookGap) {
            ui.view.own?.let { OwnPreview(it, ui.view.canvases, ui.view.quick.own, platform.hasHover) }
            LookControls(ui, platform, edits)
        }
    }
}

@Composable
private fun OwnPreview(own: PersonUi, canvases: Map<CanvasSlot, TileArt>, quick: OwnQuickAction, computer: Boolean) {
    val drawn = rememberUpdatedState(canvases)
    val pictures = remember { CanvasesOnly(drawn) }
    val colors = MaterialTheme.colorScheme
    val symbol = when (quick) {
        OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED -> "edit".takeIf { computer }
        OwnQuickAction.OWN_QUICK_ACTION_NONE -> null
        OwnQuickAction.OWN_QUICK_ACTION_EDIT -> "edit"
        OwnQuickAction.OWN_QUICK_ACTION_HIDE -> "visibility_off"
    }
    val presence = animateFloatAsState(if (symbol != null) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    Box {
        CompositionLocalProvider(LocalTileActs provides pictures) { PersonCard(own, showStickers = false) }
        Box(
            Modifier.align(Alignment.TopEnd).padding(12.dp).size(PreviewButton)
                .graphicsLayer { alpha = presence.value }
                .background(colors.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(symbol ?: "edit", animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) {
                Symbol(it, size = 22.dp, tint = colors.onPrimary)
            }
        }
    }
}

@Composable
private fun LookControls(ui: ViewUiState, platform: Platform, edits: ViewEdits) {
    val computer = platform.hasHover
    Column(verticalArrangement = Arrangement.spacedBy(LookGap)) {
        Column {
            SegmentedChoice(ownQuickActions(computer), ui.view.quick.own, { stringResource(it.label(computer)) }, onSelect = edits.quickOwn)
            FailureLine(ui, ViewRow.QUICK_OWN)
        }
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LookToggle("pets", Res.string.look_cat, ui.view.cat, edits.cat)
                LookToggle("ac_unit", Res.string.look_holiday, ui.view.season, edits.season)
                LookToggle("sticky_note_2", Res.string.look_stickers, ui.view.quick.sticker, edits.quickSticker)
            }
            listOf(ViewRow.CAT, ViewRow.SEASON, ViewRow.QUICK_STICKER).forEach { FailureLine(ui, it) }
        }
        platform.appIcons?.let { AppIconChoices(it) }
    }
}

@Composable
private fun RowScope.LookToggle(icon: String, title: StringResource, on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val fill = animateColorAsState(if (on) colors.primary else colors.surfaceContainerHigh, effects, label = "look_toggle_fill")
    val ink = animateColorAsState(if (on) colors.onPrimary else colors.onSurface, effects, label = "look_toggle_ink")
    val corner = animateDpAsState(
        if (on) ToggleCornerOn else ToggleHeight / 2,
        Motion.panel(Dp.VisibilityThreshold),
        label = "look_toggle_corner",
    )
    Column(
        Modifier
            .weight(1f)
            .graphicsLayer {
                shape = RoundedCornerShape(corner.value.coerceAtLeast(0.dp))
                clip = true
            }
            .drawBehind { drawRect(fill.value) }
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = ToggleHeight)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Symbol(icon, { ink.value }, size = 40.dp)
        BasicText(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall.copy(textAlign = TextAlign.Center),
            color = { ink.value },
        )
    }
}

@Composable
private fun FailureLine(ui: ViewUiState, row: ViewRow) {
    val colors = MaterialTheme.colorScheme
    Disclosed(ui.failure?.takeIf { ui.failedRow == row }, gap = 8.dp) { failure ->
        Surface(shape = RoundedCornerShape(16.dp), color = colors.failedTint(colors.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(roomErrorText(failure), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                ui.retry?.let { RetryAction(it) }
            }
        }
    }
}

private fun OwnQuickAction.label(computer: Boolean): StringResource = when (this) {
    OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED -> if (computer) Res.string.settings_quick_hover else Res.string.look_no_button
    OwnQuickAction.OWN_QUICK_ACTION_NONE -> Res.string.look_no_button
    OwnQuickAction.OWN_QUICK_ACTION_EDIT -> Res.string.settings_quick_edit
    OwnQuickAction.OWN_QUICK_ACTION_HIDE -> Res.string.hold_hide
}

private fun ownQuickActions(computer: Boolean): List<OwnQuickAction> =
    if (computer) OwnQuickAction.entries else OwnQuickAction.entries - OwnQuickAction.OWN_QUICK_ACTION_NONE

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
private fun AppIconChoices(icons: AppIcons) {
    val current by icons.current
    val seasonIcon = LocalSeason.current?.icon
    val choices = AppIcon.entries.filter { icon -> Season.entries.none { it.icon == icon } || icon == seasonIcon || icon == current }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { icon ->
            AppIconChoice(icons, icon, selected = icon == current) { icons.select(icon) }
        }
    }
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
