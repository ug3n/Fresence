package app.fresence.ui.editor.shell

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.CustomCard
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
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_keep_mine
import app.fresence.ui.resources.factory_card_use
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource

internal const val ASK_MADE_TAG = "ask-made"
internal const val ASK_SUBJECT_TAG = "ask-subject"

private val PictureSide = 44.dp
private val PictureWidth = 382.dp

/** The card that stands in the middle in place of the user's own: in work, or finished with a `result` to answer. */
private class MadeCard(val id: String, val result: AskResult.Card?)

private fun AskMiddle.made(): MadeCard? = when (this) {
    AskMiddle.Own -> null
    is AskMiddle.InWork -> request.takeIf { it.kind == AskKind.CARD && it.drawing != null }?.let { MadeCard(it.id, null) }
    is AskMiddle.Finished -> MadeCard(result.id, result)
    is AskMiddle.Opened -> MadeCard(result.id, result)
}

@Composable
internal fun standsIn(ask: EditorAsk?): Boolean {
    if (ask == null) return false
    val middle by ask.state.middle.collectAsStateWithLifecycle()
    return middle.made() != null
}

@Composable
internal fun offersMainCard(frame: EditorFrame): Boolean = !standsIn(frame.ask) && frame.ownCard

@Composable
internal fun AskedMiddle(ask: EditorAsk?, own: @Composable () -> Unit) {
    val latest by rememberUpdatedState(own)
    val mine = remember { movableContentOf { latest() } }
    if (ask == null) return mine()
    val middle by ask.state.middle.collectAsStateWithLifecycle()
    KeyedContent(
        targetState = middle.made(),
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using SizeTransform(clip = false) },
        contentAlignment = Alignment.TopCenter,
        contentKey = { it?.id },
        label = "asked-middle",
    ) { made ->
        val resized = if (made == null) Modifier else Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold))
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
    val drawings by remember(state, made.id) { state.drawings(made.id) }.collectAsStateWithLifecycle(emptyMap())
    val inWork by remember(state, made.id) { state.inWork(made.id) }.collectAsStateWithLifecycle(emptyList())
    val result = made.result
    if (result == null && inWork.isEmpty()) return
    Plate(Modifier.widthIn(max = AskFieldMaxWidth - 32.dp).fillMaxWidth().testTag(ASK_MADE_TAG)) {
        PlateTiles(result?.card, drawings, if (result == null) inWork else emptyList(), { 1f }, EditorCardPictures)
    }
    if (result != null) {
        Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ state.answer(result) }) { Text(stringResource(Res.string.ask_keep_mine)) }
            Button({ ask.use(result) }) { Text(stringResource(Res.string.factory_card_use)) }
        }
    }
}

/** The picture of what a correction is about: the tile chosen on the card or the card on show. */
@Composable
internal fun AskSubject(state: AskState, subject: AskResult, work: EditorWork) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.testTag(ASK_SUBJECT_TAG).size(PictureSide).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerLow)) {
        when (subject) {
            is AskResult.Card -> CardPicture(state, subject.card)
            is AskResult.Tile -> work.index?.let { TilePicture(work, work.widgets[it]) }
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
