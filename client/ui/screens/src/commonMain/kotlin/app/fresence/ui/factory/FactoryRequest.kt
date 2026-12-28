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
import androidx.compose.material3.TextButton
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
import app.fresence.ui.resources.factory_agent_draws
import app.fresence.ui.resources.factory_agent_failed
import app.fresence.ui.resources.factory_agent_failed_note
import app.fresence.ui.resources.factory_agent_here
import app.fresence.ui.resources.factory_away
import app.fresence.ui.resources.factory_busy
import app.fresence.ui.resources.factory_busy_card
import app.fresence.ui.resources.factory_busy_with
import app.fresence.ui.resources.factory_draw_by_chat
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
import app.fresence.ui.resources.factory_intro_note
import app.fresence.ui.resources.factory_looked_over
import app.fresence.ui.resources.factory_on_your_computer
import app.fresence.ui.resources.factory_on_your_computer_note
import app.fresence.ui.resources.factory_out_of_time
import app.fresence.ui.resources.factory_refused
import app.fresence.ui.resources.factory_signed_out
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_take_back
import app.fresence.ui.resources.factory_try_again
import app.fresence.ui.resources.factory_waiting
import app.fresence.ui.resources.factory_wish_waits
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private const val AT_REST = 0.01f
private const val SHUT_BY = 0.4f
private const val WORDS_FROM = 0.75f
internal const val FIGURE_SHARE = 0.76f
internal const val ICON_SHARE = 0.33f
internal const val FIGURE_OVER_SIDE = 1.15f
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
internal fun FirstRequestPage(
    page: FactoryPage.FirstRequest,
    text: String,
    wide: Boolean,
    landing: Landing,
    events: FactoryEvents,
    handsOver: Boolean = false,
) {
    Column(Modifier.fillMaxSize()) {
        FactoryBar(events.onBack, onConnection = events.onConnection, onTour = events.onTour)
        events.onCard?.let { onCard ->
            ModeSwitch(card = false, onCard, Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp), enabled = page.wish == null)
        }
        Magnified(Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints {
                val left = maxHeight - WORDS_ROOM - GAP * 2 - DOT - EDGE * 2
                val hero = minOf(HERO * if (wide) WIDE_GROWTH else 1f, maxWidth - EDGE * 2, left).coerceAtLeast(LEAST_HERO)
                RequestParts(page, text, landing, events, RequestRoom(constraints.maxHeight, hero, wide, handsOver))
            }
        }
    }
}

private class RequestRoom(val viewport: Int, val hero: Dp, val wide: Boolean, handsOver: Boolean) {
    val figureAlpha = if (handsOver) 0f else 1f
}

@Composable
private fun RequestParts(page: FactoryPage.FirstRequest, text: String, landing: Landing, events: FactoryEvents, room: RequestRoom) {
    val wish = page.wish
    val drawers = page.drawers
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
    val quiet = FactoryEvents()
    val (onTyped, onAsked) = if (wish == null) events to quiet else quiet to events
    Layout(
        contents = listOf(
            { if (typed) TypedParts(page, risen, onTyped) },
            {
                if (wish == null) {
                    val unseen = Modifier.graphicsLayer { alpha = if (flown) 0f else 1f }
                    AskField(text, stringResource(Res.string.factory_first_hint), events, unseen, sends = drawers == null)
                }
            },
            {
                if (shown != null) {
                    SentField(shown.text, risen)
                    val here = Modifier.graphicsLayer { alpha = room.figureAlpha }
                    Figure(shown.line, risen, room.hero, here.takesOffFrom(landing, wish != null))
                }
            },
            { if (shown != null) WishWords(shown, drawers, onAsked, Modifier.graphicsLayer { alpha = late(risen()) }) },
            { if (shown != null) TakeBack(shown.line, onAsked, Modifier.graphicsLayer { alpha = late(risen()) }) },
            { if (typed) drawers?.let { DrawSteps(it, onTyped, Modifier.leavesWith(risen), enabled = text.isNotBlank(), onUnpick = onTyped.onAsk) } },
        ),
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) { parts, constraints -> requestLayout(parts, constraints.maxWidth, room, rest, risen) }
}

