package app.fresence.desktop.windows

import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.LaunchRequest
import app.fresence.desktop.performIncognitoRequest
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.SessionState
import app.fresence.model.toInstant
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Incognito
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours

class JumpListTest {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock, visibleModel())

    @Test
    fun hideForAnHourEndsAnHourLater() = runBlocking {
        sample.performIncognitoRequest(LaunchRequest.INCOGNITO_HOUR, clock)
        assertEquals(DEMO_START + 1.hours, ownIncognito()?.until?.toInstant())
    }

    @Test
    fun hideLastsUntilTurnedOff() = runBlocking {
        sample.performIncognitoRequest(LaunchRequest.INCOGNITO, clock)
        assertEquals(Incognito(), ownIncognito())
    }

    @Test
    fun showUpEndsTheIncognito() = runBlocking {
        sample.performIncognitoRequest(LaunchRequest.INCOGNITO, clock)
        sample.performIncognitoRequest(LaunchRequest.INCOGNITO_OFF, clock)
        assertNull(ownIncognito())
    }

    @Test
    fun otherLaunchesLeaveTheIncognitoAlone() = runBlocking {
        sample.performIncognitoRequest(LaunchRequest.INCOGNITO, clock)
        listOf(LaunchRequest.OPEN, LaunchRequest.EDIT_CARD, LaunchRequest.TRAY).forEach { sample.performIncognitoRequest(it, clock) }
        assertEquals(Incognito(), ownIncognito())
    }

    @Test
    fun taskThatStartedTheAppWaitsForTheCore() = runBlocking {
        val starting = object : Agent by sample {
            override val model: StateFlow<AppModel> = MutableStateFlow(sample.model.value.copy(session = SessionState.Starting))
        }
        val task = async { starting.performIncognitoRequest(LaunchRequest.INCOGNITO, clock) }
        yield()
        assertNull(ownIncognito())
        (starting.model as MutableStateFlow).value = sample.model.value
        task.await()
        assertEquals(Incognito(), ownIncognito())
    }

    @Test
    fun unlinkedDeviceIgnoresTheTask() = runBlocking {
        val unlinked = SampleAgent(clock, AppModel.initial(sampleModel(DEMO_START).config))
        unlinked.performIncognitoRequest(LaunchRequest.INCOGNITO_HOUR, clock)
        assertNull(unlinked.model.value.me)
    }

    private fun visibleModel(): AppModel {
        val model = sampleModel(DEMO_START)
        return model.copy(me = model.me?.let { it.copy(content = it.content.copy(incognito = null), incognito = null) })
    }

    private fun ownIncognito(): Incognito? = sample.model.value.me?.incognito
}
