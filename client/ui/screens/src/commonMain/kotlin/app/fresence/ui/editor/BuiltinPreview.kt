package app.fresence.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.model.PersonCardView
import app.fresence.ui.BuiltinPack
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import app.fresence.ui.media
import app.fresence.ui.resources
import app.fresence.uikit.now
import fresence.content.v1.Element
import okio.ByteString
import org.jetbrains.compose.resources.stringResource

internal class PackPreview(val card: PersonCardView)

@Composable
internal fun BuiltinPack.preview(sources: List<String>): PackPreview {
    val layout = layoutFor(sources)
    val strings = layout.resources.associateWith { stringResource(it) }
    val now = now()
    return remember(layout, strings, now, sources) {
        val samples = sampleElements(now).let { s -> track?.let { s.withElement(Element(id = MEDIA_ELEMENT, media = it.media(now)), now) } ?: s }
        PackPreview(previewCard(layout.layout(ByteString.EMPTY, strings::getValue), OwnReadings(), samples, now).card)
    }
}
