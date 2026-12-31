package app.fresence.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.ClientError
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_app_only
import app.fresence.ui.resources.roompage_failed_denied
import app.fresence.ui.resources.roompage_failed_offline
import app.fresence.ui.resources.roompage_failed_other
import app.fresence.uikit.Disclosed
import app.fresence.uikit.Haptic
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalColumnWidth
import app.fresence.uikit.PressSurface
import app.fresence.uikit.SectionTitle
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fadedAlpha
import app.fresence.uikit.failedTint
import app.fresence.uikit.on
import app.fresence.uikit.position
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val OuterCorner = 24.dp
private val InnerCorner = 6.dp
internal val SettingsRowGap = 2.dp
private const val LOCKED_ALPHA = 0.38f
private val ColumnGap = 16.dp
private val BusySize = 24.dp

enum class GroupPosition(val top: Dp, val bottom: Dp) {
    SINGLE(OuterCorner, OuterCorner),
    FIRST(OuterCorner, InnerCorner),
    MIDDLE(InnerCorner, InnerCorner),
    LAST(InnerCorner, OuterCorner),
    ;

    val shape get() = RoundedCornerShape(top, top, bottom, bottom)
}

fun groupPosition(index: Int, count: Int): GroupPosition = when {
    count == 1 -> GroupPosition.SINGLE
    index == 0 -> GroupPosition.FIRST
    index == count - 1 -> GroupPosition.LAST
    else -> GroupPosition.MIDDLE
}

enum class IconTone { PRIMARY, SECONDARY, TERTIARY, ERROR, NEUTRAL }

@Composable
fun IconTone.colors(): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        IconTone.PRIMARY -> scheme.primaryContainer to scheme.onPrimaryContainer
        IconTone.SECONDARY -> scheme.secondaryContainer to scheme.onSecondaryContainer
        IconTone.TERTIARY -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        IconTone.ERROR -> scheme.errorContainer to scheme.onErrorContainer
        IconTone.NEUTRAL -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun SettingsGroup(title: String? = null, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(SettingsRowGap)) {
        title?.takeIf { it.isNotEmpty() }?.let {
            if (action == null) {
                SectionTitle(it, Modifier.padding(horizontal = 12.dp))
            } else {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(it, Modifier.weight(1f))
                    action()
                }
            }
        }
        content()
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun SettingsItem(
    position: GroupPosition,
    icon: String,
    tone: IconTone,
    title: String,
    summary: String?,
    onClick: (() -> Unit)? = null,
    busy: Boolean = false,
    navigates: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    belowOpen: Boolean? = null,
    container: Color = Color.Unspecified,
    titleColor: Color = Color.Unspecified,
    failed: Boolean = false,
    retry: (() -> Unit)? = null,
    summaryColor: Color = Color.Unspecified,
    selected: Boolean? = null,
    trailing: @Composable () -> Unit = {},
) = SettingsRow(
    position,
    { RowDisc(icon, tone, selected) },
    title,
    { SummaryLine(summary, if (selected == true) MaterialTheme.colorScheme.onSecondaryContainer else summaryColor, failed) },
    onClick,
    busy,
    navigates,
    below,
    if (selected == true) MaterialTheme.colorScheme.secondaryContainer else container,
    trailing,
    titleColor,
    belowOpen,
    failed = failed,
    retry = retry,
)

// The semantics of a child merge into the clickable row, so the row itself reads as selected.
@Composable
private fun RowDisc(icon: String, tone: IconTone, selected: Boolean?) {
    val scheme = MaterialTheme.colorScheme
    Box(if (selected == null) Modifier else Modifier.semantics { this.selected = selected }) {
        IconDisc(icon, if (selected == true) scheme.onSecondaryContainer to scheme.secondaryContainer else tone.colors())
    }
}

@Composable
fun SettingsItem(
    position: GroupPosition,
    leading: @Composable () -> Unit,
    title: String,
    summary: String?,
    onClick: (() -> Unit)? = null,
    container: Color = Color.Unspecified,
    summaryColor: Color = Color.Unspecified,
    failed: Boolean = false,
    retry: (() -> Unit)? = null,
    hover: Boolean = true,
    editor: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) = SettingsRow(
    position, leading, title, { editor?.invoke() ?: SummaryLine(summary, summaryColor, failed) }, onClick, busy = false,
    navigates = false, below = null, container, trailing, failed = failed, retry = retry, hover = hover,
)

@Composable
fun AppOnlyItem(position: GroupPosition, icon: String, title: String) = SettingsItem(
    position,
    icon,
    IconTone.NEUTRAL,
    title,
    stringResource(Res.string.demo_app_only),
    trailing = { Symbol("lock", tint = MaterialTheme.colorScheme.onSurfaceVariant) },
)