private fun Modifier.leavesWith(risen: () -> Float) = graphicsLayer { alpha = (1f - risen() / SHUT_BY).coerceIn(0f, 1f) }

internal fun late(risen: Float) = ((risen - WORDS_FROM) / (1f - WORDS_FROM)).coerceIn(0f, 1f)

@Composable
private fun TypedParts(page: FactoryPage.FirstRequest, risen: () -> Float, events: FactoryEvents) {
    val leaving = Modifier.leavesWith(risen)
    StepWords(
        stringResource(Res.string.factory_first_title),
        stringResource(
            when {
                page.drawers != null -> Res.string.factory_intro_note
                page.away -> Res.string.factory_away
                else -> Res.string.factory_agent_here
            },
        ),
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
    var action = 0

    fun keep(top: Int, words: Int, ideas: Int, field: Int, gap: Int) {
        action = top + field + gap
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
    val draw = parts[5].firstOrNull()?.measure(line)
    val hero = room.hero.roundToPx()

    val title = typed.getOrNull(0).tall
    val ideas = typed.getOrNull(1).tall
    val action = if (draw == null) 0 else draw.height + edge
    val before = title + gap + ideas + field.tall + action + edge * 2
    val saidRoom = maxOf(said.tall, WORDS_ROOM.roundToPx())
    val after = hero + gap + saidRoom + gap + stop.tall + edge
    val height = maxOf(room.viewport, if (field != null) before else after)

    if (field != null) {
        val atFoot = height - edge - action - field.height
        val words = if (room.wide) edge + (height - before) / 2 else (atFoot - ideas - title) / 2
        val top = if (room.wide) words + title + gap + ideas else atFoot
        rest.keep(top, words, ideas, field.height, edge)
    }
    val heroTop = ((height - after) / 2).coerceAtLeast(0)
    val start = rest.field ?: (height - edge - DOT.roundToPx() / 2)
    val words = heroTop + hero + gap
    val stopTop = if (room.wide) words + saidRoom + gap else height - edge - stop.tall
    return layout(width, height) {
        val center = lerp(start.toFloat(), heroTop + hero / 2f, risen()).roundToInt()
        for ((index, part) in typed.withIndex()) part.placeRelative((width - part.width) / 2, if (index == 0) rest.words else rest.ideas)
        field?.let { it.placeRelative((width - it.width) / 2, start - it.height / 2) }
        draw?.placeRelative((width - draw.width) / 2, rest.action)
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
    val working = line == FactoryLine.Working || line is FactoryLine.Drawing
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
        WorkShape(working, side * FIGURE_OVER_SIDE)
        val icon = when (line) {
            FactoryLine.Working, is FactoryLine.Improving, is FactoryLine.Drawing -> "draw"
            FactoryLine.Failed, is FactoryLine.GaveUp -> "error"
            FactoryLine.Away -> "computer"
            FactoryLine.Waiting, FactoryLine.Unclaimed, is FactoryLine.Busy, is FactoryLine.Note -> "hourglass_top"
        }
        AnimatedContent(
            icon,
            Modifier.graphicsLayer {
                scaleX = opened()
                scaleY = opened()
            },
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) },
            label = "figureIcon",
        ) { Symbol(it, size = side * ICON_SHARE, tint = { lerp(colors.onSecondaryContainer, colors.onPrimary, taken) }) }
    }
}

