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
    modifier: Modifier = Modifier,
) {
    val page by state.page.collectAsStateWithLifecycle()
    val runner = LocalRunner.current
    val copy = rememberCopy()
    var removing by remember { mutableStateOf(false) }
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
        onRetry = { runner.run("factory-ask", { state.retry()?.await() }) },
        onSendProblem = { runner.run("factory-task", { state.sendProblem(sendOut) }) },
        shares = share != null,
    )
    if (removing) RemoveTileDialog(state.name, onRemove, { removing = false })
    val back = state.backWithin(page)
    BackHandler(enabled = back != null) { back?.invoke() }
    FactoryPages(
        page,
        state.text,
        events,
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard),
    )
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
                is FactoryPage.Intro -> IntroPage(shown, wide, events)

                is FactoryPage.Connecting -> ConnectingPage(shown, wide, events)

                is FactoryPage.FirstRequest -> FirstRequestPage(shown, text, wide, landing, events)

                is FactoryPage.Chat -> ChatPage(shown, text, wide, events)

                is FactoryPage.Handoff -> HandoffPage(shown, text, wide, events)

                is FactoryPage.Stage -> {
                    if (wide) WideStagePage(shown, text, landing, events) else FactoryStagePage(shown, text, landing, events)
                    shown.approving?.let { ApprovalSheet(it, events) }
                }
            }
        }
    }
}
