package app.fresence.ui.offer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.ui.platform.Platform
import app.fresence.uikit.Answer
import app.fresence.uikit.attempt
import app.fresence.uikit.rememberAnswer
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

class QrScan(val start: () -> Unit, private val answer: Answer<Unit>) {
    val failed: Boolean get() = answer.value != null
}

private val ScanFailedHold = 6.seconds

@Composable
fun rememberQrScan(platform: Platform, onText: suspend (String) -> Unit): QrScan {
    val scope = rememberCoroutineScope()
    val answer = rememberAnswer<Unit> { ScanFailedHold }
    val latest by rememberUpdatedState(onText)
    return remember(platform, answer) {
        QrScan(
            start = {
                answer.clear()
                scope.launch {
                    attempt { platform.qrScanner?.scan() }
                        .onSuccess { text -> text?.trim()?.let { latest(it) } }
                        .onFailure { answer.show(Unit) }
                }
            },
            answer = answer,
        )
    }
}
