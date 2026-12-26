package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.TileAgentState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_agent_here
import app.fresence.ui.resources.factory_agent_other
import app.fresence.ui.resources.factory_agent_request
import app.fresence.ui.resources.factory_by_chat
import app.fresence.ui.resources.factory_cancel
import app.fresence.ui.resources.factory_chat_hint
import app.fresence.ui.resources.factory_chat_note
import app.fresence.ui.resources.factory_chat_title
import app.fresence.ui.resources.factory_checking_note
import app.fresence.ui.resources.factory_checking_title
import app.fresence.ui.resources.factory_command_note
import app.fresence.ui.resources.factory_connect
import app.fresence.ui.resources.factory_copy_command
import app.fresence.ui.resources.factory_copy_problem
import app.fresence.ui.resources.factory_copy_request
import app.fresence.ui.resources.factory_copy_settings
import app.fresence.ui.resources.factory_copy_task
import app.fresence.ui.resources.factory_disconnect
import app.fresence.ui.resources.factory_intro_note
import app.fresence.ui.resources.factory_intro_title
import app.fresence.ui.resources.factory_open_note
import app.fresence.ui.resources.factory_open_title
import app.fresence.ui.resources.factory_paste_answer
import app.fresence.ui.resources.factory_port_note
import app.fresence.ui.resources.factory_port_title
import app.fresence.ui.resources.factory_problem_note
import app.fresence.ui.resources.factory_problem_title
import app.fresence.ui.resources.factory_settings_note
import app.fresence.ui.resources.factory_understood
import app.fresence.ui.resources.factory_waiting
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.FilterChip
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberCopy
import app.fresence.uikit.rememberPaste
import app.fresence.uikit.theme.MonoFamily
import fresence.content.v1.Scene
import org.jetbrains.compose.resources.stringResource

private val HERO_HEIGHT = 344.dp
private val HERO_LEAST = 96.dp
private val SIDE_TILE = 170.dp
private val CENTER_TILE = 284.dp
private val WAITING_SHAPE = 270.dp
private const val HIDDEN_TOKEN = "••••••"

private enum class Copied { SETUP, REQUEST, TASK }

/** What a wide window keeps in the middle of a step whose own words go into the column with its actions. */
internal class Lead(val title: String, val note: String, val hero: @Composable (Modifier) -> Unit)

@Composable
internal fun IntroPage(page: FactoryPage.Intro, wide: Boolean, events: FactoryEvents) {
    StartFrame(
        events.onBack,
        events.onTour,
        stringResource(Res.string.factory_intro_title),
        stringResource(Res.string.factory_intro_note),
        hero = { Examples(page.examples, it) },
        gathered = wide,
    ) {
        BigButton(stringResource(Res.string.factory_connect), events.onConnect)
        QuietButton(stringResource(Res.string.factory_by_chat), events.onChat)
    }
}

@Composable
internal fun ConnectingPage(page: FactoryPage.Connecting, wide: Boolean, events: FactoryEvents) {
    val beside = Lead(stringResource(Res.string.factory_intro_title), stringResource(Res.string.factory_intro_note)) {
        Examples(page.examples, it)
    }
    val lead = beside.takeIf { wide }
    when (val host = page.host) {
        null -> StartFrame(
            events.onCancel,
            events.onTour,
            stringResource(Res.string.factory_open_title),
            stringResource(Res.string.factory_open_note),
            hero = { Waiting("computer", it) },
            lead = lead,
        ) {
            TonalButton(stringResource(Res.string.factory_understood), events.onCancel)
        }

        is TileAgentState.PortTaken -> StartFrame(
            events.onCancel,
            events.onTour,
            stringResource(Res.string.factory_port_title, host.port),
            stringResource(Res.string.factory_port_note),
            hero = { Waiting("error", it) },
            lead = lead,
        ) {
            BigButton(stringResource(Res.string.factory_connect), events.onConnect)
            TonalButton(stringResource(Res.string.factory_cancel), events.onCancel)
        }

        is TileAgentState.Serving -> ServingPage(page, host, lead, events)

        TileAgentState.Off -> StartFrame(
            events.onCancel,
            events.onTour,
            stringResource(Res.string.factory_waiting),
            "",
            hero = { Waiting("terminal", it) },
            lead = lead,
        ) {
            TonalButton(stringResource(Res.string.factory_cancel), events.onCancel)
        }
    }
}

