package app.fresence.service

import android.content.Context
import app.fresence.client.runtime.Logger
import app.fresence.ui.feedback.FirebaseValues
import com.google.firebase.FirebaseApp
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FirebaseInitTest {
    private val appContext: Context = RuntimeEnvironment.getApplication()

    @After
    fun clearApps() = FirebaseApp.clearInstancesForTest()

    @Test
    fun aBuildWithoutFirebaseValuesInitializesNoAppAndRegistersNothing() {
        val warnings = mutableListOf<String>()
        val log = object : Logger {
            override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

            override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
            override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
                warnings += event
            }

            override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
                warnings += event
            }
        }

        initFirebase(appContext, null)
        registerWithFcm(appContext, log)

        assertTrue(FirebaseApp.getApps(appContext).isEmpty())
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun aBuildWithFirebaseValuesInitializesTheAppOnce() {
        val values = FirebaseValues(appId = "1:2:android:3", projectId = "proj", apiKey = "key", senderId = "2")

        initFirebase(appContext, values)
        initFirebase(appContext, values)

        assertEquals(listOf("[DEFAULT]"), FirebaseApp.getApps(appContext).map { it.name })
    }
}
