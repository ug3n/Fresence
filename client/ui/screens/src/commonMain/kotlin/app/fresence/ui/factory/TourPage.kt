package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.SCENE_CELL
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TourTile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_back
import app.fresence.ui.resources.factory_tour_back_line
import app.fresence.ui.resources.factory_tour_back_line_desktop
import app.fresence.ui.resources.factory_tour_back_title
import app.fresence.ui.resources.factory_tour_cannot
import app.fresence.ui.resources.factory_tour_coffee
import app.fresence.ui.resources.factory_tour_colors_line
import app.fresence.ui.resources.factory_tour_colors_title
import app.fresence.ui.resources.factory_tour_countdown_line
import app.fresence.ui.resources.factory_tour_countdown_title
import app.fresence.ui.resources.factory_tour_data
import app.fresence.ui.resources.factory_tour_km
import app.fresence.ui.resources.factory_tour_knobs_line
import app.fresence.ui.resources.factory_tour_knobs_title
import app.fresence.ui.resources.factory_tour_look
import app.fresence.ui.resources.factory_tour_moves_line
import app.fresence.ui.resources.factory_tour_moves_title
import app.fresence.ui.resources.factory_tour_music
import app.fresence.ui.resources.factory_tour_no_input
import app.fresence.ui.resources.factory_tour_no_media
import app.fresence.ui.resources.factory_tour_no_realtime
import app.fresence.ui.resources.factory_tour_no_secrets
import app.fresence.ui.resources.factory_tour_no_swipes
import app.fresence.ui.resources.factory_tour_no_swipes_desktop
import app.fresence.ui.resources.factory_tour_outside_line
import app.fresence.ui.resources.factory_tour_outside_title
import app.fresence.ui.resources.factory_tour_part_line
import app.fresence.ui.resources.factory_tour_part_title
import app.fresence.ui.resources.factory_tour_part_title_desktop
import app.fresence.ui.resources.factory_tour_petals
import app.fresence.ui.resources.factory_tour_review
import app.fresence.ui.resources.factory_tour_sizes_line
import app.fresence.ui.resources.factory_tour_sizes_title
import app.fresence.ui.resources.factory_tour_tap_line
import app.fresence.ui.resources.factory_tour_tap_line_desktop
import app.fresence.ui.resources.factory_tour_tap_title
import app.fresence.ui.resources.factory_tour_tap_title_desktop
import app.fresence.ui.resources.factory_tour_taps
import app.fresence.ui.resources.factory_tour_taps_desktop
import app.fresence.ui.resources.factory_tour_title
import app.fresence.ui.resources.factory_tour_tomorrow
import app.fresence.ui.resources.factory_tour_trip
import app.fresence.ui.resources.factory_tour_walk
import app.fresence.ui.resources.factory_tour_walk_foot
import app.fresence.ui.resources.factory_tour_watering
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.theme.SampleViewers
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Tap
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What a tile a program draws can and cannot do, on live tiles. */
@Composable
fun TourPage(tour: TileTour, onBack: () -> Unit, hover: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(Res.string.factory_back)
            Tooltip(back) { IconButton(onBack) { Symbol("arrow_back", contentDescription = back) } }
            Text(stringResource(Res.string.factory_tour_title), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
        }
        BoxWithConstraints(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().weight(1f)) {
            val inner = maxWidth - PAGE_SIDE * 2 - CARD_SIDE * 2
            val large = min(LARGE_CELL, inner * (SCENE_CELL / sceneSpan(2)))
            val full = min(SCENE_CELL.dp, inner * (SCENE_CELL / sceneSpan(4)))
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = PAGE_SIDE, end = PAGE_SIDE, bottom = PAGE_SIDE),
                Arrangement.spacedBy(8.dp),
            ) {
                Taps(tour, large, hover)
                Data(tour, large)
                Looks(tour, large, full)
                Cannot(hover)
            }
        }
    }
}

@Composable
private fun Taps(tour: TileTour, cell: Dp, hover: Boolean) {
    Heading(if (hover) Res.string.factory_tour_taps_desktop else Res.string.factory_tour_taps)
    val title = if (hover) Res.string.factory_tour_tap_title_desktop else Res.string.factory_tour_tap_title
    val line = if (hover) Res.string.factory_tour_tap_line_desktop else Res.string.factory_tour_tap_line
    Entry(title, line) {
        LiveTile(tour, TourTile.Coffee, words("label" to Res.string.factory_tour_coffee), cell)
    }
    Entry(if (hover) Res.string.factory_tour_part_title_desktop else Res.string.factory_tour_part_title, Res.string.factory_tour_part_line) {
        LiveTile(tour, TourTile.Lunch, emptyMap(), cell)
    }
    Entry(Res.string.factory_tour_back_title, if (hover) Res.string.factory_tour_back_line_desktop else Res.string.factory_tour_back_line) {
        LiveTile(tour, TourTile.Steps, emptyMap(), cell, SINGLE)
    }
}

@Composable
private fun Data(tour: TileTour, cell: Dp) {
    Heading(Res.string.factory_tour_data)
    Entry(Res.string.factory_tour_outside_title, Res.string.factory_tour_outside_line) {
        LiveTile(tour, TourTile.Review, words("label" to Res.string.factory_tour_review), cell)
    }
    Entry(Res.string.factory_tour_countdown_title, Res.string.factory_tour_countdown_line) {
        LiveTile(tour, TourTile.Trip, words("label" to Res.string.factory_tour_trip), cell)
    }
}

