package app.fresence.ui.room.sticker

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.ExchangeFriendCover
import app.fresence.card.sticker.ExchangeFriendPane
import app.fresence.card.sticker.ExchangeFriendShape
import app.fresence.card.sticker.questionOf
import app.fresence.card.sticker.turned
import app.fresence.model.StickerId
import app.fresence.ui.model.StickerUi
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_camera
import app.fresence.ui.resources.exchange_photo_ready
import app.fresence.ui.resources.exchange_retake
import app.fresence.ui.resources.exchange_shoot
import app.fresence.ui.resources.join_not_now
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.Symbol
import app.fresence.uikit.blockTouches
import app.fresence.uikit.motionProgress
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleValue
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

internal fun friendPane(note: Pose): Pose {
    val arm = (ExchangeFriendPane.center - Offset(0.5f, 0.5f)) * note.size
    return Pose(note.centre + turned(arm, note.rotation), ExchangeFriendPane.width * note.size, note.rotation)
}

internal enum class PaneLook { COVERED, OPEN, LEAVING }

internal fun paneLook(stage: AnswerStage, covered: Boolean, shown: StickerUi?): PaneLook = when (stage) {
    AnswerStage.Opening -> PaneLook.COVERED
    AnswerStage.Framing, AnswerStage.Shooting -> if (covered) PaneLook.COVERED else PaneLook.OPEN
    is AnswerStage.Held, is AnswerStage.Sent -> PaneLook.OPEN
    AnswerStage.Closed -> if (shown?.exchange?.let { it.friend == null && !it.answered } == true) PaneLook.COVERED else PaneLook.LEAVING
}

@Composable
internal fun BoxScope.ExchangeAnswerOverlay(
    asked: StickerUi,
    shown: StickerUi?,
    pose: () -> Pose,
    camera: StillCamera,
    files: ShotFiles,
    noCamera: () -> Unit,
    send: suspend (file: String) -> Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val question = remember(asked.sticker) { questionOf(asked.sticker.items.mapNotNull { it.text }) }
    val session = camera.rememberSession()
    val sending by rememberUpdatedState(send)
    val close by rememberUpdatedState(onClose)
    val refused by rememberUpdatedState(noCamera)
    val answer = remember(session) { ExchangeAnswer(StickerId(asked.sticker.id), camera, session, files, { refused() }) { sending(it) } }
    val stage = answer.stage
    val shot = rememberShot(stage)
    val out = rememberSettle(0f, Motion.flight(Motion.RestFraction))
    val look = if (answer.handedOver) PaneLook.OPEN else paneLook(stage, answer.covered, shown)
    val cover = animateFloatAsState(if (look == PaneLook.COVERED) 1f else 0f, Motion.pageFade)
    val returning = stage is AnswerStage.Sent || stage == AnswerStage.Closed
    LaunchedEffect(answer) { answer.start(this) }
    LaunchedEffect(answer, shown) { answer.follow(shown) }
    LaunchedEffect(answer, returning) {
        when {
            !returning -> out.settle(1f)
            out.settleTo(0f).arrived -> answer.landed()
        }
    }
    LaunchedEffect(stage == AnswerStage.Closed, look) {
        if (stage != AnswerStage.Closed) return@LaunchedEffect
        snapshotFlow { out.value == 0f && !out.running && (look != PaneLook.COVERED || cover.value == 1f) }.first { it }
        close()
    }
    BackHandler(enabled = !returning) { answer.notNow() }
    MarkFrames(FrameAction.STICKER_PILE, remember(out) { out.motionProgress() }) { out.running }

    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var centred by remember { mutableStateOf<Pose?>(null) }
    val scrim = MaterialTheme.colorScheme.scrim
    val share = { out.value.coerceIn(0f, 1f) }
    Box(modifier.matchParentSize().onPlaced { root = it }) {
        val touches = if (stage is AnswerStage.Sent) Modifier else Modifier.blockTouches()
        Box(Modifier.matchParentSize().drawBehind { drawRect(scrim, alpha = share()) }.then(touches))
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard).padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AskedWords(question, asked.by?.let { stringResource(Res.string.exchange_photo_ready, it) }, Modifier.graphicsLayer { alpha = share() })
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) {
                Box(
                    Modifier.aspectRatio(1f).onPlaced { slot ->
                        centred = root?.localBoundingBoxOf(slot, clipBounds = false)?.let { Pose(it.center, it.width, 0f) }
                    }.flying({ friendPane(pose()) }, { centred }, out) { if (look == PaneLook.LEAVING) share() else 1f },
                ) { AnswerPane(session, asked, shot) { cover.value } }
            }
            AnswerControls(answer, out, held = shot != null, returning = returning)
        }
    }
}

