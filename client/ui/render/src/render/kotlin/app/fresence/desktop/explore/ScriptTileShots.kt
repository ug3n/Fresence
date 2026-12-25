package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.tile.WidgetTile
import app.fresence.demo.DEMO_START
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.PUSHED_PREFIX
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.editor.ShownGallery
import app.fresence.ui.editor.gallery
import app.fresence.ui.editor.rememberGallerySamples
import app.fresence.ui.editor.widgetGallery
import app.fresence.ui.editor.withPushed
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.Value
import fresence.content.v1.ValueMood
import fresence.content.v1.ValueView
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.encodeUtf8
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private class ScriptSample(val name: String, val label: String, val value: Value?, val stale: Boolean = false)

private fun scriptText(text: String, subtext: String = "") = Value(text = TextValue(text = text, subtext = subtext))

private fun scriptFraction(text: String, fill: Float, parts: List<Float> = emptyList(), subtext: String = "") =
    Value(fraction = Fraction(label = TextValue(text = text, subtext = subtext), fill = fill, parts = parts))

private fun scriptAgent(text: String, mood: ValueMood) = Value(text = TextValue(text = text), view = ValueView.VALUE_VIEW_AGENT, mood = mood)

private val ScriptDays = List(24) { listOf(0.3f, 0.6f, 0.8f, 0f, 0.15f, 0.55f, 1f)[it % 7] }

private const val AwayEn = "Away until Monday, ask Theo if the build breaks"
private const val AwayRu = "До понедельника меня нет, если сборка упадет - к Тео"

private val CoreLoads = listOf(0.9f, 0.3f, 0.6f, 0.2f, 0.8f, 0.35f, 0.1f, 0.5f, 0.55f, 0.3f, 0.4f, 0.38f)

private fun scriptSamples(ru: Boolean): List<ScriptSample> {
    fun s(en: String, russian: String) = if (ru) russian else en
    return listOf(
        ScriptSample("waiting", s("Coding agent", "Агент кода"), scriptAgent(s("waiting for me", "ждет меня"), ValueMood.VALUE_MOOD_WAITING)),
        ScriptSample("working", s("API agent", "Агент API"), scriptAgent(s("fixing tests", "чинит тесты"), ValueMood.VALUE_MOOD_WORKING)),
        ScriptSample("done", s("Docs agent", "Агент доков"), scriptAgent(s("all done", "все готово"), ValueMood.VALUE_MOOD_DONE)),
        ScriptSample("commit", s("Commits", "Коммиты"), scriptFraction("7", 0.7f, ScriptDays).copy(view = ValueView.VALUE_VIEW_DAYS)),
        ScriptSample("server", "Minecraft", Value(view = ValueView.VALUE_VIEW_SLOTS, count = 3, max = 20, text = TextValue(text = "3"))),
        ScriptSample("backup", s("Backup", "Бэкап"), scriptFraction("412 GB", 0.44f, subtext = s("of 931", "из 931"))),
        ScriptSample("cores", s("Cores", "Ядра"), scriptFraction("44%", 0.44f, CoreLoads)),
        ScriptSample("note", s("Note", "Заметка"), scriptText(s(AwayEn, AwayRu))),
        ScriptSample("pizza", s("Pizza", "Пицца"), scriptText("12:40", s("in 40 min", "через 40 мин"))),
        ScriptSample("plain", s("3D print", "3D печать"), scriptText(s("40 min", "40 мин"), s("left", "осталось"))),
        ScriptSample("time", s("Deploy", "Деплой"), Value(time = TimePoint(time = scriptWire(DEMO_START - 12.minutes)))),
        ScriptSample("build", s("Build", "Сборка"), scriptText(s("passed", "прошла")), stale = true),
        ScriptSample("mood", s("Mood", "Настроение"), null),
    )
}

private fun scriptWire(at: kotlin.time.Instant) = com.squareup.wire.Instant.ofEpochSecond(at.epochSeconds, 0)

private val ScriptDevice = DeviceId("laptop".encodeUtf8())

private fun scriptViews(samples: List<ScriptSample>, cols: Int): List<WidgetView> {
    val widgets = samples.map { s ->
        Widget(
            place = Place(cols = cols, rows = 1),
            forms = listOf(Form.FORM_TEXT),
            measure = MeasureTile(ref = ElementRef(element = PUSHED_PREFIX + s.name)),
            label = s.label,
        )
    }
    val elements = samples.filter { it.value != null }.associate {
        val id = PUSHED_PREFIX + it.name
        ElementId(id) to Element(
            id = id,
            value_ = it.value,
            observed_at = scriptWire(if (it.stale) DEMO_START - 3.hours else DEMO_START),
            valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
        )
    }
    return widgets.map { w ->
        val card = Card(
            devices = listOf(Device(device_id = ScriptDevice.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(w)),
        )
        resolveCard(card, setOf(ScriptDevice), mapOf(ScriptDevice to elements), DEMO_START).detail.single()
    }
}

private val ScriptCell = cellSize(336.dp)

@Composable
private fun ScriptCards(samples: List<ScriptSample>) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for (widths in listOf(listOf(1, 2), listOf(4))) {
            Column(
                Modifier.width(span(4, ScriptCell) + 24.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.cardSurface).padding(12.dp),
                Arrangement.spacedBy(TileGap),
            ) {
                val byWidth = widths.map { scriptViews(samples, it) }
                samples.indices.forEach { i ->
                    Box(Modifier.size(span(4, ScriptCell), ScriptCell)) {
                        var col = 0
                        widths.forEachIndexed { k, cols ->
                            WidgetTile(byWidth[k][i], null, null, false, Modifier.offset((ScriptCell + TileGap) * col).size(span(cols, ScriptCell), ScriptCell))
                            col += cols
                        }
                    }
                }
            }
        }
    }
}

