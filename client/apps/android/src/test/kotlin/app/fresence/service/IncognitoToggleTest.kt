package app.fresence.service

import app.fresence.client.RecordingLog
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import app.fresence.widget.model
import fresence.content.v1.Incognito
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class IncognitoToggleTest {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock, model)
    private val log = RecordingLog("incognito")

    @Test
    fun anOfflineToggleIsLoggedButNotAsAnError() = runBlocking {
        val refusing = object : Agent by sample {
            override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) = throw ClientError.Offline
        }
        refusing.toggleIncognito(log)
        assertEquals(listOf("incognito_toggle_failed"), log.events)
        assertEquals(emptyList(), log.errors)
        assertNull(ownIncognito())
    }

    @Test
    fun theWidgetIncognitoButtonDoesNothing() = runBlocking {
        sample.toggleIncognito(log)
        assertEquals(Incognito(), ownIncognito())
    }

    @Test
    fun secondToggleShowsUpAgain() = runBlocking {
        sample.toggleIncognito(log)
        sample.toggleIncognito(log)
        assertNull(ownIncognito())
    }

    @Test
    fun theTileReflectsTheRealIncognitoState() = runBlocking {
        assertEquals(IncognitoMode.Visible, sample.model.value.incognitoMode())
        sample.toggleIncognito(log)
        assertEquals(IncognitoMode.Hidden, sample.model.value.incognitoMode())
    }

    @Test
    fun theTileIsUnavailableWithoutAnAccount() {
        val unlinked = AppModel.initial(model.config)
        assertEquals(IncognitoMode.Unavailable, unlinked.incognitoMode())
    }

    @Test
    fun toggleWithoutAnAccountChangesNothing() = runBlocking {
        val unlinked = SampleAgent(clock, AppModel.initial(model.config))
        unlinked.toggleIncognito(log)
        assertNull(unlinked.model.value.me)
    }

    @Test
    fun toggleThatStartedTheAppWaitsForTheCore() = runBlocking {
        val starting = object : Agent by sample {
            override val model: StateFlow<AppModel> = MutableStateFlow(sample.model.value.copy(session = SessionState.Starting))
        }
        val task = async { starting.toggleIncognito(log) }
        yield()
        assertNull(ownIncognito())
        (starting.model as MutableStateFlow).value = sample.model.value
        task.await()
        assertEquals(Incognito(), ownIncognito())
    }

    @Test
    fun manifestEnablesTheTileAndTheShortcut() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        listOf(".IncognitoShortcutActivity", ".service.IncognitoTileService").forEach { name ->
            val component = Regex("""<(activity|service)\s[^>]*android:name="${Regex.escape(name)}"[^>]*>""").find(manifest)?.value.orEmpty()
            assertFalse(component.isEmpty(), name)
            assertFalse("""android:enabled="false"""" in component, name)
        }
    }

    private fun ownIncognito(): Incognito? = sample.model.value.me?.incognito
}
