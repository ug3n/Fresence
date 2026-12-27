package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.app_none
import app.fresence.model.appCatalog
import app.fresence.protocol.AppTile
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.flexFamilyFor
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.lerp as lerpColor
import fresence.content.v1.Color as ColorRole

private val BoardTile = 70.dp
private val BoardHeight = 40.dp
private val BoardInset = 10.dp
private val BoardGap = 6.dp
private val BoardSymbol = 22.dp
private val BoardCat = 54.dp
private val BoardCatLift = (-2).dp
private const val BOARD_CAT_CROP = 0.6f
private const val PAW_REACH = 25f
private const val PAW = 4.8f
private const val PAW_RIM = 6.4f
private val ShortNameSize = 22.sp
private val LongNameSize = 15.sp
private const val LONG_NAME = 15
private const val NAME_WIDTH = 80f
private const val NAME_WEIGHT = 800
private const val DARK_FUR = 0.4f
private const val OWN_COLOR_FUR = 0.7f
private val PeekingDown = Offset(0f, 0.8f)

internal val Widget.drawsAppBoard: Boolean
    get() = source == APP_SOURCE && cols == 2 && rows == 1 && shownForm == Form.FORM_TEXT && shownShape == TileShape.TILE_SHAPE_ROUNDED

private class BoardColors(val back: Color, val board: Color, val ink: Color, val fur: Color, val ears: Color)

private fun ColorScheme.boardColors(widget: Widget): BoardColors {
    val (back, content) = plateColors(widget, hasData = true)
    val role = boardRole(widget)
    if (role != ColorRole.COLOR_UNSPECIFIED) {
        val (fill, onFill) = tileColors(role)
        val ink = if (content == fill) onFill else fill
        return BoardColors(back, board = content, ink, fur = lerpColor(back, content, OWN_COLOR_FUR), ears = back)
    }
    val (board, ink) = signColors
    return BoardColors(back, board, ink, if (isDark) primary else lerpColor(primary, scrim, DARK_FUR), ears = primaryContainer)
}

@Composable
private fun nameStyle(name: String, size: TextUnit) = TextStyle(
    fontFamily = flexFamilyFor(name, NAME_WIDTH, NAME_WEIGHT, round = 100f),
    fontWeight = FontWeight(NAME_WEIGHT),
    fontSize = size,
    lineHeight = 1.em,
    letterSpacing = (-0.02).em,
)

private fun DrawScope.headphones(body: Color, edge: Color, u: Float) {
    fun at(x: Float, y: Float) = Offset(x * u, y * u)
    val band = Size(78f * u, 70f * u)
    drawArc(edge, 180f, 180f, false, at(11f, 18f), band, style = Stroke(12.4f * u))
    drawArc(body, 180f, 180f, false, at(11f, 18f), band, style = Stroke(8f * u))
    for (x in listOf(2f, 80f)) {
        drawRoundRect(edge, at(x - 2.4f, 33.6f), Size(22.8f * u, 34.8f * u), CornerRadius(11.4f * u))
        drawRoundRect(body, at(x, 36f), Size(18f * u, 30f * u), CornerRadius(9f * u))
    }
}

@Composable
internal fun BoxWithConstraintsScope.AppBoard(widget: Widget, reading: MeasureReading?) {
    val density = LocalDensity.current
    val zoom = (maxHeight / BoardTile).coerceAtLeast(1f)
    CompositionLocalProvider(LocalDensity provides Density(density.density * zoom, density.fontScale)) { Board(widget, reading) }
}

@Composable
private fun Board(widget: Widget, reading: MeasureReading?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme, widget) { scheme.boardColors(widget) }
    val cat = remember(scheme, colors) {
        scheme.copy(primary = colors.fur, primaryContainer = colors.ears, onPrimary = if (scheme.isDark) scheme.onPrimary else colors.back)
    }
    val kind = appKindOf(reading?.text)
    Box(modifier.fillMaxSize()) {
        MaterialTheme(cat, typography = MaterialTheme.typography) {
            Exchange(kind, { it.dress }, Modifier.align(Alignment.TopCenter).offset(y = BoardCatLift)) { shown -> PeekingCat(shown.dress, colors) }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BoardHeight).background(colors.board)) {
            CompositionLocalProvider(LocalContentColor provides colors.ink) {
                Exchange(reading, { it?.text }, Modifier.fillMaxSize()) { shown ->
                    ValueRuleLayout(Form.FORM_TEXT, widget, shown, Modifier.padding(horizontal = BoardInset)) { BoardName(shown?.text) }
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val u = 1.dp.toPx()
            for (side in listOf(-1f, 1f)) {
                val at = Offset(size.width / 2 + side * PAW_REACH * u, size.height - BoardHeight.toPx())
                drawCircle(colors.board, PAW_RIM * u, at)
                drawCircle(colors.fur, PAW * u, at)
            }
        }
    }
}

private enum class CatDress { NONE, HEADPHONES, ASLEEP }

private val AppKind.dress: CatDress
    get() = when (this) {
        AppKind.NONE -> CatDress.ASLEEP
        AppKind.MUSIC -> CatDress.HEADPHONES
        else -> CatDress.NONE
    }

@Composable
private fun PeekingCat(dress: CatDress, colors: BoardColors) {
    val asleep = dress == CatDress.ASLEEP
    val mood = CompanionMood(if (asleep) CompanionEyes.CLOSED else CompanionEyes.OPEN, if (asleep) CompanionMouth.FLAT else CompanionMouth.NONE)
    MoodCat(mood, colors.back, BoardCat, BOARD_CAT_CROP, gaze = if (asleep) Offset.Zero else PeekingDown) { u ->
        if (dress == CatDress.HEADPHONES) headphones(colors.board, colors.back, u)
    }
}

@Composable
private fun BoardName(app: String?) {
    val name = app?.takeIf(String::isNotBlank) ?: stringResource(Res.string.app_none)
    val long = name.length > LONG_NAME
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(BoardGap, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (shows("icon")) Symbol(appKindOf(app).symbol, Modifier.slot("icon"), size = BoardSymbol)
        RuleText("value", name, Modifier.weight(1f, fill = false), style = nameStyle(name, if (long) LongNameSize else ShortNameSize), oneLineFirst = !long)
    }
}

internal enum class AppKind(val symbol: String) {
    CODE("code"),
    WEB("language"),
    CHAT("chat_bubble"),
    GAME("stadia_controller"),
    MUSIC("headphones"),
    OTHER("web_asset"),
    NONE("web_asset_off"),
}

private val AppTile.kind: AppKind
    get() = when (this) {
        AppTile.CODE -> AppKind.CODE
        AppTile.WEB -> AppKind.WEB
        AppTile.CHAT -> AppKind.CHAT
        AppTile.GAME -> AppKind.GAME
        AppTile.MUSIC -> AppKind.MUSIC
    }

internal fun appKindOf(name: String?): AppKind = if (name.isNullOrBlank()) AppKind.NONE else appCatalog.tileOf(name)?.kind ?: AppKind.OTHER
