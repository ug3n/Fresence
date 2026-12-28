package app.fresence.ui.factory

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.CustomCard
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_example_deadline_dark
import app.fresence.ui.resources.card_example_deadline_light
import app.fresence.ui.resources.card_example_marathon_dark
import app.fresence.ui.resources.card_example_marathon_light
import app.fresence.ui.resources.card_example_tokyo_dark
import app.fresence.ui.resources.card_example_tokyo_light
import app.fresence.ui.resources.factory_card_ask_title
import app.fresence.ui.resources.factory_card_fix_hint
import app.fresence.ui.resources.factory_card_needs_agent
import app.fresence.ui.resources.factory_card_send_fix
import app.fresence.ui.resources.factory_card_throw
import app.fresence.ui.resources.factory_card_throw_note
import app.fresence.ui.resources.factory_card_throw_title
import app.fresence.ui.resources.factory_card_use
import app.fresence.ui.resources.factory_connect
import app.fresence.ui.resources.factory_draw_with
import app.fresence.ui.resources.factory_example_deadline
import app.fresence.ui.resources.factory_example_marathon
import app.fresence.ui.resources.factory_example_tokyo
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.factory_switch_card
import app.fresence.ui.resources.factory_switch_tile
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.sheetSurface
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val CARD_ASK_WIDTH = 640.dp
private val EXAMPLE_WIDTH = 176.dp
private val NARROW = 520.dp
private val SWITCH_SPACE = 48.dp
private val MINI_NATURAL = 320.dp
internal val FULL_CARD_WIDTH = 392.dp
private const val EXAMPLES = 3
private const val ASK_BIAS = -0.6f
private const val DARK_LUMINANCE = 0.5f

@Composable
internal fun ModeSwitch(card: Boolean, onCard: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val labels = listOf(stringResource(Res.string.factory_switch_tile), stringResource(Res.string.factory_switch_card))
    PillSwitch(labels, if (card) 1 else 0, { onCard(it == 1) }, modifier, enabled)
}

