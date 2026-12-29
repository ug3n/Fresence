package app.fresence.desktop.journey

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.awt.Color
import java.io.File

internal class JourneyLens :
    StillCamera,
    StillSession {
    var view: Color = Color.GRAY
    private val held = MutableStateFlow(false)
    private val files = mutableListOf<File>()

    val shots: Int get() = files.size
    val leftFiles: List<File> get() = files.filter(File::exists)

    override val permitted = true
    override var camera = ClipCamera.BACK
    override val ready = true

    fun holdsTheNextShot() {
        held.value = true
    }

    fun letsTheShotGo() {
        held.value = false
    }

    override suspend fun requestPermission() = true

    @Composable
    override fun rememberSession(): StillSession = this

    @Composable
    override fun Viewfinder(modifier: Modifier) = Box(modifier)

    override suspend fun use(camera: ClipCamera) = true

    override suspend fun shoot(): StillShot {
        val file = File(somePhoto(view)).also(files::add)
        held.first { !it }
        return StillShot(file.path)
    }
}
