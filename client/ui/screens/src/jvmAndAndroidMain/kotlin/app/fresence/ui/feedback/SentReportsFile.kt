package app.fresence.ui.feedback

import app.fresence.protocol.ProtocolJson
import app.fresence.protocol.SkipInvalid
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val SentReportsJson = ProtocolJson

@Serializable
private data class SentReportsContent(@Serializable(with = SkipInvalid::class) val reports: List<SentReport>, val draft: FeedbackDraft? = null)

class SentReportsFile(private val path: Path, private val onUnreadable: (Throwable) -> Unit) : SentReports {
    private var written = read()
    private val reports = MutableStateFlow(written.reports)
    private val draftState = MutableStateFlow(written.draft)
    private val writing = Mutex()

    override val all: StateFlow<List<SentReport>> = reports.asStateFlow()
    override val draft: StateFlow<FeedbackDraft?> = draftState.asStateFlow()

    override suspend fun update(transform: (List<SentReport>) -> List<SentReport>) = writing.withLock {
        val next = transform(reports.value)
        if (next == reports.value) return@withLock
        persist(SentReportsContent(next, draftState.value))
        reports.value = next
    }

    override suspend fun saveDraft(draft: FeedbackDraft?) {
        draftState.value = draft
        writing.withLock { persist(SentReportsContent(reports.value, draftState.value)) }
    }

    private suspend fun persist(content: SentReportsContent) {
        if (content == written) return
        withContext(Dispatchers.IO) { write(content) }
        written = content
    }

    private fun read(): SentReportsContent {
        if (!Files.exists(path)) return SentReportsContent(emptyList())
        return try {
            SentReportsJson.decodeFromString(SentReportsContent.serializer(), path.readText())
        } catch (e: SerializationException) {
            onUnreadable(e)
            SentReportsContent(emptyList())
        } catch (e: IOException) {
            onUnreadable(e)
            SentReportsContent(emptyList())
        }
    }

    private fun write(content: SentReportsContent) {
        Files.createDirectories(path.parent)
        val temp = Files.createTempFile(path.parent, path.fileName.toString(), ".tmp")
        temp.writeText(SentReportsJson.encodeToString(SentReportsContent.serializer(), content))
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
