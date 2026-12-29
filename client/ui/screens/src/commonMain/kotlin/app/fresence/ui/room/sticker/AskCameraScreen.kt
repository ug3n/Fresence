package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.ExchangeSenderCover
import app.fresence.card.sticker.ExchangeSenderShape
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_camera
import app.fresence.ui.resources.exchange_ask_unseen
import app.fresence.ui.resources.exchange_shoot
import app.fresence.ui.resources.join_not_now
import app.fresence.uikit.BackHandler
import app.fresence.uikit.blockTouches
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

const val ASK_CAMERA_TAG = "exchange-ask-camera"

@Stable
internal class AskFilming {
    var on by mutableStateOf(false)
        private set
    var refused by mutableStateOf(false)
        private set

    fun start() {
        on = true
    }

    fun end(refused: Boolean) {
        on = false
        this.refused = refused
    }
}

@Composable
internal fun BoxScope.AskCameraLayer(draft: StickerDraft, filming: AskFilming) {
    val camera = draft.camera ?: return
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(filming.on, Modifier.matchParentSize(), enter = fadeIn(spec), exit = fadeOut(spec)) {
        AskCameraScreen(draft, camera, filming::end)
    }
}

@Composable
private fun AskCameraScreen(draft: StickerDraft, camera: StillCamera, onEnd: (refused: Boolean) -> Unit) {
    val session = camera.rememberSession()
    val ask = remember(session) { AskCamera(ShotTaker(camera, session, draft.shots), draft.ask::take) }
    val end by rememberUpdatedState(onEnd)
    val before = remember(session) { draft.ask.shot }
    val taken = draft.ask.shot?.takeIf { it !== before }
    val cover = animateFloatAsState(if (ask.covered && taken == null) 1f else 0f, Motion.pageFade)
    LaunchedEffect(ask) {
        ask.open(this)
        snapshotFlow { ask.stage }.first { it == AskStage.CLOSED }
        end(ask.refused)
    }
    val live = ask.stage != AskStage.CLOSED
    BackHandler(live) { ask.leave() }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim).blockTouches().testTag(ASK_CAMERA_TAG)
            .windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AskedWords(draft.ask.question, stringResource(Res.string.exchange_ask_unseen, draft.name))
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) {
            Box(Modifier.aspectRatio(1f).clip(ExchangeSenderShape)) {
                session.Viewfinder(Modifier.fillMaxSize())
                if (taken != null) Image(taken.picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                ExchangeSenderCover(draft.paper, Modifier.fillMaxSize().graphicsLayer { alpha = cover.value })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ControlGap), verticalAlignment = Alignment.CenterVertically) {
            SideButton("close", stringResource(Res.string.join_not_now), live, ask::leave)
            Shutter(stringResource(Res.string.exchange_shoot), held = false, ring = { 0f }, enabled = live, onPress = ask::shoot)
            SideButton("cameraswitch", stringResource(Res.string.clip_camera), live, ask::flip)
        }
    }
}
