package app.fresence.desktop.explore

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.desktop.SceneClock
import app.fresence.desktop.mainUnsynced
import app.fresence.desktop.saveVideo
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.Notices
import app.fresence.uikit.theme.cardSurface
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test

private const val PRESS_MS = 110
private const val ONLINE_MS = 500
private const val PAD = 16
private const val TILE_W = 312
private const val TILE_H = 152

private enum class Answer { ACT, UNDO, TURN }

private class Press(
    val at: Int,
    val x: Int,
    val y: Int,
    val act: String = "",
    val value: String = "null",
    val who: String = "",
    val answer: Answer = Answer.ACT,
)

private class Side(val from: Int, val state: JsonObject, val back: Boolean = false, val series: Int = 0)

private class Take(
    val tile: String,
    val captions: List<String>,
    val start: String,
    val durationMs: Int,
    val lagMs: Int = 0,
    val notice: String? = null,
    val presses: List<Press>,
)

class AgentTileTouch {
    @Test
    fun counter() = clip(
        Take(
            "coffee",
            listOf("Tap the tile"),
            "{\"cups\":1}",
            9000,
            notice = "+1 cup",
            presses = listOf(Press(900, 120, 90, "cup"), Press(2100, 140, 80, "cup"), Press(3300, 130, 96, "cup"), Press(6300, 212, 236, answer = Answer.UNDO)),
        ),
    )

    @Test
    fun choice() = clip(
        Take(
            "mood",
            listOf("Tap the shape"),
            "{\"mood\":0}",
            8000,
            presses = listOf(Press(900, 272, 43, "pick", "2"), Press(3100, 206, 109, "pick", "3"), Press(5300, 272, 109, "pick", "4")),
        ),
    )

    @Test
    fun back() = clip(
        Take(
            "week",
            listOf("A tap flips the tile"),
            "{}",
            7000,
            presses = listOf(Press(1000, 60, 80, answer = Answer.TURN), Press(4000, 150, 70, answer = Answer.TURN)),
        ),
    )

    @Test
    fun friend() = clip(
        Take(
            "five",
            listOf("Theo's screen: a tap on your card", "Your screen"),
            "{\"fives\":3,\"last\":\"Theo\"}",
            7000,
            lagMs = ONLINE_MS,
            presses = listOf(
                Press(1000, 230, 80, "five", who = "Theo"),
                Press(2900, 236, 84, "five", who = "Theo"),
                Press(4100, 226, 78, "five", who = "Theo"),
            ),
        ),
    )

    private fun clip(take: Take) {
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        val tiles = take.captions.size
        val width = tiles * TILE_W + (tiles + 1) * PAD
        ImageComposeScene(width = 3 * width, height = 3 * (if (take.notice == null) 216 else 292), density = Density(3f), coroutineContext = clock) {
            StudioSurface(StudioTheme.GREEN_DARK) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.cardSurface)) {
                    Touched(take) { ms }
                }
            }
        }.use { scene -> saveVideo("agent-studio/touch-${take.tile}", scene, durationMs = take.durationMs, clock = clock) { ms = it } }
    }
}

@Composable
private fun BoxScope.Touched(take: Take, ms: () -> Int) {
    val measure = rememberSceneMeasure()
    val program = remember { TileProgram(mainUnsynced("design/agent-tiles-studio/touch/${take.tile}.js").readText(), measure) }
    val sides = remember { program.play(take) }
    val side = sides.last { it.from <= ms() }
    val pressed = take.presses.firstOrNull { ms() in it.at until it.at + PRESS_MS }
    Row(Modifier.padding(PAD.dp), horizontalArrangement = Arrangement.spacedBy(PAD.dp)) {
        take.captions.forEachIndexed { index, caption ->
            val sink by animateFloatAsState(
                if (index == 0 && pressed != null && pressed.y < TILE_H) 0.96f else 1f,
                MaterialTheme.motionScheme.fastSpatialSpec(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioTile(
                    remember(side) { program.scene(4, 2, side.state, back = side.back) },
                    4,
                    2,
                    now = { STUDIO_NOW + ms() },
                    modifier = Modifier.graphicsLayer {
                        scaleX = sink
                        scaleY = sink
                    },
                )
                Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (take.notice != null) SeriesNotice(take.notice, side.series)
    Finger(take.presses, ms)
}

@Composable
private fun Finger(presses: List<Press>, ms: () -> Int) {
    val near = presses.lastOrNull { ms() >= it.at - 350 } ?: return
    val shown by animateFloatAsState(if (ms() < near.at + 260) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val down by animateFloatAsState(if (ms() in near.at until near.at + PRESS_MS) 0.78f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    Box(
        Modifier.offset((PAD + near.x - 18).dp, (PAD + near.y - 18).dp).size(36.dp).graphicsLayer {
            alpha = shown * 0.5f
            scaleX = down
            scaleY = down
        }.background(MaterialTheme.colorScheme.onSurface, CircleShape),
    )
}

@Composable
private fun SeriesNotice(label: String, series: Int) {
    val notices = remember { Notices() }
    LaunchedEffect(series) {
        if (series == 0) {
            notices.shown?.let { notices.close(it, NoticeResult.ACTION) }
        } else {
            notices.show(Notice(if (series == 1) label else "$label × $series", actionLabel = "Undo"))
        }
    }
    NoticeHost(notices)
}

private fun TileProgram.play(take: Take): List<Side> {
    val start = Json.decodeFromString<JsonObject>(take.start)
    return take.presses.runningFold(Side(0, start)) { was, press ->
        val from = press.at + PRESS_MS + take.lagMs
        when (press.answer) {
            Answer.ACT -> Side(from, act(press.act, was.state, press.value, press.who), was.back, was.series + 1)
            Answer.UNDO -> Side(from, start)
            Answer.TURN -> Side(from, was.state, !was.back)
        }
    }
}

private fun TileProgram.act(name: String, state: JsonObject, value: String, who: String): JsonObject =
    Json.decodeFromString(json("(s => ({ ...s, ...__def.on.$name.run(s, { now: 0, value: $value, who: \"$who\" }) }))($state)"))