/** The token is copied but never drawn, so no screenshot or semantics tree carries it. */
@Composable
private fun ServingPage(page: FactoryPage.Connecting, host: TileAgentState.Serving, lead: Lead?, events: FactoryEvents) {
    val copy = rememberCopy()
    val copied = rememberAnswer<Copied> { CopiedHold }
    val request = stringResource(Res.string.factory_agent_request)
    val setup = page.program.setup
    val known = page.program.name != null
    StartFrame(
        events.onCancel,
        events.onTour,
        stringResource(if (page.connected) Res.string.factory_agent_here else Res.string.factory_waiting),
        stringResource(if (known) Res.string.factory_command_note else Res.string.factory_settings_note),
        hero = { if (page.connected) BlankTile(it) else Waiting("terminal", it) },
        lead = lead,
    ) {
        Programs(page.program, events.onProgram)
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerHighest) {
            Text(
                setup(AgentTask(host.url, HIDDEN_TOKEN, request)),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = MonoFamily,
            )
        }
        BigButton(
            stringResource(if (known) Res.string.factory_copy_command else Res.string.factory_copy_settings),
            {
                copy(setup(AgentTask(host.url, host.token, request)), true)
                copied.show(Copied.SETUP)
            },
            copied = copied.value == Copied.SETUP,
        )
        if (!known) {
            TonalButton(
                stringResource(Res.string.factory_copy_request),
                {
                    copy(request, false)
                    copied.show(Copied.REQUEST)
                },
                copied = copied.value == Copied.REQUEST,
            )
        }
        QuietButton(stringResource(Res.string.factory_disconnect), events.onDisconnect)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Programs(chosen: AgentProgram, onProgram: (AgentProgram) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (program in AGENTS) {
            FilterChip(
                selected = program === chosen,
                onClick = { onProgram(program) },
                label = { Text(program.name ?: stringResource(Res.string.factory_agent_other)) },
            )
        }
    }
}

@Composable
internal fun ChatPage(page: FactoryPage.Chat, text: String, wide: Boolean, events: FactoryEvents) {
    val paste = rememberPaste(events.onPaste)
    val copied = rememberAnswer<Copied> { CopiedHold }
    val problem = page.problem
    StartFrame(
        events.onCloseChat,
        events.onTour,
        stringResource(
            when {
                page.checking -> Res.string.factory_checking_title
                problem == null -> Res.string.factory_chat_title
                else -> Res.string.factory_problem_title
            },
        ),
        stringResource(
            when {
                page.checking -> Res.string.factory_checking_note
                problem == null -> Res.string.factory_chat_note
                else -> Res.string.factory_problem_note
            },
        ),
        hero = { if (page.examples.isEmpty()) BlankTile(it) else Examples(page.examples, it) },
        gathered = wide,
    ) {
        if (problem == null) {
            AskField(text, stringResource(Res.string.factory_chat_hint), events, sends = false)
            BigButton(
                stringResource(Res.string.factory_copy_task),
                {
                    events.onCopyTask()
                    copied.show(Copied.TASK)
                },
                copied = copied.value == Copied.TASK,
            )
        } else {
            CopyProblemButton(problem)
        }
        TonalButton(stringResource(Res.string.factory_paste_answer), paste, "content_paste", working = page.checking)
    }
}

@Composable
internal fun CopyProblemButton(problem: String) {
    val copy = rememberCopy()
    val copied = rememberAnswer<Unit> { CopiedHold }
    BigButton(
        stringResource(Res.string.factory_copy_problem),
        {
            copy(problem, false)
            copied.show(Unit)
        },
        copied = copied.value != null,
    )
}

/**
 * The bar, the tile with its words in the middle and the actions at the bottom, or right under the words when `gathered`.
 * With a `lead` the step itself is in the card beside it.
 */
