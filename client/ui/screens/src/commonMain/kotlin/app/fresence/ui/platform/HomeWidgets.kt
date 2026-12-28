package app.fresence.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

enum class WidgetTarget { ROOM, FRIEND, TILE, NONE }

enum class HomeWidget(val target: WidgetTarget) {
    FRIENDS(WidgetTarget.ROOM),
    FRIEND(WidgetTarget.FRIEND),
    PHOTOS(WidgetTarget.ROOM),
    ME(WidgetTarget.NONE),
    TILE(WidgetTarget.TILE),
}

enum class Pinning { REQUESTED, UNSUPPORTED }

interface HomeWidgets {
    @Composable
    fun title(widget: HomeWidget): String

    @Composable
    fun description(widget: HomeWidget): String

    @Composable
    fun Preview(widget: HomeWidget, modifier: Modifier)

    suspend fun pin(widget: HomeWidget, target: String?): Pinning

    suspend fun warm() {}
}
