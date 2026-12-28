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
private val cyrillic = '\u0400'..'\u045F'
private const val CYRILLIC_LETTER = "\u0430"
private val latinChars = listOf(' '..'~', '\u00A0'..'\u00FF', '\u2010'..'\u2027', '\u2190'..'\u2193')
    .flatMap { it.toList() }.plus(listOf('\u2030', '\u2116', '\u20AC', '\u20BD', '\u2212', '\u2248', '\u2264', '\u2265')).joinToString("")
private val cyrillicChars = latinChars + cyrillic.joinToString("")

private val latinKerned = (' '..'~').toList()
private val cyrillicKerned = latinKerned + ('\u0410'..'\u044F') + listOf('\u0401', '\u0451')
private const val MIN_KERN = 15
private const val PAD = "|"
private const val RUNNING_DIGIT = "{since:0:d}"
private const val TABULAR = "0123456789 .,:;#$%+-=<>\u00a2\u00a3\u00a4\u00a7\u00ac\u00b1\u00d7\u00f7\u20ac\u20b9\u2212\u2248\u2260\u2264\u2265"

private val lines = listOf(
    "34%", "1 204", "99,9 ₽", "-12° · 48°", "GPU 96%", "0:00", "14:05", "11:11", "7:17", "12 / 30", "until Friday", "Ready to review",
    "3 reviews wait", "Coffee: 4 cups", "Today's focus", "WAVY AVATAR Type", "To-do, Yo.", "Жарко от 80°", "до отпуска 12 дней",
    "Выпито 6 стаканов", "Left 11 {until:0:hm}", "{since:0:hm} of 111", "Сервер не отвечает", "ЗАГРУЗКА ГПУ", "Тут ждут ревью: 5",
)

private class CardFont(file: String) {
    private val typeface by lazy {
        val bytes = URI(Res.getUri("font/$file")).toURL().openStream().use { it.readBytes() }
        checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(bytes)))
    }

    fun draws(text: String) = text.codePoints().allMatch { code -> typeface.getUTF32Glyph(code).toInt() != 0 }
}

private val flex = CardFont("google_sans_flex.ttf")
private val sans = CardFont("google_sans.ttf")
private val code = CardFont("google_sans_code.ttf")

private fun String.isCyrillic() = any { it in cyrillic }

private class Line(val text: String, val face: String) {
    val shipped: Boolean
        get() = when {
            face == "mono" -> code
            text.isCyrillic() -> sans
            else -> flex
        }.draws(text)
}

private fun List<String>.inEveryFace() = flatMap { text -> faces.map { Line(text, it) } }

@OptIn(ExperimentalTestApi::class)
class TileTextWidthsTest {
    @Test
    fun theRunnerMeasuresTextOfTheCardsOwnFontWithinTwoPercent() =
        assertMeasuredInOwnFont(lines.filterNot { it.isCyrillic() } + latinChars.map { "$PAD$it$PAD" })

    @Test
    fun russianTextIsMeasuredInTheShippedFontItIsDrawnInWithinTwoPercent() =
        assertMeasuredInOwnFont(lines.filter { it.isCyrillic() } + cyrillicChars.map { "$PAD$it$PAD$CYRILLIC_LETTER" })

    @Test
    fun aLineInAFontOfTheDeviceIsMeasuredWithin15Percent() = assertMeasured(lines.inEveryFace().filterNot { it.shipped }, 0.15f)

    private fun assertMeasuredInOwnFont(texts: List<String>) {
        val own = texts.inEveryFace().filter { it.shipped }
        assertTrue(own.size > 1000, "only ${own.size} lines are in the card's own font")
        assertMeasured(own, 0.02f)
    }

    private fun assertMeasured(measured: List<Line>, share: Float) = runComposeUiTest(testTimeout = 10.minutes) {
        var measure: ((String, String) -> Float)? = null
        setContent { measure = rememberSceneMeasure() }
        waitForIdle()
        val drawn = checkNotNull(measure)
        val off = measured.mapNotNull { line ->
            val real = drawn(line.text, line.face)
            val table = TileTextWidths.widthOf(line.text, line.face)
            "${line.face} '${line.text}' $table drawn $real".takeIf { abs(table - real) > real * share }
        }
        if (off.isNotEmpty()) println(tables(drawn))
        assertEquals(emptyList(), off.take(20), "${off.size} off; a fresh widths.json is in the output of this test")
    }

    private fun tables(drawn: (String, String) -> Float) =
        "{\"latin\":${table(drawn, latinChars, latinKerned, "")},\"cyrillic\":${table(drawn, cyrillicChars, cyrillicKerned, CYRILLIC_LETTER)}}"

    private fun table(drawn: (String, String) -> Float, chars: String, kerned: List<Char>, letter: String): String {
        fun advance(text: String, face: String) = ((drawn("$letter$PAD$text$PAD", face) - drawn("$letter$PAD$PAD", face)) * 1000).roundToInt()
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
        val tabular = faces.joinToString(",") { face ->
            val alone = advance(RUNNING_DIGIT, face)
            val own = TABULAR.map { "${quoted("$it")}:${advance("$it$RUNNING_DIGIT", face) - alone}" }
            "\"$face\":{${own.joinToString(",")}}"
        }
        return "{\"chars\":${quoted(chars)},\"other\":1000,\"tabular\":{$tabular},\"faces\":{$rows},\"kerns\":{$kerns}}"
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
