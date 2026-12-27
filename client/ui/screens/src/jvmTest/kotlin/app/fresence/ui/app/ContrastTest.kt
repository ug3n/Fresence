package app.fresence.ui.app

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.tonedPaper
import app.fresence.card.tile.dimmedAlpha
import app.fresence.card.tile.globeGlass
import app.fresence.card.tile.tileColors
import app.fresence.ui.report.add
import app.fresence.ui.rooms.sampleSurface
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.floatingSurface
import app.fresence.uikit.theme.pageControl
import app.fresence.uikit.theme.pageSurface
import app.fresence.uikit.theme.sheetSurface
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Paper
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SURFACE_MIN = 4f
private const val CARD_ON_PAGE_MIN = 7f
private const val SHEET_SCRIM = 0.5f
private const val GLOBE_GLASS_MIN = 3f
private const val STICKER_MIN = 7f
private const val TONAL_LIGHT_STICKER_MIN = 2f
private const val TEXT_CONTRAST_MIN = 4f
private const val CONTRAST_OFFSET = 0.05f

private val Seeds = listOf(0xFFE57373, 0xFFFFB74D, 0xFFD4C050, 0xFF81C784, 0xFF4DB6AC, 0xFF64B5F6, 0xFF9575CD, 0xFFF06292, 0xFF00897B, 0xFF808080).map(::Color)

private class Look(val name: String, val scheme: ColorScheme, val dark: Boolean, val pastel: Boolean = false) {
    val tonalLight get() = !dark && !pastel
}

private val Looks: List<Look> = buildList {
    listOf(true, false).forEach { dark ->
        val mode = if (dark) "dark" else "light"
        add(Look("monochrome $mode", fallbackColorScheme(dark), dark, pastel = true))
        val palette = dynamicColorScheme(seedColor = Color(0xFF808080), isDark = dark, style = PaletteStyle.Monochrome)
        add(Look("monochrome-palette $mode", palette, dark, pastel = true))
        Seeds.forEach { seed -> add(Look("seed ${seed.value.toString(16).take(8)} $mode", dynamicColorScheme(seedColor = seed, isDark = dark), dark)) }
        add(Look("spritz $mode", spritzScheme(dark), dark))
    }
}

private fun spritzScheme(dark: Boolean): ColorScheme {
    val neutral = dynamicColorScheme(seedColor = Color(0xFF8B9480), isDark = dark, style = PaletteStyle.Neutral)
    return if (dark) neutral.copy(primary = Color(0xFFC4C8BA)) else neutral.copy(primary = Color(0xFF5B6055), primaryContainer = Color(0xFFE0E4D6))
}

@OptIn(ExperimentalTestApi::class)
private fun papersOf(scheme: ColorScheme): Map<Paper, Color> {
    var papers = emptyMap<Paper, Color>()
    runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = scheme) {
                papers = StickerPapers.associateWith { tonedPaper(it) }
            }
        }
        waitForIdle()
    }
    return papers
}

private class Measure(val look: Look, val what: String, val distance: Float)

