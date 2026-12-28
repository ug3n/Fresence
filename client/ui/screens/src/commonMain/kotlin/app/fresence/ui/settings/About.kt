package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.UpdateDownload
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SwitchItem
import app.fresence.ui.feedback.FeedbackState
import app.fresence.ui.feedback.LocalFeedback
import app.fresence.ui.feedback.enabledState
import app.fresence.ui.groupPosition
import app.fresence.ui.platform.DeviceToggle
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.SentReport
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.about_auto_update
import app.fresence.ui.resources.about_auto_update_hint
import app.fresence.ui.resources.about_cover_lookup
import app.fresence.ui.resources.about_cover_lookup_hint
import app.fresence.ui.resources.about_crash_reports
import app.fresence.ui.resources.about_crash_reports_hint
import app.fresence.ui.resources.about_feedback
import app.fresence.ui.resources.about_footer
import app.fresence.ui.resources.about_latest
import app.fresence.ui.resources.about_licenses
import app.fresence.ui.resources.about_licenses_hint
import app.fresence.ui.resources.about_shake
import app.fresence.ui.resources.about_shake_cursor
import app.fresence.ui.resources.about_shake_cursor_hint
import app.fresence.ui.resources.about_shake_hint
import app.fresence.ui.resources.about_technical
import app.fresence.ui.resources.about_telegram
import app.fresence.ui.resources.about_telegram_hint
import app.fresence.ui.resources.about_title
import app.fresence.ui.resources.energy_mb
import app.fresence.ui.resources.energy_open_hint
import app.fresence.ui.resources.energy_title
import app.fresence.ui.resources.feedback_crashed
import app.fresence.ui.resources.feedback_crashed_tell
import app.fresence.ui.resources.feedback_hint
import app.fresence.ui.resources.feedback_title
import app.fresence.ui.resources.ic_presence
import app.fresence.ui.resources.reports_count
import app.fresence.ui.resources.reports_news
import app.fresence.ui.resources.reports_title
import app.fresence.ui.resources.security_open
import app.fresence.ui.resources.security_open_hint
import app.fresence.ui.resources.server_open
import app.fresence.ui.resources.settings_failed_updated
import app.fresence.ui.resources.settings_update_available
import app.fresence.ui.resources.settings_update_check
import app.fresence.ui.resources.settings_update_downloaded
import app.fresence.ui.resources.update_started
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal const val TELEGRAM_URL = "https://t.me/fresenceapp"
private const val MIB = 1L shl 20
private val DownloadWidth = 240.dp
private val ControlGap = 12.dp

private object Installing

