package app.fresence.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

enum class WidgetTarget { ROOM, FRIEND, TILE, NONE }

enum class HomeWidget(val target: WidgetTarget, val previewAspect: Float) {
    FRIENDS(WidgetTarget.ROOM, 1.9f),
    FRIEND(WidgetTarget.FRIEND, 1.89f),
    PHOTOS(WidgetTarget.ROOM, 0.91f),
    ME(WidgetTarget.NONE, 3.47f),
    TILE(WidgetTarget.TILE, 1f),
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
