package app.fresence.ui.editor.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.LivingTiles
import app.fresence.card.scene.LocalLivingTiles
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTiles
import app.fresence.ui.factory.MadeTile
import fresence.content.v1.TileArt

/** The canvases of the tiles the editor draws that the card does not publish yet. */
@Stable
internal class EditorDrawn {
    var offered by mutableStateOf(emptyList<MadeTile>())
    var newer by mutableStateOf(emptyList<MadeTile>())
    var missing by mutableStateOf(emptyList<MadeTile>())
}

/** A gallery or missing drawing yields to the card's, a newer stand-in replaces it even with no canvas of its own. */
internal fun editorCanvases(card: Map<CanvasSlot, TileArt>, room: RoomId?, drawn: EditorDrawn): Map<CanvasSlot, TileArt> {
    val canvases = mutableMapOf<CanvasSlot, TileArt>()
    (drawn.offered + drawn.missing).forEach { tile -> tile.art.forEach { (size, art) -> canvases[CanvasSlot(tile.look.tile, size)] = art } }
    card.filterKeys { it.owner == null && (room == null || it.room == null || it.room == room) }
        .entries.sortedBy { it.key.room != null }
        .forEach { (slot, art) -> canvases[CanvasSlot(slot.tile, slot.size)] = art }
    drawn.newer.forEach { tile ->
        tile.drawings.keys.forEach { size ->
            val slot = CanvasSlot(tile.look.tile, size)
            val art = tile.art[size]
            if (art == null) canvases.remove(slot) else canvases[slot] = art
        }
    }
    return canvases
}

/** One [LivingTiles] for the whole editor, so the canvases of the card and the gallery are drawn and one of them moves. */
@Composable
internal fun WithEditorCanvases(tiles: CustomTiles?, room: RoomId?, drawn: EditorDrawn, content: @Composable () -> Unit) {
    val published = remember(tiles) { tiles?.canvases }?.collectAsStateWithLifecycle()
    val latestPublished by rememberUpdatedState(published)
    val latestRoom by rememberUpdatedState(room)
    val living = remember(drawn) {
        val canvases = derivedStateOf { editorCanvases(latestPublished?.value.orEmpty(), latestRoom, drawn) }
        LivingTiles { canvases.value }
    }
    CompositionLocalProvider(LocalLivingTiles provides living, content = content)
}