/** Never more than two texts: how the request goes, and the request itself until there is something to say about it. */
@Composable
internal fun WishWords(wish: FirstWish, drawers: Drawers?, events: FactoryEvents, modifier: Modifier = Modifier) {
    val refused = if (wish.line == FactoryLine.Failed) stringResource(Res.string.factory_first_refused_why) else null
    val under = refused ?: wish.work?.leave() ?: wish.line.why() ?: wish.text
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Swapped(wish.said(), "wish") { Text(it, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center) }
        Swapped(under, "wishNote") {
            Text(
                it,
                Modifier.widthIn(max = NOTE_WIDTH),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = if (it == wish.text) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Swapped(wish.line, "wishStep") { line -> WishSteps(line, drawers, events) }
    }
}

@Composable
internal fun <T> Swapped(value: T, label: String, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) = AnimatedContent(
    value,
    modifier,
    transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
    contentAlignment = Alignment.TopCenter,
    label = label,
) { content(it) }

@Composable
internal fun FactoryLine.said(): String = when (this) {
    FactoryLine.Working -> stringResource(Res.string.factory_drawing)
    is FactoryLine.Improving -> stringResource(if (looking) Res.string.factory_looked_over else Res.string.factory_drawing)
    is FactoryLine.Drawing -> stringResource(Res.string.factory_agent_draws, agent)
    FactoryLine.Away -> stringResource(Res.string.factory_on_your_computer)
    FactoryLine.Failed -> stringResource(Res.string.factory_refused)
    is FactoryLine.GaveUp -> stringResource(Res.string.factory_agent_failed, agent)
    FactoryLine.Unclaimed, is FactoryLine.Busy -> stringResource(Res.string.factory_wish_waits)
    FactoryLine.Waiting, is FactoryLine.Note -> stringResource(Res.string.factory_waiting)
}

@Composable
internal fun gaveUpReason(agent: String, signedOut: Boolean, outOfTime: Boolean): String? = when {
    signedOut -> stringResource(Res.string.factory_signed_out, agent)
    outOfTime -> stringResource(Res.string.factory_out_of_time)
    else -> null
}

/** What stands under the state of a request in place of its own words; null leaves them there. */
@Composable
internal fun FactoryLine.why(): String? = when (this) {
    FactoryLine.Away -> stringResource(Res.string.factory_on_your_computer_note)

    is FactoryLine.GaveUp -> gaveUpReason(agent, signedOut, outOfTime) ?: stringResource(Res.string.factory_agent_failed_note)

    is FactoryLine.Busy -> when {
        tile.isEmpty() -> stringResource(Res.string.factory_busy, agent)
        card -> stringResource(Res.string.factory_busy_card, agent, tile)
        else -> stringResource(Res.string.factory_busy_with, agent, tile)
    }

    FactoryLine.Failed, FactoryLine.Unclaimed, FactoryLine.Waiting, FactoryLine.Working,
    is FactoryLine.Drawing, is FactoryLine.Improving, is FactoryLine.Note,
    -> null
}

@Composable
private fun WishSteps(line: FactoryLine, drawers: Drawers?, events: FactoryEvents) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (line) {
            FactoryLine.Failed -> StepButton(stringResource(Res.string.factory_try_again), events.onRetry)
            FactoryLine.Away -> events.onDrawByChat?.let { TextButton(it) { Text(stringResource(Res.string.factory_draw_by_chat)) } }
            FactoryLine.Unclaimed, is FactoryLine.GaveUp -> drawers?.let { DrawSteps(it, events, Modifier.padding(top = 10.dp)) }
            is FactoryLine.Busy, is FactoryLine.Drawing, is FactoryLine.Improving, is FactoryLine.Note, FactoryLine.Waiting, FactoryLine.Working -> Unit
        }
        if (line is FactoryLine.GaveUp || line is FactoryLine.Drawing && line.silent) SaidButton(events)
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    Button(onClick, Modifier.padding(top = 10.dp).heightIn(min = 56.dp)) {
        Symbol("refresh", Modifier.padding(end = 8.dp), size = 20.dp)
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** An agent the app runs is stopped first, and the request stays to be drawn by another one. */
@Composable
internal fun TakeBack(line: FactoryLine, events: FactoryEvents, modifier: Modifier = Modifier) {
    val runs = line is FactoryLine.Drawing
    FilledTonalButton(if (runs) events.onHalt else events.onStop, modifier.heightIn(min = 56.dp)) {
        Symbol(if (runs) "stop" else "close", Modifier.padding(end = 8.dp), size = 20.dp)
        Text(stringResource(if (runs) Res.string.factory_stop else Res.string.factory_take_back), style = MaterialTheme.typography.titleMedium)
    }
}
