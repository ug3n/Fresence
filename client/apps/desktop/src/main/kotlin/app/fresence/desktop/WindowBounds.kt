package app.fresence.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import app.fresence.client.store.AtomicFile
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.seconds

@Serializable
internal data class WindowBounds(val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean = false, val zoom: Float = DEFAULT_ZOOM) {
    val rect get() = Rectangle(x, y, width, height)
}

internal class WindowBoundsFile(private val file: Path) {
    fun read(): WindowBounds? = try {
        boundsJson.decodeFromString<WindowBounds>(file.readText()).takeIf { it.width > 0 && it.height > 0 }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun write(bounds: WindowBounds) {
        try {
            AtomicFile(file.toFile()).write(boundsJson.encodeToString(bounds).toByteArray())
        } catch (_: IOException) {
        }
    }
}

private val boundsJson = Json { ignoreUnknownKeys = true }
private val WINDOW_SAVE_DELAY = 1.seconds
private val DefaultWindowSize = WindowState().size
private const val FIRST_WINDOW_MAX_SHARE = 0.9f

internal fun windowStateOf(
    saved: WindowBounds?,
    screens: List<Rectangle> = screenBounds(),
    scale: Float = 1f,
    workArea: () -> Rectangle = ::primaryWorkArea,
): WindowState {
    if (saved == null) return firstWindowState(DefaultWindowSize * scale, workArea())
    val onScreen = screens.any { it.intersects(saved.rect) }
    return WindowState(
        placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = if (onScreen) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition.PlatformDefault,
        size = DpSize(saved.width.dp, saved.height.dp),
    )
}

private fun firstWindowState(size: DpSize, workArea: Rectangle): WindowState {
    val width = minOf(size.width, (workArea.width * FIRST_WINDOW_MAX_SHARE).dp)
    val height = minOf(size.height, (workArea.height * FIRST_WINDOW_MAX_SHARE).dp)
    if (width == size.width && height == size.height) return WindowState(size = size)
    return WindowState(
        position = WindowPosition(workArea.x.dp + (workArea.width.dp - width) / 2, workArea.y.dp + (workArea.height.dp - height) / 2),
        size = DpSize(width, height),
    )
}

internal fun WindowBounds?.next(state: WindowState, zoom: Float = this?.zoom ?: DEFAULT_ZOOM): WindowBounds? {
    val bounds = when {
        state.isMinimized || state.placement == WindowPlacement.Fullscreen -> this
        state.placement == WindowPlacement.Maximized -> (this ?: state.bounds())?.copy(maximized = true)
        else -> state.bounds() ?: this
    }
    return bounds?.copy(zoom = zoom)
}

private fun WindowState.bounds(): WindowBounds? {
    val position = position as? WindowPosition.Absolute ?: return null
    return WindowBounds(position.x.value.toInt(), position.y.value.toInt(), size.width.value.toInt(), size.height.value.toInt())
}

private fun screenBounds(): List<Rectangle> = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }

private fun primaryWorkArea(): Rectangle = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds

@OptIn(FlowPreview::class)
internal suspend fun WindowBoundsFile.follow(state: WindowState, saved: WindowBounds?, zoom: () -> Float) {
    snapshotFlow { listOf(state.isMinimized, state.placement, state.position, state.size, zoom()) }
        .scan(saved) { bounds, _ -> bounds.next(state, zoom()) }
        .drop(1)
        .distinctUntilChanged()
        .filterNotNull()
        .debounce(WINDOW_SAVE_DELAY)
        .collect { bounds -> withContext(Dispatchers.IO) { write(bounds) } }
}
