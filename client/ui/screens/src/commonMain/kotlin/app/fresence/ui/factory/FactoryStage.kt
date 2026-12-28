package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneColor
import app.fresence.card.scene.sceneOf
import app.fresence.model.scene.TileSize
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_agent_draws
import app.fresence.ui.resources.factory_agent_failed
import app.fresence.ui.resources.factory_improving
import app.fresence.ui.resources.factory_looked_over
import app.fresence.ui.resources.factory_on_your_computer
import app.fresence.ui.resources.factory_refused
import app.fresence.ui.resources.factory_refused_why
import app.fresence.ui.resources.factory_try_again
import app.fresence.ui.resources.factory_version
import app.fresence.ui.resources.factory_version_after
import app.fresence.ui.resources.factory_version_before
import app.fresence.ui.resources.factory_waiting
import app.fresence.ui.resources.factory_wish_waits
import app.fresence.ui.resources.factory_working
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.inset
import app.fresence.uikit.position
import app.fresence.uikit.scroll.horizontalWheel
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Scene
import org.jetbrains.compose.resources.stringResource
import kotlin.math.absoluteValue

private val TILE_CORNER = 38.dp
private const val SIDE_SCALE = 0.6f
private val PAGE_GAP = 16.dp
private const val WORK_OVER_TILE = 1.34f
private val STATUS_GAP = 16.dp
private val STATUS_GAP_AT_WORK = 40.dp
private const val INDICATOR_OVER_SHAPE = 1.26f
internal const val WIDE_GROWTH = 1.7f

internal fun heroSize(size: TileSize): DpSize = when {
    size.cols >= 4 && size.rows >= 2 -> DpSize(380.dp, 185.dp)
    size.cols >= 4 -> DpSize(380.dp, 88.dp)
    size.rows >= 2 -> DpSize(284.dp, 284.dp)
    size.cols >= 2 -> DpSize(284.dp, 134.dp)
    else -> DpSize(168.dp, 168.dp)
}

private fun DpSize.within(width: Dp, height: Dp): DpSize = this * minOf(1f, width / this.width, height.coerceAtLeast(48.dp) / this.height)

private operator fun DpSize.times(factor: Float) = DpSize(width * factor, height * factor)

/** The tile on its versions pages, the status line under it, the step between versions and in a wide window the ask field. */
@Composable
internal fun TileStage(
    page: FactoryPage.Stage,
    landing: Landing,
    events: FactoryEvents,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    below: @Composable () -> Unit = {},
) {
    val count = page.versions.size.coerceAtLeast(1)
    val shown = page.versions.indexOfFirst { it.number == page.shown }.coerceAtLeast(0)
    val pager = rememberPagerState(shown) { count }
    FollowPages(pager, page, shown, events)
    val working = STATUS_GAP_AT_WORK * if (wide) WIDE_GROWTH else 1f
    val gap by animateDpAsState(if (page.atWork) working else STATUS_GAP, Motion.panel(Dp.VisibilityThreshold), label = "statusGap")
    Column(if (wide) modifier.fillMaxSize() else modifier.fillMaxSize().clipToBounds(), Arrangement.Center, Alignment.CenterHorizontally) {
        TileBox(pager, page, wide, Modifier.weight(1f, fill = false).landsFrom(landing))
        StatusLine(page.line, page.drawers, events, Modifier.inset(top = { gap }).padding(horizontal = 24.dp))
        VersionStep(page, shown, pager.currentPage, events)
        below()
    }
}

/** Names the version on the page and steps to the ones beside it; nothing to step to, nothing shown. */
@Composable
private fun VersionStep(page: FactoryPage.Stage, shown: Int, passing: Int, events: FactoryEvents) {
    val count = page.versions.size
    AnimatedVisibility(
        count > 1 && !page.line.offersDrawing,
        enter = fadeIn(Motion.disclose()) + expandVertically(Motion.disclose()),
        exit = fadeOut(Motion.disclose()) + shrinkVertically(Motion.disclose()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepArrow("chevron_left", stringResource(Res.string.factory_version_before), page.beside(shown - 1), events)
            Text(
                stringResource(Res.string.factory_version, passing.coerceIn(0, count - 1) + 1, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StepArrow("chevron_right", stringResource(Res.string.factory_version_after), page.beside(shown + 1), events)
        }
    }
}

private val FactoryLine.offersDrawing: Boolean get() = this == FactoryLine.Unclaimed || this is FactoryLine.GaveUp

private fun FactoryPage.Stage.beside(index: Int): Int? = versions.getOrNull(index)?.number?.takeUnless { working }

@Composable
private fun StepArrow(symbol: String, description: String, version: Int?, events: FactoryEvents) = Tooltip(description) {
    IconButton({ version?.let(events.onTurn) }, enabled = version != null) { Symbol(symbol, contentDescription = description) }
}

@Composable
private fun TileBox(pager: PagerState, page: FactoryPage.Stage, wide: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), Alignment.Center) {
        val target = heroSize(page.size) * if (wide) WIDE_GROWTH else 1f
        val width by animateDpAsState(target.width, Motion.panel(Dp.VisibilityThreshold), label = "tileWidth")
        val height by animateDpAsState(target.height, Motion.panel(Dp.VisibilityThreshold), label = "tileHeight")
        val tile = DpSize(width, height).within(maxWidth - 32.dp, maxHeight)
        val side = (maxWidth - tile.width) / 2
        Box(Modifier.fillMaxWidth(), Alignment.Center) {
            Box(Modifier.matchParentSize().wrapContentSize(Alignment.Center, unbounded = true)) {
                val plate = page.shown?.let(page.scenes::get)?.let(::sceneOf)?.let { sceneColor(it.plate, MaterialTheme.colorScheme) }
                    ?: MaterialTheme.colorScheme.surfaceContainerHigh
                WorkShape(page.atWork, minOf(tile.width, tile.height) * WORK_OVER_TILE, plate)
            }
            VersionPages(pager, page, tile, side.coerceAtLeast(0.dp), beside = !wide)
        }
    }
}

