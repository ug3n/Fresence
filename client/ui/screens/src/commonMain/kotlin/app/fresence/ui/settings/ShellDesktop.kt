package app.fresence.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.kind
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.coffeeScene
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.waterScene
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import kotlin.time.Instant

internal const val SAMPLE_CLOCK = "13:00"
internal val TileSide = 196.dp

private val SampleDesktopTime = Instant.parse("2026-12-24T12:00:00Z")
private val SlimUnder = 560.dp
private val DesktopMargin = 32.dp
private const val LARGEST_FIT = 1.2f
private val RoundTile = 28.dp
private val RoundGap = 16.dp

internal class DesktopTiles(val clock: WidgetView, val weather: WidgetView, val music: WidgetView, val coffee: Scene, val water: Scene)

/** A picture of a desktop with our tiles on it: nothing in it is live or reachable. */
@Composable
internal fun ShellDesktop(look: ShellLook, modifier: Modifier = Modifier) {
    val shell = animateFloatAsState(if (look == ShellLook.SHELL) 1f else 0f, Motion.swapInCross, label = "connect_look")
    val fresenceSeen by remember { derivedStateOf { shell.value < 1f } }
    val shellSeen by remember { derivedStateOf { shell.value > 0f } }
    val now = remember { mutableStateOf(SampleDesktopTime) }
    val tiles = remember { desktopTiles() }
    CompositionLocalProvider(LocalNow provides now, LocalMinute provides now) {
        BoxWithConstraints(modifier.clearAndSetSemantics {}) {
            val slim = maxWidth < SlimUnder
            if (fresenceSeen) FresenceDesktop(tiles, slim)
            if (shellSeen) OwnShellDesktop(tiles, slim, Modifier.graphicsLayer { alpha = shell.value })
        }
    }
}

private fun desktopTiles(): DesktopTiles {
    val room = checkNotNull(roomUi(sampleModel(SampleDesktopTime), Sample.friends, SampleDesktopTime))
    val shown = room.cards.filterIsInstance<PersonUi>()
        .flatMap { it.card.row + it.card.detail }
        .filter { it.state is WidgetState.Shown }

    fun tile(kind: WidgetKind, cols: Int, rows: Int): WidgetView {
        val same = shown.filter { it.widget.kind == kind }
        val view = same.firstOrNull { it.widget.place?.cols == cols && it.widget.place?.rows == rows } ?: same.first()
        return view.copy(widget = view.widget.copy(place = place(0, 0, cols, rows)))
    }
    return DesktopTiles(
        clock = tile(WidgetKind.CLOCK, 2, 2),
        weather = tile(WidgetKind.WEATHER, 2, 2),
        music = tile(WidgetKind.MEDIA, 4, 2).withUnletteredCover(),
        coffee = checkNotNull(sceneOf(coffeeScene())),
        water = checkNotNull(sceneOf(waterScene())),
    )
}

private fun WidgetView.withUnletteredCover(): WidgetView {
    val shown = state as WidgetState.Shown
    val elements = shown.elements.mapValues { (_, resolved) ->
        val media = resolved.element.media ?: return@mapValues resolved
        val quiet = media.copy(art_url = SampleImages.mountains.uri, recent = emptyList())
        resolved.copy(element = resolved.element.copy(media = quiet))
    }
    return copy(state = shown.copy(elements = elements))
}

@Composable
internal fun TileArea(barHeight: Dp, gap: Dp, top: @Composable RowScope.() -> Unit, bottom: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = barHeight), Alignment.Center) {
        val width = TileSide * 3 + gap * 2
        val height = TileSide * 2 + gap
        val fit = minOf((maxWidth - DesktopMargin) / width, (maxHeight - DesktopMargin) / height, LARGEST_FIT).coerceAtLeast(0f)
        Box(Modifier.size(width * fit, height * fit), Alignment.Center) {
            Column(Modifier.requiredSize(width, height).scale(fit), Arrangement.spacedBy(gap)) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap), content = top)
                Row(horizontalArrangement = Arrangement.spacedBy(gap), content = bottom)
            }
        }
    }
}

@Composable
private fun FresenceDesktop(tiles: DesktopTiles, slim: Boolean) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(RoundTile))) {
        Hills()
        RoundBar(slim)
        TileArea(
            barHeight = 46.dp,
            gap = RoundGap,
            top = {
                FresenceTile(tiles.clock, TileSide)
                FresenceTile(tiles.weather, TileSide)
                FresenceCustomTile(tiles.coffee)
            },
            bottom = {
                FresenceTile(tiles.music, TileSide * 2 + RoundGap)
                FresenceCustomTile(tiles.water)
            },
        )
    }
}

@Composable
private fun FresenceTile(view: WidgetView, width: Dp) {
    WidgetTile(view, null, null, false, Modifier.size(width, TileSide).clip(RoundedCornerShape(RoundTile)))
}

@Composable
private fun FresenceCustomTile(scene: Scene) {
    val native = sceneSpan(2).dp
    Box(Modifier.size(TileSide), Alignment.Center) {
        SceneTile(scene, Modifier.requiredSize(native).scale(TileSide / native).clip(RoundedCornerShape(RoundTile * (native / TileSide))))
    }
}

@Composable
private fun Hills() {
    val colors = MaterialTheme.colorScheme
    val sky = listOf(lerp(colors.surface, colors.primaryContainer, 0.35f), lerp(colors.primaryContainer, colors.tertiaryContainer, 0.6f))
    val far = lerp(colors.primaryContainer, colors.surface, 0.15f)
    val mid = lerp(colors.primaryContainer, colors.surface, 0.5f)
    val near = lerp(colors.primaryContainer, colors.surface, 0.78f)
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(sky))
        fun hill(start: Float, vararg bends: Float) = Path().apply {
            moveTo(0f, size.height * start)
            for (i in bends.indices step 6) {
                cubicTo(
                    size.width * bends[i],
                    size.height * bends[i + 1],
                    size.width * bends[i + 2],
                    size.height * bends[i + 3],
                    size.width * bends[i + 4],
                    size.height * bends[i + 5],
                )
            }
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(hill(0.66f, 0.12f, 0.5f, 0.24f, 0.48f, 0.38f, 0.62f, 0.52f, 0.76f, 0.62f, 0.44f, 0.74f, 0.52f, 0.84f, 0.58f, 0.92f, 0.5f, 1f, 0.55f), far)
        drawPath(hill(0.74f, 0.16f, 0.62f, 0.3f, 0.82f, 0.48f, 0.78f, 0.66f, 0.74f, 0.82f, 0.62f, 1f, 0.72f), mid)
        drawPath(hill(0.9f, 0.2f, 0.76f, 0.36f, 0.96f, 0.56f, 0.9f, 0.76f, 0.84f, 0.88f, 0.94f, 1f, 0.86f), near)
    }
}

@Composable
private fun RoundBar(slim: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), Arrangement.SpaceBetween) {
        Island {
            Box(Modifier.size(24.dp, 10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            repeat(if (slim) 2 else 4) { Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant)) }
        }
        Island {
            Text(if (slim) SAMPLE_CLOCK else "$SAMPLE_CLOCK  Thu 24", style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
        Island {
            for (icon in listOf("wifi", "volume_up", "battery_5_bar")) Symbol(icon, size = 18.dp)
        }
    }
}

@Composable
private fun Island(content: @Composable RowScope.() -> Unit) {
    Surface(Modifier.height(36.dp), CircleShape, MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)
    }
}
