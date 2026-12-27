package app.fresence.ui.room

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.account_rename
import app.fresence.ui.resources.card_change_photo
import app.fresence.ui.resources.card_edit
import app.fresence.ui.resources.hold_hide
import app.fresence.ui.resources.hold_sticker
import app.fresence.ui.resources.hold_sticker_full
import app.fresence.ui.resources.incognito_edit_note
import app.fresence.ui.resources.incognito_note
import app.fresence.ui.resources.incognito_note_hint
import app.fresence.ui.resources.incognito_show
import app.fresence.ui.resources.incognito_title
import app.fresence.ui.resources.incognito_with_note
import app.fresence.ui.status.StatusUi
import app.fresence.uikit.FieldShape
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fill
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val SegmentHeight = 56.dp
private val SegmentGlyphHeight = 24.dp
private const val MENU_MUTED_ALPHA = 0.72f
internal val SegmentOuter = 20.dp
internal val SegmentInner = 6.dp
internal val SegmentGap = 2.dp
private const val DISABLED_ALPHA = 0.38f

private val SlabHeight = 56.dp
private val SlabOuter = 16.dp
private val SlabIcon = 20.dp
private val LeadingSlab = RoundedCornerShape(topStart = SlabOuter, bottomStart = SlabOuter, topEnd = SegmentInner, bottomEnd = SegmentInner)
private val TrailingSlab = RoundedCornerShape(topStart = SegmentInner, bottomStart = SegmentInner, topEnd = SlabOuter, bottomEnd = SlabOuter)
private val SingleSlab = RoundedCornerShape(SlabOuter)
private const val EDIT_WEIGHT_BEFORE_HIDE = 1.55f
private const val EDIT_WEIGHT_AFTER_SHOW = 1.45f

private val PhotoHandle = 26.dp
private val PhotoHandleRing = 2.dp
private val PhotoHandleOverhang = 8.dp
private val NameHandle = 26.dp
private val HandleIcon = 16.dp
private val LinePencil = 16.dp
private const val LIT_HANDLE_SCALE = 1.2f

internal enum class HoldAnchor { HEADER, AVATAR, NAME, LINE }

// What a step change fades out is still on screen: it is not live, and nothing in it may act.
@Stable
internal data class StepMenu(val menu: HoldMenu, val live: Boolean) {
    fun pick(item: HoldItem) {
        if (live) menu.pick(item)
    }
}