@Composable
internal fun PillSwitch(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val shown by animateFloatAsState(if (enabled) 1f else 0f, Motion.disclose(), label = "switch")
    Row(modifier.graphicsLayer { alpha = shown }.clip(CircleShape).background(colors.surfaceContainerHigh).padding(4.dp).selectableGroup()) {
        labels.forEachIndexed { at, label ->
            val on = at == selected
            Box(
                Modifier.clip(CircleShape)
                    .background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh)
                    .selectable(on, enabled, Role.Tab) { onSelect(at) }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 20.dp),
                Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun CardAskPage(page: FactoryPage.CardAsk, text: String, events: FactoryEvents, pictures: CardPictures) {
    Column(Modifier.fillMaxSize()) {
        FactoryBar(events.onBack, onConnection = events.onConnection, onTour = events.onTour)
        Magnified(Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = maxHeight).padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box { events.onCard?.let { ModeSwitch(card = true, it) } }
                    Box(Modifier.fillMaxWidth().heightIn(min = this@BoxWithConstraints.maxHeight - SWITCH_SPACE), BiasAlignment(0f, ASK_BIAS)) {
                        Column(Modifier.widthIn(max = CARD_ASK_WIDTH).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(Res.string.factory_card_ask_title),
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center,
                            )
                            Examples(page, pictures, events.onText)
                            if (page.needsAgent) NeedsAgent()
                            Box(Modifier.padding(top = 24.dp, bottom = 16.dp)) { CardComposer(page, text, events) }
                            if (page.needsAgent) {
                                Button(events.onAsk, Modifier.padding(bottom = 16.dp).heightIn(min = 56.dp)) {
                                    Text(stringResource(Res.string.factory_connect), style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private class Example(val theme: StringResource, val dark: DrawableResource, val light: DrawableResource)

private val DRAWN_EXAMPLES = listOf(
    Example(Res.string.factory_example_tokyo, Res.drawable.card_example_tokyo_dark, Res.drawable.card_example_tokyo_light),
    Example(Res.string.factory_example_marathon, Res.drawable.card_example_marathon_dark, Res.drawable.card_example_marathon_light),
    Example(Res.string.factory_example_deadline, Res.drawable.card_example_deadline_dark, Res.drawable.card_example_deadline_light),
)

/** The user's own cards, else ones an agent drew, each with the theme that a tap puts into the field. */
@Composable
private fun Examples(page: FactoryPage.CardAsk, pictures: CardPictures, onTheme: (String) -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < DARK_LUMINANCE
    BoxWithConstraints(Modifier.padding(top = 24.dp).fillMaxWidth(), Alignment.TopCenter) {
        val gap = if (maxWidth < NARROW) 12.dp else 16.dp
        val width = minOf(EXAMPLE_WIDTH, (maxWidth - gap * 2) / EXAMPLES)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            if (page.made.isNotEmpty()) {
                for (made in page.made.take(EXAMPLES)) {
                    ThemedCard(made.card.theme, width, onTheme) {
                        Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(8.dp)) {
                            Box(Modifier.shrunk(MINI_NATURAL, (width - 16.dp) / MINI_NATURAL)) {
                                pictures.Card(made.card, made.drawings, Modifier, live = false)
                            }
                        }
                    }
                }
            } else {
                for (example in DRAWN_EXAMPLES) {
                    val theme = stringResource(example.theme)
                    ThemedCard(theme, width, onTheme) {
                        Image(
                            painterResource(if (dark) example.dark else example.light),
                            theme,
                            Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemedCard(theme: String, width: Dp, onTheme: (String) -> Unit, card: @Composable () -> Unit) =
    Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))) {
            card()
            Box(Modifier.matchParentSize().pressable(onClickLabel = theme) { onTheme(theme) })
        }
        Text(
            theme,
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

internal fun Modifier.shrunk(natural: Dp, scale: Float) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixedWidth(natural.roundToPx()))
    layout((placeable.width * scale).roundToInt(), (placeable.height * scale).roundToInt()) {
        placeable.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

@Composable
private fun NeedsAgent() {
    Text(
        stringResource(Res.string.factory_card_needs_agent),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun CardDonePage(page: FactoryPage.CardDone, text: String, wide: Boolean, events: FactoryEvents, plate: CardPlate, correcting: Boolean = false) {
    val bar = @Composable { FactoryBar(events.onBack, Modifier.fadesInWith(plate.arrival), onConnection = events.onConnection, onRemove = events.onRemove) }
    val use = stringResource(Res.string.factory_card_use)
    val send = page.drawers?.picked?.let { stringResource(Res.string.factory_draw_with, it.name) }
        ?: stringResource(Res.string.factory_card_send_fix)
    val corrects = page.button == FactoryButton.PLACE && text.isNotBlank()
    if (wide) {
        WideFrame(
            bar,
            card = {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(20.dp)) {
                    Named(page.card)
                    Correction(page, events)
                    FixField(page, text, events, sends = !corrects, focused = correcting)
                    WideButton(page.button, if (corrects) events.copy(onPlace = events.onAsk) else events, if (corrects) send else use)
                }
            },
            shown = { plate.arrival.shown },
        ) { room ->
            Box(room.verticalScroll(rememberScrollState()), Alignment.Center) {
                plate.Stand(Modifier.width(FULL_CARD_WIDTH))
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        bar()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = maxHeight).padding(horizontal = 16.dp),
                Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = ASK_WIDTH), Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.fadesInWith(plate.arrival)) { Named(page.card) }
                    plate.Stand()
                    Box(Modifier.fadesInWith(plate.arrival)) { Correction(page, events) }
                }
            }
        }
        Row(Modifier.fadesInWith(plate.arrival).padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
            FixField(page, text, events, Modifier.weight(1f), send = send, focused = correcting)
            if (!corrects) SquareButton(page.button, events, use)
        }
    }
}

@Composable
internal fun Plate(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(colors.sheetSurface).padding(16.dp), content = content)
}

@Composable
private fun Named(card: CustomCard) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(card.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (card.name.isNotEmpty() && card.theme.isNotEmpty()) {
            Text(
                card.theme,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How the asked correction goes, with what the user can still do about it. */
@Composable
private fun Correction(page: FactoryPage.CardDone, events: FactoryEvents) {
    KeyedContent(
        page.wish,
        transitionSpec = { fadeIn(Motion.disclose()) togetherWith fadeOut(Motion.disclose()) },
        contentKey = { it != null },
        label = "correction",
    ) { wish ->
        if (wish != null) WishWords(wish, page.drawers, events, Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)))
    }
}

@Composable
private fun FixField(
    page: FactoryPage.CardDone,
    text: String,
    events: FactoryEvents,
    modifier: Modifier = Modifier,
    sends: Boolean = true,
    send: String = stringResource(Res.string.factory_send),
    focused: Boolean = false,
) {
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (page.needsAgent) NeedsAgent()
        AskField(text, stringResource(Res.string.factory_card_fix_hint), events, sends = sends, enabled = !page.working, send = send, focused = focused)
    }
}

/** Asks before a set that was used or corrected is thrown away. */
@Composable
internal fun ThrowAwayDialog(name: String, onThrow: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        stringResource(Res.string.factory_card_throw_title, name),
        stringResource(Res.string.factory_card_throw_note),
        stringResource(Res.string.factory_card_throw),
        onConfirm = onThrow,
        onDismiss = onDismiss,
    )
}
