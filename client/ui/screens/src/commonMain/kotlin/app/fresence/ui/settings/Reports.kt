package app.fresence.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SettingsRowGap
import app.fresence.ui.colors
import app.fresence.ui.groupPosition
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.grouped
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_telegram
import app.fresence.ui.resources.feedback_bug
import app.fresence.ui.resources.feedback_idea
import app.fresence.ui.resources.report_developer
import app.fresence.ui.resources.report_done_in
import app.fresence.ui.resources.report_fix_next
import app.fresence.ui.resources.report_fixed_in
import app.fresence.ui.resources.report_hint
import app.fresence.ui.resources.report_received_next
import app.fresence.ui.resources.report_sent
import app.fresence.ui.resources.report_sent_from
import app.fresence.ui.resources.report_status_done
import app.fresence.ui.resources.report_status_fixed
import app.fresence.ui.resources.report_status_in_progress
import app.fresence.ui.resources.report_status_planned
import app.fresence.ui.resources.report_status_received
import app.fresence.ui.resources.report_status_wont_do
import app.fresence.ui.resources.report_updated
import app.fresence.ui.resources.report_yours
import app.fresence.ui.resources.reports_closed
import app.fresence.ui.resources.reports_count
import app.fresence.ui.resources.reports_new
import app.fresence.ui.resources.reports_read_all
import app.fresence.ui.resources.reports_sent
import app.fresence.ui.resources.reports_title
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.clockText
import app.fresence.uikit.time.dayText
import app.fresence.uikit.time.localTimeText
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant
import app.fresence.protocol.FeedbackReport as ServerReport

