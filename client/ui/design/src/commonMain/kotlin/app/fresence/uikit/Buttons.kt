@file:Suppress("ktlint:compose:param-order-check", "ktlint:compose:modifier-not-used-at-root")
@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.fresence.uikit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.StateLayerIndication
import app.fresence.uikit.theme.stateLayerAlpha
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.DropdownMenuItem as M3DropdownMenuItem
import androidx.compose.material3.FilledTonalButton as M3FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.FilterChip as M3FilterChip
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.InputChip as M3InputChip
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.ToggleButton as M3ToggleButton

// The theme sets LocalRippleConfiguration to null, which removes the radial ripple Material 3 buttons hard-wire. These wrappers
// put the theme's flat state layer back by tinting the container, so it fills exactly the shape M3 draws, press morph included.

private fun Color.underLayer(content: Color, alpha: Float): Color = if (alpha == 0f) this else content.copy(alpha = content.alpha * alpha).compositeOver(this)

@Composable
private fun MutableInteractionSource?.orRemember(): MutableInteractionSource = this ?: remember { MutableInteractionSource() }

private class HoverlessInteractionSource(private val base: MutableInteractionSource) : MutableInteractionSource {
    override val interactions get() = base.interactions

    override suspend fun emit(interaction: Interaction) {
        if (interaction !is HoverInteraction) base.emit(interaction)
    }

    override fun tryEmit(interaction: Interaction): Boolean = interaction is HoverInteraction || base.tryEmit(interaction)
}

@Composable
internal fun MutableInteractionSource?.forHover(hover: Boolean): MutableInteractionSource {
    val base = orRemember()
    return if (hover) base else remember(base) { HoverlessInteractionSource(base) }
}

fun Modifier.handCursor(enabled: Boolean = true): Modifier = if (enabled) pointerHoverIcon(PointerIcon.Hand) else this

@Composable
private fun ButtonColors.layered(source: MutableInteractionSource): ButtonColors {
    val alpha = stateLayerAlpha(source)
    return if (alpha == 0f) this else copy(containerColor = containerColor.underLayer(contentColor, alpha))
}

@Composable
private fun IconButtonColors.layered(source: MutableInteractionSource): IconButtonColors {
    val alpha = stateLayerAlpha(source)
    return if (alpha == 0f) this else copy(containerColor = containerColor.underLayer(contentColor, alpha))
}

@Composable
private fun ToggleButtonColors.layered(source: MutableInteractionSource): ToggleButtonColors {
    val alpha = stateLayerAlpha(source)
    return if (alpha == 0f) {
        this
    } else {
        copy(
            containerColor = containerColor.underLayer(contentColor, alpha),
            checkedContainerColor = checkedContainerColor.underLayer(checkedContentColor, alpha),
        )
    }
}

@Composable
private fun SelectableChipColors.layered(source: MutableInteractionSource): SelectableChipColors {
    val alpha = stateLayerAlpha(source)
    return if (alpha == 0f) {
        this
    } else {
        copy(
            containerColor = containerColor.underLayer(labelColor, alpha),
            selectedContainerColor = selectedContainerColor.underLayer(selectedLabelColor, alpha),
        )
    }
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3Button(onClick, modifier.handCursor(enabled && !hover), enabled, shape, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun Button(
    onClick: () -> Unit,
    shapes: ButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3Button(onClick, shapes, modifier.handCursor(enabled && !hover), enabled, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3FilledTonalButton(onClick, shown, enabled, shape, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    shapes: ButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3FilledTonalButton(onClick, shapes, shown, enabled, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun DestructiveButton(
    icon: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hover: Boolean = true,
    fill: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val scheme = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = fill, contentColor = scheme.error),
        hover = hover,
    ) {
        Symbol(icon, size = 20.dp)
        Text(label, Modifier.padding(start = 8.dp))
    }
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3OutlinedButton(onClick, shown, enabled, shape, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    shapes: ButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3OutlinedButton(onClick, shapes, shown, enabled, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3TextButton(onClick, modifier.handCursor(enabled && !hover), enabled, shape, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun TextButton(
    onClick: () -> Unit,
    shapes: ButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3TextButton(onClick, shapes, modifier.handCursor(enabled && !hover), enabled, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    shape: Shape = IconButtonDefaults.standardShape,
    content: @Composable () -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3IconButton(onClick, modifier.handCursor(enabled && !hover), enabled, colors.layered(source), source, shape, content)
}

@Composable
fun IconButton(
    onClick: () -> Unit,
    shapes: IconButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3IconButton(onClick, shapes, modifier.handCursor(enabled && !hover), enabled, colors.layered(source), source, content)
}

@Composable
fun FilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3FilledTonalIconButton(onClick, modifier.handCursor(enabled && !hover), enabled, shape, colors.layered(source), source, content)
}

@Composable
fun FilledTonalIconButton(
    onClick: () -> Unit,
    shapes: IconButtonShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = interactionSource.forHover(hover)
    M3FilledTonalIconButton(onClick, shapes, modifier.handCursor(enabled && !hover), enabled, colors.layered(source), source, content)
}

@Composable
fun ToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: ToggleButtonShapes = ToggleButtonDefaults.shapesFor(ButtonDefaults.MinHeight),
    colors: ToggleButtonColors = ToggleButtonDefaults.toggleButtonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3ToggleButton(checked, onCheckedChange, shown, enabled, shapes, colors.layered(source), elevation, border, contentPadding, source, content)
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = FilterChipDefaults.shape,
    colors: SelectableChipColors = FilterChipDefaults.filterChipColors(),
    elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
    border: BorderStroke? = FilterChipDefaults.filterChipBorder(enabled, selected),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
) {
    val source = interactionSource.forHover(hover)
    M3FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier.handCursor(enabled && !hover),
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = shape,
        colors = colors.layered(source),
        elevation = elevation,
        border = border,
        interactionSource = source,
    )
}

@Composable
fun InputChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    avatar: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = InputChipDefaults.shape,
    colors: SelectableChipColors = InputChipDefaults.inputChipColors(),
    elevation: SelectableChipElevation? = InputChipDefaults.inputChipElevation(),
    border: BorderStroke? = InputChipDefaults.inputChipBorder(enabled, selected),
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
) {
    val source = interactionSource.forHover(hover)
    M3InputChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier.handCursor(enabled && !hover),
        enabled = enabled,
        leadingIcon = leadingIcon,
        avatar = avatar,
        trailingIcon = trailingIcon,
        shape = shape,
        colors = colors.layered(source),
        elevation = elevation,
        border = border,
        interactionSource = source,
    )
}

@Composable
fun DropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors = MenuDefaults.itemColors(),
    contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover)
    M3DropdownMenuItem(text, onClick, shown.indication(source, StateLayerIndication), leadingIcon, trailingIcon, enabled, colors, contentPadding, source)
}
