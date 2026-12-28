package app.fresence.ui.factory

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_version
import app.fresence.uikit.pressable
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal fun tileVersionTag(number: Int) = "tile-version-$number"

private const val ACROSS = 2
private val Gap = 8.dp
private val RingWidth = 3.dp
private val RingGap = 6.dp
private val CellCorner = 22.dp
private val RingedCorner = 16.dp

@Composable
internal fun TileVersions(own: EditorTiles, id: String, modifier: Modifier = Modifier, onFirstRow: (Int) -> Unit = {}) {
    val card = own.card
    val view by card.tiles.view.collectAsStateWithLifecycle()
    val tile = view.tiles.firstOrNull { it.id == id } ?: return
    val setup = card.aheadOf(id)?.look?.setup ?: tile.setup ?: TileSetup()
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(Gap)) {
        TileTroubleLine(own, tile)
        tile.versions.asReversed().chunked(ACROSS).forEachIndexed { at, line ->
            val first = if (at == 0) Modifier.onPlaced { onFirstRow(it.positionInParent().y.roundToInt() + it.size.height) } else Modifier
            Row(first.fillMaxWidth(), Arrangement.spacedBy(Gap)) {
                line.forEach { version ->
                    key(version.number) {
                        VersionCell(
                            card,
                            TileLook(id, version.number, MadeTileSize, state = null, setup = setup),
                            stringResource(Res.string.factory_version, version.number, tile.versions.last().number),
                            tile.onCard == version.number,
                            Modifier.weight(1f).testTag(tileVersionTag(version.number)),
                        )
                    }
                }
                repeat(ACROSS - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun VersionCell(card: CardTiles, look: TileLook, name: String, onCard: Boolean, modifier: Modifier = Modifier) {
    val looks = remember { MutableStateFlow(look) }
    SideEffect { looks.value = look }
    val preview by remember { card.tiles.tilePreview(looks) }.collectAsStateWithLifecycle<TilePreview?>(null)
    val ring = if (onCard) {
        Modifier.border(RingWidth, MaterialTheme.colorScheme.primary, RoundedCornerShape(CellCorner)).padding(RingGap)
    } else {
        Modifier
    }
    Box(
        modifier
            .aspectRatio(1f)
            .then(ring)
            .pressable(role = Role.Button) { card.putVersion(look) }
            .semantics {
                contentDescription = name
                selected = onCard
            },
    ) {
        FactoryTile(preview?.scene, Modifier.fillMaxSize(), if (onCard) RingedCorner else CellCorner)
    }
}