@Composable
internal fun IconDisc(icon: String, colors: Pair<Color, Color>) {
    Surface(shape = CircleShape, color = colors.first, contentColor = colors.second) {
        Symbol(icon, Modifier.padding(10.dp), size = 20.dp)
    }
}

@Composable
fun SwitchItem(
    position: GroupPosition,
    icon: String,
    tone: IconTone,
    title: String,
    summary: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onClick: (() -> Unit)? = null,
    failed: Boolean = false,
    retry: (() -> Unit)? = null,
) = SettingsItem(
    position, icon, tone, title, summary, onClick = onClick, failed = failed, retry = retry, trailing = { SettingsSwitch(checked, onCheckedChange) },
)

@Composable
internal fun ClientError?.reasonOr(summary: String?, what: StringResource): String? =
    this?.let { stringResource(what, stringResource(it.shortReason())) } ?: summary

internal fun ClientError.shortReason() = when (this) {
    ClientError.Offline, ClientError.NotSent -> Res.string.roompage_failed_offline
    is ClientError.NotAllowed -> Res.string.roompage_failed_denied
    else -> Res.string.roompage_failed_other
}

@Composable
internal fun RowAction(icon: String, description: String, onClick: () -> Unit) {
    Tooltip(description) {
        IconButton(onClick = onClick, shapes = IconButtonDefaults.shapes()) { Symbol(icon, contentDescription = description) }
    }
}

@Composable
internal fun RetryAction(onClick: () -> Unit) {
    val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    TextButton(onClick = onClick, shapes = ButtonDefaults.shapes(), colors = colors) { Text(stringResource(KitRes.string.action_retry)) }
}

@Composable
private fun SummaryLine(text: String?, color: Color, failed: Boolean) {
    if (text.isNullOrEmpty()) return
    val ink = if (failed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color.takeOrElse { ink })
}

@Composable
@Suppress("ktlint:compose:content-slot-reused")
private fun SettingsRow(
    position: GroupPosition,
    leading: @Composable () -> Unit,
    title: String,
    summary: @Composable () -> Unit,
    onClick: (() -> Unit)?,
    busy: Boolean,
    navigates: Boolean,
    below: (@Composable () -> Unit)?,
    container: Color,
    trailing: @Composable () -> Unit,
    titleColor: Color = Color.Unspecified,
    belowOpen: Boolean? = null,
    failed: Boolean = false,
    retry: (() -> Unit)? = null,
    hover: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val titleInk = if (failed) scheme.onSurface else titleColor
    val headerClick = if (below != null && onClick != null) Modifier.clickable(enabled = !busy, onClick = onClick) else Modifier
    val content: @Composable () -> Unit = {
        Column {
            @Suppress("ktlint:standard:max-line-length")
            val headerPadding = if (below == null ||
                belowOpen != null
            ) {
                Modifier.heightIn(min = 72.dp).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
            } else {
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)
            }
            Row(headerClick.then(headerPadding), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                leading()
                Column(Modifier.weight(1f).fadedAlpha(if (busy) LOCKED_ALPHA else 1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (belowOpen == null) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = titleInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    } else {
                        AnimatedContent(title, transitionSpec = { swapInPlace() }) {
                            Text(it, style = MaterialTheme.typography.titleMedium, color = titleInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    summary()
                }
                when {
                    failed && retry != null -> RetryAction(retry)
                    navigates -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        trailing()
                        Symbol("chevron_right", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> trailing()
                }
            }
            if (belowOpen == null) {
                below?.let { Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) { it() } }
            } else {
                Disclosed(below?.takeIf { belowOpen }) { Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { it() } }
            }
        }
    }
    val normal = container.takeOrElse { scheme.surfaceContainer }
    val color = if (failed) scheme.failedTint(normal) else normal
    val modifier = Modifier.fillMaxWidth()
    if (onClick != null && below == null) {
        PressSurface(onClick, position.shape, color, modifier, enabled = !busy, hover = hover) { content() }
    } else {
        Surface(shape = position.shape, color = color, modifier = modifier) { content() }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun SettingsSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    Switch(checked, onCheckedChange = { on ->
        haptics.play(if (on) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
        onCheckedChange(on)
    })
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
fun SettingsColumn(modifier: Modifier, gap: Dp = ColumnGap, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val kept = LocalPageContext.current.kept()
    LaunchedEffect(kept) { if (kept) scroll.scrollTo(0) }
    Box(modifier.fillMaxSize().verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = LocalColumnWidth.current).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) { content() }
    }
}

@Composable
internal fun BusyLabel(busy: Boolean, label: String, style: TextStyle = LocalTextStyle.current) {
    AnimatedContent(busy, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center, label = "busy_label") { waiting ->
        if (waiting) {
            LoadingIndicator(Modifier.size(BusySize), color = LocalContentColor.current)
        } else {
            Text(label, style = style)
        }
    }
}