private const val HALF_TURN = 180f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun ReportsScreen(
    reports: List<SentReport>,
    onOpen: (String) -> Unit,
    onReadAll: (List<String>) -> Unit,
    onBack: () -> Unit,
    devices: Map<String, String> = emptyMap(),
) {
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.reports_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            val groups = reports.grouped()
            val lastNews = remember { arrayOf(groups.news) }
            if (groups.news.isNotEmpty()) lastNews[0] = groups.news
            val news = lastNews[0]
            val reveal = rememberDisclosure()
            AnimatedVisibility(groups.news.isNotEmpty(), enter = reveal.enter, exit = reveal.exit) {
                SettingsGroup(
                    stringResource(Res.string.reports_new),
                    action = {
                        TextButton(onClick = {
                            onReadAll(news.map { it.code })
                        }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.reports_read_all)) }
                    },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { news.forEach { NewsCard(it) { onOpen(it.code) } } }
                }
            }
            groups.stages.forEach { (stage, stageReports) ->
                SettingsGroup("${stage?.let { statusText(it, FeedbackKind.IDEA) } ?: stringResource(Res.string.reports_sent)} · ${stageReports.size}") {
                    stageReports.forEachIndexed { index, report ->
                        ReportRow(report, devices[report.code], groupPosition(index, stageReports.size), showStatus = false) { onOpen(report.code) }
                    }
                }
            }
            if (groups.closed.isNotEmpty()) ClosedGroup(groups.closed, devices, onOpen)
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun ClosedGroup(closed: List<SentReport>, devices: Map<String, String>, onOpen: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = remember { MutableTransitionState(expanded) }
    shown.targetState = expanded
    val open = shown.currentState || shown.targetState
    val count = if (open) closed.size + 1 else 1
    val turn by animateFloatAsState(if (expanded) HALF_TURN else 0f, Motion.panel(), label = "reports_closed_chevron")
    val reveal = rememberDisclosure()
    val colors = MaterialTheme.colorScheme
    SettingsGroup {
        SettingsItem(
            groupPosition(0, count),
            "inventory_2",
            IconTone.NEUTRAL,
            stringResource(Res.string.reports_closed),
            pluralStringResource(Res.plurals.reports_count, closed.size, closed.size),
            onClick = { expanded = !expanded },
        ) {
            Symbol("expand_more", Modifier.graphicsLayer { rotationZ = turn }, size = 24.dp, tint = colors.onSurfaceVariant)
        }
        AnimatedVisibility(shown, enter = reveal.enter, exit = reveal.exit) {
            Column(verticalArrangement = Arrangement.spacedBy(SettingsRowGap)) {
                closed.forEachIndexed { index, report ->
                    ReportRow(report, devices[report.code], groupPosition(index + 1, closed.size + 1)) { onOpen(report.code) }
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun NewsCard(report: SentReport, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val server = report.server ?: return
    PressSurface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusChip(server.status, report.kind)
                Text(
                    dayText(server.updatedAt) ?: localTimeText(server.updatedAt),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                NewsDot()
            }
            Text(server.note ?: report.message, style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(kindSymbol(report.kind), size = 16.dp, tint = colors.onSurfaceVariant)
                Text(
                    if (server.note != null) report.message else kindText(report.kind),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Code(report.code)
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun ReportRow(report: SentReport, device: String?, position: GroupPosition, showStatus: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressSurface(onClick = onClick, shape = position.shape, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(kindSymbol(report.kind), size = 20.dp, tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(report.message, style = MaterialTheme.typography.bodyLarge)
                device?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val server = report.server
            if (server == null) {
                Text(dayText(report.sentAt) ?: localTimeText(report.sentAt), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            } else if (showStatus) {
                Text(statusText(server.status, report.kind), style = MaterialTheme.typography.labelLarge, color = statusAccent(server.status))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun ReportScreen(report: SentReport, onBack: () -> Unit, device: String? = null) {
    val uri = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = { FresenceTopBar(onBack) { Text("${kindText(report.kind)} ${report.code}") } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            report.server?.let { StatusBlock(it, report.kind) }
            SettingsGroup(stringResource(Res.string.report_yours)) {
                Surface(shape = RoundedCornerShape(24.dp), color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(report.message, style = MaterialTheme.typography.bodyLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Symbol(kindSymbol(report.kind), size = 16.dp, tint = colors.onSurfaceVariant)
                            Text(
                                sentText(report.sentAt, device),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                            Code(report.code)
                        }
                    }
                }
            }
            Text(
                stringResource(Res.string.report_hint, report.code),
                Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            FilledTonalButton(onClick = {
                uri.openUri(TELEGRAM_URL)
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.about_telegram))
            }
        }
    }
}

@Composable
private fun sentText(sentAt: Instant, device: String?): String {
    val at = clockText(sentAt)
    return if (device == null) stringResource(Res.string.report_sent, at) else stringResource(Res.string.report_sent_from, at, device)
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun StatusBlock(server: ServerReport, kind: FeedbackKind) {
    val colors = MaterialTheme.colorScheme
    val (background, content) = statusColors(server.status)
    Surface(shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = background, contentColor = content) {
                    Symbol(statusSymbol(server.status), Modifier.padding(8.dp), size = 24.dp)
                }
                Column {
                    Text(statusHeadline(server, kind), style = MaterialTheme.typography.headlineSmall)
                    if (server.status == FeedbackReportStatus.DONE && server.fix?.let { it.version == null } == true) {
                        Text(stringResource(Res.string.report_fix_next), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
            val note = server.note
            when {
                note != null -> {
                    Text(
                        "${stringResource(Res.string.report_developer)} · ${dateText(server.updatedAt)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Text(note, style = MaterialTheme.typography.bodyLarge)
                }
                server.status == FeedbackReportStatus.RECEIVED ->
                    Text(stringResource(Res.string.report_received_next), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                else -> Text(
                    stringResource(Res.string.report_updated, dateText(server.updatedAt)),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun StatusChip(status: FeedbackReportStatus, kind: FeedbackKind) {
    val (background, content) = statusColors(status)
    Surface(shape = RoundedCornerShape(8.dp), color = background, contentColor = content) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(statusSymbol(status), size = 16.dp)
            Text(statusText(status, kind), style = MaterialTheme.typography.labelLarge)
        }
    }
}

internal const val NEWS_DOT_TAG = "news_dot"

@Composable
internal fun NewsDot() = Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape).testTag(NEWS_DOT_TAG))

@Composable
private fun statusColors(status: FeedbackReportStatus): Pair<Color, Color> = when (status) {
    FeedbackReportStatus.RECEIVED, FeedbackReportStatus.WONT_DO -> IconTone.NEUTRAL
    FeedbackReportStatus.PLANNED -> IconTone.TERTIARY
    FeedbackReportStatus.IN_PROGRESS -> IconTone.SECONDARY
    FeedbackReportStatus.DONE -> IconTone.PRIMARY
}.colors()

@Composable
private fun statusAccent(status: FeedbackReportStatus): Color {
    val colors = MaterialTheme.colorScheme
    return when (status) {
        FeedbackReportStatus.RECEIVED, FeedbackReportStatus.WONT_DO -> colors.onSurfaceVariant
        FeedbackReportStatus.PLANNED -> colors.tertiary
        FeedbackReportStatus.IN_PROGRESS -> colors.secondary
        FeedbackReportStatus.DONE -> colors.primary
    }
}

@Composable
private fun dateText(at: Instant) = dayText(at) ?: localTimeText(at)

private fun statusSymbol(status: FeedbackReportStatus) = when (status) {
    FeedbackReportStatus.RECEIVED -> "inbox"
    FeedbackReportStatus.PLANNED -> "event_upcoming"
    FeedbackReportStatus.IN_PROGRESS -> "construction"
    FeedbackReportStatus.DONE -> "check_circle"
    FeedbackReportStatus.WONT_DO -> "do_not_disturb_on"
}

@Composable
private fun statusHeadline(server: ServerReport, kind: FeedbackKind): String {
    val version = server.fix?.version
    if (server.status != FeedbackReportStatus.DONE || version == null) return statusText(server.status, kind)
    return stringResource(if (kind == FeedbackKind.BUG) Res.string.report_fixed_in else Res.string.report_done_in, version)
}

@Composable
private fun statusText(status: FeedbackReportStatus, kind: FeedbackKind) = stringResource(
    when (status) {
        FeedbackReportStatus.RECEIVED -> Res.string.report_status_received
        FeedbackReportStatus.PLANNED -> Res.string.report_status_planned
        FeedbackReportStatus.IN_PROGRESS -> Res.string.report_status_in_progress
        FeedbackReportStatus.DONE -> if (kind == FeedbackKind.BUG) Res.string.report_status_fixed else Res.string.report_status_done
        FeedbackReportStatus.WONT_DO -> Res.string.report_status_wont_do
    },
)

@Composable
private fun Code(code: String) =
    Text(code, style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFamily), color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun kindSymbol(kind: FeedbackKind) = if (kind == FeedbackKind.BUG) "bug_report" else "lightbulb"

@Composable
private fun kindText(kind: FeedbackKind) = stringResource(if (kind == FeedbackKind.BUG) Res.string.feedback_bug else Res.string.feedback_idea)
