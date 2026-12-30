package app.fresence.ui.feedback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.FeedbackStatus
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.protocol.Base64Url
import app.fresence.protocol.FeedbackFix
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.protocol.latestSeen
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.report.add
import app.fresence.ui.report.mergeReports
import app.fresence.ui.report.seenOn
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant
import app.fresence.model.FeedbackReport as AnswerReport
import app.fresence.protocol.FeedbackReport as ServerReport

data class FeedbackIdentity(val accountId: String?, val deviceName: String?)

data class FeedbackUi(
    val identity: FeedbackIdentity,
    val reports: List<SentReport>,
    val devices: Map<String, String>,
    val request: FeedbackRequest? = null,
    val crashed: Boolean = false,
) {
    val news: Int get() = reports.count { it.hasNews }
}

sealed interface ReportDelivery {
    data object Writing : ReportDelivery
    data object Sending : ReportDelivery
    data class Arrived(val code: String) : ReportDelivery
    data class Sent(val code: String) : ReportDelivery
}

private data class FormDelivery(val form: Int, val delivery: ReportDelivery)

class FeedbackState(private val agent: Agent?, private val sent: SentReports?, val version: String) : UiViewModel() {
    private var forms = 0
    private var latest by mutableStateOf(FormDelivery(0, ReportDelivery.Writing))
    val sending: Boolean get() = latest.delivery == ReportDelivery.Sending
    private val state = MutableStateFlow(project(agent?.model?.value, sent?.all?.value.orEmpty()))
    val ui: StateFlow<FeedbackUi> = state.asStateFlow()

    val account: FeedbackAccount get() = FeedbackAccount(state.value.identity.accountId, version)

    init {
        work.launch {
            combine(agent?.model ?: flowOf(null), sent?.all ?: emptyFlow()) { model, reports -> project(model, reports) }
                .distinctUntilChanged()
                .collect { next -> state.update { next.copy(request = it.request, crashed = it.crashed) } }
        }
    }

    fun report(request: FeedbackRequest) {
        state.update { it.copy(request = request) }
    }

    fun dismissReport() {
        state.update { it.copy(request = null) }
    }

    fun crashedLastRun() {
        state.update { it.copy(crashed = true) }
    }

    fun reportCrash() {
        state.update { it.copy(crashed = false, request = FeedbackRequest(afterCrash = true)) }
    }

    fun openForm(): Int = ++forms

    fun delivery(form: Int): ReportDelivery = latest.takeIf { it.form == form }?.delivery ?: ReportDelivery.Writing

    fun send(form: Int, report: FeedbackReport, platform: Platform, now: () -> Instant, launch: (suspend () -> Unit) -> Unit) {
        if (delivery(form) != ReportDelivery.Writing) return
        move(form, ReportDelivery.Sending)
        launch { deliver(form, report, platform, now) }
    }

    fun formLeft(form: Int) {
        val arrived = delivery(form) as? ReportDelivery.Arrived ?: return
        move(form, ReportDelivery.Sent(arrived.code))
    }

    // A send retried after its form closed must not move the form opened since.
    private fun move(form: Int, delivery: ReportDelivery) {
        if (form < latest.form) return
        forms = maxOf(forms, form)
        latest = FormDelivery(form, delivery)
    }

    private suspend fun deliver(form: Int, report: FeedbackReport, platform: Platform, now: () -> Instant) {
        if (delivery(form).let { it is ReportDelivery.Arrived || it is ReportDelivery.Sent }) return
        move(form, ReportDelivery.Sending)
        try {
            val code = checkNotNull(platform.feedback).send(report)
            attempt { recordSent(SentReport(code, report.kind, report.message, now())) }
                .onFailure { platform.logError("feedback_sent_unrecorded", "code" to code, cause = it) }
            move(form, ReportDelivery.Arrived(code))
        } finally {
            if (delivery(form) == ReportDelivery.Sending) move(form, ReportDelivery.Writing)
        }
    }

    suspend fun saveDraft(kind: FeedbackKind, message: String) {
        val reports = sent ?: return
        val draft = FeedbackDraft(kind, message).takeIf { message.isNotBlank() }
        if (draft != reports.draft.value) reports.saveDraft(draft)
    }

    suspend fun recordSent(report: SentReport) {
        val reports = sent ?: return
        reports.add(report)
        reports.saveDraft(null)
        if (claim(setOf(report.code))) reports.update { all -> all.map { if (it.code == report.code) it.copy(claimed = true) else it } }
    }

    suspend fun sync() {
        val reports = sent ?: return
        val unclaimed = reports.all.value.filterNot { it.claimed }.mapTo(mutableSetOf()) { it.code }
        val claimed = if (claim(unclaimed)) unclaimed else emptySet()
        val answers = attempt { agent?.feedback() }.getOrNull()?.map(AnswerReport::toServerReport)
        reports.update { mergeReports(it, claimed, answers) }
    }

    suspend fun markSeen(codes: Collection<String>) {
        val reports = sent ?: return
        val seen = reports.all.value.filter { it.code in codes }.mapNotNull { r -> r.server?.let { r.code to it.updatedAt } }.toMap()
        reports.update { all -> all.map { r -> seen[r.code]?.let { r.copy(seenAt = it) } ?: r } }
        attempt {
            agent?.editAccount(null) { content ->
                content.copy(feedback_seen = latestSeen(content.feedback_seen.mapValues { it.value.toInstant() }, seen).mapValues { it.value.toWire() })
            }
        }
    }

    private suspend fun claim(codes: Set<String>): Boolean {
        if (codes.isEmpty()) return true
        val account = agent ?: return false
        val device = state.value.identity.deviceName.orEmpty()
        return attempt {
            account.editAccount(null) { content ->
                val fresh = codes.filterNot { it in content.feedback_devices }
                content.copy(feedback_devices = content.feedback_devices + fresh.associateWith { device })
            }
        }.isSuccess
    }

    private fun project(model: AppModel?, reports: List<SentReport>): FeedbackUi {
        val me = model?.me
        val content = me?.content
        val seen = content?.feedback_seen?.mapValues { it.value.toInstant() }
        return FeedbackUi(
            FeedbackIdentity(me?.account?.let { Base64Url.encode(it.bytes.toByteArray()) }, me?.devices?.firstOrNull { it.id == me.device }?.name?.value),
            reports.seenOn(seen),
            content?.feedback_devices.orEmpty().filterValues { it.isNotBlank() },
        )
    }
}

internal fun AnswerReport.toServerReport() = ServerReport(
    code = code,
    createdAt = createdAt,
    fix = FeedbackFix(fixVersion).takeIf { status == FeedbackStatus.Done },
    kind = kind,
    note = note,
    status = when (status) {
        FeedbackStatus.Received -> FeedbackReportStatus.RECEIVED
        FeedbackStatus.Planned -> FeedbackReportStatus.PLANNED
        FeedbackStatus.InProgress -> FeedbackReportStatus.IN_PROGRESS
        FeedbackStatus.Done -> FeedbackReportStatus.DONE
        FeedbackStatus.WontDo -> FeedbackReportStatus.WONT_DO
    },
    title = title,
    updatedAt = updatedAt,
)
