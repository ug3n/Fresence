@file:Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.shownShape
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_date
import app.fresence.ui.resources.editor_on_missing
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.segmentedWidth
import fresence.content.v1.OnMissing
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

private val MissingChoices = listOf(OnMissing.ON_MISSING_DIM, OnMissing.ON_MISSING_HIDE)

@Composable
internal fun ShapeAndDateTiles(widget: Widget, shapes: List<TileShape>?, onShape: (TileShape) -> Unit, date: LocalDate?, onDate: ((LocalDate) -> Unit)?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shapes != null || onDate != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shapes != null) {
                    SettingTile(stringResource(widget.shownShape.label), null, Modifier.weight(1f)) {
                        Box(Modifier.size(22.dp).clip(widget.shownShape.glyph()).background(LocalContentColor.current))
                    }
                }
                if (onDate != null) {
                    var picking by remember { mutableStateOf(false) }
                    SettingTile(date?.short() ?: stringResource(Res.string.editor_date), { picking = true }, Modifier.weight(1f)) {
                        Symbol("calendar_today", size = 22.dp)
                    }
                    if (picking) DatePick(date, onDate) { picking = false }
                }
            }
        }
        if (shapes != null) ShapePicker(widget.shownShape, shapes, onShape)
    }
}

private val MissingGroupWidth = 140.dp

@Composable
internal fun MissingRow(onMissing: OnMissing, onChange: (OnMissing) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    val padding = PaddingValues(horizontal = 6.dp)
    val choices = MissingChoices.map { stringResource(it.label) }
    FlowRow(
        modifier.heightIn(min = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.editor_on_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.weight(1f))
        SegmentedChoice(
            MissingChoices,
            if (onMissing == OnMissing.ON_MISSING_DIM) OnMissing.ON_MISSING_DIM else OnMissing.ON_MISSING_HIDE,
            { choices[MissingChoices.indexOf(it)] },
            Modifier.width(maxOf(segmentedWidth(choices, padding), MissingGroupWidth)),
            contentPadding = padding,
            compact = true,
        ) { onChange(it) }
    }
}

@Composable
internal fun SettingTile(value: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tile = modifier.height(40.dp)
    val content: @Composable () -> Unit = {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) { icon() }
            Text(value, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (onClick == null) {
        Surface(modifier = tile, shape = RoundedCornerShape(50), color = scheme.surfaceContainerHigh, content = content)
    } else {
        Surface(onClick = onClick, modifier = tile, shape = RoundedCornerShape(50), color = scheme.surfaceContainerHigh, content = content)
    }
}
