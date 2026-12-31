package app.fresence.ui.factory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import fresence.content.v1.Scene

private val TILE_CORNER = 38.dp
private const val INDICATOR_OVER_SHAPE = 1.26f

@Composable
internal fun FactoryTile(
    scene: Scene?,
    modifier: Modifier = Modifier,
    corner: Dp = TILE_CORNER,
    plate: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    Box(modifier.clip(RoundedCornerShape(corner)).background(plate)) {
        val drawn = remember(scene) { scene?.let(::sceneOf) }
        if (drawn != null) SceneTile(drawn, Modifier.fillMaxSize(), turnable = false)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WorkShape(working: Boolean, size: Dp, color: Color = MaterialTheme.colorScheme.primary) {
    AnimatedVisibility(working, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
        LoadingIndicator(Modifier.requiredSize(size * INDICATOR_OVER_SHAPE), color = color)
    }
}
