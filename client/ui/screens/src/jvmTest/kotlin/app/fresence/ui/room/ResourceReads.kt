@file:OptIn(InternalResourceApi::class, ExperimentalResourceApi::class)

package app.fresence.ui.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import app.fresence.ui.room.sticker.warmStickerEditorStrings
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceCaches
import org.jetbrains.compose.resources.ResourceReader
import org.jetbrains.compose.resources.clearBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal object NoMotion : MotionDurationScale {
    override val scaleFactor = 0f
}

internal fun coldResources() = ResourceCaches.clearBlocking()

internal class ReadLog : CopyOnWriteArrayList<String>() {
    val warmups = AtomicInteger()

    suspend fun warmup() {
        warmStickerEditorStrings()
        warmups.incrementAndGet()
    }
}

internal const val WARMUP_WAIT_MS = 5_000L

@Composable
internal fun CountingResources(log: ReadLog, content: @Composable () -> Unit) {
    val base = LocalResourceReader.current
    val reader = remember(base) {
        object : ResourceReader by base {
            override suspend fun readPart(path: String, offset: Long, size: Long): ByteArray {
                log += "$path@$offset"
                return base.readPart(path, offset, size)
            }
        }
    }
    CompositionLocalProvider(LocalResourceReader provides reader, content = content)
}