@OptIn(ExperimentalTestApi::class)
class ContrastTest {
    private fun measures(look: Look): List<Measure> {
        val papers = papersOf(look.scheme)
        val card = look.scheme.cardSurface
        val sheet = look.scheme.sheetSurface
        val sample = look.scheme.sampleSurface
        fun dimmed(under: Color) = if (look.dark) under else look.scheme.scrim.copy(alpha = SHEET_SCRIM).compositeOver(under)
        fun measure(what: String, a: Color, b: Color) = Measure(look, what, oklabDistance(a, b))
        val pairs = StickerPapers.flatMapIndexed { i, a ->
            StickerPapers.drop(i + 1).map { b -> measure("sticker $a vs $b", papers.getValue(a), papers.getValue(b)) }
        }
        return pairs +
            StickerPapers.map { measure("sticker $it vs card", papers.getValue(it), card) } +
            measure("sheet vs card", sheet, dimmed(card)) +
            measure("sheet vs sample card", sheet, dimmed(sample)) +
            measure("sheet vs its row", sheet, look.scheme.surfaceContainer) +
            measure("sheet vs its tonal button", sheet, look.scheme.secondaryContainer) +
            measure("page control vs page", look.scheme.pageControl, look.scheme.pageSurface) +
            measure("row on the page vs page", look.scheme.floatingSurface, look.scheme.pageSurface) +
            measure("globe glass vs its tile", look.scheme.globeGlass, look.scheme.tileColors(null).first) +
            measure("card vs page", card, look.scheme.pageSurface) +
            measure("sample card vs page", sample, look.scheme.pageSurface) +
            measure("tile vs card", look.scheme.tileColors(null).first, card) +
            measure("avatar vs card", look.scheme.surfaceContainer, card)
    }

    private val all: List<Measure> by lazy { Looks.flatMap(::measures) }

    private fun report(what: (String) -> Boolean, min: (Look) -> Float): List<String> = all.filter { what(it.what) && it.distance < min(it.look) }
        .map { "${it.look.name}: ${it.what} differ by ${"%.1f".format(it.distance)}, need ${min(it.look)}" }

    @Test
    fun theSheetStandsOffTheCardsUnderIt() {
        val problems = report({ it == "sheet vs card" }) { SURFACE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aCardStandsOffTheLightPage() {
        val problems = report({ it == "card vs page" || it == "sample card vs page" }) { if (it.dark) 0f else CARD_ON_PAGE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun theLightSheetStandsOffTheSampleCards() {
        val problems = report({ it == "sheet vs sample card" }) { if (it.dark) 0f else SURFACE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun rowsAndButtonsStandOffTheLightSheetAndPage() {
        val problems =
            report({
                it == "sheet vs its row" || it == "sheet vs its tonal button" || it in listOf("page control vs page", "row on the page vs page")
            }) { if (it.dark) 0f else SURFACE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aTileAndAnAvatarStandOffTheLightCard() {
        val problems = report({ it == "tile vs card" || it == "avatar vs card" }) { if (it.dark) 0f else SURFACE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun theNameOfATileWithoutDataReadsOnTheLightCard() {
        val problems = Looks.filterNot { it.dark }.mapNotNull { look ->
            val scheme = look.scheme
            val (plate, ink) = scheme.tileColors(null)
            val faded = { color: Color -> color.copy(alpha = scheme.dimmedAlpha).compositeOver(scheme.cardSurface) }
            val ratio = contrast(faded(ink), faded(plate))
            "${look.name}: dimmed tile text ${"%.1f".format(ratio)}:1, need $TEXT_CONTRAST_MIN".takeIf { ratio < TEXT_CONTRAST_MIN }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + CONTRAST_OFFSET) / (dark + CONTRAST_OFFSET)
    }

    @Test
    fun theNewYearGlobeGlassStandsOffItsTile() {
        val problems = report({ it == "globe glass vs its tile" }) { GLOBE_GLASS_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun stickersDifferFromEachOther() {
        val problems = report({ it.startsWith("sticker") && "vs card" !in it }) { if (it.tonalLight) TONAL_LIGHT_STICKER_MIN else STICKER_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun stickersOnAMutedGreenWallpaperPaletteAreGreenNotPastel() {
        listOf(true, false).forEach { dark ->
            val pink = papersOf(spritzScheme(dark)).getValue(Paper.PAPER_PINK)
            assertTrue(pink.green > pink.red, "spritz ${if (dark) "dark" else "light"}: pink paper $pink is not green")
        }
    }

    @Test
    fun aStickerStandsOffTheCard() {
        val problems = report({ it.startsWith("sticker") && "vs card" in it }) { if (it.tonalLight) TONAL_LIGHT_STICKER_MIN else SURFACE_MIN }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
