@file:Suppress("ktlint:standard:max-line-length", "ktlint:compose:modifier-without-default-check", "ktlint:compose:compositionlocal-allowlist")

package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.span
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.desktop.RenderSchemes
import app.fresence.desktop.audit.AuditCell
import app.fresence.desktop.audit.AuditTile
import app.fresence.desktop.audit.EnglishLabels
import app.fresence.desktop.audit.PhoneCell
import app.fresence.desktop.audit.filledOnly
import app.fresence.desktop.audit.label
import app.fresence.desktop.audit.mediaTile
import app.fresence.desktop.audit.with
import app.fresence.desktop.exact
import app.fresence.desktop.saveLayout
import app.fresence.desktop.saveMockup
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TileShape
import kotlinx.datetime.TimeZone
import java.util.Locale
import kotlin.test.Test

private const val SCALE = 2f
private const val SETTLE_FRAMES = 40
private const val FRAME_NANOS = 50_000_000L
private const val IMAGE_LOAD_WAIT_MS = 400L
private const val OUT = "music-idle-3"
private val SheetPad = 16.dp
private val TileGapX = 12.dp
private val CaptionHeight = 20.dp
private val CaptionGap = 6.dp
private val SheetHeadGap = 10.dp

private val IdleSizes = listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1))
private val Schemes: List<Pair<String, @Composable () -> ColorScheme>> = listOf("dark" to RenderSchemes[0], "light" to RenderSchemes[1])

private val IdleSnapshot by lazy {
    filledOnly().copy(name = "idle").with(mapOf(MEDIA_ELEMENT to Element(id = MEDIA_ELEMENT, media = Media(kind = MediaKind.MEDIA_KIND_MUSIC))))
}

private fun idleTile(form: Form) = AuditTile("idle", mediaTile("idle", form).widget, listOf(IdleSnapshot), IdleSnapshot)

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Clip)

@Composable
private fun IdleSheet(title: String, form: Form) {
    Column(Modifier.padding(SheetPad), Arrangement.spacedBy(SheetHeadGap)) {
        Caption(title, Modifier.height(CaptionHeight))
        Row(horizontalArrangement = Arrangement.spacedBy(TileGapX)) {
            IdleSizes.forEach { size ->
                Column(verticalArrangement = Arrangement.spacedBy(CaptionGap)) {
                    AuditCell(idleTile(form), size, TileShape.TILE_SHAPE_ROUNDED, IdleSnapshot, EnglishLabels, PhoneCell, 1f)
                    Caption(size.label, Modifier.height(CaptionHeight))
                }
            }
        }
    }
}

private fun sheetSize(): Pair<Dp, Dp> {
    val width = SheetPad * 2 + IdleSizes.fold(0.dp) { sum, size -> sum + span(size.cols, PhoneCell) } + TileGapX * (IdleSizes.size - 1)
    val height = SheetPad * 2 + CaptionHeight + SheetHeadGap + IdleSizes.maxOf { span(it.rows, PhoneCell) } + CaptionGap + CaptionHeight
    return width to height
}

private fun shoot(path: String, scheme: @Composable () -> ColorScheme, content: @Composable () -> Unit) {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag("en-US"))
    val size = sheetSize()
    try {
        ImageComposeScene((size.first.value * SCALE).toInt(), (size.second.value * SCALE).toInt(), Density(SCALE)) {
            CompositionLocalProvider(LocalNow provides mutableStateOf(IdleSnapshot.now), LocalZone provides TimeZone.UTC, LocalTileMotion provides false) {
                val colors = scheme()
                MaterialTheme(colorScheme = colors, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                        Box(Modifier.fillMaxSize().background(colors.surface)) { content() }
                    }
                }
            }
        }.exact().use { scene ->
            repeat(SETTLE_FRAMES) { scene.render(it * FRAME_NANOS).close() }
            Thread.sleep(IMAGE_LOAD_WAIT_MS)
            saveMockup(path, scene.render((SETTLE_FRAMES + 1) * FRAME_NANOS))
            saveLayout(path, scene, Density(SCALE))
        }
    } finally {
        Locale.setDefault(previous)
    }
}

class MusicIdleMockups {
    @Test
    fun idleForms() {
        listOf("player" to Form.FORM_PLAYER, "vinyl" to Form.FORM_VINYL).forEach { (name, form) ->
            Schemes.forEach { (scheme, colors) ->
                shoot("$OUT/$name-$scheme", colors) { IdleSheet(name, form) }
            }
        }
    }
}
