package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import app.fresence.model.scene.TileIdea
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_agent_here
import app.fresence.ui.resources.factory_agent_request
import app.fresence.ui.resources.factory_away
import app.fresence.ui.resources.factory_connection
import app.fresence.ui.resources.factory_copy_command
import app.fresence.ui.resources.factory_drawing
import app.fresence.ui.resources.factory_first_hint
import app.fresence.ui.resources.factory_first_refused_why
import app.fresence.ui.resources.factory_first_title
import app.fresence.ui.resources.factory_idea_cactus
import app.fresence.ui.resources.factory_idea_cactus_ask
import app.fresence.ui.resources.factory_idea_lava
import app.fresence.ui.resources.factory_idea_lava_ask
import app.fresence.ui.resources.factory_idea_rocket
import app.fresence.ui.resources.factory_idea_rocket_ask
import app.fresence.ui.resources.factory_idea_tank
import app.fresence.ui.resources.factory_idea_tank_ask
import app.fresence.ui.resources.factory_not_running
import app.fresence.ui.resources.factory_not_running_note
import app.fresence.ui.resources.factory_refused
import app.fresence.ui.resources.factory_take_back
import app.fresence.ui.resources.factory_try_again
import app.fresence.ui.resources.factory_waiting
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberCopy
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private const val AT_REST = 0.01f
private const val SHUT_BY = 0.4f
private const val WORDS_FROM = 0.75f
private const val FIGURE_SHARE = 0.76f
private const val ICON_SHARE = 0.33f
private val EDGE = 16.dp
private val GAP = 24.dp
private val DOT = 64.dp
private val HERO = 284.dp
private val LEAST_HERO = 96.dp
private val WORDS_ROOM = 150.dp
private val NOTE_WIDTH = 440.dp

private val IDEAS = listOf(
    Res.string.factory_idea_lava to Res.string.factory_idea_lava_ask,
    Res.string.factory_idea_tank to Res.string.factory_idea_tank_ask,
    Res.string.factory_idea_rocket to Res.string.factory_idea_rocket_ask,
    Res.string.factory_idea_cactus to Res.string.factory_idea_cactus_ask,
)

/** The request typed in the field; once sent, the field itself closes into the figure the tile later comes out of. */
@Composable
internal fun FirstRequestPage(page: FactoryPage.FirstRequest, text: String, wide: Boolean, landing: Landing, events: FactoryEvents) {
    Column(Modifier.fillMaxSize()) {
        FactoryBar(events.onBack, onConnection = events.onConnection, onTour = events.onTour)
        Magnified(Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints {
                val left = maxHeight - WORDS_ROOM - GAP * 2 - DOT - EDGE * 2
                val hero = minOf(HERO * if (wide) WIDE_GROWTH else 1f, maxWidth - EDGE * 2, left).coerceAtLeast(LEAST_HERO)
                RequestParts(page, text, landing, events, RequestRoom(constraints.maxHeight, hero, wide))
            }
        }
    }
}

private class RequestRoom(val viewport: Int, val hero: Dp, val wide: Boolean)

@Composable
private fun RequestParts(page: FactoryPage.FirstRequest, text: String, landing: Landing, events: FactoryEvents, room: RequestRoom) {
    val wish = page.wish
    var last by remember { mutableStateOf(wish) }
    SideEffect {
        if (wish == null) landing.center = null else last = wish
    }
    DisposableEffect(landing) { onDispose { landing.center = null } }
    val moved = animateFloatAsState(if (wish == null) 0f else 1f, Motion.settle, label = "risen")
    val risen = { moved.value }
    val typed by remember(wish == null) { derivedStateOf { wish == null || moved.value < SHUT_BY } }
    val flown by remember(wish == null) { derivedStateOf { wish != null || moved.value > AT_REST } }
    val shown = (wish ?: last)?.takeIf { flown }
    val rest = remember { RequestRest() }
    Layout(
        contents = listOf(
            { if (typed) TypedParts(page, risen, if (wish == null) events else FactoryEvents()) },
            {
                if (wish == null) {
                    val unseen = Modifier.graphicsLayer { alpha = if (flown) 0f else 1f }
                    AskField(text, stringResource(Res.string.factory_first_hint), events, unseen)
                }
            },
            {
                if (shown != null) {
                    SentField(shown.text, risen)
                    Figure(shown.line, risen, room.hero, Modifier.takesOffFrom(landing, wish != null))
                }
            },
            { if (shown != null) WishWords(shown, events, Modifier.graphicsLayer { alpha = late(risen()) }) },
            { if (shown != null) TakeBack(if (wish == null) ({}) else events.onStop, Modifier.graphicsLayer { alpha = late(risen()) }) },
        ),
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) { parts, constraints -> requestLayout(parts, constraints.maxWidth, room, rest, risen) }
}

