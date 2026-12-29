package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.platform.WideMinWidth
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.rememberCopy
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.theme.Motion

@Composable
fun FactoryScreen(
    state: FactoryState,
    share: ((String) -> Unit)?,
    onBack: () -> Unit,
    onPlace: (MadeTile, List<String>) -> Unit,
    onRemove: () -> Unit,
    hover: Boolean,
    modifier: Modifier = Modifier,
    onUse: (card: String) -> Unit = {},
    pictures: CardPictures = CardPictures.None,
    correcting: Boolean = false,
) {
    val live by state.page.collectAsStateWithLifecycle()
    var thrown by remember { mutableStateOf<FactoryPage?>(null) }
    val page = thrown ?: live
    val runner = LocalRunner.current
    val copy = rememberCopy()
    var removing by remember { mutableStateOf(false) }
    var touring by rememberSaveable { mutableStateOf(false) }
    val sendOut = share ?: { copy(it, false) }
    val throwAway = {
        val shown = state.page.value
        state.throwAway()?.let { removal ->
            thrown = shown
            runner.run("factory-throw", { removal.await() }) { onBack() }
        }
        Unit
    }
    val events = state.events(onBack) {
        val shown = this.page.value
        if (shown is FactoryPage.CardDone) onUse(shown.card.id) else place(onPlace)
    }.copy(
        onRemove = { if (state.page.value is FactoryPage.CardDone) throwAway() else removing = true },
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
    AskedThrowAway(page, thrown != null, throwAway, state::keepCard)
    val back = state.backWithin(page)
    BackHandler(enabled = touring || back != null) { if (touring) touring = false else back?.invoke() }
    val surface = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard)
    AnimatedContent(touring, surface, transitionSpec = { fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) }, label = "tour") { open ->
        val tour = state.tour
        if (open && tour != null) {
            TourPage(tour, { touring = false }, hover)
        } else {
            FactoryPages(page, state.text, events, Modifier.fillMaxSize(), pictures, correcting)
        }
    }
}

/** The page as a value. */
@Composable
fun FactoryPages(
    page: FactoryPage,
    text: String,
    events: FactoryEvents,
    modifier: Modifier = Modifier,
    pictures: CardPictures = CardPictures.None,
    correcting: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WideMinWidth
        val landing = remember { Landing() }
        KeyedContent(
            page,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { crossing(initialState.value, targetState.value) },
            contentKey = ::contentOf,
            label = "page",
        ) { shown ->
            val handover = CardHandover(landing, transition.targetState == EnterExitState.PostExit && shown.handsOverTo(page), pictures)
            when (shown) {
                is FactoryPage.Connecting -> ConnectingPage(shown, wide, events)

                is FactoryPage.FirstRequest -> FirstRequestPage(shown, text, wide, landing, events)

                is FactoryPage.Chat -> ChatPage(shown, text, wide, events)

                is FactoryPage.Handoff -> HandoffPage(shown, text, wide, events)

                is FactoryPage.Stage -> {
                    if (wide) WideStagePage(shown, text, landing, events) else FactoryStagePage(shown, text, landing, events)
                    shown.approving?.let { key(it) { ApprovalSheet(it, events) } }
                }

                is FactoryPage.CardAsk -> CardAsked(shown, text, wide, handover, events)

                is FactoryPage.CardDone -> CardPlatePage(shown, text, wide, handover, events.forCard(), correcting)
            }
        }
        SideEffect { landing.last = page }
        page.drawers?.let { drawers ->
            if (drawers.choosing) WhoDrawsSheet(drawers.found, events.on(page))
            drawers.said?.let { SaidSheet(it, events.onCloseSaid) }
        }
    }
}

private fun crossing(from: FactoryPage, to: FactoryPage): ContentTransform {
    val enter = if (from.handsOverTo(to)) EnterTransition.None else fadeIn(Motion.disclose())
    return enter togetherWith fadeOut(Motion.disclose())
}

/** Pages with the same key change in place; a new key crosses over. */
private fun contentOf(page: FactoryPage): Any = when (page) {
    is FactoryPage.Handoff -> listOf(page.handed, page.refusal != null)
    is FactoryPage.CardAsk -> listOf(page.wish != null, page.onPlate)
    is FactoryPage.CardDone -> listOf(page::class, page.onPlate)
    is FactoryPage.Connecting, is FactoryPage.FirstRequest, is FactoryPage.Chat, is FactoryPage.Stage -> page::class
}

/** A card that was asked for waits on the page a tile's first request waits on. */
@Composable
private fun CardAsked(page: FactoryPage.CardAsk, text: String, wide: Boolean, handover: CardHandover, events: FactoryEvents) {
    val wish = page.wish
    if (page.onPlate) {
        CardPlatePage(page, text, wide, handover, events.forCard())
    } else if (wish == null) {
        CardAskPage(page, text, events, handover.pictures)
    } else {
        val request = FactoryPage.FirstRequest(page.away, begun = true, wish = wish, drawers = page.drawers)
        FirstRequestPage(request, text, wide, handover.landing, events.forCard(), handover.leaves)
    }
}

@Composable
private fun AskedThrowAway(page: FactoryPage, gone: Boolean, onThrow: () -> Unit, onKeep: () -> Unit) {
    val name = (page as? FactoryPage.CardDone)?.throwing?.takeUnless { gone } ?: return
    ThrowAwayDialog(name, onThrow, onKeep)
}

private fun FactoryEvents.on(page: FactoryPage): FactoryEvents = if (page is FactoryPage.CardAsk || page is FactoryPage.CardDone) forCard() else this

/** A card has no way through a chat, and its pages have no switch once something is asked. */
private fun FactoryEvents.forCard(): FactoryEvents = copy(onDrawByChat = null, onCard = null)
