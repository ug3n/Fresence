package app.fresence.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.client.tiles.TileTextWidths
import app.fresence.uikit.resources.Res
import app.fresence.uikit.runComposeUiTest
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import java.net.URI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private val faces = listOf("body", "strong", "hero", "tall", "wide", "light", "mono")
private val chars = listOf(' '..'~', '\u00A0'..'\u00FF', '\u0400'..'\u045F', '\u2010'..'\u2027', '\u2190'..'\u2193')
    .flatMap { it.toList() }.plus(listOf('\u2030', '\u2116', '\u20AC', '\u20BD', '\u2212', '\u2248', '\u2264', '\u2265')).joinToString("")

private val kerned = (' '..'~').plus('\u0410'..'\u044F').plus(listOf('\u0401', '\u0451'))
private const val MIN_KERN = 15

private val lines = listOf(
    "34%", "1 204", "99,9 ₽", "-12° · 48°", "GPU 96%", "0:00", "14:05", "12 / 30", "until Friday", "Ready to review",
    "3 reviews wait", "Coffee: 4 cups", "Today's focus", "WAVY AVATAR Type", "To-do, Yo.", "Жарко от 80°", "до отпуска 12 дней",
    "Выпито 6 стаканов", "Сервер не отвечает", "ЗАГРУЗКА ГПУ", "Тут ждут ревью: 5",
)

private val cardFonts by lazy {
    listOf("google_sans_flex.ttf", "google_sans_code.ttf").map { file ->
        val bytes = URI(Res.getUri("font/$file")).toURL().openStream().use { it.readBytes() }
        checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(bytes)))
    }
}

@OptIn(ExperimentalTestApi::class)
class TileTextWidthsTest {
    @Test
    fun theRunnerMeasuresTextOfTheCardsOwnFontWithinTwoPercent() {
        val own = (lines + chars.map { "0${it}0" }).filter(::shipped)
        assertTrue(own.size > 200, "only ${own.size} texts are in the card's own font")
        assertMeasured(own, 0.02f)
    }

    @Test
    fun aLineInAFontOfTheDeviceIsMeasuredWithin15Percent() = assertMeasured(lines.filterNot(::shipped), 0.15f)

    private fun shipped(text: String) = text.codePoints().allMatch { code -> cardFonts.all { it.getUTF32Glyph(code).toInt() != 0 } }

    private fun assertMeasured(texts: List<String>, share: Float) = runComposeUiTest(testTimeout = 10.minutes) {
        var measured: ((String, String) -> Float)? = null
        setContent { measured = rememberSceneMeasure() }
        waitForIdle()
        val drawn = checkNotNull(measured)
        val off = faces.flatMap { face ->
            texts.mapNotNull { text ->
                val real = drawn(text, face)
                val table = TileTextWidths.widthOf(text, face)
                "$face '$text' $table drawn $real".takeIf { abs(table - real) > real * share }
            }
        }
        if (off.isNotEmpty()) println(table(drawn))
        assertEquals(emptyList(), off.take(20), "${off.size} off; a fresh widths.json is in the output of this test")
    }

    private fun table(drawn: (String, String) -> Float): String {
        fun advance(text: String, face: String) = ((drawn("0${text}0", face) - drawn("00", face)) * 1000).roundToInt()
        val rows = faces.joinToString(",") { face -> "\"$face\":[${chars.map { advance("$it", face) }.joinToString(",")}]" }
        val kerns = faces.joinToString(",") { face ->
            val alone = kerned.associateWith { advance("$it", face) }
            val pairs = kerned.flatMap { left ->
                kerned.mapNotNull { right ->
                    val by = advance("$left$right", face) - alone.getValue(left) - alone.getValue(right)
                    "${quoted("$left$right")}:$by".takeIf { abs(by) >= MIN_KERN }
                }
            }
            "\"$face\":{${pairs.joinToString(",")}}"
        }
        return "{\"chars\":${quoted(chars)},\"other\":1000,\"faces\":{$rows},\"kerns\":{$kerns}}"
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
