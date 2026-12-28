package app.fresence.ui.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.AccountScanUi
import app.fresence.ui.onboarding.AccountShowDialog
import app.fresence.ui.onboarding.AccountShowState
import app.fresence.ui.onboarding.LinkConfirm
import app.fresence.ui.onboarding.LinkDoneStep
import app.fresence.ui.onboarding.LinkPeer
import app.fresence.ui.onboarding.PasteCode
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.link_scan_new_title_account
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ShownAccountCode(state: AccountShowState, computer: Boolean, events: DevicesEvents) {
    AccountShowDialog(
        state,
        computer = computer,
        onDismiss = if (computer) events.stopLinking else events.leaveShownCode,
        confirm = { step ->
            val cancel = events.stopLinking.takeIf { computer } ?: events.linkTheOtherWay
            val focus = rememberFocusOnShow()
            LinkStep { LinkConfirm(step.check, LinkPeer.Phone, step.linking, state::link, cancel, focus = focus) }
        },
        done = {
            val focus = rememberFocusOnShow()
            LinkStep { LinkDoneStep(LinkPeer.Phone, thisDevice = false, events.stopLinking, focus) }
        },
        onLinkComputer = events.linkTheOtherWay.takeIf { computer },
    )
}

@Composable
internal fun PasteComputerCode(state: AccountScanState, events: DevicesEvents) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val confirm = ui as? AccountScanUi.Confirm
    HapticOnChange(Haptic.JOINED.takeIf { ui == AccountScanUi.Done })
    FresenceDialog(
        onDismissRequest = { if (confirm == null || !confirm.adding && !confirm.serverLeaving) events.stopLinking() },
        confirmButton = {},
        text = {
            val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            KeyedContent(
                ui,
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
                contentKey = { it::class },
                label = "link_paste_computer",
            ) { shown ->
                LinkStep {
                    when (shown) {
                        is AccountScanUi.Scanning ->
                            PasteCode(stringResource(Res.string.link_scan_new_title_account), shown.problem, state::paste)
                        is AccountScanUi.Confirm ->
                            LinkConfirm(
                                shown.code,
                                LinkPeer.Computer,
                                shown.adding,
                                state::link,
                                events.stopLinking,
                                shown.problem,
                                dismissible = !shown.serverLeaving,
                                focus = rememberFocusOnShow(),
                            )
                        AccountScanUi.Done ->
                            LinkDoneStep(LinkPeer.Computer, thisDevice = false, events.stopLinking, rememberFocusOnShow())
                    }
                }
            }
        },
    )
}

@Composable
private fun LinkStep(content: @Composable ColumnScope.() -> Unit) {
    val resized = Modifier.fillMaxWidth().animateContentSize(Motion.panel(IntSize.VisibilityThreshold))
    Column(resized, Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally, content)
}
