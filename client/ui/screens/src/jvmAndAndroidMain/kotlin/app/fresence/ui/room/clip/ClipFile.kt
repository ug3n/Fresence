package app.fresence.ui.room.clip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

suspend fun <T> withClipFile(create: () -> File, fill: suspend (File) -> Unit, use: suspend (path: String) -> T): T {
    val target = withContext(Dispatchers.IO) { create() }
    try {
        fill(target)
        return use(target.path)
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { target.delete() }
    }
}
