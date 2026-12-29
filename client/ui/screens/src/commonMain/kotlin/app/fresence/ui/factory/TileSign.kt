package app.fresence.ui.factory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.model.scene.CustomTiles
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_wait_open
import app.fresence.ui.resources.tile_wait_ready
import app.fresence.ui.resources.tile_wait_sign
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal const val TILE_SIGN_TAG = "tile_sign"

private val SignHeight = 36.dp
private val SignFigure = 20.dp
private val SignNameMost = 160.dp

/** Says in a header that a tile is being drawn or waits to be seen. */
@Composable
internal fun TileSign(waits: TileWaitState, tiles: CustomTiles, onOpen: () -> Unit) {
    val wait by waits.wait.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<TileWait>(TileWait.Quiet) }
    SideEffect { if (wait != TileWait.Quiet) last = wait }
    AnimatedVisibility(
        wait != TileWait.Quiet,
        enter = fadeIn(Motion.swapIn) + expandHorizontally(Motion.disclose(), expandFrom = Alignment.End),
        exit = fadeOut(Motion.swapOut) + shrinkHorizontally(Motion.disclose(), shrinkTowards = Alignment.End),
    ) {
        val shown = wait.takeUnless { it == TileWait.Quiet } ?: last
        val open = {
            waits.send(TileWaitEvent.Unfold)
            onOpen()
        }
        Surface(
            open,
            Modifier.padding(horizontal = 4.dp).height(SignHeight).testTag(TILE_SIGN_TAG),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                when (shown) {
                    is TileWait.Made -> MadeSign(tiles, shown)

                    TileWait.Quiet, is TileWait.Drawing -> {
                        Box(Modifier.size(SignFigure), Alignment.Center) { WorkShape(true, SignFigure) }
                        SignWords(stringResource(Res.string.tile_wait_sign))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.MadeSign(tiles: CustomTiles, made: TileWait.Made) {
    val view by tiles.view.collectAsStateWithLifecycle()
    val custom = view.tiles.firstOrNull { it.id == made.tile && it.versions.isNotEmpty() }
    val drawn = custom?.let { rememberMadeTile(tiles, it).drawings[MadeTileSize] }
    val scene = remember(drawn) { drawn?.let(::sceneOf) }
    if (scene != null) SceneTile(scene, Modifier.size(SignFigure).clip(RoundedCornerShape(7.dp)), turnable = false)
    SignWords(stringResource(Res.string.tile_wait_ready, made.name))
    Text(stringResource(Res.string.tile_wait_open), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SignWords(text: String) = Text(
    text,
    Modifier.widthIn(max = SignNameMost),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)