@Composable
private fun Looks(tour: TileTour, cell: Dp, full: Dp) {
    Heading(Res.string.factory_tour_look)
    Entry(Res.string.factory_tour_moves_title, Res.string.factory_tour_moves_line) {
        CompositionLocalProvider(LocalAnimationLimit provides null) {
            LiveTile(tour, TourTile.Music, words("label" to Res.string.factory_tour_music), cell)
        }
    }
    Entry(Res.string.factory_tour_sizes_title, Res.string.factory_tour_sizes_line) { Sizes(tour, full) }
    Entry(Res.string.factory_tour_colors_title, Res.string.factory_tour_colors_line) { ViewerColors(tour) }
    Entry(Res.string.factory_tour_knobs_title, Res.string.factory_tour_knobs_line) { Knobs(tour, cell) }
}

@Composable
private fun Sizes(tour: TileTour, cell: Dp) {
    val words = words("label" to Res.string.factory_tour_walk, "unit" to Res.string.factory_tour_km, "foot" to Res.string.factory_tour_walk_foot)
    val gap = cell * (8f / SCENE_CELL)

    @Composable
    fun walk(cols: Int, rows: Int) = LiveTile(tour, TourTile.Walk, words, cell, TileSize(cols, rows))

    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        walk(4, 2)
        walk(4, 1)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            walk(2, 2)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                walk(2, 1)
                walk(1, 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ViewerColors(tour: TileTour) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for ((seed, dark) in SampleViewers.seeds) {
            val scheme = remember(seed, dark) { dynamicColorScheme(seedColor = seed, isDark = dark, isAmoled = false) }
            MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, motionScheme = MaterialTheme.motionScheme) {
                Box(Modifier.weight(1f).height(96.dp).background(scheme.surface, RoundedCornerShape(20.dp)), Alignment.Center) {
                    LiveTile(tour, TourTile.Heart, emptyMap(), SCENE_CELL.dp, SINGLE)
                }
            }
        }
    }
}

@Composable
private fun Knobs(tour: TileTour, cell: Dp) {
    var petals by rememberSaveable { mutableDoubleStateOf(8.0) }
    val words = words("label" to Res.string.factory_tour_watering, "value" to Res.string.factory_tour_tomorrow)
    LiveTile(tour, TourTile.Watering, words, cell, knobs = mapOf("petals" to KnobValue.Amount(petals)))
    FatSlider(TileKnob.Slider("petals", stringResource(Res.string.factory_tour_petals), petals, 3.0, 13.0, 1.0, "")) { petals = it }
}

@Composable
private fun LiveTile(tour: TileTour, tile: TourTile, words: Map<String, String>, cell: Dp, size: TileSize = WIDE, knobs: Map<String, KnobValue> = emptyMap()) {
    val scenes = remember(tour, tile, size, words, knobs) { tour.draw(tile, size, words, knobs) }
    val scene by scenes.collectAsStateWithLifecycle(null)
    val drawn = remember(scene) { scene?.let(::sceneOf) }
    val runner = LocalRunner.current
    val unit = cell / SCENE_CELL
    val tapped: (Tap) -> Unit = { tap ->
        val value = tap.number?.let(KnobValue::Amount) ?: tap.text?.let(KnobValue::Word)
        runner.run("tour-${tile.name}", { tour.act(tile, tap.act, value) })
    }
    Box(Modifier.size(unit * sceneSpan(size.cols), unit * sceneSpan(size.rows)).clip(RoundedCornerShape(unit * 22f))) {
        if (drawn != null) SceneTile(drawn, cell = cell, onTap = tapped)
    }
}

@Composable
private fun words(vararg words: Pair<String, StringResource>): Map<String, String> {
    val resolved = words.map { (key, word) -> key to stringResource(word) }
    return remember(resolved) { resolved.toMap() }
}

@Composable
private fun Heading(title: StringResource, color: Color = MaterialTheme.colorScheme.primary) {
    Text(stringResource(title), Modifier.padding(start = CARD_SIDE, top = 8.dp), color, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(24.dp))
            .padding(horizontal = CARD_SIDE, vertical = 16.dp),
        Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Entry(title: StringResource, line: StringResource, preview: @Composable ColumnScope.() -> Unit) = Card {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally, preview)
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(line), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Cannot(hover: Boolean) = Card {
    val error = MaterialTheme.colorScheme.error
    Text(stringResource(Res.string.factory_tour_cannot), style = MaterialTheme.typography.titleMedium, color = error)
    val swipes = if (hover) Res.string.factory_tour_no_swipes_desktop else Res.string.factory_tour_no_swipes
    for (limit in listOf(swipes) + LIMITS) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Symbol("close", size = 20.dp, tint = error)
            Text(stringResource(limit), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private val PAGE_WIDTH = 480.dp
private val PAGE_SIDE = 16.dp
private val CARD_SIDE = 23.dp
private val LARGE_CELL = 144.dp
private val WIDE = TileSize(2, 1)
private val SINGLE = TileSize(1, 1)
private val LIMITS = listOf(
    Res.string.factory_tour_no_media,
    Res.string.factory_tour_no_input,
    Res.string.factory_tour_no_secrets,
    Res.string.factory_tour_no_realtime,
)
