package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.min
import androidx.compose.ui.use
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.desktop.exact
import app.fresence.desktop.saveMockup
import app.fresence.uikit.Symbol
import com.materialkolor.material3.dynamicColorScheme
import kotlin.test.Test

private const val FRAME_NS = 50_000_000L
private const val SETTLE_FRAMES = 6
private const val SHAPE_OF_COVER = 0.8f
private const val SYMBOL_OF_SHAPE = 0.56f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class SampleCoverExport {
    private val game = Subject("sports_esports", Color(0xFF5B5BD6), MaterialShapes.Cookie9Sided)
    private val music = Subject("music_note", Color(0xFFE0526E), MaterialShapes.Cookie12Sided)
    private val secondMusic = Subject("music_note", Color(0xFF2E8B8B), MaterialShapes.Cookie12Sided)
    private val photo = Subject("photo_camera", Color(0xFF3F8F5B), MaterialShapes.Sunny)
    private val video = Subject("videocam", Color(0xFFD9822B), MaterialShapes.Cookie6Sided)

    @Test
    fun covers() {
        export("demo_game_header", 920, 432, game)
        export("demo_game_cover", 600, 900, game)
        export("demo_music_cover", 360, 360, music)
        export("demo_second_music_cover", 360, 360, secondMusic)
        export("demo_photo_cover", 920, 432, photo)
        export("demo_video_cover", 920, 432, video)
    }

    private fun export(name: String, width: Int, height: Int, subject: Subject) =
        ImageComposeScene(width, height, Density(1f)) { Cover(subject) }.exact().use { scene ->
            repeat(SETTLE_FRAMES) { scene.render(it * FRAME_NS).close() }
            saveMockup("samples/$name", scene.render(SETTLE_FRAMES * FRAME_NS))
        }
}

private class Subject(val symbol: String, seed: Color, val shape: RoundedPolygon) {
    val scheme: ColorScheme = dynamicColorScheme(seedColor = seed, isDark = false)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Cover(subject: Subject) = BoxWithConstraints(Modifier.fillMaxSize().background(subject.scheme.primaryFixedDim), Alignment.Center) {
    val side = min(maxWidth, maxHeight) * SHAPE_OF_COVER
    Box(Modifier.requiredSize(side).clip(subject.shape.toShape()).background(subject.scheme.primary), Alignment.Center) {
        Symbol(subject.symbol, size = side * SYMBOL_OF_SHAPE, tint = subject.scheme.onPrimary)
    }
}
