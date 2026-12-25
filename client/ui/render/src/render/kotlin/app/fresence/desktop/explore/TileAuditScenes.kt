package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.WidgetKind
import app.fresence.desktop.InlineCloudSprites
import app.fresence.desktop.RenderSchemes
import app.fresence.desktop.audit.AuditCell
import app.fresence.desktop.audit.AuditTile
import app.fresence.desktop.audit.EnglishLabels
import app.fresence.desktop.audit.FontScales
import app.fresence.desktop.audit.PHONE_CARD_DP
import app.fresence.desktop.audit.PhoneCell
import app.fresence.desktop.audit.RussianLabels
import app.fresence.desktop.audit.auditTile
import app.fresence.desktop.audit.batteryTile
import app.fresence.desktop.audit.filledOnly
import app.fresence.desktop.audit.formTile
import app.fresence.desktop.audit.imageTile
import app.fresence.desktop.audit.label
import app.fresence.desktop.audit.mediaTile
import app.fresence.desktop.audit.shapes
import app.fresence.desktop.audit.valueTile
import app.fresence.desktop.audit.weatherSkyTile
import app.fresence.desktop.audit.wire
import app.fresence.desktop.exact
import app.fresence.desktop.saveLayout
import app.fresence.desktop.saveMockup
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.WeatherCondition
import kotlinx.datetime.TimeZone
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

private const val SCALE = 2f
private const val WIDE_CARD_DP = 671
private const val SETTLE_FRAMES = 40
private const val FRAME_NANOS = 50_000_000L
private const val IMAGE_LOAD_WAIT_MS = 400L
private val SkyConditions = WeatherCondition.entries.filter { it != WeatherCondition.WEATHER_CONDITION_UNSPECIFIED }
private val LineupSizes = listOf(GridSize(1, 1), GridSize(2, 1))
private val LineupColumn = 104.dp
private val Luma = floatArrayOf(0.2126f, 0.7152f, 0.0722f, 0f, 0f)
private val Pad = 16.dp
private val LabelWidth = 84.dp
private val ColumnGap = 10.dp
private val RowGap = 6.dp
private val LineHeight = 24.dp
private val BlockGap = 14.dp
private val WideCell = cellSize(WIDE_CARD_DP.dp)

