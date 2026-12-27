package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.ui.avatar.initial
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.layer.inertUnless
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.avatar_pick_failed
import app.fresence.ui.resources.avatar_pick_unreadable
import app.fresence.ui.resources.avatar_remove
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.avatar_use_account
import app.fresence.ui.room.icon
import app.fresence.ui.room.label
import app.fresence.ui.rooms.RoomsState
import app.fresence.uikit.BackHandler
import app.fresence.uikit.DestructiveButton
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.ScreenColumnWidth
import app.fresence.uikit.Symbol
import app.fresence.uikit.describe
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.swapInPlace
import okio.ByteString
import org.jetbrains.compose.resources.stringResource

private const val WORKING_ALPHA = 0.4f

@Stable
class AvatarEditEvents(
    val save: (CropRect) -> Unit = {},
    val back: () -> Unit = {},
    val consumed: (ClientError) -> Unit = {},
    val pick: (PhotoSources, PhotoSource) -> Unit = { _, _ -> },
    val remove: () -> Unit = {},
    val undoRemove: () -> Unit = {},
)

internal fun AvatarEditState.events() = AvatarEditEvents(::save, ::back, ::consumed, ::pick, ::remove, ::undoRemove)

@Composable
internal fun AvatarEdit(
    state: AvatarEditState,
    platform: Platform,
    name: String,
    avatar: ByteString?,
    removable: Boolean,
    modifier: Modifier = Modifier,
    followsAccount: Boolean = false,
    keep: Boolean = false,
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    AvatarEditContent(ui, remember(state) { state.events() }, platform, name, avatar, removable, modifier, followsAccount, keep)
}

@Composable
fun AvatarEditContent(
    ui: AvatarEditUiState,
    events: AvatarEditEvents,
    platform: Platform,
    name: String,
    avatar: ByteString?,
    removable: Boolean,
    modifier: Modifier = Modifier,
    followsAccount: Boolean = false,
    keep: Boolean = false,
) {
    val kept = remember { arrayOf<AvatarPreview?>(null) }
    if (ui.open) kept[0] = ui.preview
    if (ui.open || keep) {
        val preview = if (ui.open) ui.preview else kept[0]
        if (preview != null) {
            AvatarCropScreen(preview.image, 1f, events.save, events.back, modifier, working = ui.working, saveFailure = ui.saveFailure, name = name)
        } else {
            AvatarSourcePage(ui, events, platform, name, avatar, removable, followsAccount, modifier)
        }
    }
    AvatarFailure(ui, events.consumed)
}

@Composable
internal fun CardPhotoHost(state: AvatarEditState, rooms: RoomsState, cards: @Composable (AvatarEditState) -> Unit) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    val cardsOnTop = remember { derivedStateOf { ui.preview == null } }
    Box(Modifier.fillMaxSize().inertUnless(cardsOnTop)) { cards(state) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val preview = lastWhile(ui.preview, keep = ui.preview != null)
    AnimatedVisibility(ui.preview != null, enter = fadeIn(effects), exit = fadeOut(effects), label = "card_photo") {
        val name = remember { rooms.ui.own?.card?.name?.value.orEmpty() }
        preview?.let { AvatarCropScreen(it.image, 1f, state::save, state::back, working = ui.working, saveFailure = ui.saveFailure, name = name) }
    }
    AvatarFailure(ui, state::consumed)
}

