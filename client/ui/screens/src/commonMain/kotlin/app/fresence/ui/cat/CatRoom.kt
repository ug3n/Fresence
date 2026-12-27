package app.fresence.ui.cat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.LocalRoomStill
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.keyboardInsets

@Composable
internal fun CatRoom(director: CatDirector?, room: String, busy: () -> Boolean, scrolling: () -> Boolean, bar: Dp = 0.dp, content: @Composable () -> Unit) {
    val stillness = LocalRoomStill.current
    if (director == null || stillness == null) return content()
    val cat = LocalRoomCat.current ?: remember { RoomCat() }
    val layers = LocalPageBack.current.layers
    val window = LocalWindowInfo.current
    val shown = LocalTilesShown.current
    val keyboard = keyboardInsets()
    val density = LocalDensity.current
    val roomNow by rememberUpdatedState(room)
    val busyNow by rememberUpdatedState(busy)
    val scrollingNow by rememberUpdatedState(scrolling)
    val page = remember(stillness, layers, window, shown, keyboard, density) {
        object : CatPage {
            private val covered get() = layers?.any == true

            override val room get() = roomNow
            override val watched get() = shown.value && window.isWindowFocused && !covered
            override val busy get() = covered || busyNow() || keyboard.rest.getBottom(density) > 0
            override val attended get() = watched && stillness.attended
            override val calm get() = stillness.calm && !scrollingNow()
            override val presses get() = stillness.presses
            override val pressedAt get() = stillness.pressedAt
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { cat.sendAway() }
    LaunchedEffect(director, cat, page) { director.follow(cat, page, cat.pace) }
    SideEffect { cat.ceiling = with(density) { bar.toPx() } }
    CompositionLocalProvider(LocalRoomCat provides cat, content = content)
}