@Composable
internal fun StartFrame(
    onBack: () -> Unit,
    onTour: (() -> Unit)?,
    title: String,
    note: String,
    hero: @Composable (Modifier) -> Unit,
    lead: Lead? = null,
    gathered: Boolean = false,
    actions: @Composable ColumnScope.() -> Unit,
) {
    if (lead == null) {
        Column(Modifier.fillMaxSize()) {
            FactoryBar(onBack, onTour = onTour)
            Magnified(Modifier.fillMaxWidth().weight(1f)) {
                Steps(title, note, hero, Modifier.fillMaxSize(), gathered) {
                    Column(Modifier.widthIn(max = ASK_WIDTH).padding(16.dp), Arrangement.spacedBy(8.dp), content = actions)
                }
            }
        }
        return
    }
    val card = @Composable {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
    WideFrame({ FactoryBar(onBack, onTour = onTour) }, card) { Steps(lead.title, lead.note, lead.hero, it) }
}

/** The tile gives way first; when the words and the actions still do not fit, the whole scrolls. */
@Composable
private fun Steps(
    title: String,
    note: String,
    hero: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    gathered: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier) {
        val viewport = constraints.maxHeight
        Layout(
            content = {
                Box { hero(Modifier) }
                StepWords(title, note)
                Box { actions() }
            },
            modifier = Modifier.verticalScroll(rememberScrollState()),
        ) { (tile, words, buttons), constraints ->
            val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
            val said = words.measure(loose)
            val acted = buttons.measure(loose)
            val left = viewport - said.height - acted.height
            val drawn = tile.measure(loose.copy(maxHeight = left.coerceAtLeast(HERO_LEAST.roundToPx())))
            val height = maxOf(viewport, drawn.height + said.height + acted.height)
            val top = (height - acted.height - drawn.height - said.height) / 2
            val below = top + drawn.height + said.height
            layout(constraints.maxWidth, height) {
                drawn.placeRelative((constraints.maxWidth - drawn.width) / 2, top)
                said.placeRelative((constraints.maxWidth - said.width) / 2, top + drawn.height)
                acted.placeRelative((constraints.maxWidth - acted.width) / 2, if (gathered) below else height - acted.height)
            }
        }
    }
}

@Composable
internal fun StepWords(title: String, note: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            note,
            Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HeroBox(size: Dp, modifier: Modifier = Modifier, content: @Composable (Float) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(max = HERO_HEIGHT), Alignment.Center) {
        content(minOf(1f, maxWidth / size, maxHeight.coerceAtLeast(48.dp) / size))
    }
}

@Composable
internal fun Examples(scenes: List<Scene>, modifier: Modifier = Modifier) {
    HeroBox(CENTER_TILE, modifier) { fit ->
        Row(Modifier.wrapContentSize(unbounded = true), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            FactoryTile(scenes.getOrNull(1), Modifier.size(SIDE_TILE * fit))
            FactoryTile(scenes.getOrNull(0), Modifier.size(CENTER_TILE * fit))
            FactoryTile(scenes.getOrNull(2), Modifier.size(SIDE_TILE * fit))
        }
    }
}

@Composable
internal fun BlankTile(modifier: Modifier = Modifier) {
    HeroBox(CENTER_TILE, modifier) { fit ->
        val colors = MaterialTheme.colorScheme
        Box(Modifier.size(CENTER_TILE * fit).background(colors.surfaceContainerHigh, RoundedCornerShape(38.dp)), Alignment.Center) {
            Symbol("design_services", size = 96.dp * fit, tint = colors.primary)
        }
    }
}

@Composable
private fun Waiting(icon: String, modifier: Modifier = Modifier) {
    HeroBox(WAITING_SHAPE, modifier) { fit ->
        Box(contentAlignment = Alignment.Center) {
            WorkShape(working = true, WAITING_SHAPE * fit, MaterialTheme.colorScheme.secondaryContainer)
            Symbol(icon, size = 112.dp * fit, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
internal fun BigButton(text: String, onClick: () -> Unit, icon: String? = null, copied: Boolean? = null, working: Boolean = false, enabled: Boolean = true) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled && !working) { ButtonWords(text, icon, copied, working) }
}

@Composable
internal fun TonalButton(text: String, onClick: () -> Unit, icon: String? = null, copied: Boolean? = null, working: Boolean = false) {
    FilledTonalButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !working) { ButtonWords(text, icon, copied, working) }
}

/** A null `copied` is a button that copies nothing. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.ButtonWords(text: String, icon: String?, copied: Boolean?, working: Boolean) {
    if (working) LoadingIndicator(Modifier.padding(end = 8.dp).size(20.dp), color = LocalContentColor.current)
    if (copied != null) CopySymbol(copied, Modifier.padding(end = 8.dp), size = 20.dp)
    if (icon != null && !working) Symbol(icon, Modifier.padding(end = 8.dp), size = 20.dp)
    Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
internal fun QuietButton(text: String, onClick: () -> Unit) {
    TextButton(onClick, Modifier.fillMaxWidth()) { Text(text, textAlign = TextAlign.Center) }
}
