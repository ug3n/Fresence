package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.model.scene.CustomCard
import app.fresence.ui.editor.CardPreview
import app.fresence.ui.editor.EditorCardPictures
import app.fresence.ui.factory.AskKind
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskResult
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.Plate
import app.fresence.ui.factory.PlateTiles
import app.fresence.ui.factory.rememberMadeTiles
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_keep_mine
import app.fresence.ui.resources.ask_remove_subject
import app.fresence.ui.resources.factory_card_use
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal const val ASK_MADE_TAG = "ask-made"

private val PictureSide = 44.dp
private val PictureWidth = 382.dp

/** The card that stands in the middle in place of the user's own: in work, or finished with a `result` to answer. */
private class MadeCard(val id: String, val result: AskResult.Card?)

private fun AskMiddle.made(): MadeCard? = when (this) {
    AskMiddle.Own -> null
    is AskMiddle.InWork -> request.takeIf { it.kind == AskKind.CARD && it.drawing != null }?.let { MadeCard(it.id, null) }
    is AskMiddle.Finished -> (result as? AskResult.Card)?.let { MadeCard(it.id, it) }
    is AskMiddle.Opened -> MadeCard(result.id, result)
}

@Composable
internal fun standsIn(ask: EditorAsk?): Boolean {
    if (ask == null) return false
    val middle by ask.state.middle.collectAsStateWithLifecycle()
    return middle.made() != null
}

@Composable
internal fun AskedMiddle(ask: EditorAsk?, own: @Composable () -> Unit) {
    val latest by rememberUpdatedState(own)
    val mine = remember { movableContentOf { latest() } }
    if (ask == null) return mine()
    val middle by ask.state.middle.collectAsStateWithLifecycle()
    AnimatedContent(
        targetState = middle.made(),
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using SizeTransform(clip = false) },
        contentAlignment = Alignment.TopCenter,
        contentKey = { it?.id },
        label = "asked-middle",
    ) { made ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (made == null) mine() else Made(ask, made)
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

/** The picture of what a correction is about, with a cross that lets it go. */
@Composable
internal fun AskSubject(state: AskState, subject: AskResult, onDrop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(PictureSide + 6.dp)) {
        Box(Modifier.align(Alignment.BottomStart).size(PictureSide).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerLow)) {
            when (subject) {
                is AskResult.Card -> CardPicture(state, subject.card)
                is AskResult.Tile -> {
                    val scene = rememberMadeTiles(state.tiles).firstOrNull { it.look.tile == subject.id }?.drawings?.get(MadeTileSize)
                    val shown = remember(scene) { scene?.let(::sceneOf) }
                    if (shown != null) SceneTile(shown, Modifier.fillMaxSize(), turnable = false)
                }
            }
        }
        val named = stringResource(Res.string.ask_remove_subject)
        Box(
            Modifier.align(Alignment.TopEnd).size(18.dp).clip(CircleShape).background(colors.surfaceBright).pressable(onClick = onDrop),
            Alignment.Center,
        ) {
            Symbol("close", size = 14.dp, contentDescription = named)
        }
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
