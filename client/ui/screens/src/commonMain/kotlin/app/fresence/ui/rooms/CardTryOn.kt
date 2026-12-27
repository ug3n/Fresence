package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.model.PersonCardView
import app.fresence.ui.PageArrow
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.packs_next
import app.fresence.ui.resources.packs_previous
import app.fresence.uikit.PagerDots
import app.fresence.uikit.position
import app.fresence.uikit.scroll.horizontalWheel
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import org.jetbrains.compose.resources.stringResource

internal const val TRY_ON_TAG: String = "try_on"
private const val TURN_SETTLED_PX = 0.5f

@Immutable
data class CardTryOn(val pages: List<PersonCardView>, val page: Int, val arrows: Boolean = false, val onPick: (Int) -> Unit)

@Composable
internal fun rememberCardTryOn(tryOn: TryOnUi?, arrows: Boolean, onPick: (Int) -> Unit): CardTryOn? =
    remember(tryOn, arrows, onPick) { tryOn?.let { CardTryOn(it.pages, it.page, arrows, onPick) } }

@Composable
internal fun rememberTryOnPager(tryOn: CardTryOn): PagerState {
    val count = tryOn.pages.size
    val pager = rememberPagerState(tryOn.page) { count }
    val pick by rememberUpdatedState(tryOn.onPick)
    LaunchedEffect(pager) {
        snapshotFlow { pager.isScrollInProgress to pager.settledPage }.filter { !it.first }.drop(1).collect { pick(it.second) }
    }
    LaunchedEffect(tryOn.page) {
        if (!pager.isScrollInProgress && pager.currentPage != tryOn.page) pager.scrollToPage(tryOn.page)
    }
    return pager
}

@Composable
internal fun TryOnPager(pager: PagerState, page: @Composable (Int) -> Unit) {
    HorizontalPager(
        pager,
        Modifier.bleed(CardPadding).horizontalWheel(pager).testTag(TRY_ON_TAG),
        contentPadding = PaddingValues(horizontal = CardPadding),
        pageSpacing = CardPadding,
        beyondViewportPageCount = 1,
        verticalAlignment = Alignment.Top,
    ) { Column { page(it) } }
}

@Composable
internal fun TryOnDots(pager: PagerState, arrows: Boolean, modifier: Modifier = Modifier) {
    val turns = remember(pager) { MutableSharedFlow<Int>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    LaunchedEffect(pager) { turns.collectLatest { pager.animateScrollToPage(it, animationSpec = Motion.page(TURN_SETTLED_PX)) } }
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        val at = pager.targetPage
        if (arrows) PageArrow("chevron_left", stringResource(Res.string.packs_previous), at > 0) { turns.tryEmit(at - 1) }
        PagerDots(pager.pageCount, { pager.position })
        if (arrows) PageArrow("chevron_right", stringResource(Res.string.packs_next), at < pager.pageCount - 1) { turns.tryEmit(at + 1) }
    }
}
