package app.fresence.ui.factory

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_place
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_take_back
import app.fresence.ui.resources.factory_tool_details
import app.fresence.ui.resources.factory_tool_size
import app.fresence.ui.resources.factory_tool_states
import app.fresence.ui.resources.factory_tool_tone
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal val ASK_WIDTH = 520.dp
private val STAGE_WIDTH = 620.dp
private val CARD_WIDTH = 433.dp
private val PLAIN_WINDOW = DpSize(1180.dp, 740.dp)
private const val LARGEST = 1.4f

/** A window with room to spare shows the same step larger instead of leaving it small in the middle. */
@Composable
internal fun Magnified(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val scale = minOf(maxWidth / PLAIN_WINDOW.width, maxHeight / PLAIN_WINDOW.height).coerceIn(1f, LARGEST)
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale), content)
    }
}

/** The stage and the card of its tools as one group in the middle of the window. */
@Composable
internal fun WideFrame(bar: @Composable () -> Unit, card: @Composable () -> Unit, shown: () -> Float = { 1f }, stage: @Composable (Modifier) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        bar()
        Magnified(Modifier.fillMaxWidth().weight(1f)) {
            Row(
                Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = 32.dp),
                Arrangement.spacedBy(48.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                stage(Modifier.weight(1f, fill = false).widthIn(max = STAGE_WIDTH))
                Surface(
                    Modifier.graphicsLayer { alpha = shown() }.width(CARD_WIDTH).animateContentSize(Motion.panel(IntSize.VisibilityThreshold)),
                    RoundedCornerShape(28.dp),
                    MaterialTheme.colorScheme.surfaceContainerLow,
                ) { card() }
            }
        }
    }
}

/** The stage with the ask field under it, every other tool open in the card beside it. */
@Composable
internal fun WideStagePage(page: FactoryPage.Stage, text: String, landing: Landing, events: FactoryEvents) {
    WideFrame(
        bar = { FactoryBar(events.onBack, onConnection = events.onConnection, onRemove = events.onRemove, onTour = events.onTour) },
        card = {
            Column(Modifier.padding(24.dp)) {
                val asleep = if (page.working) Modifier.dimmed(true).inert() else Modifier.dimmed(false)
                Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).then(asleep)) {
                    ToolSections(page, if (page.working) FactoryEvents() else events)
                }
                if (page.corrects(text)) {
                    WideButton(page.button, events.copy(onPlace = events.onAsk), stringResource(Res.string.factory_send))
                } else {
                    WideButton(page.button, events)
                }
            }
        },
    ) { room ->
        TileStage(page, landing, events, room, wide = true) {
            ChangeField(page, text, events, Modifier.padding(top = 12.dp), sends = !page.corrects(text))
            PastedFindings(page, events, Modifier.widthIn(max = ASK_WIDTH).padding(top = 12.dp))
        }
    }
}

private fun Modifier.inert(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

@Composable
private fun ToolSections(page: FactoryPage.Stage, events: FactoryEvents) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (FactoryTool.DETAILS in page.tools) {
            Section(Res.string.factory_tool_details) {
                KnobList(page.knobs, page.preview.moves, page.living, events.onKnob, events.onMotion)
            }
        }
        if (FactoryTool.TONE in page.tools) Section(Res.string.factory_tool_tone) { TonePanel(page.tone, page.tones, events) }
        Section(Res.string.factory_tool_size) { SizePanel(page.size, events) }
        if (FactoryTool.STATES in page.tools) {
            Section(Res.string.factory_tool_states) { StatesPanel(page.preview.states, page.state, events) }
        }
    }
}

@Composable
private fun Section(title: StringResource, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(title),
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
internal fun WideButton(button: FactoryButton, events: FactoryEvents, place: String = stringResource(Res.string.factory_place)) {
    val words = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 64.dp)
    when (button) {
        FactoryButton.PLACE ->
            Button(events.onPlace, words) { Text(place, style = MaterialTheme.typography.titleMedium) }

        FactoryButton.STOP -> StopButton("stop", stringResource(Res.string.factory_stop), events, words)

        FactoryButton.TAKE_BACK -> StopButton("close", stringResource(Res.string.factory_take_back), events, words)
    }
}

@Composable
private fun StopButton(icon: String, text: String, events: FactoryEvents, modifier: Modifier = Modifier) {
    FilledTonalButton(events.onStop, modifier) {
        Symbol(icon, Modifier.padding(end = 8.dp), size = 20.dp)
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}