private fun Modifier.flying(from: () -> Pose, to: () -> Pose?, out: SettleValue, shown: () -> Float) = graphicsLayer {
    val big = to()
    if (big == null || big.size <= 0f) {
        alpha = 0f
        return@graphicsLayer
    }
    val now = blend(from(), big, out.value)
    translationX = now.centre.x - big.centre.x
    translationY = now.centre.y - big.centre.y
    scaleX = now.size / big.size
    scaleY = scaleX
    rotationZ = now.rotation
    alpha = shown()
}

@Composable
internal fun AskedWords(question: String, note: String?, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Text(
            question,
            color = OnVeil,
            textAlign = TextAlign.Center,
            maxLines = QUESTION_LINES,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.headlineMedium,
        )
        if (note != null) {
            Text(
                note,
                color = OnVeil.copy(alpha = QUIET),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun rememberShot(stage: AnswerStage): ImageBitmap? {
    var kept by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(stage) {
        when (stage) {
            is AnswerStage.Held -> kept = stage.picture
            AnswerStage.Framing -> kept = null
            AnswerStage.Opening, AnswerStage.Shooting, is AnswerStage.Sent, AnswerStage.Closed -> Unit
        }
    }
    return when (stage) {
        is AnswerStage.Held -> stage.picture
        is AnswerStage.Sent -> stage.picture
        AnswerStage.Closed -> kept
        AnswerStage.Opening, AnswerStage.Framing, AnswerStage.Shooting -> null
    }
}

@Composable
private fun AnswerPane(session: StillSession, asked: StickerUi, picture: ImageBitmap?, cover: () -> Float) {
    Box(Modifier.fillMaxSize().clip(ExchangeFriendShape)) {
        session.Viewfinder(Modifier.fillMaxSize())
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        ExchangeFriendCover(asked.sticker.paper, Modifier.fillMaxSize().graphicsLayer { alpha = cover() })
    }
}

@Composable
private fun AnswerControls(answer: ExchangeAnswer, out: SettleValue, held: Boolean, returning: Boolean) {
    val drawn by remember(out, returning) { derivedStateOf { !returning || out.value > 0f } }
    Box(Modifier.fillMaxWidth().height(ShutterSide)) {
        if (!drawn) return@Box
        Row(
            Modifier.fillMaxSize().graphicsLayer { alpha = out.value.coerceIn(0f, 1f) },
            Arrangement.spacedBy(ControlGap, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            SideButton("close", stringResource(Res.string.join_not_now), enabled = !returning, onClick = answer::notNow)
            Shutter(
                stringResource(if (held) Res.string.exchange_retake else Res.string.exchange_shoot),
                held,
                ring = { answer.ring },
                enabled = !returning,
                onPress = { if (held) answer.retakeUnlessDoublePress() else answer.shoot() },
            )
            if (held) {
                Spacer(Modifier.size(SideButtonSide))
            } else {
                SideButton("cameraswitch", stringResource(Res.string.clip_camera), enabled = !returning, onClick = answer::flip)
            }
        }
    }
}

@Composable
internal fun SideButton(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(SideButtonSide)
            .clip(RoundedCornerShape(16.dp))
            .background(OnVeil.copy(alpha = TILE))
            .pressable(enabled, onClick = onClick)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) { Symbol(icon, tint = OnVeil) }
}

@Composable
internal fun Shutter(label: String, held: Boolean, ring: () -> Float, enabled: Boolean, onPress: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val rim = if (colors.surface.luminance() < HALF) colors.primary else colors.inversePrimary
    Box(
        Modifier.size(ShutterSide)
            .clip(CircleShape)
            .pressable(enabled, onClick = onPress)
            .semantics { contentDescription = label }
            .drawBehind { rim(rim, if (held) 1f - ring() else 1f) },
        Alignment.Center,
    ) {
        Box(
            Modifier.size(ShutterSide - ShutterGap * 2).background(if (held) OnVeil.copy(alpha = TILE) else OnVeil, CircleShape),
            Alignment.Center,
        ) { if (held) Symbol("undo", size = 28.dp, tint = OnVeil) }
    }
}

private fun ExchangeAnswer.retakeUnlessDoublePress() {
    if (ring > DOUBLE_PRESS_RING) retake()
}

private fun DrawScope.rim(tint: Color, left: Float) {
    val line = Stroke(ShutterRim.toPx(), cap = StrokeCap.Round)
    val inset = line.width / 2
    val box = Size(size.width - line.width, size.height - line.width)
    if (left < 1f) drawArc(tint.copy(alpha = TILE), 0f, 360f, false, Offset(inset, inset), box, style = line)
    if (left > 0f) drawArc(tint, -90f, 360f * left, false, Offset(inset, inset), box, style = line)
}

private const val QUESTION_LINES = 4
private const val QUIET = 0.7f
private const val TILE = 0.14f
private const val HALF = 0.5f
private const val DOUBLE_PRESS_RING = 0.1f
private val ShutterSide = 76.dp
private val ShutterGap = 7.dp
private val ShutterRim = 3.dp
private val SideButtonSide = 56.dp
internal val ControlGap = 36.dp