private fun <T> at(ms: Int, first: T, vararg later: Pair<Int, T>): T = later.lastOrNull { ms >= it.first }?.second ?: first

private fun motionSamples(ms: Int): List<ScriptSample> {
    val (mood, status) = at(
        ms,
        ValueMood.VALUE_MOOD_WORKING to "reading code",
        900 to (ValueMood.VALUE_MOOD_WORKING to "fixing tests"),
        2200 to (ValueMood.VALUE_MOOD_WAITING to "waiting for me"),
        3600 to (ValueMood.VALUE_MOOD_DONE to "all done"),
        5000 to (ValueMood.VALUE_MOOD_WORKING to "next task"),
    )
    val players = at(ms, 1, 1200 to 3, 3000 to 7, 4600 to 2)
    val commits = at(ms, 0, 1500 to 2, 3200 to 7)
    val fill = at(ms, 0.18f, 1800 to 0.72f, 4200 to 0.4f)
    return listOf(
        ScriptSample("agent", "API agent", scriptAgent(status, mood)),
        ScriptSample("server", "Minecraft", Value(view = ValueView.VALUE_VIEW_SLOTS, count = players, max = 20, text = TextValue(text = "$players"))),
        ScriptSample(
            "commit",
            "Commits",
            scriptFraction("$commits", commits / 7f, ScriptDays.dropLast(1) + commits / 7f).copy(view = ValueView.VALUE_VIEW_DAYS),
        ),
        ScriptSample("backup", "Backup", scriptFraction("${(fill * 931).toInt()} GB", fill, subtext = "of 931").copy(view = ValueView.VALUE_VIEW_LEVEL)),
    )
}

@Composable
private fun MotionCard(ms: Int) {
    val samples = motionSamples(ms)
    val widths = listOf(1, 2, 4).associateWith { scriptViews(samples, it) }

    @Composable
    fun Tile(sample: Int, cols: Int) = WidgetTile(widths.getValue(cols)[sample], null, null, false, Modifier.size(span(cols, ScriptCell), ScriptCell))
    Column(
        Modifier.width(span(4, ScriptCell) + 24.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.cardSurface).padding(12.dp),
        Arrangement.spacedBy(TileGap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
            repeat(samples.size) { Tile(it, 1) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
            Tile(0, 2)
            Tile(1, 2)
        }
        Tile(0, 4)
        Tile(1, 4)
        Tile(2, 4)
        Tile(3, 2)
    }
}

@Composable
private fun ScriptGroup(samples: List<ScriptSample>) {
    val pushed = samples.mapNotNull { s -> s.value?.let { s.name to it } }.toMap()
    val empty = remember { gallery(emptyList(), emptyList(), false, GridKind.DETAIL, null, emptyList()) }
    val offered = empty.copy(examples = emptyList()).withPushed(pushed, ScriptDevice.bytes, GridKind.DETAIL)
    val shown = ShownGallery(offered, rememberGallerySamples(offered))
    LazyColumn(Modifier.width(392.dp)) {
        widgetGallery(false, false, Layout(), shown, { _, _, _, _, _ -> }, { _, _ -> }, { _, _, _, _, _ -> }, {})
    }
}

class ScriptTileShots {
    init {
        useRenderImageLoader()
    }

    @Test
    fun sheets() {
        val before = Locale.getDefault()
        for ((language, dark) in listOf("en" to true, "en" to false, "ru" to true)) {
            Locale.setDefault(Locale.forLanguageTag(language))
            val samples = scriptSamples(language == "ru")
            val name = "$language-${if (dark) "dark" else "light"}"
            shoot("card-$name", 744, 1180, dark) { ScriptCards(samples) }
            shoot("editor-$name", 424, 900, dark) { ScriptGroup(samples) }
        }
        Locale.setDefault(before)
    }

    @Test
    fun motion() {
        val scale = 2.5f
        val time = mutableIntStateOf(0)
        val clock = SceneClock()
        ImageComposeScene((392 * scale).toInt(), (540 * scale).toInt(), Density(scale), clock) {
            val scheme = dynamicColorScheme(seedColor = Color(0xFF4C8B3F), isDark = true)
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalZone provides TimeZone.UTC,
                    LocalContentColor provides scheme.onSurface,
                ) {
                    Box(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp)) { MotionCard(time.intValue) }
                }
            }
        }.use { scene ->
            scene.settle(waitMs = 1000).close()
            saveVideo("script-impl/motion", scene, 6400, startNanos = 3_000_000_000L, clock = clock) { ms -> time.intValue = ms }
        }
    }

    private fun shoot(name: String, width: Int, height: Int, dark: Boolean, content: @Composable () -> Unit) {
        val scale = 2f
        ImageComposeScene((width * scale).toInt(), (height * scale).toInt(), Density(scale)) {
            val scheme = dynamicColorScheme(seedColor = Color(0xFF4C8B3F), isDark = dark)
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalZone provides TimeZone.UTC,
                    LocalContentColor provides scheme.onSurface,
                ) {
                    Box(Modifier.fillMaxSize().background(scheme.surface).padding(16.dp)) { content() }
                }
            }
        }.use { scene ->
            scene.settle(waitMs = 1000).close()
            saveMockup("script-impl/$name", scene.settle())
        }
    }
}