private fun late(risen: Float) = ((risen - WORDS_FROM) / (1f - WORDS_FROM)).coerceIn(0f, 1f)

@Composable
private fun TypedParts(page: FactoryPage.FirstRequest, risen: () -> Float, events: FactoryEvents) {
    val leaving = Modifier.graphicsLayer { alpha = (1f - risen() / SHUT_BY).coerceIn(0f, 1f) }
    StepWords(
        stringResource(Res.string.factory_first_title),
        stringResource(if (page.away) Res.string.factory_away else Res.string.factory_agent_here),
        leaving,
    )
    if (!page.begun) {
        Row(leaving.horizontalScrollWithWheel(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            for ((name, request) in page.ideas ?: IDEAS.map { (name, request) -> TileIdea(stringResource(name), stringResource(request)) }) {
                Idea(name, request, events)
            }
        }
    }
}

/** Where the typed parts stood last: the field leaves the composition the moment it is sent. */
private class RequestRest {
    var words = 0
    var ideas = 0
    var field: Int? = null

    fun keep(top: Int, words: Int, ideas: Int, field: Int) {
        this.words = words
        this.ideas = top - ideas
        this.field = top + field / 2
    }
}

private val Placeable?.tall: Int get() = this?.height ?: 0

private fun MeasureScope.requestLayout(parts: List<List<Measurable>>, width: Int, room: RequestRoom, rest: RequestRest, risen: () -> Float): MeasureResult {
    val edge = EDGE.roundToPx()
    val gap = GAP.roundToPx()
    val line = Constraints(maxWidth = minOf(width - edge * 2, ASK_WIDTH.roundToPx()))
    val typed = parts[0].map { it.measure(line) }
    val field = parts[1].firstOrNull()?.measure(line)
    val flown = parts[2].map { it.measure(line) }
    val said = parts[3].firstOrNull()?.measure(line)
    val stop = parts[4].firstOrNull()?.measure(line)
    val hero = room.hero.roundToPx()

    val title = typed.getOrNull(0).tall
    val ideas = typed.getOrNull(1).tall
    val before = title + gap + ideas + field.tall + edge * 2
    val saidRoom = maxOf(said.tall, WORDS_ROOM.roundToPx())
    val after = hero + gap + saidRoom + gap + stop.tall + edge
    val height = maxOf(room.viewport, if (field != null) before else after)

    if (field != null) {
        val atFoot = height - edge - field.height
        val words = if (room.wide) edge + (height - before) / 2 else (atFoot - ideas - title) / 2
        rest.keep(if (room.wide) words + title + gap + ideas else atFoot, words, ideas, field.height)
    }
    val heroTop = ((height - after) / 2).coerceAtLeast(0)
    val start = rest.field ?: (height - edge - DOT.roundToPx() / 2)
    val words = heroTop + hero + gap
    val stopTop = if (room.wide) words + saidRoom + gap else height - edge - stop.tall
    return layout(width, height) {
        val center = lerp(start.toFloat(), heroTop + hero / 2f, risen()).roundToInt()
        typed.getOrNull(0)?.let { it.placeRelative((width - it.width) / 2, rest.words) }
        typed.getOrNull(1)?.let { it.placeRelative((width - it.width) / 2, rest.ideas) }
        field?.let { it.placeRelative((width - it.width) / 2, start - it.height / 2) }
        for (part in flown) part.placeRelative((width - part.width) / 2, center - part.height / 2)
        said?.placeRelative((width - said.width) / 2, words)
        stop?.placeRelative((width - stop.width) / 2, stopTop)
    }
}

/** The sent text in the shape of [AskField], closing into a dot. */
@Composable
private fun SentField(text: String, risen: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().drawWithContent {
            val shut = risen() / SHUT_BY
            if (shut >= 1f) return@drawWithContent
            val dot = DOT.toPx()
            val pill = Size(lerp(size.width, dot, shut), lerp(size.height, dot, shut))
            val at = Offset((size.width - pill.width) / 2, (size.height - pill.height) / 2)
            drawRoundRect(lerp(colors.surfaceContainerHighest, colors.secondaryContainer, shut), at, pill, CornerRadius(pill.height / 2))
            clipRect(at.x, at.y, at.x + pill.width, at.y + pill.height) { this@drawWithContent.drawContent() }
        }.graphicsLayer { alpha = (1f - risen() / SHUT_BY * 2).coerceIn(0f, 1f) }
            .heightIn(min = DOT).padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f).padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.padding(start = 8.dp).size(48.dp).background(colors.primary, CircleShape), Alignment.Center) {
            Symbol("arrow_upward", tint = colors.onPrimary)
        }
    }
}

