package app.fresence.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.Symbol
import okio.ByteString.Companion.encodeUtf8

// Easy to name aloud and unlike each other at a glance; 32 of them, so one picture is 5 bits.
private val Pictures = listOf(
    "pets", "rocket_launch", "local_florist", "anchor", "star", "favorite", "bolt", "cloud",
    "sunny", "dark_mode", "music_note", "flight", "directions_bike", "sailing", "eco", "park",
    "cake", "coffee", "icecream", "local_pizza", "sports_soccer", "sports_basketball", "key", "umbrella",
    "lightbulb", "diamond", "palette", "photo_camera", "headphones", "home", "castle", "emoji_nature",
)

private const val PICTURE_COUNT = 4

// The new device and the phone that scanned its code show the same pictures: a code swapped on the way shows others.
fun linkPictures(link: String): List<String> {
    val hash = link.trim().substringAfterLast('#').encodeUtf8().sha256()
    return (0 until PICTURE_COUNT).map { i -> Pictures[hash[i].toInt() and (Pictures.size - 1)] }
}

@Composable
internal fun LinkPictureRow(
    link: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    arrangement: Arrangement.Horizontal = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
) {
    val pictures = remember(link) { linkPictures(link) }
    val colors = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = arrangement) {
        pictures.forEach { name ->
            Box(
                Modifier.testTag("link_picture:$name").size(size).background(colors.secondaryContainer, MaterialShapes.Cookie9Sided.toShape()),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(name, size = size / 2, tint = colors.onSecondaryContainer)
            }
        }
    }
}
