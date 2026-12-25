package app.fresence.ui.splash

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.Presence

private val AvatarSize = 40.dp

@Composable
internal fun LandingAvatar(card: PersonUi, presence: Presence, image: ImageBitmap?, modifier: Modifier = Modifier) {
    val name = card.card.name.value
    var landing by remember { mutableStateOf<SplashLanding?>(null) }
    val shown = if (landing?.covering == true) Presence.Unknown else presence
    val found = modifier.findSplashLanding { landing = it.takeIf { card.me } }
    Box(found.landingPlace(landing) { Avatar(name, Presence.Unknown, AvatarSize, image = image) }) {
        Avatar(name, shown, AvatarSize, dnd = card.card.dnd, image = image)
    }
}
