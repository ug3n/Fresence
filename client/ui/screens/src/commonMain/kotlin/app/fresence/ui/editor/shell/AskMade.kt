package app.fresence.ui.editor.shell

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.geometry.TileGap
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.WorkTile
import app.fresence.ui.editor.CardPreview
import app.fresence.ui.editor.EditorCardPictures
import app.fresence.ui.editor.EditorFrame
import app.fresence.ui.editor.EditorPadding
import app.fresence.ui.editor.TileThumbnail
import app.fresence.ui.factory.AskKind
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskResult
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.Plate
import app.fresence.ui.factory.PlateTiles
import app.fresence.ui.factory.starter
import app.fresence.ui.factory.waitingPlate
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.ask_draw
import app.fresence.ui.resources.ask_keep_mine
import app.fresence.ui.resources.ask_next
import app.fresence.ui.resources.ask_subject_remove
import app.fresence.ui.resources.factory_card_use
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.runningFold
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val ASK_MADE_TAG = "ask-made"
internal const val ASK_SUBJECT_TAG = "ask-subject"

private val PictureSide = 44.dp
private val PictureWidth = 382.dp
private const val EMPTY_PLACE = 2f
private const val NEXT_PLACE = 4f

/** What stands in the middle in place of the user's own card: questions, or a card planned, in work or finished. */
private class MadeCard(val id: String, val result: AskResult.Card?, val planned: AskMiddle.Planned? = null, val asked: AskMiddle.Asked? = null)

private fun AskMiddle.made(): MadeCard? = when (this) {
    AskMiddle.Own -> null
    is AskMiddle.InWork -> request.takeIf { it.kind == AskKind.CARD && (it.drawing != null || it.starting && it.fromPlan) }
        ?.let { MadeCard(it.id, null) }
    is AskMiddle.Planned -> MadeCard(request.id, null, this)
    is AskMiddle.Asked -> MadeCard(request.id, null, asked = this)
    is AskMiddle.Finished -> MadeCard(result.id, result)
    is AskMiddle.Opened -> MadeCard(result.id, result)
}

@Composable
internal fun standsIn(ask: EditorAsk?): Boolean {
    if (ask == null) return false
    val middle by ask.middle.collectAsStateWithLifecycle()
    return middle.made() != null
}

@Composable
internal fun offersMainCard(frame: EditorFrame): Boolean = !standsIn(frame.ask) && frame.ownCard

@Composable
internal fun AskedMiddle(ask: EditorAsk?, own: @Composable () -> Unit) {
    val latest by rememberUpdatedState(own)
    val mine = remember { movableContentOf { latest() } }
    if (ask == null) return mine()
    val middle by ask.middle.collectAsStateWithLifecycle()
    KeyedContent(
        targetState = middle.made(),
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using SizeTransform(clip = false) },
        contentAlignment = Alignment.TopCenter,
        contentKey = { Triple(it?.id, it?.planned != null, it?.asked != null) },
        label = "asked-middle",
    ) { made ->
        val resized = if (made == null || made.asked != null) Modifier else Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold))
        Column(Modifier.fillMaxWidth().then(resized), horizontalAlignment = Alignment.CenterHorizontally) {
            if (made == null) mine() else Made(ask, made)
        }
    }
}

@Composable
internal fun AskedGrids(work: EditorWork, modifier: Modifier = Modifier, below: @Composable ColumnScope.() -> Unit = {}) {
    AskedMiddle(work.frame.ask) {
        Column(modifier.padding(horizontal = EditorPadding)) {
            EditorGrids(work)
            below()
            ReplaceOffer(work)
        }
    }
}

@Composable
private fun ColumnScope.Made(ask: EditorAsk, made: MadeCard) {
    val state = ask.state
    val result = made.result
    val planned = made.planned
    val asked = made.asked
    Plate(Modifier.widthIn(max = AskFieldMaxWidth - 32.dp).fillMaxWidth().testTag(ASK_MADE_TAG)) {
        when {
            asked != null -> AskQuestions(state, asked)
            planned != null -> PlanGrid(state, planned)
            else -> MadePicture(state, made)
        }
    }
    if (result != null) {
        Answers {
            FilledTonalButton({ state.answer(result) }) { Text(stringResource(Res.string.ask_keep_mine)) }
            Button({ ask.use(result) }) { Text(stringResource(Res.string.factory_card_use)) }
        }
    }
    if (planned != null) PlanAnswers(ask, planned)
    if (asked != null) QuestionAnswers(ask, asked)
}

