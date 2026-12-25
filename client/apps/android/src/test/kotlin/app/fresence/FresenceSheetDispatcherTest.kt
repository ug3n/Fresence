package app.fresence

import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FresenceSheetDispatcherTest {
    private class Input : NavigationEventInput() {
        var enabled = false
        override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
            enabled = hasEnabledHandlers
        }
        fun start() = dispatchOnBackStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
        fun progress() = dispatchOnBackProgressed(NavigationEvent(progress = 0.4f, swipeEdge = NavigationEvent.EDGE_LEFT))
        fun cancel() = dispatchOnBackCancelled()
        fun complete() = dispatchOnBackCompleted()
    }

    @Test
    fun contentUsesTheDialogDispatcherAndBackStillArrivesWithMaterialBackDisabled() {
        // Unpaused, every vsync request moves the clock by a frame and runs at once, so idleFor keeps drawing the opening sheet for minutes.
        ShadowChoreographer.setPaused(true)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var parent: NavigationEventDispatcher? = null
        var child: NavigationEventDispatcher? = null
        var view: View? = null
        var pageBacks = 0
        var insideBacks = 0
        val input = Input()
        activity.setContent {
            MaterialTheme {
                parent = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                BackHandler { pageBacks++ }
                CompositionLocalProvider(LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    FresenceSheet(onDismiss = { error("Material or the sheet consumed the inner handler's back") }) {
                        child = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                        view = LocalView.current
                        DisposableEffect(child) {
                            child!!.addInput(input)
                            onDispose { child!!.removeInput(input) }
                        }
                        BackHandler { insideBacks++ }
                        Box(Modifier.height(240.dp))
                    }
                }
            }
        }
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            val exactly = { size: Int -> View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY) }
            activity.window.decorView.measure(exactly(1080), exactly(2400))
            activity.window.decorView.layout(0, 0, 1080, 2400)
        }
        assertNotNull(parent)
        assertNotNull(child)
        assertNotSame(parent, child, "sheet content registered with the activity instead of its dialog")
        assertNotSame(activity.window.decorView.rootView, assertNotNull(view).rootView)
        assertTrue(input.enabled)
        input.start()
        input.progress()
        input.cancel()
        assertEquals(0, insideBacks)
        input.complete()
        assertEquals(1, insideBacks, "disabling Material back also stopped dialog back")
        assertEquals(0, pageBacks)
        activity.finish()
    }
}
