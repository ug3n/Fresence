package app.fresence.desktop.explore

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderNow
import app.fresence.desktop.exact
import app.fresence.desktop.saveMockup
import app.fresence.desktop.tapText
import app.fresence.ui.offer.OfferTicket
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.Sharing
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import org.jetbrains.skia.Image
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

private const val SCALE = 3f
private const val WIDTH_DP = 360
private const val HEIGHT_DP = 760
private const val FRAME_NS = 50_000_000L
private const val SETTLE_FRAMES = 30

class InviteTicketExport {
    private class SharePlatform : Platform by DesktopPlatform() {
        var shared: ImageBitmap? = null

        override val sharing = object : Sharing {
            override suspend fun share(text: String, image: ImageBitmap) {
                shared = image
            }

            override fun share(text: String) = Unit
        }
    }

    @Test
    fun ticket() {
        val linkFile = File(System.getProperty("render.dir"), "invite/link.txt")
        assumeTrue("no ${linkFile.path}, written by go-task invite", linkFile.exists())
        val platform = SharePlatform()
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(RenderNow),
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
            ) {
                val scheme = fallbackColorScheme(dark = true)
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    Surface(color = scheme.surface, modifier = Modifier.fillMaxSize()) {
                        OfferTicket(linkFile.readText().trim(), platform, label = "Invite", title = "Welcome to Fresence") {}
                    }
                }
            }
        }.exact().use { scene ->
            var frame = 0
            fun settle() {
                repeat(SETTLE_FRAMES) { scene.render((frame++) * FRAME_NS).close() }
                Thread.sleep(300)
            }
            settle()
            check(scene.tapText("Share"))
            settle()
        }
        saveMockup("invite/ticket", Image.makeFromBitmap(checkNotNull(platform.shared).asSkiaBitmap()))
    }
}