private class PageLink(val icon: String, val title: StringResource, val hint: StringResource, val open: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutPage(
    state: SettingsState,
    feedback: FeedbackState,
    platform: Platform,
    onSecurity: () -> Unit,
    onEnergy: () -> Unit,
    onLicenses: () -> Unit,
    onReports: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onServer: (() -> Unit)? = null,
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
    LaunchedEffect(feedback) { feedback.sync() }
    val links = AboutLinks(onSecurity, onEnergy, onLicenses, onReports, onServer)
    AboutContent(ui, remember(state) { state.events() }, feedbackUi.reports, platform, links, onBack, modifier)
}

class AboutLinks(
    val onSecurity: () -> Unit,
    val onEnergy: () -> Unit,
    val onLicenses: () -> Unit,
    val onReports: () -> Unit,
    val onServer: (() -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutContent(
    ui: SettingsUiState,
    events: SettingsEvents,
    reports: List<SentReport>,
    platform: Platform,
    links: AboutLinks,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val view = ui.view
    val ready = readyUpdate(platform)
    val uri = LocalUriHandler.current
    val report = LocalFeedback.current
    var left by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { left = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (left) events.installerClosed()
        left = false
    }
    val summary = ready?.summary
        ?: view?.updateOffer?.let { stringResource(Res.string.settings_update_available, it) }
        ?: stringResource(Res.string.about_latest, ui.version)
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.about_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            val failure = ui.failed[SettingsRow.UPDATE].reasonOr(null, Res.string.settings_failed_updated)
            AboutHeader(summary, ready, ui.download, view?.canUpdate == true, ui.updating, events.update, updatingTo = ui.updatingTo, failure = failure)
            SettingsGroup {
                val pages = listOfNotNull(
                    PageLink("shield_lock", Res.string.security_open, Res.string.security_open_hint, links.onSecurity),
                    PageLink("battery_saver", Res.string.energy_title, Res.string.energy_open_hint, links.onEnergy).takeIf { platform.energy != null },
                )
                pages.forEachIndexed { i, page ->
                    val title = stringResource(page.title)
                    val hint = stringResource(page.hint)
                    val position = groupPosition(i, pages.size)
                    SettingsItem(position, page.icon, IconTone.PRIMARY, title, hint, onClick = page.open, navigates = true)
                }
            }
            SettingsGroup(stringResource(Res.string.about_feedback)) {
                val canReport = platform.feedback != null || platform.logSharing != null
                val crash = LocalFeedback.current.crash
                if (canReport) {
                    SettingsItem(
                        GroupPosition.FIRST,
                        "bug_report",
                        IconTone.PRIMARY,
                        stringResource(Res.string.feedback_title),
                        stringResource(if (crash.pending) Res.string.feedback_crashed else Res.string.feedback_hint),
                        onClick = if (crash.pending) crash.tell else ({ report(FeedbackRequest()) }),
                        navigates = true,
                        failed = crash.pending,
                        trailing = {
                            if (crash.pending) {
                                Text(
                                    stringResource(Res.string.feedback_crashed_tell),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                    )
                }
                val news = reports.count { it.hasNews }
                if (reports.isNotEmpty()) {
                    SettingsItem(
                        if (canReport) GroupPosition.MIDDLE else GroupPosition.FIRST,
                        "forum",
                        IconTone.PRIMARY,
                        stringResource(Res.string.reports_title),
                        if (news > 0) {
                            pluralStringResource(Res.plurals.reports_news, news, news)
                        } else {
                            pluralStringResource(Res.plurals.reports_count, reports.size, reports.size)
                        },
                        onClick = links.onReports,
                        navigates = true,
                        trailing = {
                            val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                            AnimatedVisibility(news > 0, enter = fadeIn(effects), exit = fadeOut(effects)) { NewsDot() }
                        },
                    )
                }
                val telegramPosition = if (canReport || reports.isNotEmpty()) GroupPosition.LAST else GroupPosition.SINGLE
                LinkItem(telegramPosition, "send", stringResource(Res.string.about_telegram), stringResource(Res.string.about_telegram_hint)) {
                    uri.openUri(TELEGRAM_URL)
                }
            }
            TechnicalGroup(platform, ui.server, links.onLicenses, links.onServer)
            AboutFooter()
        }
    }
    SettingsNotices(events)
}

@Composable
fun AboutHeader(
    summary: String,
    ready: ReadyUpdate?,
    download: UpdateDownload?,
    canCheck: Boolean,
    checking: Boolean,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    summaryModifier: Modifier = Modifier,
    updatingTo: String? = null,
    failure: String? = null,
) {
    val installing = updatingTo.takeIf { ready == null }
    Column(
        modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Logo()
        Text("Fresence", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                failure ?: installing?.let { stringResource(Res.string.update_started, it) } ?: summary,
                summaryModifier,
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    failure != null -> MaterialTheme.colorScheme.error
                    installing != null -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            val control: Any? = if (installing != null) Installing else ready ?: download ?: checking.takeIf { canCheck }
            KeyedContent(
                control,
                transitionSpec = { swapInPlace(clip = false) },
                contentAlignment = Alignment.TopCenter,
                contentKey = { it?.let { shown -> shown::class } },
                label = "about_update",
            ) { shown ->
                val spaced = Modifier.padding(top = ControlGap)
                when (shown) {
                    is ReadyUpdate -> FilledTonalButton(onClick = shown.onClick, modifier = spaced, shapes = ButtonDefaults.shapes()) {
                        Text(shown.action)
                    }
                    is UpdateDownload -> DownloadProgress(shown.received, shown.total, spaced.width(DownloadWidth), Alignment.CenterHorizontally)
                    Installing -> LinearProgressIndicator(spaced.width(DownloadWidth))
                    is Boolean -> FilledTonalButton(onClick = onCheck, modifier = spaced, enabled = !shown, shapes = ButtonDefaults.shapes()) {
                        AnimatedContent(shown, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center, label = "about_update_check") { busy ->
                            if (busy) {
                                LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
                            } else {
                                Text(stringResource(Res.string.settings_update_check))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutFooter() {
    Text(
        stringResource(Res.string.about_footer),
        Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Logo() {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(96.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(Res.drawable.ic_presence), null, Modifier.size(56.dp), tint = colors.onPrimaryContainer)
    }
}

@Composable
private fun TechnicalGroup(platform: Platform, server: String, onLicenses: () -> Unit, onServer: (() -> Unit)?) {
    val shakeSetting = platform.shakeToReport
    val shakeToReport = shakeSetting?.enabledState()
    val cursorShake = shakeSetting?.trigger == ShakeTrigger.Cursor
    val crashReports = platform.crashReports
    val coverLookup = platform.coverLookup
    val automaticUpdates = platform.automaticUpdates
    val count = 1 + listOfNotNull(crashReports, coverLookup, automaticUpdates, shakeSetting, onServer).size
    SettingsGroup(stringResource(Res.string.about_technical)) {
        var index = 0
        if (crashReports != null) {
            ToggleItem(groupPosition(index++, count), "monitor_heart", Res.string.about_crash_reports, Res.string.about_crash_reports_hint, crashReports)
        }
        if (coverLookup != null) {
            ToggleItem(groupPosition(index++, count), "image_search", Res.string.about_cover_lookup, Res.string.about_cover_lookup_hint, coverLookup)
        }
        if (automaticUpdates != null) {
            ToggleItem(groupPosition(index++, count), "system_update", Res.string.about_auto_update, Res.string.about_auto_update_hint, automaticUpdates)
        }
        if (shakeSetting != null && shakeToReport != null) {
            SwitchItem(
                groupPosition(index++, count),
                if (cursorShake) "mouse" else "vibration",
                IconTone.NEUTRAL,
                stringResource(if (cursorShake) Res.string.about_shake_cursor else Res.string.about_shake),
                stringResource(if (cursorShake) Res.string.about_shake_cursor_hint else Res.string.about_shake_hint),
                shakeToReport.value,
                shakeSetting::set,
                onClick = { shakeSetting.set(!shakeToReport.value) },
            )
        }
        SettingsItem(
            groupPosition(index++, count),
            "license",
            IconTone.NEUTRAL,
            stringResource(Res.string.about_licenses),
            stringResource(Res.string.about_licenses_hint),
            onClick = onLicenses,
            navigates = true,
        )
        if (onServer != null) {
            SettingsItem(
                groupPosition(index, count),
                "dns",
                IconTone.NEUTRAL,
                stringResource(Res.string.server_open),
                server.ifEmpty { null },
                onClick = onServer,
            )
        }
    }
}

@Composable
private fun ToggleItem(position: GroupPosition, icon: String, title: StringResource, hint: StringResource, toggle: DeviceToggle) {
    val on by toggle.enabled.collectAsStateWithLifecycle()
    SwitchItem(position, icon, IconTone.NEUTRAL, stringResource(title), stringResource(hint), on, toggle::set, onClick = { toggle.set(!on) })
}

@Composable
private fun LinkItem(position: GroupPosition, icon: String, title: String, summary: String, onClick: () -> Unit) = SettingsItem(
    position,
    icon,
    IconTone.PRIMARY,
    title,
    summary,
    onClick = onClick,
    trailing = { Symbol("open_in_new", size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
)

@Composable
internal fun DownloadProgress(
    received: Long,
    total: Long?,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(modifier, horizontalAlignment = alignment, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (total == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator({ received.toFloat() / total }, Modifier.fillMaxWidth())
        }
        val receivedMb = (received / MIB).toString()
        val label = if (total == null) {
            stringResource(Res.string.energy_mb, receivedMb)
        } else {
            stringResource(Res.string.settings_update_downloaded, receivedMb, (total / MIB).toString())
        }
        if (total != null || received > 0) {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
            )
        }
    }
}
