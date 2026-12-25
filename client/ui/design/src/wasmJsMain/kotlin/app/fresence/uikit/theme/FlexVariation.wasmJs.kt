package app.fresence.uikit.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Typeface
import app.fresence.uikit.resources.Res
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontVariation as SkiaVariation
import org.jetbrains.skia.Typeface as SkiaTypeface

// The resources library copies the whole 4 MB file into Skia's memory for every axis setting, about 100 ms of the only thread each;
// Skia's clones share the bytes of the typeface they come from.
internal object FlexTypeface {
    private var base by mutableStateOf<SkiaTypeface?>(null)
    private val families = HashMap<FontVariation.Settings, FontFamily>()

    init {
        MainScope().launch {
            val bytes = Res.readBytes("font/google_sans_flex.ttf")
            base = checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(bytes))) { "bundled_font_unreadable" }
        }
    }

    val loaded: Boolean get() = base != null

    fun family(settings: FontVariation.Settings): FontFamily {
        val base = base ?: return FontFamily.Default
        return families.getOrPut(settings) {
            val variations = settings.settings.map { SkiaVariation(it.axisName, it.toVariationValue(null)) }
            FontFamily(Typeface(base.makeClone(variations.toTypedArray()), alias = "google_sans_flex $variations"))
        }
    }
}

@Composable
internal actual fun flexVariation(weight: FontWeight, settings: FontVariation.Settings): FontFamily = FlexTypeface.family(settings)
