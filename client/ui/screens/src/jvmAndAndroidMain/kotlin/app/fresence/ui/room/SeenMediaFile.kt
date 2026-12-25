package app.fresence.ui.room

import app.fresence.protocol.ProtocolJson
import app.fresence.protocol.Rfc3339
import app.fresence.ui.platform.SeenMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Instant

private val SeenMediaJson = ProtocolJson

@Serializable
private data class SeenMediaContent(
    val expiries: Map<
        String,
        @Serializable(with = Rfc3339::class)
        Instant,
        >,
)

class SeenMediaFile(private val path: Path, private val onUnreadable: (Throwable) -> Unit, private val onUnwritable: (Throwable) -> Unit) : SeenMedia {
    private val state = MutableStateFlow(read())
    private val writing = Mutex()

    override val expiries: StateFlow<Map<String, Instant>> = state.asStateFlow()

    override suspend fun update(transform: (Map<String, Instant>) -> Map<String, Instant>) = writing.withLock {
        val next = transform(state.value)
        if (next == state.value) return@withLock
        try {
            withContext(Dispatchers.IO) { write(SeenMediaContent(next)) }
        } catch (e: IOException) {
            onUnwritable(e)
        }
        state.value = next
    }

    private fun read(): Map<String, Instant> {
        if (!Files.exists(path)) return emptyMap()
        return try {
            SeenMediaJson.decodeFromString(SeenMediaContent.serializer(), path.readText()).expiries
        } catch (e: IllegalArgumentException) {
            onUnreadable(e)
            emptyMap()
        } catch (e: IOException) {
            onUnreadable(e)
            emptyMap()
        }
    }

    private fun write(content: SeenMediaContent) {
        Files.createDirectories(path.parent)
        val temp = Files.createTempFile(path.parent, path.fileName.toString(), ".tmp")
        try {
            temp.writeText(SeenMediaJson.encodeToString(SeenMediaContent.serializer(), content))
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
