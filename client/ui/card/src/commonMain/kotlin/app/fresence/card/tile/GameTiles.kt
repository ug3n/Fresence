package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridSize
import app.fresence.card.media.Placeholder
import app.fresence.card.media.art
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_no_game
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toInstant
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.LocalFrozenAt
import app.fresence.uikit.Symbol
import app.fresence.uikit.minute
import app.fresence.uikit.time.compactDurationText
import app.fresence.uikit.time.floorToHour
import app.fresence.uikit.time.shortSpanText
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameSession
import fresence.content.v1.TileShape
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val GLYPH = "sports_esports"
private const val WIDE_COLUMNS = 4
private const val TALL_ROWS = 2
private const val LOGO_WIDTH = 0.42f
private const val LOGO_HEIGHT_TALL = 0.4f
private const val LOGO_HEIGHT_ROW = 0.8f
private val LogoMargin = 12.dp
private val PillIcon = 14.dp
private val PillHorizontal = 8.dp
private val PillHorizontalShort = 6.dp
private val PillVertical = 3.dp
private val PillGap = 4.dp
private val PillMargin = 8.dp

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.GameTile(view: WidgetView) {
    val game = (view.state as? WidgetState.Shown)?.elements?.get(GAME_ELEMENT)?.element?.game?.takeIf { it.started_at?.toInstant() != null }
    val widget = view.widget
    val shown = rememberArtStore().admit(game, { it?.id }, artSidePx) { gameArt(it, widget.shownForm, widget.cols) }
    Layers(shown, { it?.id }, Modifier.matchParentSize(), LayerLook.Unveil, covers = { it != null }) { face ->
        Box(Modifier.fillMaxSize()) { this@GameTile.GameFace(face, view) }
    }
}

private fun gameArt(game: Game?, form: Form?, cols: Int): List<String> {
    val art = game?.art ?: return emptyList()
    val wide = cols >= WIDE_COLUMNS
    val picture = gamePictures(art, form == Form.FORM_COVER, wide).firstOrNull() ?: return emptyList()
    return listOfNotNull(picture, art.logo.takeIf { wide && picture == art.hero && it.isNotEmpty() })
}

@Composable
private fun BoxWithConstraintsScope.GameFace(game: Game?, view: WidgetView) {
    val startedAt = game?.started_at?.toInstant()
    if (game == null || startedAt == null) {
        Placeholder(GLYPH, stringResource(Res.string.tile_no_game), Modifier.padding(inset()), Modifier.slot("missing"))
        return
    }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.matchParentSize().background(colors.surfaceContainerHigh))
    val atMinute = minute()
    val frozenAt = LocalFrozenAt.current
    val played by remember(atMinute, frozenAt, startedAt) { derivedStateOf { ((frozenAt ?: atMinute.value) - startedAt).inWholeMinutes.minutes } }
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        GameLook(game, view.widget.shownForm, view.widget.cols, view.widget.rows, compactDurationText(played), shortSpanText(played))
    }
}

internal fun gamePictures(art: GameArt?, cover: Boolean, wide: Boolean): List<String> {
    val hero = art?.hero.orEmpty()
    val header = art?.header_.orEmpty()
    val urls = when {
        cover -> listOf(art?.cover.orEmpty(), header)
        wide && hero.isNotEmpty() && art?.logo.orEmpty().isNotEmpty() -> listOf(hero, header)
        else -> listOf(header, hero)
    }
    return urls.filter(String::isNotEmpty)
}

@Composable
private fun BoxWithConstraintsScope.GameLook(game: Game, form: Form?, cols: Int, rows: Int, time: String, shortTime: String) {
    val art = game.art
    val wide = cols >= WIDE_COLUMNS
    val urls = remember(art, form, wide) { gamePictures(art, form == Form.FORM_COVER, wide) }
    var tried by remember(urls) { mutableIntStateOf(0) }
    val picture = urls.getOrNull(tried)
    var kept by remember { mutableStateOf<String?>(null) }
    val drawable = picture != null || kept != null
    val shape = LocalTileShape.current
    val pad = if (shape == TileShape.TILE_SHAPE_ROUNDED) PillMargin else inset()
    if (!drawable) {
        ArtlessCover(null, game.name, Modifier.fillMaxSize())
    } else {
        val logo = art?.logo?.takeIf { wide && picture != null && picture == art.hero && it.isNotEmpty() }
        GameArtwork(picture, logo, rows >= TALL_ROWS, kept, onKeep = { kept = it }, onError = { tried += 1 })
    }
    val named = !drawable && cols > 1
    val conditions = setOf(TileCondition.READING)
    val layout = remember(form, cols, rows, shape) { GameRule.layoutFor(Target(form, null, GridSize(cols, rows), shape), conditions) }
    if (drawable) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(SCRIM_HEIGHT)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = SCRIM_ALPHA)))),
        )
    }
    val tileHeight = maxHeight
    RuleLayout(layout, conditions, listOf(game.name, time, drawable, cols, shape), Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(pad)) {
            Box(Modifier.weight(1f)) {
                if (named && shows("name")) NamePill(game.name, Modifier.align(Alignment.TopStart))
            }
            if (drawable) {
                PlayNumerals(if (cols == 1) shortTime else time, tileHeight, Modifier.align(Alignment.End).slot("time"))
            } else {
                TimePill(time, shortTime, cols == 1, Modifier.align(Alignment.End))
            }
        }
    }
}

