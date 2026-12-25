package app.fresence.ui.report

import app.fresence.protocol.FeedbackReportStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import app.fresence.protocol.FeedbackReport as ServerReport

enum class FeedbackKind { BUG, IDEA }

@Serializable
data class SentReport(
    val code: String,
    val kind: FeedbackKind,
    val message: String,
    val sentAt: Instant,
    val claimed: Boolean = false,
    val server: ServerReport? = null,
    val seenAt: Instant? = null,
) {
    val hasNews: Boolean get() = server != null && server.updatedAt > (seenAt ?: server.createdAt)
    val closed: Boolean get() = server?.status == FeedbackReportStatus.DONE || server?.status == FeedbackReportStatus.WONT_DO
}

interface SentReports {
    val all: StateFlow<List<SentReport>>
    val draft: StateFlow<FeedbackDraft?>
    suspend fun update(transform: (List<SentReport>) -> List<SentReport>)
    suspend fun saveDraft(draft: FeedbackDraft?)
}

class MemorySentReports(reports: List<SentReport> = emptyList()) : SentReports {
    private val state = MutableStateFlow(reports)
    private val draftState = MutableStateFlow<FeedbackDraft?>(null)
    override val all: StateFlow<List<SentReport>> = state
    override val draft: StateFlow<FeedbackDraft?> = draftState

    override suspend fun update(transform: (List<SentReport>) -> List<SentReport>) = state.update(transform)

    override suspend fun saveDraft(draft: FeedbackDraft?) {
        draftState.value = draft
    }
}

suspend fun SentReports.add(report: SentReport) = update { listOf(report) + it }

fun List<SentReport>.seenOn(account: Map<String, Instant>?): List<SentReport> = if (account.isNullOrEmpty()) {
    this
} else {
    map { r ->
        val at = account[r.code]
        if (at != null && (r.seenAt == null || at > r.seenAt)) r.copy(seenAt = at) else r
    }
}

fun mergeReports(local: List<SentReport>, claimed: Set<String>, server: List<ServerReport>?): List<SentReport> {
    val byCode = server.orEmpty().associateBy { it.code }
    val known = local.map { report ->
        val answer = byCode[report.code]
        report.copy(claimed = report.claimed || report.code in claimed || answer != null, server = answer ?: report.server)
    }
    val localCodes = local.mapTo(mutableSetOf()) { it.code }
    val elsewhere = byCode.values.filter { it.code !in localCodes }.map {
        SentReport(it.code, feedbackKind(it.kind), it.title, it.createdAt, claimed = true, server = it)
    }
    return (known + elsewhere).sortedByDescending { it.sentAt }
}

class ReportGroups(val news: List<SentReport>, val stages: Map<FeedbackReportStatus?, List<SentReport>>, val closed: List<SentReport>)

private val OpenStages = listOf(FeedbackReportStatus.IN_PROGRESS, FeedbackReportStatus.PLANNED, FeedbackReportStatus.RECEIVED, null)

fun List<SentReport>.grouped(): ReportGroups {
    val (news, rest) = sortedByDescending { it.sentAt }.partition { it.hasNews }
    val (closed, open) = rest.partition { it.closed }
    val byStage = open.groupBy { it.server?.status }
    return ReportGroups(news, OpenStages.mapNotNull { stage -> byStage[stage]?.let { stage to it } }.toMap(), closed)
}

private fun feedbackKind(wire: String): FeedbackKind = FeedbackKind.entries.find { it.name.equals(wire, ignoreCase = true) } ?: FeedbackKind.BUG

@Serializable
data class FeedbackDraft(val kind: FeedbackKind = FeedbackKind.BUG, val message: String = "", val attachScreenshot: Boolean = false)
