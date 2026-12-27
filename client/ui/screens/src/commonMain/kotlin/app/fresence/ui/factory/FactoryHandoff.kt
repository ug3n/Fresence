package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_answer_note
import app.fresence.ui.resources.factory_answer_title
import app.fresence.ui.resources.factory_checking_note
import app.fresence.ui.resources.factory_checking_title
import app.fresence.ui.resources.factory_copy_problem
import app.fresence.ui.resources.factory_copy_task
import app.fresence.ui.resources.factory_first_hint
import app.fresence.ui.resources.factory_handoff_note
import app.fresence.ui.resources.factory_intro_title
import app.fresence.ui.resources.factory_on_computer
import app.fresence.ui.resources.factory_paste_answer
import app.fresence.ui.resources.factory_pasted_task_note
import app.fresence.ui.resources.factory_pasted_task_title
import app.fresence.ui.resources.factory_problem_note
import app.fresence.ui.resources.factory_problem_title
import app.fresence.ui.resources.factory_send_again
import app.fresence.ui.resources.factory_send_problem
import app.fresence.ui.resources.factory_send_problem_note
import app.fresence.ui.resources.factory_send_task
import app.fresence.ui.resources.factory_task_copied
import app.fresence.ui.resources.factory_task_copied_note
import app.fresence.uikit.rememberPaste
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A device that cannot serve an agent hands the task to an AI app of its own and takes the answer from the clipboard. */
@Composable
internal fun HandoffPage(page: FactoryPage.Handoff, text: String, wide: Boolean, events: FactoryEvents) {
    when {
        page.refusal != null -> ProblemStep(page, wide, events)
        page.handed -> AnswerStep(page, wide, events)
        else -> IdeaStep(page, text, wide, events)
    }
}

@Composable
private fun IdeaStep(page: FactoryPage.Handoff, text: String, wide: Boolean, events: FactoryEvents) = StartFrame(
    events.onBack,
    events.onTour,
    stringResource(Res.string.factory_intro_title),
    stringResource(Res.string.factory_handoff_note),
    hero = { Examples(page.examples, it) },
    gathered = wide,
    onCard = events.onCard,
) {
    AskField(text, stringResource(Res.string.factory_first_hint), events, sends = false)
    BigButton(
        stringResource(if (events.shares) Res.string.factory_send_task else Res.string.factory_copy_task),
        events.onAsk,
        events.outIcon,
        enabled = text.isNotBlank(),
    )
    QuietButton(stringResource(Res.string.factory_on_computer), events.onConnect)
}

@Composable
private fun AnswerStep(page: FactoryPage.Handoff, wide: Boolean, events: FactoryEvents) {
    val paste = rememberPaste(events.onPaste)
    StartFrame(
        events.onCloseChat,
        events.onTour,
        page.titleOr(if (events.shares) Res.string.factory_answer_title else Res.string.factory_task_copied),
        page.noteOr(if (events.shares) Res.string.factory_answer_note else Res.string.factory_task_copied_note),
        hero = { BlankTile(it) },
        gathered = wide,
    ) {
        BigButton(stringResource(Res.string.factory_paste_answer), paste, "content_paste", working = page.checking)
        TonalButton(
            stringResource(if (events.shares) Res.string.factory_send_again else Res.string.factory_copy_task),
            events.onAsk,
            events.outIcon,
        )
    }
}

@Composable
private fun ProblemStep(page: FactoryPage.Handoff, wide: Boolean, events: FactoryEvents) {
    val paste = rememberPaste(events.onPaste)
    val task = page.refusal is Refusal.Task
    val nothingWrong = page.refusal?.standing == null
    StartFrame(
        events.onCloseChat,
        events.onTour,
        page.titleOr(if (task) Res.string.factory_pasted_task_title else Res.string.factory_problem_title),
        page.noteOr(
            when {
                task -> Res.string.factory_pasted_task_note
                events.shares -> Res.string.factory_send_problem_note
                else -> Res.string.factory_problem_note
            },
        ),
        hero = { BlankTile(it) },
        gathered = wide,
    ) {
        BigButton(
            stringResource(
                when {
                    nothingWrong -> if (events.shares) Res.string.factory_send_again else Res.string.factory_copy_task
                    events.shares -> Res.string.factory_send_problem
                    else -> Res.string.factory_copy_problem
                },
            ),
            if (nothingWrong) events.onAsk else events.onSendProblem,
            events.outIcon,
        )
        TonalButton(stringResource(Res.string.factory_paste_answer), paste, "content_paste", working = page.checking)
    }
}

private val FactoryEvents.outIcon: String get() = if (shares) "share" else "content_copy"

@Composable
private fun FactoryPage.Handoff.titleOr(rest: StringResource) = stringResource(if (checking) Res.string.factory_checking_title else rest)

@Composable
private fun FactoryPage.Handoff.noteOr(rest: StringResource) = stringResource(if (checking) Res.string.factory_checking_note else rest)
