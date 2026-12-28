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
private val CYRILLIC = '\u0400'..'\u04FF'
private const val PAD = "|"
private const val RUNNING_DIGIT = "{since:0:d}"
private const val TABULAR = "0123456789 .,:;#$%+-=<>\u00a2\u00a3\u00a4\u00a7\u00ac\u00b1\u00d7\u00f7\u20ac\u20b9\u2212\u2248\u2260\u2264\u2265"

private val lines = listOf(
    "34%", "1 204", "99,9 ₽", "-12° · 48°", "GPU 96%", "0:00", "14:05", "11:11", "7:17", "12 / 30", "until Friday", "Ready to review",
    "3 reviews wait", "Coffee: 4 cups", "Today's focus", "WAVY AVATAR Type", "To-do, Yo.", "Жарко от 80°", "до отпуска 12 дней",
    "Выпито 6 стаканов", "Left 11 {until:0:hm}", "{since:0:hm} of 111", "Сервер не отвечает", "ЗАГРУЗКА ГПУ", "Тут ждут ревью: 5",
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
        val own = (lines + chars.map { if (it in CYRILLIC) "\u0430${it}\u0430" else "$PAD$it$PAD" }).filter(::shipped)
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
        fun bar(script: String, face: String) = drawn("$script$PAD$PAD", face) - drawn("$script$PAD", face)
        fun advance(text: String, face: String): Int {
            val script = if (text.any { it in CYRILLIC }) "\u0430" else "a"
            return ((drawn("$PAD$text$PAD", face) - 2 * bar(script, face)) * 1000).roundToInt()
        }
        val rows = faces.joinToString(",") { face -> "\"$face\":[${chars.map { advance("$it", face) }.joinToString(",")}]" }
        val kerns = faces.joinToString(",") { face ->
            val alone = kerned.associateWith { advance("$it", face) }
            val pairs = kerned.flatMap { left ->
                kerned.mapNotNull { right ->
                    val by = advance("$left$right", face) - alone.getValue(left) - alone.getValue(right)
                    "${quoted("$left$right")}:$by".takeIf { abs(by) >= MIN_KERN && (left in CYRILLIC) == (right in CYRILLIC) }
                }
            }
            "\"$face\":{${pairs.joinToString(",")}}"
        }
        fun tabular(before: String) = faces.joinToString(",") { face ->
            val alone = advance("$before$RUNNING_DIGIT", face)
            val own = TABULAR.map { "${quoted("$it")}:${advance("$before$it$RUNNING_DIGIT", face) - alone}" }
            "\"$face\":{${own.joinToString(",")}}"
        }
        val figures = "\"tabular\":{${tabular("")}},\"cyrillicTabular\":{${tabular("\u0430")}}"
        return "{\"chars\":${quoted(chars)},\"other\":1000,$figures,\"faces\":{$rows},\"kerns\":{$kerns}}"
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
