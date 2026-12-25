package app.fresence.ui.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BackFixtureReplayTest {
    @Test
    fun aHandlerSeesTheRecordedProgressOfACancelPastTheThreshold() {
        for (phone in PHONES) {
            runComposeUiTest {
                val fixture = BackFixture.load("$phone/raw-cancel-late")
                val handler = plainHandler()
                val seen = mutableListOf<Float>()
                with(handler.back) {
                    replay(fixture) { event ->
                        if (event.phase == BackFixture.Phase.PROGRESSED) {
                            seen += (handler.state.transitionState as NavigationEventTransitionState.InProgress).latestEvent.progress
                        }
                    }
                }

                assertEquals(fixture.progress(), seen, phone)
                assertEquals(1, handler.cancels, phone)
                assertEquals(NavigationEventTransitionState.Idle, handler.state.transitionState, phone)
            }
        }
    }

    @Test
    fun aHandlerSeesEverySwipeOfFiveCancelsStartedDuringTheReturn() {
        for (phone in PHONES) {
            runComposeUiTest {
                val fixture = BackFixture.load("$phone/raw-cancel-5")
                val handler = plainHandler()
                val seen = mutableListOf<Float>()
                with(handler.back) {
                    replay(fixture) { event ->
                        val state = handler.state.transitionState
                        if (event.phase == BackFixture.Phase.PROGRESSED && state is NavigationEventTransitionState.InProgress) {
                            seen += state.latestEvent.progress
                        }
                    }
                }

                assertEquals(5, handler.cancels, phone)
                assertEquals(fixture.progress(), seen, phone)
            }
        }
    }

    private class Handler(val back: TestBack) {
        lateinit var state: NavigationEventState<NavigationEventInfo>
        var cancels = 0
    }

    private fun ComposeUiTest.plainHandler(): Handler {
        val handler = Handler(TestBack())
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(handler.back)
                onDispose { dispatcher?.removeInput(handler.back) }
            }
            handler.state = rememberNavigationEventState(NavigationEventInfo.None)
            NavigationBackHandler(handler.state, onBackCancelled = { handler.cancels++ }, onBackCompleted = {})
        }
        return handler
    }

    private fun BackFixture.progress() = events.filter { it.phase == BackFixture.Phase.PROGRESSED }.map { it.progress }

    private companion object {
        val PHONES = listOf("PJZ110", "23021RAAEG")
    }
}
