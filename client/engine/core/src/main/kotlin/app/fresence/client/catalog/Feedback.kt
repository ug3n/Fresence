package app.fresence.client.catalog

import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import app.fresence.model.FeedbackReport
import app.fresence.model.FeedbackStatus
import app.fresence.protocol.ProtocolJson
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.time.Instant

private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404

private val json = ProtocolJson

private val statuses = mapOf(
    "received" to FeedbackStatus.Received,
    "planned" to FeedbackStatus.Planned,
    "in_progress" to FeedbackStatus.InProgress,
    "done" to FeedbackStatus.Done,
    "wont_do" to FeedbackStatus.WontDo,
)

fun interface FeedbackIds {
    fun reported(): Set<String>
}

// GET /feedback/{id} of the ops process: the 128-bit report id is the capability, an unknown id is 404.
class FeedbackReports(private val http: OkHttpClient, private val origin: String, private val log: Logger) {
    suspend fun fetch(ids: Set<String>): List<FeedbackReport> = coroutineScope {
        ids.map { id -> async { one(id) } }.awaitAll().filterNotNull().sortedByDescending { it.createdAt }
    }

    private suspend fun one(id: String): FeedbackReport? {
        val url = origin.toHttpUrl().newBuilder().addPathSegment("feedback").addPathSegment(id).build()
        val (status, body) = http.newCall(Request.Builder().url(url).build()).await().use { it.code to it.body.string() }
        return when (status) {
            HTTP_OK -> decode(id, body)
            HTTP_NOT_FOUND -> null
            else -> throw fromHttp(status)
        }
    }

    private fun decode(id: String, body: String): FeedbackReport {
        try {
            val report = json.decodeFromString(ReportJson.serializer(), body)
            return FeedbackReport(
                code = id,
                createdAt = Instant.parse(report.createdAt),
                updatedAt = Instant.parse(report.updatedAt),
                kind = report.kind,
                title = report.title,
                note = report.note,
                status = statuses[report.status] ?: FeedbackStatus.Received,
                fixVersion = report.fix?.version,
            )
        } catch (e: SerializationException) {
            unreadable(e)
        } catch (e: IllegalArgumentException) {
            unreadable(e)
        }
    }

    private fun unreadable(e: Exception): Nothing {
        log.error("catalog_feedback_answer_unreadable", cause = e)
        throw ClientError.Failed("feedback_answer")
    }
}

@Serializable
private class ReportJson(
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val kind: String,
    val title: String,
    val status: String,
    val note: String? = null,
    val fix: FixJson? = null,
)

@Serializable
private class FixJson(val version: String? = null)
