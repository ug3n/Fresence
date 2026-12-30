package app.fresence.desktop.linux

import androidx.compose.ui.graphics.Color
import app.fresence.desktop.os.ACCENT_POLL
import app.fresence.desktop.os.polledAccent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration

private val SEED = Regex("#[0-9a-fA-F]{6}")

// The illogical-impulse shell of Quickshell writes here the colour it took from the wallpaper, for other programs.
private fun seedFile(): Path = XdgDirs.state("quickshell", System::getenv, System.getProperty("user.home")).resolve("user/generated/color.txt")

internal fun illogicalImpulseAccent(file: Path = seedFile(), every: Duration = ACCENT_POLL) = polledAccent(every) {
    if (Files.notExists(file)) return@polledAccent null
    val text = Files.readString(file).trim()
    require(SEED.matches(text)) { "not a colour" }
    Color(0xFF000000 or text.drop(1).toLong(16))
}
