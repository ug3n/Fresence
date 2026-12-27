package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.platform.WideMinWidth
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberCopy
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.theme.Motion

@Composable
fun FactoryScreen(
    state: FactoryState,
    share: ((String) -> Unit)?,
    onBack: () -> Unit,
    onPlace: (MadeTile, String?) -> Unit,
    onRemove: () -> Unit,
    hover: Boolean,
    modifier: Modifier = Modifier,
) {
    val page by state.page.collectAsStateWithLifecycle()
    val runner = LocalRunner.current
    val copy = rememberCopy()
    var removing by remember { mutableStateOf(false) }
    var touring by rememberSaveable { mutableStateOf(false) }
    val sendOut = share ?: { copy(it, false) }
    val events = state.events(onBack) { place(onPlace) }.copy(
        onRemove = { removing = true },
        onCopyTask = { runner.run("factory-task", { state.task() }) { copy(it, false) } },
        onAsk = {
            if (state.page.value.handsOut) {
                runner.run("factory-task", { state.handOut(sendOut) })
            } else {
                runner.run("factory-ask", { state.ask()?.await() })
            }
        },
        onDraw = { agent -> runner.run("factory-draw", { state.drawWith(agent)?.await() }) },
        onRetry = { runner.run("factory-ask", { state.retry()?.await() }) },
        onSendProblem = { runner.run("factory-task", { state.sendProblem(sendOut) }) },
        onTour = state.tour?.let { { touring = true } },
        shares = share != null,
    )
    if (removing) RemoveTileDialog(state.name, onRemove, { removing = false })
    val back = state.backWithin(page)
    BackHandler(enabled = touring || back != null) { if (touring) touring = false else back?.invoke() }
    val surface = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard)
    AnimatedContent(touring, surface, transitionSpec = { fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) }, label = "tour") { open ->
        val tour = state.tour
        if (open && tour != null) TourPage(tour, { touring = false }, hover) else FactoryPages(page, state.text, events, Modifier.fillMaxSize())
    }
}

/** The page as a value. */
@Composable
fun FactoryPages(page: FactoryPage, text: String, events: FactoryEvents, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WideMinWidth
        val landing = remember { Landing() }
        AnimatedContent(
            page,
            Modifier.fillMaxSize(),
            transitionSpec = { fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) },
            contentKey = { if (it is FactoryPage.Handoff) listOf(it.handed, it.refusal != null) else it::class },
            label = "page",
        ) { shown ->
            when (shown) {
                is FactoryPage.Connecting -> ConnectingPage(shown, wide, events)

                is FactoryPage.FirstRequest -> FirstRequestPage(shown, text, wide, landing, events)

                is FactoryPage.Chat -> ChatPage(shown, text, wide, events)

                is FactoryPage.Handoff -> HandoffPage(shown, text, wide, events)

                is FactoryPage.Stage -> {
                    if (wide) WideStagePage(shown, text, landing, events) else FactoryStagePage(shown, text, landing, events)
                    shown.approving?.let { ApprovalSheet(it, events) }
                }

                is FactoryPage.CardAsk, is FactoryPage.CardDone -> Unit
            }
        }
        page.drawers?.let { drawers ->
            if (drawers.choosing) WhoDrawsSheet(drawers.found, events)
            drawers.said?.let { SaidSheet(it, events.onCloseSaid) }
        }
    }
}