@Composable
private fun Figure(line: FactoryLine, risen: () -> Float, hero: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val working = line == FactoryLine.Working
    val taken by animateFloatAsState(if (working) 1f else 0f, Motion.settle, label = "taken")
    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val side = hero * FIGURE_SHARE
    val opened = { ((risen() - SHUT_BY) / (1f - SHUT_BY)).coerceAtLeast(0f) }
    Box(
        modifier.size(hero).drawBehind {
            val open = opened()
            if (open == 0f) return@drawBehind
            val now = lerp(DOT.toPx(), side.toPx(), open)
            val path = morph.toPath(open.coerceAtMost(1f)).apply { transform(Matrix().apply { scale(now, now) }) }
            translate((size.width - now) / 2, (size.height - now) / 2) { drawPath(path, colors.secondaryContainer, 1f - taken.coerceIn(0f, 1f)) }
        },
        Alignment.Center,
    ) {
        WorkShape(working, side * 1.15f)
        val icon = when (line) {
            FactoryLine.Working, is FactoryLine.Improving -> "draw"
            FactoryLine.Failed -> "error"
            FactoryLine.Waiting, FactoryLine.Away, is FactoryLine.Note -> "hourglass_top"
        }
        AnimatedContent(
            icon,
            Modifier.graphicsLayer {
                scaleX = opened()
                scaleY = opened()
            },
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) },
            label = "figureIcon",
        ) { Symbol(it, size = side * ICON_SHARE, tint = lerp(colors.onSecondaryContainer, colors.onPrimary, taken)) }
    }
}

/** Never more than two texts: how the request goes, and the request itself until there is something to say about it. */
@Composable
private fun WishWords(wish: FirstWish, events: FactoryEvents, modifier: Modifier = Modifier) {
    val under = when (val line = wish.line) {
        FactoryLine.Away -> stringResource(Res.string.factory_not_running_note)
        FactoryLine.Failed -> stringResource(Res.string.factory_first_refused_why)
        FactoryLine.Working, FactoryLine.Waiting, is FactoryLine.Improving, is FactoryLine.Note -> wish.text
    }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Swapped(wish.line.said(), "wish") { Text(it, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center) }
        Swapped(under, "wishNote") {
            Text(
                it,
                Modifier.widthIn(max = NOTE_WIDTH),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Swapped(wish.line, "wishStep") { line ->
            if (line == FactoryLine.Failed) {
                StepButton(stringResource(Res.string.factory_try_again), events.onRetry) { Symbol("refresh", it, size = 20.dp) }
            }
            if (line == FactoryLine.Away) StartAgent(wish, events)
        }
    }
}

@Composable
private fun <T> Swapped(value: T, label: String, content: @Composable (T) -> Unit) = AnimatedContent(
    value,
    transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
    contentAlignment = Alignment.TopCenter,
    label = label,
) { content(it) }

@Composable
private fun FactoryLine.said(): String = stringResource(
    when (this) {
        FactoryLine.Working, is FactoryLine.Improving -> Res.string.factory_drawing
        FactoryLine.Away -> Res.string.factory_not_running
        FactoryLine.Failed -> Res.string.factory_refused
        FactoryLine.Waiting, is FactoryLine.Note -> Res.string.factory_waiting
    },
)

/** An agent of another device, or one that Fresence does not know, has no command to copy, only the page that explains the connection. */
@Composable
private fun StartAgent(wish: FirstWish, events: FactoryEvents) {
    val host = wish.host
    if (host == null || wish.program.name == null) {
        events.onConnection?.let { open -> StepButton(stringResource(Res.string.factory_connection), open) { Symbol("terminal", it, size = 20.dp) } }
        return
    }
    val copy = rememberCopy()
    val copied = rememberAnswer<Unit> { CopiedHold }
    val request = stringResource(Res.string.factory_agent_request)
    val take = {
        copy(wish.program.setup(AgentTask(host.url, host.token, request)), true)
        copied.show(Unit)
    }
    StepButton(stringResource(Res.string.factory_copy_command), take) { CopySymbol(copied.value != null, it, size = 20.dp) }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit, icon: @Composable (Modifier) -> Unit) {
    Button(onClick, Modifier.padding(top = 10.dp).heightIn(min = 56.dp)) {
        icon(Modifier.padding(end = 8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun TakeBack(onStop: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onStop, modifier.heightIn(min = 56.dp)) {
        Symbol("close", Modifier.padding(end = 8.dp), size = 20.dp)
        Text(stringResource(Res.string.factory_take_back), style = MaterialTheme.typography.titleMedium)
    }
}
