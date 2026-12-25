package app.fresence.ui.room

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_add
import app.fresence.ui.room.clip.ClipFabAnswer
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.fill
import app.fresence.ui.room.clip.ink
import app.fresence.uikit.Answer
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.motionProgress
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

const val MEDIA_MENU_TAG = "media_menu"
private val MediaMenuGap = 12.dp
private const val GrowFromX = 0.25f
private const val GrowFromY = 0.3f
private const val GrowFadeStart = 0.05f
private const val GrowFadeSpan = 0.4f
const val MEDIA_MENU_BACK_DEPTH = 0.3f
private val MediaMenuMargin = 12.dp
internal val MediaMenuElevation = 6.dp
private const val SCRIM_ALPHA = 0.6f
internal val MediaMenuShape = RoundedCornerShape(28.dp)
private val MediaMenuMaxWidth = 420.dp
private val SourceTileShape = RoundedCornerShape(20.dp)

@OptIn(ExperimentalSharedTransitionApi::class)
internal class MenuShared(val scope: SharedTransitionScope, val open: Boolean)

internal val LocalMenuShared = compositionLocalOf<MenuShared?> { null }

private fun Modifier.keepsTaps(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent().changes.forEach { if (it.changedToDownIgnoreConsumed()) it.consume() }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxScope.MediaMenuShell(
    open: Boolean,
    fabTop: Dp,
    onDismiss: () -> Unit,
    covered: Boolean = false,
    backDepth: Float = MEDIA_MENU_BACK_DEPTH,
    content: @Composable () -> Unit,
) {
    val alpha by animateFloatAsState(if (covered) 0f else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val grow = rememberSettle(0f, Motion.panel(Motion.RestFraction))
    LaunchedEffect(open) { grow.settle(if (open) 1f else 0f) }
    MarkFrames(FrameAction.MEDIA_MENU, remember(grow) { grow.motionProgress() }) { grow.running }
    val back = remember(grow, backDepth) { LayerBack.scrub({ grow.value }, { grow.velocity }, grow::stop) { 1f - backDepth * it } }
    val dismiss by rememberUpdatedState(onDismiss)
    LayerBackHandler(
        back,
        open = open,
        travel = { 1f },
        action = FrameAction.MEDIA_MENU,
        onCommit = { value, speed ->
            grow.follow(value)
            grow.settle(0f, speed)
            dismiss()
        },
        onCancel = { value, speed ->
            grow.follow(value)
            grow.settle(1f, speed)
        },
    )
    val shown = { (if (back.active) back.value else grow.value).coerceIn(0f, 1f) }
    val mounted by remember(open) { derivedStateOf { open || grow.running || grow.value > 0f } }
    val gap = with(LocalDensity.current) { MediaMenuGap.toPx() }
    ScrimOverlay(mounted, { SCRIM_ALPHA * shown() }, onDismiss.takeIf { open }, Modifier.matchParentSize()) {
        SharedTransitionLayout(Modifier.matchParentSize()) {
            CompositionLocalProvider(LocalMenuShared provides remember(this, open) { MenuShared(this, open) }) {
                Box(Modifier.fillMaxSize()) {
                    NoticeAnchor(
                        Modifier.align(Alignment.BottomCenter).padding(start = MediaMenuMargin, end = MediaMenuMargin, bottom = fabTop + MediaMenuGap)
                            .windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Top)).padding(top = MediaMenuGap)
                            .widthIn(max = MediaMenuMaxWidth).fillMaxWidth(),
                    ) {
                        Surface(
                            shape = MediaMenuShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shadowElevation = MediaMenuElevation,
                            modifier = Modifier.testTag(MEDIA_MENU_TAG).fillMaxWidth().keepsTaps().graphicsLayer {
                                val p = shown()
                                this.alpha = alpha * ((p - GrowFadeStart) / GrowFadeSpan).coerceIn(0f, 1f)
                                scaleX = lerp(GrowFromX, 1f, p)
                                scaleY = lerp(GrowFromY, 1f, p)
                                translationY = (1f - p) * gap
                                transformOrigin = TransformOrigin(0.5f, 1f)
                            },
                        ) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
internal fun SourceTile(icon: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(
        onClick = onClick,
        shape = SourceTileShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier,
    ) {
        Column(
            Modifier.fillMaxHeight().padding(vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Symbol(icon, size = 28.dp)
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun PhotoFab(answer: Answer<ClipAnswer>, onClick: () -> Unit) {
    answer.Expires()
    val said = answer.value
    val last = key(answer) { lastWhile(said, said != null) }
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(said?.fill(scheme) ?: scheme.primaryContainer, effects)
    val ink by animateColorAsState(said?.ink(scheme) ?: scheme.onPrimaryContainer, effects)
    PressSurface(
        onClick = onClick,
        shape = CircleShape,
        color = fill,
        contentColor = ink,
        modifier = Modifier.heightIn(min = ClipFabSize).widthIn(min = ClipFabSize),
    ) {
        val motion = MaterialTheme.motionScheme
        val start by animateDpAsState(if (said != null) 16.dp else 0.dp, Motion.drawer)
        val end by animateDpAsState(if (said != null) 20.dp else 0.dp, Motion.drawer)
        val inset = Modifier.heightIn(min = ClipFabSize).padding(start = start.coerceAtLeast(0.dp), end = end.coerceAtLeast(0.dp))
        Row(inset, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Symbol("add_a_photo", contentDescription = stringResource(Res.string.media_add))
            AnimatedVisibility(
                said != null,
                enter = expandHorizontally(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
            ) { last?.let { ClipFabAnswer(it) } }
        }
    }
}
