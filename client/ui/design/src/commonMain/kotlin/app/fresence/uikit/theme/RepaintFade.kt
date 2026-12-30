package app.fresence.uikit.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize

/**
 * Softens a change that repaints everything at once, like a new colour scheme: a still picture of the last frame
 * fades away over the new one, so the content composes once and not on every frame.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Stable
class RepaintFade {
    private val veil = Animatable(0f)
    private val fade = MotionScheme.expressive().slowEffectsSpec<Float>()
    private var leaving by mutableStateOf<ImageBitmap?>(null)
    private var frame: GraphicsLayer? = null

    /** Call on the UI thread right before the change. Does nothing while no [Frame] has painted. */
    suspend fun cover() {
        val last = frame?.takeIf { it.size != IntSize.Zero } ?: return
        leaving = last.toImageBitmap()
        veil.snapTo(1f)
    }

    @Composable
    fun Frame(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
        val layer = rememberGraphicsLayer()
        DisposableEffect(layer) {
            frame = layer
            onDispose {
                frame = null
                leaving = null
            }
        }
        LaunchedEffect(leaving) {
            if (leaving != null) {
                veil.animateTo(0f, fade)
                leaving = null
            }
        }
        Box(
            modifier.drawWithContent {
                layer.record {
                    this@drawWithContent.drawContent()
                    leaving?.let { drawImage(it, alpha = veil.value) }
                }
                drawLayer(layer)
            },
            content = content,
        )
    }
}
