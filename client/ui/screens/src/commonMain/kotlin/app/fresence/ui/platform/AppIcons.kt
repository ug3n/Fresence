package app.fresence.ui.platform

import androidx.compose.runtime.State
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.app_icon_ghost
import app.fresence.ui.resources.app_icon_rings
import app.fresence.ui.resources.app_icon_wreath
import org.jetbrains.compose.resources.StringResource

enum class AppIcon(val label: StringResource) { RINGS(Res.string.app_icon_rings), GHOST(Res.string.app_icon_ghost), WREATH(Res.string.app_icon_wreath) }

interface AppIcons {
    val current: State<AppIcon>

    suspend fun preview(icon: AppIcon): ImageBitmap?

    fun select(icon: AppIcon)
}