@Composable
private fun FollowPages(pager: PagerState, page: FactoryPage.Stage, shown: Int, events: FactoryEvents) {
    LaunchedEffect(shown, page.versions.size) {
        if (pager.position != shown.toFloat()) pager.animateScrollToPage(shown, animationSpec = Motion.page(0.5f))
    }
    val versions by rememberUpdatedState(page.versions)
    val current by rememberUpdatedState(page.shown)
    val turn by rememberUpdatedState(events.onTurn)
    LaunchedEffect(pager) {
        var settled = pager.settledPage
        snapshotFlow { pager.settledPage }.collect { at ->
            if (at == settled) return@collect
            settled = at
            versions.getOrNull(at)?.number?.takeIf { it != current }?.let(turn)
        }
    }
}

@Composable
private fun VersionPages(pager: PagerState, page: FactoryPage.Stage, tile: DpSize, side: Dp, beside: Boolean) {
    val peeks = beside && page.size.cols == 2 && page.size.rows == 2 && !page.atWork
    val besideAlpha by animateFloatAsState(if (peeks) 1f else 0f, label = "beside")
    HorizontalPager(
        state = pager,
        modifier = if (page.working) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().horizontalWheel(pager),
        pageSize = PageSize.Fixed(tile.width),
        contentPadding = PaddingValues(horizontal = side),
        pageSpacing = PAGE_GAP,
        beyondViewportPageCount = 1,
        userScrollEnabled = !page.working,
        key = { page.versions.getOrNull(it)?.number ?: 0 },
    ) { index ->
        val scene = page.versions.getOrNull(index)?.let { page.scenes[it.number] }
        val away = { pager.position - index }
        FactoryTile(
            scene,
            Modifier.size(tile).graphicsLayer {
                val off = away()
                val part = off.absoluteValue.coerceAtMost(1f)
                val scale = lerp(1f, SIDE_SCALE, part)
                scaleX = scale
                scaleY = scale
                alpha = lerp(1f, besideAlpha, part)
                transformOrigin = TransformOrigin(if (off > 0f) 1f else 0f, 0.5f)
            },
        )
    }
}

@Composable
internal fun FactoryTile(
    scene: Scene?,
    modifier: Modifier = Modifier,
    corner: Dp = TILE_CORNER,
    plate: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    Box(modifier.clip(RoundedCornerShape(corner)).background(plate)) {
        val drawn = remember(scene) { scene?.let(::sceneOf) }
        if (drawn != null) SceneTile(drawn, Modifier.fillMaxSize(), turnable = false)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WorkShape(working: Boolean, size: Dp, color: Color = MaterialTheme.colorScheme.primary) {
    AnimatedVisibility(working, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
        LoadingIndicator(Modifier.requiredSize(size * INDICATOR_OVER_SHAPE), color = color)
    }
}

@Composable
private fun StatusLine(line: FactoryLine, drawers: Drawers?, events: FactoryEvents, modifier: Modifier = Modifier) {
    AnimatedContent(
        line,
        modifier.heightIn(min = 48.dp),
        transitionSpec = { fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) using SizeTransform(clip = false) },
        contentAlignment = Alignment.Center,
        label = "status",
    ) { shown ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Words(shown.status())
            shown.why()?.let { Why(it) }
            if (shown.offersDrawing) {
                drawers?.let { DrawSteps(it, events, Modifier.padding(top = 8.dp)) }
            }
            if (shown is FactoryLine.GaveUp || shown is FactoryLine.Drawing && shown.silent) SaidButton(events)
            if (shown is FactoryLine.Improving && shown.note.isNotEmpty()) Why(shown.note)
            if (shown == FactoryLine.Failed) {
                Why(stringResource(Res.string.factory_refused_why))
                RetryButton(events.onRetry, Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun FactoryLine.status(): String = when (this) {
    is FactoryLine.Note -> text
    FactoryLine.Working -> stringResource(Res.string.factory_working)
    FactoryLine.Waiting -> stringResource(Res.string.factory_waiting)
    FactoryLine.Away -> stringResource(Res.string.factory_on_your_computer)
    is FactoryLine.Improving -> stringResource(if (looking) Res.string.factory_looked_over else Res.string.factory_improving)
    FactoryLine.Failed -> stringResource(Res.string.factory_refused)
    FactoryLine.Unclaimed, is FactoryLine.Busy -> stringResource(Res.string.factory_wish_waits)
    is FactoryLine.Drawing -> stringResource(Res.string.factory_agent_draws, agent)
    is FactoryLine.GaveUp -> stringResource(Res.string.factory_agent_failed, agent)
}

@Composable
private fun Why(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RetryButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick, modifier) {
        Symbol("refresh", Modifier.padding(end = 8.dp), size = 20.dp)
        Text(stringResource(Res.string.factory_try_again))
    }
}

@Composable
private fun Words(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
