package app.fresence.card.media

import androidx.compose.animation.core.animate
import androidx.compose.foundation.pager.LazyLayoutScrollScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.tile.SeriesItem
import kotlin.math.roundToInt
import kotlin.math.sign

// One pitch to the target from wherever the pager is: the pager jumps beside the target, and the pages there draw the posts that were on screen.
@Stable
internal class PageSlide(val to: Int, val from: Int, drawnNow: Map<String, SeriesItem>) {
    private var standIns by mutableStateOf(drawnNow)

    val drawn: Map<String, SeriesItem> get() = standIns

    suspend fun run(pager: PagerState, items: () -> List<SeriesItem>) = pager.scroll {
        with(pager) { updateTargetPage(to) }
        val pitch = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
        val offset = (pager.currentPageOffsetFraction * pitch).roundToInt()
        val start = slideStart(items(), standIns, pager.currentPage, to)
        standIns = start.standIns
        if (start.page != pager.currentPage) LazyLayoutScrollScope(pager, this).snapToItem(start.page, offset)
        var moved = 0f
        animate(0f, (to - start.page) * pitch - offset.toFloat(), animationSpec = LandingSpring) { at, _ -> moved += scrollBy(at - moved) }
    }
}

internal class SlideStart(val page: Int, val standIns: Map<String, SeriesItem>)

internal fun slideStart(items: List<SeriesItem>, drawn: Map<String, SeriesItem>, at: Int, to: Int): SlideStart {
    fun drawnOn(page: Int): SeriesItem? = items.getOrNull(page)?.let { drawn[it.id] ?: it }
    val left = drawnOn(at)
    val leftPage = items.indexOfFirst { it.id == left?.id }.takeIf { it >= 0 } ?: at
    val page = to - (to - leftPage).sign
    val standIns = (-1..1).filter { page + it != to }.mapNotNull { by ->
        val own = items.getOrNull(page + by) ?: return@mapNotNull null
        drawnOn(at + by)?.takeIf { it.id != own.id && (by == 0 || it.id != left?.id) }?.let { own.id to it }
    }
    return SlideStart(page, standIns.toMap())
}

internal fun pageDrawing(items: List<SeriesItem>, standIns: Map<String, SeriesItem>, id: String): Int {
    val standIn = items.indexOfFirst { standIns[it.id]?.id == id }
    return if (standIn >= 0) standIn else items.indexOfFirst { it.id == id && it.id !in standIns }
}
