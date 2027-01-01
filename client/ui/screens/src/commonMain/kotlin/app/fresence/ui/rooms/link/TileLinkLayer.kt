package app.fresence.ui.rooms.link

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.ui.layer.GrownColors
import app.fresence.ui.layer.GrownTile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_link_cancel
import app.fresence.ui.resources.tile_link_from
import app.fresence.ui.resources.tile_link_open
import app.fresence.ui.rooms.LocalFriendLinks
import app.fresence.uikit.safeDrawingWithoutKeyboard
import org.jetbrains.compose.resources.stringResource

private const val QUIET_ALPHA = 0.12f
private val PanelPadding = 22.dp
private val PanelMinHeight = 260.dp
private val ButtonHeight = 52.dp

/** The question about a link of a friend's tile: the tile grows over the dimmed screen. */
@Composable
internal fun TileLinkLayer() {
    val ask = LocalFriendLinks.current ?: return
    GrownTile(
        subject = ask.question,
        spot = { it.spot },
        title = { stringResource(Res.string.tile_link_from, it.name) },
        onDismiss = ask::cancel,
        insets = WindowInsets.safeDrawingWithoutKeyboard,
        minHeight = PanelMinHeight,
    ) { question, colors -> Question(question, colors, ask::cancel, ask::open) }
}

@Composable
private fun Question(question: LinkQuestion, colors: GrownColors, onCancel: () -> Unit, onOpen: () -> Unit) {
    val content = colors.content
    Column(Modifier.padding(PanelPadding), Arrangement.SpaceBetween) {
        val domainEndFirst = rememberScrollState(Int.MAX_VALUE)
        Column(Modifier.weight(1f, fill = false).verticalScroll(domainEndFirst), Arrangement.spacedBy(6.dp)) {
            Text(question.host, style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold))
            Text(stringResource(Res.string.tile_link_from, question.name), style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.fillMaxWidth().padding(top = PanelPadding), Arrangement.spacedBy(8.dp)) {
            Answer(stringResource(Res.string.tile_link_cancel), content.copy(alpha = QUIET_ALPHA), content, onCancel, Modifier.weight(1f))
            Answer(stringResource(Res.string.tile_link_open), content, colors.plate, onOpen, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Answer(label: String, container: Color, content: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick, modifier.heightIn(min = ButtonHeight), colors = ButtonDefaults.buttonColors(container, content)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}
