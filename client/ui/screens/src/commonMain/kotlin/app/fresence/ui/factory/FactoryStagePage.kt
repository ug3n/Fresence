package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.factory_allow
import app.fresence.ui.resources.factory_allow_line
import app.fresence.ui.resources.factory_back
import app.fresence.ui.resources.factory_cancel
import app.fresence.ui.resources.factory_command_agent
import app.fresence.ui.resources.factory_command_meaning
import app.fresence.ui.resources.factory_command_title
import app.fresence.ui.resources.factory_connection
import app.fresence.ui.resources.factory_paste_answer
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.factory_title
import app.fresence.ui.resources.factory_tour_title
import app.fresence.ui.resources.factory_what_to_change
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberPaste
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

/** The stage, the open tool over the row of tools, and the ask field with the square button at the bottom. */
@Composable
internal fun FactoryStagePage(page: FactoryPage.Stage, text: String, landing: Landing, events: FactoryEvents, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val panel = minOf(PANEL_HEIGHT, maxHeight * PANEL_SHARE)
        Column(Modifier.fillMaxSize()) {
            FactoryBar(events.onBack, onConnection = events.onConnection, onRemove = events.onRemove, onTour = events.onTour)
            TileStage(page, landing, events, Modifier.weight(1f))
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                PastedFindings(page, events, Modifier.padding(bottom = 12.dp))
                ToolPanel(page, events, panel)
                ToolRow(page, events)
                Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                    ChangeField(page, text, events, Modifier.weight(1f))
                    if (!page.corrects(text)) SquareButton(page.button, events)
                }
            }
        }
    }
}

/** Words in the field turn the page's one main button into sending them. */
internal fun FactoryPage.Stage.corrects(text: String): Boolean = button == FactoryButton.PLACE && text.isNotBlank()

@Composable
internal fun ChangeField(page: FactoryPage.Stage, text: String, events: FactoryEvents, modifier: Modifier = Modifier, sends: Boolean = true) =
    AskField(text, stringResource(Res.string.factory_what_to_change), events, modifier.dimmed(page.working), sends, enabled = !page.working)

@Composable
internal fun PastedFindings(page: FactoryPage.Stage, events: FactoryEvents, modifier: Modifier = Modifier) {
    val paste = rememberPaste(events.onPaste)
    AnimatedContent(page.problem, transitionSpec = { panelSwap() }, contentAlignment = Alignment.BottomCenter, label = "findings") { problem ->
        if (problem == null) {
            Spacer(Modifier.fillMaxWidth())
        } else {
            Column(modifier, Arrangement.spacedBy(8.dp)) {
                CopyProblemButton(problem)
                TonalButton(stringResource(Res.string.factory_paste_answer), paste, "content_paste", working = page.checking)
            }
        }
    }
}

private const val PANEL_SHARE = 0.32f
private val PANEL_HEIGHT = 208.dp

@Composable
internal fun FactoryBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onConnection: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onTour: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton("arrow_back", stringResource(Res.string.factory_back), onBack)
        Text(
            stringResource(Res.string.factory_title),
            Modifier.weight(1f).padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        onTour?.let { BarButton("help", stringResource(Res.string.factory_tour_title), it) }
        onRemove?.let { BarButton("delete", stringResource(Res.string.action_remove), it) }
        onConnection?.let { BarButton("terminal", stringResource(Res.string.factory_connection), it) }
    }
}

@Composable
private fun BarButton(symbol: String, description: String, onClick: () -> Unit) = Tooltip(description) {
    IconButton(onClick) { Symbol(symbol, contentDescription = description) }
}

private fun AnimatedContentTransitionScope<*>.panelSwap() = fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) using
    SizeTransform { _, _ -> Motion.panel(IntSize.VisibilityThreshold) }

@Composable
private fun ToolPanel(page: FactoryPage.Stage, events: FactoryEvents, tallest: Dp) {
    AnimatedContent(
        page.tool.takeUnless { page.working },
        transitionSpec = { panelSwap() },
        contentAlignment = Alignment.BottomCenter,
        label = "panel",
    ) { tool ->
        if (tool == null) {
            Spacer(Modifier.fillMaxWidth())
        } else {
            Surface(
                Modifier.fillMaxWidth().padding(bottom = 12.dp).heightIn(max = tallest),
                RoundedCornerShape(28.dp),
                MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Box(Modifier.padding(12.dp)) {
                    when (tool) {
                        FactoryTool.DETAILS -> DetailsPanel(page, events)
                        FactoryTool.TONE -> TonePanel(page.tone, page.tones, events)
                        FactoryTool.SIZE -> SizePanel(page.size, events)
                        FactoryTool.STATES -> StatesPanel(page.preview.states, page.state, events)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Idea(label: String, ask: String, events: FactoryEvents) {
    Surface(onClick = { events.onText(ask) }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
internal fun AskField(
    text: String,
    hint: String,
    events: FactoryEvents,
    modifier: Modifier = Modifier,
    sends: Boolean = true,
    enabled: Boolean = true,
    send: String = stringResource(Res.string.factory_send),
    focused: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), CircleShape, colors.surfaceContainerHighest) {
        Row(Modifier.heightIn(min = 64.dp).padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text,
                onValueChange = events.onText,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp).focusRequester(rememberFocusOnShow(focused)).sendOnEnter(events.onAsk),
                enabled = enabled,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { events.onAsk() }),
                maxLines = 3,
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { field ->
                    if (text.isEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                },
            )
            if (sends) {
                Tooltip(send, Modifier.padding(start = 8.dp)) {
                    FilledIconButton(events.onAsk, Modifier.size(48.dp), enabled = enabled && text.isNotBlank()) {
                        Symbol("arrow_upward", contentDescription = send)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ApprovalSheet(line: String, events: FactoryEvents, forAgent: Boolean = false) {
    FresenceSheet(events.onDismissApproval, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Text(stringResource(Res.string.factory_command_title), style = MaterialTheme.typography.headlineSmall)
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerHighest) {
            Text(line, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, fontFamily = MonoFamily)
        }
        Text(
            stringResource(Res.string.factory_command_meaning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (forAgent) {
            Text(
                stringResource(Res.string.factory_command_agent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val allow = if (forAgent) Res.string.factory_allow_line else Res.string.factory_allow
        Button(events.onPlace, Modifier.fillMaxWidth()) { Text(stringResource(allow)) }
        TextButton(events.onDismissApproval, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.factory_cancel)) }
    }
}