private val Lineup by lazy {
    listOf(
        batteryTile(1),
        batteryTile(2),
        batteryTile(3),
        batteryTile(4),
        valueTile("ring cpu", Form.FORM_RING, "cpu"),
        valueTile("chip cpu", Form.FORM_CHIP, "cpu", ColorRole.COLOR_PRIMARY_CONTAINER),
        valueTile("ring disk", Form.FORM_RING, "disk"),
        valueTile("figure memory", Form.FORM_FIGURE, "memory", ColorRole.COLOR_TERTIARY_CONTAINER),
        valueTile("timer together", Form.FORM_TIMER, "together", mode = TimeMode.TIME_MODE_SINCE, icon = "favorite"),
        mediaTile("player", Form.FORM_PLAYER),
        mediaTile("vinyl", Form.FORM_VINYL),
        mediaTile("cover", Form.FORM_COVER),
        formTile("clock", WidgetKind.CLOCK, Form.FORM_CLOCK),
        formTile("face", WidgetKind.CLOCK, Form.FORM_FACE),
        formTile("day", WidgetKind.CLOCK, Form.FORM_DAY),
        formTile("sky", WidgetKind.WEATHER, Form.FORM_SKY),
        formTile("temp", WidgetKind.WEATHER, Form.FORM_TEMP),
        formTile("moon", WidgetKind.WEATHER, Form.FORM_MOON),
        formTile("sun", WidgetKind.WEATHER, Form.FORM_SUN),
        formTile("game banner", WidgetKind.GAME, Form.FORM_BANNER),
        formTile("game cover", WidgetKind.GAME, Form.FORM_COVER),
        formTile("chess rating", WidgetKind.CHESS, Form.FORM_RATING),
        imageTile("image"),
    )
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Clip)

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun GridSheet(tile: AuditTile) {
    Column(Modifier.padding(Pad)) {
        Caption("${tile.name} | light, ru, card ${PHONE_CARD_DP}dp, cell ${PhoneCell.value.toInt()}dp, rows: shape and fontScale", Modifier.height(LineHeight))
        tile.sizes.forEach { size ->
            val width = span(size.cols, PhoneCell)
            Row(Modifier.height(LineHeight), horizontalArrangement = Arrangement.spacedBy(ColumnGap), verticalAlignment = Alignment.CenterVertically) {
                Caption(size.label, Modifier.width(LabelWidth))
                tile.snapshots.forEach { Caption(it.name, Modifier.width(width)) }
            }
            tile.shapes(size).forEach { shape ->
                FontScales.forEach { fontScale ->
                    Row(
                        Modifier.padding(bottom = RowGap),
                        horizontalArrangement = Arrangement.spacedBy(ColumnGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Caption("${shape.wire} $fontScale", Modifier.width(LabelWidth))
                        tile.snapshots.forEach { AuditCell(tile, size, shape, it, RussianLabels, PhoneCell, fontScale) }
                    }
                }
            }
            Spacer(Modifier.height(BlockGap))
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun StripSheet(tile: AuditTile) {
    Column(Modifier.padding(Pad)) {
        Caption(
            "${tile.name} | dark dynamic, en, card ${WIDE_CARD_DP}dp, cell ${WideCell.value.toInt()}dp, ${tile.stripSnapshot.name}",
            Modifier.height(LineHeight),
        )
        tile.sizes.forEach { size ->
            Row(Modifier.padding(bottom = RowGap), horizontalArrangement = Arrangement.spacedBy(ColumnGap), verticalAlignment = Alignment.CenterVertically) {
                Caption(size.label, Modifier.width(LabelWidth))
                AuditCell(tile, size, TileShape.TILE_SHAPE_ROUNDED, tile.stripSnapshot.copy(labels = emptyMap()), EnglishLabels, WideCell, 1f)
            }
        }
    }
}

private fun lineupColumn(size: GridSize) = maxOf(span(size.cols, PhoneCell), LineupColumn)

@Composable
private fun LineupSheet(tiles: List<AuditTile>) {
    Column(Modifier.padding(Pad)) {
        Caption("lineup | light, ru, card ${PHONE_CARD_DP}dp, cell ${PhoneCell.value.toInt()}dp, rounded, filled", Modifier.height(LineHeight))
        LineupSizes.forEach { size ->
            Row(Modifier.padding(bottom = BlockGap), horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
                Caption(size.label, Modifier.width(LabelWidth))
                tiles.filter { size in it.sizes }.forEach { tile ->
                    Column(Modifier.width(lineupColumn(size)), horizontalAlignment = Alignment.CenterHorizontally) {
                        AuditCell(tile, size, TileShape.TILE_SHAPE_ROUNDED, tile.stripSnapshot, RussianLabels, PhoneCell, 1f)
                        Caption(tile.name, Modifier.height(LineHeight).padding(top = RowGap))
                    }
                }
            }
        }
    }
}

private fun lineupSize(tiles: List<AuditTile>): Pair<Dp, Dp> {
    val rows = LineupSizes.map { size -> (lineupColumn(size) + ColumnGap) * tiles.count { size in it.sizes } }
    val height = LineupSizes.fold(0.dp) { sum, size -> sum + span(size.rows, PhoneCell) + LineHeight + BlockGap }
    return Pad * 2 + LabelWidth + ColumnGap + rows.max() to Pad * 2 + LineHeight + height
}

private fun grayscale(image: Image): Image {
    val surface = Surface.makeRasterN32Premul(image.width, image.height)
    val matrix = ColorMatrix(floatArrayOf(*Luma, *Luma, *Luma, 0f, 0f, 0f, 1f, 0f))
    surface.canvas.drawImage(image, 0f, 0f, Paint().apply { colorFilter = ColorFilter.makeMatrix(matrix) })
    return surface.makeImageSnapshot()
}

private fun gridSize(tile: AuditTile): Pair<Dp, Dp> {
    val maxWidth = tile.sizes.maxOf { span(it.cols, PhoneCell) }
    val width = Pad * 2 + LabelWidth + (maxWidth + ColumnGap) * tile.snapshots.size
    val blocks = tile.sizes.fold(0.dp) { sum, size ->
        sum + LineHeight + (span(size.rows, PhoneCell) + RowGap) * (tile.shapes(size).size * FontScales.size) + BlockGap
    }
    return width to Pad * 2 + LineHeight + blocks
}

private fun stripSize(tile: AuditTile): Pair<Dp, Dp> {
    val width = Pad * 2 + LabelWidth + ColumnGap + span(4, WideCell)
    val height = Pad * 2 + LineHeight + tile.sizes.fold(0.dp) { sum, size -> sum + span(size.rows, WideCell) + RowGap }
    return width to height
}

@Suppress("ktlint:standard:max-line-length")
private fun shoot(
    path: String,
    locale: String,
    scheme: @Composable () -> ColorScheme,
    size: Pair<Dp, Dp>,
    now: Instant,
    grayPath: String? = null,
    content: @Composable () -> Unit,
) {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(locale))
    try {
        ImageComposeScene((size.first.value * SCALE).toInt(), (size.second.value * SCALE).toInt(), Density(SCALE)) {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(now),
                LocalZone provides TimeZone.UTC,
                LocalTileMotion provides false,
                InlineCloudSprites,
            ) {
                val colors = scheme()
                MaterialTheme(colorScheme = colors, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                        Box(Modifier.fillMaxSize().background(colors.surface), content = { content() })
                    }
                }
            }
        }.exact().use { scene ->
            repeat(SETTLE_FRAMES) { scene.render(it * FRAME_NANOS).close() }
            Thread.sleep(IMAGE_LOAD_WAIT_MS)
            val image = scene.render((SETTLE_FRAMES + 1) * FRAME_NANOS)
            saveMockup(path, image)
            grayPath?.let { saveMockup(it, grayscale(image)) }
            saveLayout(path, scene, Density(SCALE))
        }
    } finally {
        Locale.setDefault(previous)
    }
}

class TileAuditScenes {
    private fun audit(tile: AuditTile) {
        val now = tile.snapshots.first().now
        shoot("audit/audit-${tile.name}", "ru-RU", RenderSchemes[1], gridSize(tile), now) { GridSheet(tile) }
        shoot("audit/audit-${tile.name}-strip", "en-US", RenderSchemes[2], stripSize(tile), now) { StripSheet(tile) }
    }

    @Test
    fun mediaCover() = audit(auditTile("media-cover"))

    @Test
    fun mediaVinyl() = audit(auditTile("media-vinyl"))

    @Test
    fun mediaPlayer() = audit(auditTile("media-player"))

    @Test
    fun textApp() = audit(auditTile("text-app"))

    @Test
    fun textStatus() = audit(auditTile("text-status"))

    @Test
    fun batteryOne() = audit(auditTile("battery-1"))

    @Test
    fun batteryTwo() = audit(auditTile("battery-2"))

    @Test
    fun ringSteps() = audit(auditTile("ring-steps"))

    @Test
    fun ringSleep() = audit(auditTile("ring-sleep"))

    @Test
    fun batteryThree() = audit(auditTile("battery-3"))

    @Test
    fun batteryFour() = audit(auditTile("battery-4"))

    @Test
    fun timerTogether() = audit(auditTile("since-together"))

    @Test
    fun textUptime() = audit(auditTile("text-uptime"))

    @Test
    fun timerUntil() = audit(auditTile("since-until"))

    @Test
    fun clockUntil() = audit(auditTile("clock-until"))

    @Test
    fun clockSince() = audit(auditTile("clock-since"))

    @Test
    fun dateUntil() = audit(auditTile("date-until"))

    @Test
    fun datePassed() = audit(auditTile("date-passed"))

    @Test
    fun dateNamed() = audit(auditTile("date-named"))

    @Test
    fun dateLong() = audit(auditTile("date-long"))

    @Test
    fun dateLongest() = audit(auditTile("date-longest"))

    @Test
    fun weatherTemp() = audit(auditTile("weather-temp"))

    @Test
    fun weatherSky() = audit(auditTile("weather-sky"))

    @Test
    fun weatherSkyConditions() {
        SkyConditions.forEach { condition ->
            listOf(false, true).forEach { night ->
                val name = "weather-sky-${condition.name.removePrefix("WEATHER_CONDITION_").lowercase().replace('_', '-')}-${if (night) "night" else "day"}"
                audit(weatherSkyTile(name, condition, night))
            }
        }
    }

    @Test
    fun weatherMoon() = audit(auditTile("weather-moon"))

    @Test
    fun weatherSun() = audit(auditTile("weather-sun"))

    @Test
    fun gameBanner() = audit(auditTile("game-banner"))

    @Test
    fun computerTwo() = audit(auditTile("computer-two"))

    @Test
    fun computerThree() = audit(auditTile("computer-three"))

    @Test
    fun photos() = audit(auditTile("photos"))

    @Test
    fun clips() = audit(auditTile("clips"))

    @Test
    fun clock() = audit(auditTile("clock"))

    @Test
    fun clockFace() = audit(auditTile("clock-face"))

    @Test
    fun image() = audit(auditTile("image"))

    @Test
    fun chessRating() = audit(auditTile("chess-rating"))

    @Test
    fun air() = audit(auditTile("air"))

    @Test
    fun flight() = audit(auditTile("flight"))

    @Test
    fun seasonGlobe() = audit(auditTile("season-globe"))

    @Test
    fun seasonTangerine() = audit(auditTile("season-tangerine"))

    @Test
    fun seasonFir() = audit(auditTile("season-fir"))

    @Test
    fun lineup() = shoot("audit/lineup", "ru-RU", RenderSchemes[1], lineupSize(Lineup), filledOnly().now, "audit/lineup-gray") { LineupSheet(Lineup) }
}
