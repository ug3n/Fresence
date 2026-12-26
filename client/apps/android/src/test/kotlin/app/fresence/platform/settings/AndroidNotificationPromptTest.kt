package app.fresence.platform.settings

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AndroidNotificationPromptTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val requested = mutableListOf<String>()

    private fun prompt(refused: Boolean = false) = AndroidNotificationPrompt(context, { refused }) { requested += it }

    @Test
    fun askedOnceAlsoAfterARestart() = runBlocking {
        val first = prompt()
        assertTrue(first.due)
        first.ask()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), requested)
        assertFalse(prompt().due)
    }

    @Test
    fun grantedIsNotAsked() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(prompt().due)
    }

    @Test
    fun aRefusalGivenInSettingsIsFinal() {
        context.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE)
            .edit { putStringSet("denied", setOf(Manifest.permission.POST_NOTIFICATIONS)) }
        assertFalse(prompt().due)
    }

    @Test
    fun aRefusalOnlyTheSystemRemembersIsFinal() = assertFalse(prompt(refused = true).due)
}
