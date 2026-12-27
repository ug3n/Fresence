package app.fresence.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneSpan
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.flexFamily
import coil3.compose.AsyncImage
import app.fresence.uikit.theme.PicturedShellPalette as Night

private val Gap = 10.dp
private val BarHeight = 30.dp

@Composable
internal fun OwnShellDesktop(tiles: DesktopTiles, slim: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))) {
        Ridges()
        FlatBar(slim)
        TileArea(
            barHeight = BarHeight,
            gap = Gap,
            top = {
                ClockPane()
                WeatherPane()
                RestyledTile(tiles.coffee)
            },
            bottom = {
                MusicPane(TileSide * 2 + Gap)
                RestyledTile(tiles.water)
            },
        )
    }
}

@Composable
private fun Ridges() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Night.ground)
        fun ridge(vararg points: Float) = Path().apply {
            moveTo(0f, size.height)
            for (i in points.indices step 2) lineTo(size.width * points[i], size.height * points[i + 1])
            lineTo(size.width, size.height)
            close()
        }
        drawPath(ridge(0f, 0.78f, 0.17f, 0.6f, 0.3f, 0.72f, 0.52f, 0.5f, 0.74f, 0.74f, 0.86f, 0.64f, 1f, 0.76f), Night.far)
        drawPath(ridge(0f, 0.9f, 0.22f, 0.76f, 0.42f, 0.9f, 0.68f, 0.72f, 0.88f, 0.88f, 1f, 0.82f), Night.near)
    }
}

@Composable
private fun FlatBar(slim: Boolean) {
    Row(Modifier.fillMaxWidth().height(BarHeight).background(Night.panel), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(start = 8.dp)) {
            for (workspace in 1..if (slim) 3 else 5) {
                Box(Modifier.width(22.dp), Alignment.Center) {
                    val current = workspace == 1
                    Mono("$workspace", 13.sp, if (current) Night.blue else Night.dim, if (current) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Mono(if (slim) SAMPLE_CLOCK else "Thursday $SAMPLE_CLOCK", 13.sp)
        Row(Modifier.weight(1f).padding(end = 12.dp), Arrangement.spacedBy(12.dp, Alignment.End)) {
            for (icon in listOf("wifi", "volume_up", "battery_5_bar")) Symbol(icon, size = 16.dp, tint = Night.text)
        }
    }
}

@Composable
private fun Mono(text: String, size: TextUnit, color: Color = Night.text, weight: FontWeight = FontWeight.Normal) {
    Text(
        text,
        color = color,
        fontFamily = MonoFamily,
        fontSize = size,
        lineHeight = size * 1.2f,
        fontWeight = weight,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun Pane(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.size(TileSide).background(Night.panel).border(2.dp, Night.line).padding(16.dp),
        Arrangement.SpaceBetween,
        content = content,
    )
}

@Composable
private fun ClockPane() {
    Pane {
        Mono("Thu 24 Dec", 13.sp, Night.dim)
        Mono(SAMPLE_CLOCK, 54.sp, weight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for ((index, day) in listOf("M", "T", "W", "T", "F", "S", "S").withIndex()) {
                val today = index == 3
                Box(Modifier.size(20.dp).background(if (today) Night.blue else Color.Transparent), Alignment.Center) {
                    Mono(day, 12.sp, if (today) Night.panel else Night.dim)
                }
            }
        }
    }
}

@Composable
private fun WeatherPane() {
    Pane {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Mono("London", 13.sp, Night.dim)
            Symbol("cloud", size = 20.dp, tint = Night.cyan)
        }
        Column {
            Mono("12°", 54.sp, weight = FontWeight.Medium)
            Mono("cloudy", 13.sp, Night.cyan)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for ((hour, degrees) in listOf("14" to "12°", "15" to "11°", "16" to "11°", "17" to "9°")) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Mono(hour, 11.sp, Night.dim)
                    Mono(degrees, 13.sp)
                }
            }
        }
    }
}

@Composable
private fun MusicPane(width: Dp) {
    Row(Modifier.size(width, TileSide).background(Night.panel).border(2.dp, Night.blue).padding(16.dp), Arrangement.spacedBy(18.dp)) {
        AsyncImage(SampleImages.mountains.uri, null, Modifier.size(TileSide - 32.dp), contentScale = ContentScale.Crop)
        Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Mono("Last Tram Aquarium", 15.sp, weight = FontWeight.Bold)
                Mono("Glasswing Depot", 13.sp, Night.dim)
            }
            Progress()
            Transport()
        }
    }
}

@Composable
private fun Progress() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(Night.line)) {
            Box(Modifier.fillMaxWidth(0.34f).height(4.dp).background(Night.blue))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Mono("1:23", 12.sp, Night.dim)
            Mono("4:03", 12.sp, Night.dim)
        }
    }
}

@Composable
private fun Transport() {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (icon in listOf("skip_previous", "pause", "skip_next")) {
            val main = icon == "pause"
            Box(Modifier.weight(1f).height(36.dp).border(1.dp, if (main) Night.blue else Night.line), Alignment.Center) {
                Symbol(icon, size = 20.dp, tint = if (main) Night.blue else Night.text)
            }
        }
    }
}

/** A custom tile keeps its drawing and takes the shell's card, roles and mono font. */
@Composable
private fun RestyledTile(scene: Scene) {
    val measurer = rememberTextMeasurer()
    val drawn = flexFamily(100f, 800, round = 100f)
    val mono = MonoFamily
    val themed = remember(scene, drawn, mono) {
        fun width(text: String, family: FontFamily, weight: Int) =
            measurer.measure(text, TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = 100.sp)).size.width.toFloat()
        scene.inShell { text -> minOf(1f, width(text, drawn, 800) / width(text, mono, 600)) }
    }
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme) {
        scheme.copy(
            primary = Night.orange,
            onPrimary = Night.panel,
            primaryContainer = Night.panel,
            onPrimaryContainer = Night.text,
            secondary = Night.blue,
            onSecondary = Night.panel,
            secondaryContainer = Night.panel,
            onSecondaryContainer = Night.text,
        )
    }
    val native = sceneSpan(2).dp
    Box(Modifier.size(TileSide).background(Night.panel), Alignment.Center) {
        MaterialTheme(colorScheme = colors) {
            SceneTile(themed, Modifier.requiredSize(native).scale(TileSide / native))
        }
        Box(Modifier.matchParentSize().border(2.dp, Night.line))
    }
}

private fun String.inShellRoles() = replace("Orange", "Primary").replace("orange", "primary").replace("Blue", "Secondary").replace("blue", "secondary")

/** [shrink] keeps a text in the wider mono font no wider than it was drawn. */
private fun Scene.inShell(shrink: (String) -> Float): Scene {
    fun SceneNode.restyled(): SceneNode {
        val text = words["text"].takeIf { kind == NodeKind.TEXT }
        val named = words.mapValues { (key, value) -> if (key == "text") value else value.inShellRoles() }
        val size = nums["size"] as? Num.Rest
        return SceneNode(
            id,
            kind,
            if (text != null && size != null) nums + ("size" to Num.Rest(size.value * shrink(text))) else nums,
            if (text != null) named + ("face" to "mono") else named,
            lists,
            children.map { it.restyled() },
            clip?.restyled(),
            tap,
        )
    }
    return Scene(width, height, plate.inShellRoles(), nodes.map { it.restyled() }, tap, back)
}
