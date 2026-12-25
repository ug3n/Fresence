package app.fresence.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.action_close
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.WideMinWidth
import app.fresence.ui.platform.desktopLaneWidth
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.dockedSheetSurface
import app.fresence.uikit.theme.lightEdge
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes

private val EditorMaxWidth = 640.dp
private val EditorMinWidth = 360.dp
private val SettingsMinWidth = 340.dp
internal val PaneMargin = 12.dp
private val PaneTop = 8.dp
private val PaneHeader = 52.dp
private val PaneHeadTop = 4.dp
internal val PaneBarTop = PaneTop + (PaneHeader + PaneHeadTop - EditorBarHeight) / 2

@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun EditorPane(
    title: String?,
    contentKey: Any,
    onDismiss: (() -> Unit)?,
    modifier: Modifier,
    pushedOut: PushedOut?,
    onUndoPush: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val swapped = remember { BooleanArray(1) }
    val shown = remember(contentKey) { Animatable(if (swapped[0]) 0f else 1f).also { swapped[0] = true } }
    LaunchedEffect(shown) { shown.animateTo(1f, Motion.swapIn) }
    Surface(
        modifier.fillMaxHeight().padding(top = PaneTop, end = PaneMargin, bottom = PaneMargin),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.dockedSheetSurface,
        border = MaterialTheme.colorScheme.lightEdge(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = PaneHeader).padding(start = 16.dp, end = 4.dp, top = PaneHeadTop),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(title, Modifier.weight(1f), transitionSpec = { swapInPlace() }, contentAlignment = Alignment.CenterStart) {
                    Text(it.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PushedOutUndo(pushedOut, onUndoPush)
                AnimatedVisibility(
                    onDismiss != null,
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                    label = "editor_pane_close",
                ) {
                    val close = stringResource(CardRes.string.action_close)
                    Tooltip(close) {
                        IconButton(onClick = { onDismiss?.invoke() }) { Symbol("close", contentDescription = close) }
                    }
                }
            }
            val still = rememberStillUnderPress()
            CompositionLocalProvider(LocalBringIntoViewSpec provides still) {
                LazyColumn(
                    Modifier.weight(1f).graphicsLayer { alpha = shown.value }.then(still.modifier),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(SheetItemGap),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun settingsPaneWidth(layoutClass: LayoutClass, gallery: Dp): Dp {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    return (windowWidth - gallery - editorWidth(layoutClass)).coerceIn(SettingsMinWidth, gallery)
}

@Composable
private fun roomCardEditorWidth(): Dp {
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    return desktopLaneWidth(windowWidth, density) + EditorPadding * 2
}

@Composable
internal fun widePane(layoutClass: LayoutClass): Dp? {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    if (windowWidth < WideMinWidth) return null
    val grid = if (layoutClass == LayoutClass.DESKTOP) roomCardEditorWidth() - EditorPadding * 2 else EditorMinWidth - EditorPadding * 2
    return grid + PaneGroupInset * 2 + PaneMargin
}

@Composable
internal fun editorWidth(layoutClass: LayoutClass): Dp {
    val gallery = widePane(layoutClass)
    if (gallery != null) {
        val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        val card = if (layoutClass == LayoutClass.DESKTOP) roomCardEditorWidth() else EditorMinWidth
        return minOf(card, windowWidth - gallery - SettingsMinWidth)
    }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val byHeight = windowHeight.coerceIn(EditorMinWidth, EditorMaxWidth)
    return if (layoutClass == LayoutClass.DESKTOP) minOf(roomCardEditorWidth(), byHeight) else byHeight
}