@Composable
internal fun NoteField(note: String, onNote: (String) -> Unit, onDone: () -> Unit) {
    val focus = rememberFocusOnShow()
    val ink = MaterialTheme.colorScheme.onSurface
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(note, TextRange(note.length))) }
    OutlinedTextField(
        shape = FieldShape,
        value = field.copy(text = note),
        onValueChange = {
            field = it
            onNote(it.text)
        },
        label = { Text(stringResource(Res.string.incognito_note)) },
        placeholder = { Text(stringResource(Res.string.incognito_note_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = ink,
            unfocusedTextColor = ink,
            focusedBorderColor = ink,
            unfocusedBorderColor = ink.copy(alpha = MENU_MUTED_ALPHA),
            focusedLabelColor = ink,
            unfocusedLabelColor = ink.copy(alpha = MENU_MUTED_ALPHA),
            focusedPlaceholderColor = ink.copy(alpha = MENU_MUTED_ALPHA),
            unfocusedPlaceholderColor = ink.copy(alpha = MENU_MUTED_ALPHA),
            cursorColor = ink,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun BackRow(title: String, enabled: Boolean, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val back = stringResource(KitRes.string.action_back)
        Tooltip(back) {
            IconButton(onClick = onBack, enabled = enabled, shapes = IconButtonDefaults.shapes()) {
                Symbol("arrow_back", contentDescription = back, tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun SectionLabel(text: String, symbol: String? = null) {
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        symbol?.let { Symbol(it, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun HoldFooter(
    at: StepMenu,
    ui: StatusUi,
    friend: HoldTarget.Friend?,
    step: HoldStep,
    note: String,
    onNote: (String) -> Unit,
    onNoteSubmit: () -> Unit,
) {
    when {
        friend != null -> FooterRow {
            val label = if (friend.full) Res.string.hold_sticker_full else Res.string.hold_sticker
            Slab(at, HoldItem.Sticker, "sticky_note_2", stringResource(label), SingleSlab, 1f, lit = true, enabled = !friend.full)
        }
        step == HoldStep.HIDE -> Durations(at)
        step == HoldStep.NOTE -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackRow(stringResource(Res.string.incognito_title), at.live) { at.menu.back(ui.hidden != null) }
            NoteField(note, onNote) { if (at.live) onNoteSubmit() }
            Durations(at)
        }
        ui.hidden != null -> FooterRow {
            Slab(at, HoldItem.Show, "visibility", stringResource(Res.string.incognito_show), LeadingSlab, 1f, lit = true)
            Slab(at, HoldItem.EditCard, "dashboard_customize", stringResource(Res.string.card_edit), TrailingSlab, EDIT_WEIGHT_AFTER_SHOW)
        }
        else -> FooterRow {
            Slab(at, HoldItem.HideOptions, "visibility_off", stringResource(Res.string.hold_hide), LeadingSlab, 1f)
            Slab(at, HoldItem.EditCard, "dashboard_customize", stringResource(Res.string.card_edit), TrailingSlab, EDIT_WEIGHT_BEFORE_HIDE, lit = true)
        }
    }
}

@Composable
private fun FooterRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(SegmentGap), content = content)
}

@Composable
private fun Durations(at: StepMenu) {
    ChoiceSegments(
        enabled = true,
        onPick = { at.pick(HoldItem.Hide(it)) },
        hovered = { at.menu.hovered == HoldItem.Hide(it) },
        target = { holdTarget(at, HoldItem.Hide(it)) },
        outer = SlabOuter,
        click = { menuClick(at, onClick = it) },
    )
}

@Composable
private fun RowScope.Slab(
    at: StepMenu,
    item: HoldItem,
    symbol: String,
    label: String,
    shape: Shape,
    weight: Float,
    lit: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    // While a finger slides over the footer, the slab under it is the only filled one.
    val filled = enabled && (at.menu.hovered?.let { it == item } ?: lit)
    val fill by animateColorAsState(if (filled) colors.primary else colors.surfaceContainerHighest)
    val ink = when {
        filled -> colors.onPrimary
        !enabled -> colors.onSurface.copy(alpha = DISABLED_ALPHA)
        else -> colors.onSurface
    }
    Row(
        Modifier.weight(weight).fillMaxHeight().heightIn(min = SlabHeight).clip(shape).holdTarget(at, item, enabled).fill({ fill })
            .menuClick(at, enabled) { at.pick(item) }.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Symbol(symbol, size = SlabIcon, tint = ink)
        Text(label, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun HoldHandles(menu: HoldMenu, ui: StatusUi, steps: Transition<HoldStep>) {
    if (menu.shownTarget != HoldTarget.Own) return
    val hidden = ui.hidden != null
    val photo = stringResource(Res.string.card_change_photo)
    val rename = stringResource(Res.string.account_rename)
    val note = stringResource(if (ui.hidden?.note == null) Res.string.incognito_with_note else Res.string.incognito_edit_note)
    val named: (HoldStep) -> Boolean = { it == HoldStep.MAIN && !hidden }
    HandleSwap(menu, steps, HoldAnchor.AVATAR, named) { at ->
        Handle(at, HoldItem.ChangePhoto, photo, CircleShape, Alignment.BottomEnd) {
            HandleDot(
                "photo_camera",
                presence = menu::handlePresence,
                lit = menu.hovered == HoldItem.ChangePhoto,
                Modifier.offset(PhotoHandleOverhang, PhotoHandleOverhang).size(PhotoHandle),
                ring = PhotoHandleRing,
            )
        }
    }
    HandleSwap(menu, steps, HoldAnchor.NAME, named) { at ->
        Handle(at, HoldItem.Rename, rename, SingleSlab, Alignment.CenterEnd) {
            Box(Modifier.padding(end = PencilRoom - NamePencilGap - NamePencil).size(NamePencil), contentAlignment = Alignment.Center) {
                HandleDot("edit", menu::handlePresence, lit = menu.hovered == HoldItem.Rename, Modifier.requiredSize(NameHandle))
            }
        }
    }
    HandleSwap(menu, steps, HoldAnchor.LINE, { (it == HoldStep.MAIN && hidden) || it == HoldStep.HIDE }) { at ->
        Handle(at, HoldItem.Note, note, SingleSlab, Alignment.CenterEnd) {
            Pencil(menu.hovered == HoldItem.Note, LinePencil)
        }
    }
}

@Composable
private fun HandleSwap(
    menu: HoldMenu,
    steps: Transition<HoldStep>,
    anchor: HoldAnchor,
    visible: (HoldStep) -> Boolean,
    handle: @Composable (StepMenu) -> Unit,
) {
    steps.AnimatedVisibility(visible, Modifier.layoutId(anchor), enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
        handle(StepMenu(menu, live = visible(steps.targetState)))
    }
}

private fun HoldMenu.handlePresence() = if (open) 1f else motion?.value?.coerceIn(0f, 1f) ?: 0f

@Composable
private fun HandleDot(symbol: String, presence: () -> Float, lit: Boolean, modifier: Modifier = Modifier, ring: Dp = 0.dp) {
    val colors = MaterialTheme.colorScheme
    val scale by animateFloatAsState(if (lit) LIT_HANDLE_SCALE else 1f, Motion.bouncyPart())
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale * presence()
                scaleY = scaleX
            }
            .background(colors.cardSurface, CircleShape)
            .padding(ring)
            .background(colors.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Symbol(symbol, size = HandleIcon, tint = colors.onPrimary) }
}

@Composable
private fun Pencil(lit: Boolean, size: Dp, modifier: Modifier = Modifier) {
    Symbol("edit", modifier, size = size, tint = if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Handle(at: StepMenu, item: HoldItem, label: String, shape: Shape, alignment: Alignment, content: @Composable () -> Unit) {
    Box(contentAlignment = alignment) {
        Box(
            Modifier.matchParentSize().holdTarget(at, item).clip(shape)
                .menuClick(at) { at.pick(item) }.semantics { contentDescription = label },
        )
        content()
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ChoiceSegments(
    enabled: Boolean,
    onPick: (IncognitoChoice) -> Unit,
    hovered: (IncognitoChoice) -> Boolean = { false },
    target: @Composable Modifier.(IncognitoChoice) -> Modifier = { this },
    background: Color? = null,
    outer: Dp = SegmentOuter,
    click: @Composable Modifier.(() -> Unit) -> Modifier = { clickable(enabled = enabled, role = Role.Button, onClick = it) },
) {
    val choices = IncognitoChoice.entries
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(SegmentGap)) {
        choices.forEachIndexed { i, choice ->
            val shape = when (i) {
                0 -> RoundedCornerShape(topStart = outer, bottomStart = outer, topEnd = SegmentInner, bottomEnd = SegmentInner)
                choices.lastIndex -> RoundedCornerShape(topStart = SegmentInner, bottomStart = SegmentInner, topEnd = outer, bottomEnd = outer)
                else -> RoundedCornerShape(SegmentInner)
            }
            Segment(choice, shape, enabled, hovered(choice), background, Modifier.target(choice), click) { onPick(choice) }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-naming", "ktlint:compose:modifier-without-default-check")
private fun RowScope.Segment(
    choice: IncognitoChoice,
    shape: Shape,
    enabled: Boolean,
    active: Boolean,
    rest: Color?,
    target: Modifier,
    click: @Composable Modifier.(() -> Unit) -> Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(if (active) colors.primary else rest ?: colors.surfaceContainerHighest)
    val tint = when {
        active -> colors.onPrimary
        enabled -> colors.onSurface
        else -> colors.onSurface.copy(alpha = DISABLED_ALPHA)
    }
    val label = stringResource(choice.label)
    Column(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = SegmentHeight).clip(shape).then(target).fill({ background })
            .click(onClick).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.heightIn(min = SegmentGlyphHeight), contentAlignment = Alignment.Center) {
            choice.value?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = tint) }
            choice.symbol?.let { Symbol(it, size = 22.dp, tint = tint) }
        }
        val unitTint = if (active || !enabled) tint else colors.onSurfaceVariant
        Text(stringResource(choice.unit), style = MaterialTheme.typography.labelSmall, color = unitTint, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Modifier.menuClick(at: StepMenu, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val acts = enabled && at.live
    if (!at.menu.pointerHover) return clickable(enabled = acts, role = Role.Button, onClick = onClick)
    return (if (acts) pointerHoverIcon(PointerIcon.Hand) else this).clickable(null, null, acts, role = Role.Button, onClick = onClick)
}

@Composable
private fun Modifier.holdTarget(at: StepMenu, item: HoldItem, enabled: Boolean = true): Modifier {
    val menu = at.menu
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val acts = enabled && at.live
    DisposableEffect(menu, item, acts) {
        onDispose { if (menu.targets[item] === placed[0]) menu.targets.remove(item) }
    }
    if (!acts) return this
    return onGloballyPositioned {
        placed[0] = it
        menu.targets[item] = it
    }
}
