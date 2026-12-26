package app.fresence.desktop.api

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.fresence.desktop.DarkWhenForced
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.FORCED_DARK
import app.fresence.desktop.Zoomed
import app.fresence.desktop.appIconImage
import app.fresence.desktop.bringToFront
import app.fresence.desktop.closesWindow
import app.fresence.desktop.displayScale
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.start.startStages
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.api_consent_allow
import app.fresence.ui.resources.api_consent_body
import app.fresence.ui.resources.api_consent_title
import app.fresence.ui.resources.api_consent_window
import app.fresence.ui.resources.join_not_now
import app.fresence.uikit.Failure
import app.fresence.uikit.Symbol
import app.fresence.uikit.attempt
import app.fresence.uikit.failureOf
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun ApiConsentWindow(
    consent: ApiConsent,
    core: DesktopCore,
    platform: Platform,
    appIcons: Flow<AppIcon>,
    actions: CoroutineScope,
    openApp: () -> Unit,
) {
    LaunchedEffect(consent, core) {
        consent.follow(core.startStages(), core.client.filterNotNull().flatMapLatest { it.core.model }, openApp)
    }
    val asking by consent.asking.collectAsState()
    if (!asking) return
    val title = stringResource(Res.string.api_consent_window)
    val appIcon by appIcons.collectAsState(AppIcon.RINGS)
    val icon = remember(appIcon) { BitmapPainter(appIconImage(appIcon).toComposeImageBitmap()) }
    Window(
        onCloseRequest = consent::refuse,
        state = rememberWindowState(position = WindowPosition(Alignment.Center), size = DpSize.Unspecified),
        title = title,
        icon = icon,
        resizable = false,
        onPreviewKeyEvent = { event ->
            val leaves = closesWindow(event) || (event.type == KeyEventType.KeyDown && event.key == Key.Escape)
            if (leaves) consent.refuse()
            leaves
        },
    ) {
        val dark = FORCED_DARK || isSystemInDarkTheme()
        var failure by remember { mutableStateOf<Failure?>(null) }
        LaunchedEffect(dark) { osCapabilities.windowDecoration?.useDarkTitleBar(window, dark) }
        LaunchedEffect(Unit) {
            window.bringToFront()
            osCapabilities.ownWindows?.focusOwnWindow(title)
        }
        DarkWhenForced {
            Zoomed(displayScale) {
                FresenceTheme(platform.dynamicColors) {
                    ApiConsentContent(
                        failure = failure?.text,
                        onAllow = {
                            actions.launch {
                                attempt { core.client.filterNotNull().first().core.editConfig { it.copy(local_api = true) } }
                                    .onFailure { failure = failureOf(it) }
                            }
                        },
                        onRefuse = consent::refuse,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ApiConsentContent(failure: String?, onAllow: () -> Unit, onRefuse: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, color = colors.surface) {
        Column(Modifier.width(420.dp).padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).background(colors.secondaryContainer, RoundedCornerShape(20.dp)), Alignment.Center) {
                Symbol("terminal", size = 28.dp, tint = colors.onSecondaryContainer)
            }
            Text(stringResource(Res.string.api_consent_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                failure ?: stringResource(Res.string.api_consent_body),
                style = MaterialTheme.typography.bodyMedium,
                color = if (failure == null) colors.onSurfaceVariant else colors.error,
                textAlign = TextAlign.Center,
            )
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                Button(onAllow, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(Res.string.api_consent_allow), style = MaterialTheme.typography.titleMedium)
                }
                TextButton(onRefuse) { Text(stringResource(Res.string.join_not_now)) }
            }
        }
    }
}