@Composable
private fun AvatarFailure(ui: AvatarEditUiState, onConsume: (ClientError) -> Unit) {
    val error = ui.failures.firstOrNull() ?: return
    val runner = LocalRunner.current
    val consume by rememberUpdatedState(onConsume)
    LaunchedEffect(error) {
        val text = describe(error)
        consume(error)
        runner.tell(text, NoticeKind.ERROR)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AvatarSourcePage(
    ui: AvatarEditUiState,
    events: AvatarEditEvents,
    platform: Platform,
    name: String,
    avatar: ByteString?,
    removable: Boolean,
    followsAccount: Boolean,
    modifier: Modifier = Modifier,
) {
    val working = ui.working
    val desktop = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    BackHandler(onBack = events.back)
    val topBar = @Composable {
        FresenceTopBar(events.back, maxWidth = if (desktop) Dp.Infinity else ScreenColumnWidth) { Text(stringResource(Res.string.avatar_title)) }
    }
    Scaffold(modifier, topBar = topBar) { padding ->
        if (desktop) {
            Row(Modifier.fillMaxSize().padding(padding), Arrangement.Center, Alignment.CenterVertically) {
                val circle = Modifier.fillMaxSize().clip(CircleShape).fadedAlpha(if (working) WORKING_ALPHA else 1f)
                AvatarPhoto(avatar, name, working, Modifier.size(DESKTOP_PHOTO), circle)
                Spacer(Modifier.width(DESKTOP_GAP))
                Column(Modifier.width(DESKTOP_ACTIONS), Arrangement.spacedBy(REMOVE_GAP)) {
                    Text(name, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(REMOVE_GAP))
                    AvatarActions(ui, events, platform, removable, followsAccount, working, stacked = true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                val circle = Modifier
                    .widthIn(max = 280.dp)
                    .heightIn(max = 280.dp)
                    .fillMaxWidth(PHOTO_SHARE)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .fadedAlpha(if (working) WORKING_ALPHA else 1f)
                AvatarPhoto(avatar, name, working, Modifier.weight(1f).fillMaxWidth().padding(24.dp), circle)
                Column(Modifier.widthIn(max = ScreenColumnWidth).fillMaxWidth().padding(16.dp)) {
                    AvatarActions(ui, events, platform, removable, followsAccount, working, stacked = false)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AvatarPhoto(avatar: ByteString?, name: String, working: Boolean, modifier: Modifier = Modifier, circleModifier: Modifier = Modifier) {
    val circle = circleModifier
    Box(modifier, Alignment.Center) {
        val image = rememberAvatarImage(avatar)
        val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        Crossfade(image, animationSpec = effects, label = "avatar_photo") { shown ->
            if (shown != null) {
                Image(shown, null, circle, contentScale = ContentScale.Crop)
            } else {
                Box(circle.background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
                    Text(name.initial() ?: "?", style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
        val leave = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        androidx.compose.animation.AnimatedVisibility(working, enter = fadeIn(effects), exit = fadeOut(leave)) { LoadingIndicator() }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.AvatarActions(
    ui: AvatarEditUiState,
    events: AvatarEditEvents,
    platform: Platform,
    removable: Boolean,
    followsAccount: Boolean,
    working: Boolean,
    stacked: Boolean,
    pickFailure: AvatarPickFailure? = ui.pickFailure,
) {
    val sources = platform.photoSources?.takeIf { it.sources.isNotEmpty() }
    if (sources != null) {
        val button: @Composable (PhotoSource, Modifier) -> Unit = { source, modifier ->
            val failure = pickFailure?.takeIf { it.source == source }
            val scheme = MaterialTheme.colorScheme
            FilledTonalButton(
                onClick = { events.pick(sources, source) },
                modifier = modifier.height(if (stacked) 48.dp else 56.dp),
                enabled = !working,
                shapes = ButtonDefaults.shapes(),
                contentPadding = if (failure != null) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding,
                colors = if (failure != null) {
                    ButtonDefaults.filledTonalButtonColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer)
                } else {
                    ButtonDefaults.filledTonalButtonColors()
                },
            ) {
                Symbol(if (failure != null) "error" else source.icon, size = 20.dp)
                val label = when {
                    failure == null -> source.label
                    failure.unreadable -> Res.string.avatar_pick_unreadable
                    else -> Res.string.avatar_pick_failed
                }
                Text(stringResource(label), Modifier.padding(start = 8.dp), maxLines = if (failure != null) 2 else 1, textAlign = TextAlign.Center)
            }
        }
        if (stacked) {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(REMOVE_GAP)) { sources.sources.forEach { button(it, Modifier.fillMaxWidth()) } }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { sources.sources.forEach { button(it, Modifier.weight(1f)) } }
        }
    }
    val offer = when {
        ui.removed != null -> PhotoOffer.UNDO
        !removable -> null
        followsAccount -> PhotoOffer.USE_ACCOUNT
        else -> PhotoOffer.REMOVE
    }
    Disclosed(offer, gap = if (sources != null) REMOVE_GAP else 0.dp) { PhotoOfferSwap(it, enabled = !working, events) }
}

private enum class PhotoOffer { REMOVE, USE_ACCOUNT, UNDO }

@Composable
private fun PhotoOfferSwap(offer: PhotoOffer, enabled: Boolean, events: AvatarEditEvents) {
    AnimatedContent(offer, transitionSpec = { swapInPlace() }) { shown ->
        PhotoOfferButton(shown, enabled, events.remove, onUndo = { if (!transition.isRunning) events.undoRemove() })
    }
}

@Composable
private fun PhotoOfferButton(offer: PhotoOffer, enabled: Boolean, onRemove: () -> Unit, onUndo: () -> Unit) {
    val shape = Modifier.fillMaxWidth().height(48.dp)
    when (offer) {
        PhotoOffer.REMOVE -> DestructiveButton("hide_image", stringResource(Res.string.avatar_remove), onRemove, shape, enabled)
        PhotoOffer.USE_ACCOUNT -> DestructiveButton("person", stringResource(Res.string.avatar_use_account), onRemove, shape, enabled)
        PhotoOffer.UNDO -> FilledTonalButton(onUndo, shapes = ButtonDefaults.shapes(), modifier = shape, enabled = enabled) {
            Symbol("undo", size = 20.dp)
            Text(stringResource(Res.string.action_undo), Modifier.padding(start = 8.dp))
        }
    }
}

private const val PHOTO_SHARE = 0.72f
private val REMOVE_GAP = 8.dp
private val DESKTOP_PHOTO = 320.dp
private val DESKTOP_GAP = 72.dp
private val DESKTOP_ACTIONS = 280.dp
