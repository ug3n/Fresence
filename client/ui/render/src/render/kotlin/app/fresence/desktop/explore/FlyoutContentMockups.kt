package app.fresence.desktop.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.flyout.FlyoutActionsState
import app.fresence.desktop.flyout.FlyoutContent
import app.fresence.desktop.flyout.FlyoutMode
import app.fresence.desktop.flyout.FlyoutState
import app.fresence.desktop.flyout.FlyoutSurface
import app.fresence.desktop.flyout.FlyoutView
import app.fresence.desktop.flyout.flyoutHeight
import app.fresence.desktop.flyout.flyoutView
import app.fresence.desktop.flyout.rememberWindowHeight
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.ui.feedback.LogReports
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.TimeZone
import okhttp3.OkHttpClient
import kotlin.test.Test

private const val WIDTH_DP = 360
private const val HEIGHT_DP = 560
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val DURATION_MS = 2200
private const val CHANGE_MS = 500
private const val CARD_WIDTH_DP = 320
private const val WINDOW_TOP_DP = 24

// Flyout contents (`flyout-content/`): a friend joins, a friend leaves, Connecting -> Ready, signed out -> signed in.
// The outlined frame is the OS window: it takes the height the window gets. `before` recreates the contents on every
// state change, which is how the flyout cut them in; the card height spring and the window jump are as they were.
class FlyoutContentMockups {
    private val clock = DemoClock()
    private val now = clock.now()
    private val agent = SampleAgent(clock)
    private val flyout = FlyoutState(agent, clock, TimeZone.UTC)
    private val full = flyoutView(agent.model.value, now)
    private val ready = full.copy(people = full.people.take(3))

    private fun scene(view: () -> FlyoutView, animated: Boolean) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(now) },
            LocalZone provides TimeZone.UTC,
            LocalRunner provides rememberRunner(rememberCoroutineScope()),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) { Window(view(), animated) }
            }
        }
    }

    @Composable
    private fun BoxScope.Window(view: FlyoutView, animated: Boolean) {
        val panels = remember {
            FlyoutActionsState(LogReports { now }, CoroutineScope(SupervisorJob() + Dispatchers.Default), OkHttpClient(), {}) {}
        }
        var cardHeight by remember { mutableStateOf(0.dp) }
        val target = flyoutHeight(view.people.size, withActions = view.mode == FlyoutMode.Ready)
        val window: Dp = if (animated) rememberWindowHeight(target, open = true) { cardHeight } else target
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = WINDOW_TOP_DP.dp)
                .width(CARD_WIDTH_DP.dp)
                .height(window)
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary))
                .clipToBounds(),
        ) {
            FlyoutSurface(onHeight = { cardHeight = it }) {
                val content = @Composable {
                    FlyoutContent(view, panels, flyout, DesktopPlatform(), onOpen = {}, onPicking = {}, onOpenVideo = {})
                }
                if (animated) content() else key(view.mode, view.people.size) { content() }
            }
        }
    }

    private fun record(name: String, from: FlyoutView, to: FlyoutView) {
        listOf(true to "after", false to "before").forEach { (animated, variant) ->
            listOf("" to 1, "-slow" to SLOWDOWN).forEach { (suffix, slowdown) ->
                var view by mutableStateOf(from)
                scene({ view }, animated).use { scene ->
                    scene.settle(waitMs = 500).close()
                    var changed = false
                    saveVideo("flyout-content/$name-$variant$suffix", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                        if (!changed && ms >= CHANGE_MS) {
                            changed = true
                            view = to
                        }
                    }
                }
            }
        }
    }

    @Test
    fun friendComesOnline() = record("friend-online", ready.copy(people = ready.people.drop(1)), ready)

    @Test
    fun friendLeaves() = record("friend-leaves", ready, ready.copy(people = ready.people.drop(1)))

    @Test
    fun connectingToReady() = record("connecting-ready", ready.copy(mode = FlyoutMode.Connecting, people = emptyList()), ready)

    @Test
    fun signedOutToSignedIn() = record("signin", ready.copy(mode = FlyoutMode.SignedOut, people = emptyList()), ready)
}
