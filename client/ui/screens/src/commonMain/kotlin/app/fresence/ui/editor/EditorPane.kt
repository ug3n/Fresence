package app.fresence.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import app.fresence.ui.factory.TileJournalState
import app.fresence.ui.layer.inertUnless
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
import kotlin.time.Clock
import app.fresence.card.resources.Res as CardRes

private val EditorMaxWidth = 640.dp
private val EditorMinWidth = 360.dp
internal val PaneMargin = 12.dp
private val PaneTop = 8.dp
private val PaneHeader = 52.dp
private val PaneHeadTop = 4.dp
private const val INERT_ALPHA = 0.38f
internal val PaneBarTop = PaneTop + (PaneHeader + PaneHeadTop - EditorBarHeight) / 2

@Composable
internal fun inertDim(live: Boolean): State<Float> = animateFloatAsState(if (live) 1f else INERT_ALPHA, Motion.disclose(), label = "editor_pane_live")

internal class PaneRows(val gap: Dp = SheetItemGap, val padding: PaddingValues = PaddingValues(bottom = 16.dp), val content: LazyListScope.() -> Unit)

/** What a pane shows: another [key] swaps the rows in place, [actions] stand before the cross, [over] floats on them, [foot] stands under them. */
internal class PaneFace(
    val title: String?,
    val key: Any,
    val list: LazyListState,
    val close: (() -> Unit)?,
    val rows: PaneRows,
    val head: @Composable () -> Unit = {},
    val actions: @Composable () -> Unit = {},
    val over: @Composable BoxScope.() -> Unit = {},
    val foot: @Composable () -> Unit = {},
)

internal typealias JournalFace = @Composable (state: TileJournalState, clock: Clock, onClose: () -> Unit) -> PaneFace

/** How the journal of a tile opens: as a page of its own on a phone, as the [face] of a pane beside the card in a wide window. */
class JournalLinks internal constructor(internal val openPage: (tile: String) -> Unit, internal val face: JournalFace)

@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun EditorPane(
    face: PaneFace,
    modifier: Modifier,
    pushedOut: PushedOut? = null,
    onUndoPush: () -> Unit = {},
    tabs: @Composable () -> Unit = {},
    live: Boolean = true,
) {
    val usable = rememberUpdatedState(live)
    val dim by inertDim(live)
    val swapped = remember { BooleanArray(1) }
    val shown = remember(face.key) { Animatable(if (swapped[0]) 0f else 1f).also { swapped[0] = true } }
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
                AnimatedContent(face.title, Modifier.weight(1f), transitionSpec = { swapInPlace() }, contentAlignment = Alignment.CenterStart) {
                    if (it == null) tabs() else Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PushedOutUndo(pushedOut, onUndoPush)
                face.actions()
                AnimatedVisibility(
                    face.close != null,
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                    label = "editor_pane_close",
                ) {
                    PaneClose { face.close?.invoke() }
                }
            }
            face.head()
            val still = rememberStillUnderPress()
            CompositionLocalProvider(LocalBringIntoViewSpec provides still) {
                key(face.key) {
                    Box(Modifier.weight(1f).inertUnless(usable).graphicsLayer { alpha = shown.value * dim }) {
                        LazyColumn(
                            Modifier.fillMaxSize().then(still.modifier),
                            face.list,
                            contentPadding = face.rows.padding,
                            verticalArrangement = Arrangement.spacedBy(face.rows.gap),
                            content = face.rows.content,
                        )
                        face.over(this)
                    }
                    Box(Modifier.inertUnless(usable).graphicsLayer { alpha = shown.value * dim }) { face.foot() }
                }
            }
        }
    }
}

@Composable
internal fun PaneClose(onClick: () -> Unit) {
    val close = stringResource(CardRes.string.action_close)
    Tooltip(close) {
        IconButton(onClick = onClick) { Symbol("close", contentDescription = close) }
    }
}

@Composable
private fun roomCardEditorWidth(): Dp {
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    return desktopLaneWidth(windowWidth, density) + EditorPadding * 2
}

internal fun hasTwoZones(layoutClass: LayoutClass, windowWidth: Dp) = layoutClass == LayoutClass.DESKTOP || windowWidth >= WideMinWidth

@Composable
internal fun widePane(layoutClass: LayoutClass): Dp? {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    if (!hasTwoZones(layoutClass, windowWidth)) return null
    val grid = if (layoutClass == LayoutClass.DESKTOP) roomCardEditorWidth() - EditorPadding * 2 else EditorMinWidth - EditorPadding * 2
    return grid + PaneGroupInset * 2 + PaneMargin
}

@Composable
internal fun editorWidth(layoutClass: LayoutClass): Dp {
    val gallery = widePane(layoutClass)
    if (gallery != null) {
        val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        val card = if (layoutClass == LayoutClass.DESKTOP) roomCardEditorWidth() else EditorMinWidth
        return minOf(card, windowWidth - gallery)
    }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val byHeight = windowHeight.coerceIn(EditorMinWidth, EditorMaxWidth)
    return if (layoutClass == LayoutClass.DESKTOP) minOf(roomCardEditorWidth(), byHeight) else byHeight
}
