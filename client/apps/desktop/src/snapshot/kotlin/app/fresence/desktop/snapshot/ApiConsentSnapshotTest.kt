package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.desktop.api.ApiConsentContent
import org.junit.Rule
import kotlin.test.Test

private const val WIDTH = 420
private const val HEIGHT = 420
private const val REQUIREMENT = "client-settings#settings-separate-account-and-device"

@OptIn(ExperimentalTestApi::class)
class ApiConsentSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot(REQUIREMENT)
    fun askedDark() = question(dark = true)

    @Test
    @Snapshot(REQUIREMENT)
    fun askedLight() = question(dark = false)

    @Test
    @Snapshot(REQUIREMENT)
    fun notSaved() = question(dark = true, failure = "No space left on this device")

    private fun question(dark: Boolean, failure: String? = null) = rule.screen(WIDTH, HEIGHT, dark, make = { failure }, check = TextsLaidOut) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { ApiConsentContent(it, onAllow = {}, onRefuse = {}) }
    }
}