@Composable
private fun QuestionAnswers(ask: EditorAsk, asked: AskMiddle.Asked) {
    val drawers by ask.state.agents.drawers.collectAsStateWithLifecycle()
    val waits = !asked.request.starting
    val now = ask.state.answering(asked)
    Answers {
        FilledTonalButton({ ask.state.stop(ask.card, asked.request) }, enabled = waits) { Text(stringResource(Res.string.ask_keep_mine)) }
        Button({ ask.state.answerQuestion(asked, drawers.starter()?.id) }, enabled = waits && now.isAnswered) {
            Text(stringResource(if (now.isLast) Res.string.action_done else Res.string.ask_next))
        }
    }
}

@Composable
private fun PlanAnswers(ask: EditorAsk, planned: AskMiddle.Planned) {
    val drawers by ask.state.agents.drawers.collectAsStateWithLifecycle()
    val waits = !planned.request.starting
    Answers {
        FilledTonalButton({ ask.state.stop(ask.card, planned.request) }, enabled = waits) { Text(stringResource(Res.string.ask_keep_mine)) }
        Button({ ask.state.draw(ask.card, planned, drawers.starter()?.id) }, enabled = waits) { Text(stringResource(Res.string.ask_draw)) }
    }
}

@Composable
private fun Answers(buttons: @Composable RowScope.() -> Unit) {
    Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(8.dp), content = buttons)
}

/** Tiles stand over a waiting place until the card is stored, then fly to where it has them. */
@Composable
private fun MadePicture(state: AskState, made: MadeCard) {
    val drawn by remember(state, made.id) { state.drawnCard(made.id) }.collectAsStateWithLifecycle(null)
    val tiles by remember(state, made.id) {
        state.inWork(made.id).runningFold(emptyList<WorkTile>()) { last, now -> now.ifEmpty { last } }
    }.collectAsStateWithLifecycle(emptyList())
    val stored by state.storedCards.collectAsStateWithLifecycle()
    val card = made.result?.card ?: stored.firstOrNull { it.id == made.id && drawn != null }
    val drawings = drawn.orEmpty()
    val landed = remember { Animatable(if (card == null) 0f else 1f) }
    LaunchedEffect(card == null) { if (card != null) landed.animateTo(1f, Motion.settle) }
    if (card != null || tiles.isNotEmpty()) PlateTiles(card, drawings, tiles, { landed.value }, EditorCardPictures)
    val waiting by remember { derivedStateOf { landed.value < 1f } }
    if (waiting) {
        val place = if (tiles.isEmpty()) Modifier.aspectRatio(EMPTY_PLACE) else Modifier.padding(top = TileGap).aspectRatio(NEXT_PLACE)
        Box(Modifier.givesWayTo { landed.value }.fillMaxWidth().then(place).waitingPlate(RoundedTileRadius))
    }
}

private fun Modifier.givesWayTo(arrived: () -> Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val left = (1f - arrived()).coerceIn(0f, 1f)
    layout(placeable.width, (placeable.height * left).roundToInt()) { placeable.placeRelativeWithLayer(0, 0) { alpha = left } }
}

/** The picture of what a correction is about: the tile chosen on the card or the card on show. */
@Composable
internal fun AskSubject(state: AskState, subject: AskResult, work: EditorWork) {
    val colors = MaterialTheme.colorScheme
    val widget = work.index?.let { work.widgets[it] }
    Box(Modifier.testTag(ASK_SUBJECT_TAG).size(PictureSide)) {
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerLow)) {
            when (subject) {
                is AskResult.Card -> CardPicture(state, subject.card)
                is AskResult.Tile, is AskResult.Builtin -> widget?.let { TilePicture(work, it) }
            }
        }
        if (subject !is AskResult.Card && widget != null) {
            RemoveCross(
                stringResource(Res.string.ask_subject_remove),
                { state.detach(widget.id) },
                Modifier.align(Alignment.TopEnd).offset(x = PicturesCrossOut, y = -PicturesCrossOut),
            )
        }
    }
}

@Composable
private fun BoxScope.TilePicture(work: EditorWork, widget: Widget) {
    val view = work.samples.drawn.view(widget, work.env.kept(), work.moment.clock.value)
    Box(Modifier.align(Alignment.Center).clearAndSetSemantics { }) {
        TileThumbnail(view, DpSize(PictureSide, PictureSide), RoundedCornerShape(14.dp))
    }
}

@Composable
private fun CardPicture(state: AskState, card: CustomCard) {
    val drawings by remember(state, card.id) { state.drawings(card.id) }.collectAsStateWithLifecycle(emptyMap())
    val scaled = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredWidth(PictureWidth).graphicsLayer {
        scaleX = PictureSide / PictureWidth
        scaleY = scaleX
        transformOrigin = TransformOrigin(0f, 0f)
    }
    CardPreview(card, drawings, scaled, live = false)
}