@Composable
private fun BoxScope.GameArtwork(picture: String?, logo: String?, tall: Boolean, kept: String?, onKeep: (String) -> Unit, onError: () -> Unit) {
    var logoFailed by remember(logo) { mutableStateOf(false) }
    var keptLogo by remember { mutableStateOf<String?>(null) }
    val arrived = picture != null && picture == kept
    val shownLogo = logo?.takeUnless { logoFailed } ?: keptLogo?.takeUnless { arrived }
    SideEffect { if (arrived && logo == null) keptLogo = null }
    KeptPicture(picture, kept, onKeep, onError, Modifier.fillMaxSize())
    if (shownLogo != null) {
        KeptPicture(
            shownLogo,
            keptLogo,
            onKeep = { keptLogo = it },
            onError = { logoFailed = true },
            Modifier.align(if (tall) Alignment.BottomStart else Alignment.CenterStart).padding(LogoMargin)
                .fillMaxWidth(LOGO_WIDTH).fillMaxHeight(if (tall) LOGO_HEIGHT_TALL else LOGO_HEIGHT_ROW),
            ContentScale.Fit,
            Alignment.CenterStart,
        )
    }
}

private const val SCRIM_HEIGHT = 0.5f
private const val SCRIM_ALPHA = 0.85f
private const val NUMERAL_HEIGHT = 0.24f
private const val UNIT_SCALE = 0.45f
private const val SHADOW_ALPHA = 0.7f
private const val SHADOW_BLUR = 8f
private const val SHADOW_DY = 2f
private val NumeralMin = 18.dp
private val NumeralMax = 44.dp
private val NumeralShadow = Shadow(Color.Black.copy(alpha = SHADOW_ALPHA), Offset(0f, SHADOW_DY), SHADOW_BLUR)
private val PlayedDigits = Regex("\\d+")

@Composable
private fun PlayNumerals(time: String, tileHeight: Dp, modifier: Modifier = Modifier) {
    val size = with(LocalDensity.current) { (tileHeight * NUMERAL_HEIGHT).coerceIn(NumeralMin, NumeralMax).toSp() }
    val text = remember(time, size) {
        val unit = SpanStyle(fontSize = size * UNIT_SCALE)
        buildAnnotatedString {
            var from = 0
            for (digits in PlayedDigits.findAll(time)) {
                if (digits.range.first > from) withStyle(unit) { append(time.substring(from, digits.range.first)) }
                append(digits.value)
                from = digits.range.last + 1
            }
            if (from < time.length) withStyle(unit) { append(time.substring(from)) }
        }
    }
    Text(text, modifier, color = Color.White, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1, style = TextStyle(shadow = NumeralShadow))
}

private val GameRule = TileRules.first { it.type == WidgetType.GAME }

@Composable
private fun NamePill(name: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    RuleText(
        "name",
        name,
        modifier.clip(CircleShape).background(colors.surfaceContainerHighest).padding(horizontal = PillHorizontal, vertical = PillVertical),
        MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        colors.onSurface,
        oneLineFirst = true,
    )
}

@Composable
private fun TimePill(time: String, shortTime: String, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.clip(CircleShape).background(colors.surfaceContainerHighest)
            .padding(horizontal = if (compact) PillHorizontalShort else PillHorizontal, vertical = PillVertical),
        Arrangement.spacedBy(PillGap),
        Alignment.CenterVertically,
    ) {
        if (!compact) Symbol(GLYPH, size = PillIcon, tint = colors.onSurfaceVariant)
        val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
        RuleText("time", time, style = style, color = colors.onSurface, fallbacks = mapOf(SlotFallback.SHORT to shortTime))
    }
}

data class EveningSegment(val from: Float, val to: Float, val current: Boolean)

data class Evening(val from: Instant, val to: Instant, val labelStep: Duration, val segments: List<EveningSegment>, val total: Duration) {
    val labels: List<Instant> get() = generateSequence(from) { it + labelStep }.takeWhile { it <= to }.toList()
}

@Suppress("ktlint:standard:max-line-length")
fun evening(sessions: List<GameSession>, now: Instant, zone: TimeZone): Evening {
    val first = sessions.minOf { it.start }.floorToHour(zone)
    val wanted = maxOf(now.floorToHour(zone) + 1.hours, first + EVENING_MIN_WINDOW)
    val from = maxOf(first, wanted - EVENING_MAX_WINDOW)
    val hours = ceil((wanted - from) / 1.hours).toInt()
    val step = LABEL_STEP_HOURS.first { ceil(hours.toDouble() / it) <= MAX_LABEL_GAPS }
    val to = from + (ceil(hours.toDouble() / step).toInt() * step).hours
    val window = to - from
    val ended = sessions.map { it to (it.ended_at?.toInstant() ?: now) }
    return Evening(
        from,
        to,
        step.hours,
        ended.map { (session, end) ->
            EveningSegment(
                ((session.start - from) / window).toFloat().coerceIn(0f, 1f),
                ((end - from) / window).toFloat().coerceIn(0f, 1f),
                session.ended_at == null,
            )
        },
        ended.sumOf { (session, end) -> (end - session.start).coerceAtLeast(Duration.ZERO).inWholeSeconds }.seconds,
    )
}

private val GameSession.start: Instant get() = started_at?.toInstant() ?: Instant.fromEpochSeconds(0)

private val EVENING_MIN_WINDOW = 6.hours
private val LABEL_STEP_HOURS = listOf(1, 2, 3, 4, 6, 12)
private const val MAX_LABEL_GAPS = 3
private val EVENING_MAX_WINDOW = (LABEL_STEP_HOURS.last() * MAX_LABEL_GAPS).hours
