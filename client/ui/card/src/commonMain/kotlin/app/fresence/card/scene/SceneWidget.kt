package app.fresence.card.scene

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.fresence.uikit.Haptic
import app.fresence.uikit.minute
import app.fresence.uikit.rememberHaptics
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import fresence.content.v1.Widget
import fresence.content.v1.Scene as WireScene

private const val TILE_PREFIX = "tile_"

internal val Widget.sceneTile: String? get() = scene?.ref?.element?.removePrefix(TILE_PREFIX)

/** [art] holds the whole scene of the tile, so it is drawn in place of [wire], which has no canvas. */
@Composable
internal fun rememberScene(wire: WireScene?, art: TileArt? = null): Scene? = remember(wire, art) {
    wire?.let { art?.let { drawn -> drawn.sizes.single().scene?.let { sceneOf(it, drawn.outlines, drawn.glyphs) } } ?: sceneOf(it) }
}

@Composable
internal fun SceneWidget(widget: Widget, scene: Scene, refused: @Composable (CanvasPicture.Refused) -> Unit) {
    val acts = LocalTileActs.current
    val haptics = rememberHaptics()
    val now = minute().value.toEpochMilliseconds()
    val words = remember(widget, now) {
        { face: Scene -> (listOf(widget.label) + face.spokenTexts(now)).filter(String::isNotBlank).joinToString(", ") }
    }
    val tile = widget.sceneTile
    val links = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val open = { address: String ->
        try {
            links.openUri(address)
        } catch (e: Exception) {
            haptics.play(Haptic.TILE_REFUSED)
        }
    }
    val onTap: ((Tap) -> Unit)? = if (acts != null && tile != null && acts.allows(tile)) {
        { tap: Tap ->
            haptics.play(Haptic.TILE_TAPPED)
            if (tap.open_.isEmpty()) {
                acts.act(tile, tap)
            } else {
                val bounds = placed[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
                acts.opens(TileSpot(bounds, sceneColor(scene.plate, colors)), tap.open_, open)
            }
        }
    } else {
        null
    }
    val takes = remember(acts) { { tap: Tap -> acts?.takes(tap) != false } }
    val turnable = acts != null
    val wholeSpeaks = (turnable && scene.back != null) || (onTap != null && scene.tap?.let(takes) == true)
    val described = if (wholeSpeaks) Modifier else Modifier.semantics { contentDescription = words(scene) }
    val kept = if (tile != null && acts?.inSeries(tile) == true) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier
    val modifier = Modifier.fillMaxSize().onPlaced { placed[0] = it }.then(described).then(kept)
    SceneTile(scene, modifier, words = words, onTap = onTap, takes = takes, turnable = turnable, refused = refused)
}
