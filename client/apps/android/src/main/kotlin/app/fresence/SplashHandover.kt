package app.fresence

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.view.View
import android.window.SplashScreenView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.splash.SplashFrame
import app.fresence.ui.splash.SplashLanding
import app.fresence.ui.splash.landsTheSplash
import java.time.Duration
import java.time.Instant

private const val HANDOVER_WAIT_MS = 500L
private const val SPLASH_ICON_DP = 288

// The splash draws the icon as an adaptive foreground: its viewport reaches past the icon view by this share of the view on every side.
private val IconInset = AdaptiveIconDrawable.getExtraInsetFraction()

internal fun Activity.firstLaunchLanding(launchShown: Boolean, icon: AppIcon?): SplashLanding? {
    val fromLauncher = intent.action == null || intent.action == Intent.ACTION_MAIN
    if (!fromLauncher || !landsTheSplash(launchShown, icon, ValueAnimator.areAnimatorsEnabled())) return null
    return SplashLanding(expectedFrame())
}

private fun Activity.expectedFrame(): SplashFrame {
    val window = windowManager.currentWindowMetrics.bounds
    return splashFrame(Rect(Offset(window.width() / 2f, window.height() / 2f), SPLASH_ICON_DP / 2 * resources.displayMetrics.density))
}

// Waits out the animated icon, so that the held frame is its last one, and removes the splash once that frame is under it.
internal fun SplashScreenView.landOn(landing: SplashLanding, fade: () -> Unit) {
    val icon = iconView ?: return fade()
    postDelayed({
        val bounds = icon.boundsInWindow()
        val frame = context.splashFrame(bounds.inflate(bounds.width * IconInset))
        if (landing.hold(frame) { post(::remove) }) postDelayed(::remove, HANDOVER_WAIT_MS) else fade()
    }, iconAnimationLeftMs())
}

private fun Context.splashFrame(icon: Rect) =
    SplashFrame(icon, background = Color(getColor(R.color.window_background)), ink = Color(getColor(R.color.splash_center)))

private fun View.boundsInWindow(): Rect {
    val (left, top) = IntArray(2).also(::getLocationInWindow)
    return Rect(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat())
}

private fun SplashScreenView.iconAnimationLeftMs(): Long {
    val start = iconAnimationStart ?: return 0
    val duration = iconAnimationDuration ?: return 0
    return Duration.between(Instant.now(), start + duration).toMillis().coerceIn(0, duration.toMillis())
}
