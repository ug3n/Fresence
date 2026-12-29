package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.StickerPapers
import app.fresence.ui.season.LocalSeason
import app.fresence.uikit.theme.cardSurface

private val SwatchesMargin = 12.dp
private val SwatchesShape = RoundedCornerShape(28.dp)
private val SwatchHeight = 48.dp
private val SwatchPaper = 32.dp

@Composable
internal fun PaperSwatches(draft: StickerDraft) {
    val shapes = LocalSeason.current?.shapes.orEmpty()
    val sheets = remember(shapes) { paperKinds(shapes) }
    Surface(
        Modifier.widthIn(max = EditorMaxWidth).padding(start = SwatchesMargin, top = 8.dp, end = SwatchesMargin),
        shape = SwatchesShape,
        color = MaterialTheme.colorScheme.cardSurface,
    ) {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            sheets.forEachIndexed { i, sheet ->
                if (i == StickerPapers.size) StripDivider()
                val pick = {
                    draft.paper = sheet.paper
                    draft.shape = sheet.shape
                }
                KindSwatch(sheet, sheet.paper == draft.paper && sheet.shape == draft.shape, SwatchPaper, pick, Modifier.weight(1f).height(SwatchHeight))
            }
        }
    }
}
