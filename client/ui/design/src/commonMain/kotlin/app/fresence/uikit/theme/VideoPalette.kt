package app.fresence.uikit.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object VideoPalette {
    val YoutubeAccent = Color(0xFFFF0033)
    val YoutubeChip = Color(0xFFCC0022)
    val TwitchAccent = Color(0xFF9146FF)
    val TwitchChip = Color(0xFF6441A5)
    val KickAccent = Color(0xFF53FC18)
    val OnDarkChip = Color.White
    val OnKickChip = Color.Black
    val CameraBackdrop = Color.Black
    val OnCamera = Color.White
    val PosterText = Color.White
    val PosterSoftText = Color(0xFFE6E6E6)
    val PosterScrim = Brush.verticalGradient(listOf(Color(0x66000000), Color(0x99000000), Color(0xE6000000)))
}

val OnMediaBright = Color.White
val OnMedia = Color.White.copy(alpha = 0.65f)
val OnMediaMuted = Color.White.copy(alpha = 0.45f)
val OnMediaTrack = Color.White.copy(alpha = 0.25f)
val MediaShade = Color.Black.copy(alpha = 0.35f)
val MediaDim = Color.Black.copy(alpha = 0.6f)
