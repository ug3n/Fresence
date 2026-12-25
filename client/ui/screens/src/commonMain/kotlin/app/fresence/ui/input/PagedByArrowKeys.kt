package app.fresence.ui.input

import androidx.compose.foundation.focusable
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import app.fresence.uikit.onArrowKeys
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.launch

@Composable
internal fun Modifier.pagedByArrowKeys(pager: PagerState, focusOnShow: Boolean = true): Modifier {
    val scope = rememberCoroutineScope()
    val flip: (Int) -> Unit = { step ->
        scope.launch { pager.animateScrollToPage((pager.currentPage + step).coerceIn(0, pager.pageCount - 1), animationSpec = Motion.page()) }
    }
    val keys = onArrowKeys(flip).onSideButtons(flip)
    return (if (focusOnShow) keys.focusRequester(rememberFocusOnShow()) else keys).focusable()
}
