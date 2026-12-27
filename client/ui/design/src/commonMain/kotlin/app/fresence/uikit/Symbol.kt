package app.fresence.uikit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import org.jetbrains.compose.resources.Font
import kotlin.math.roundToInt

private const val MAX_SYMBOL_NAME = 64

fun isSymbolName(name: String?): Boolean = name != null && name.length in 1..MAX_SYMBOL_NAME && name.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }

// Material Symbols draws an icon for the ligature of its name, so any name from fonts.google.com/icons works.
val LocalSymbolFamily = staticCompositionLocalOf<FontFamily?> { null }

@Composable
@NonRestartableComposable
fun Symbol(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
    shadow: Shadow? = null,
) = Symbol(name, { tint }, modifier, size, contentDescription, shadow)

@Composable
fun Symbol(name: String, tint: () -> Color, modifier: Modifier = Modifier, size: Dp = 24.dp, contentDescription: String? = null, shadow: Shadow? = null) {
    if (!remember(name) { isSymbolName(name) }) return
    val family = LocalSymbolFamily.current ?: Font(Res.font.material_symbols_rounded).let { font -> remember(font) { FontFamily(font) } }
    val em = with(LocalDensity.current) { size.toSp() }
    val measurer = rememberTextMeasurer()
    val glyph = remember(measurer, name, family, em) { measurer.measure(name, TextStyle(fontFamily = family, fontSize = em), softWrap = false, maxLines = 1) }
    Canvas(modifier.size(size).clearAndSetSemantics { contentDescription?.let { this.contentDescription = it } }) {
        val advance = glyph.getLineRight(0) - glyph.getLineLeft(0)
        // The em square stands on the baseline. The paragraph draws that one the rounded ascent below its top, which neither
        // its height nor firstBaseline says: both follow the rounded line box.
        val baseline = (glyph.firstBaseline - glyph.getBoundingBox(0).top).roundToInt()
        drawText(glyph, tint(), Offset((this.size.width - advance) / 2, (this.size.height + size.toPx()) / 2 - baseline), shadow = shadow)
    }
}
