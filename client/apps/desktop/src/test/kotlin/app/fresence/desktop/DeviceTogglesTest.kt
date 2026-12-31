package app.fresence.desktop

import java.nio.file.Files
import java.util.Date
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceTogglesTest {
    private val dir = Files.createTempDirectory("toggles")

    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun aSwitchIsOnUntilTurnedOffAndStaysOffAfterARestart() {
        val marker = dir.resolve("state/cover-lookup-off")
        assertTrue(OffMarker(marker).enabled.value)

        OffMarker(marker).set(false)
        assertFalse(OffMarker(marker).enabled.value)

        OffMarker(marker).set(true)
        assertTrue(OffMarker(marker).enabled.value)
    }

    @Test
    fun crashReportsAreOnByDefaultAndTheChoiceSurvivesARestart() {
        val file = dir.resolve("state/crash-reports")
        assertTrue(storedReportConsent(file).allows(Date(0)))

        storedReportConsent(file).set(false)
        assertFalse(storedReportConsent(file).enabled.value)

        val beforeTurningOn = Date(0)
        storedReportConsent(file).set(true)
        assertFalse(storedReportConsent(file).allows(beforeTurningOn))
    }

    @Test
    fun theAotTrainingRunSendsNoReports() {
        val file = dir.resolve("state/crash-reports")

        assertFalse(reportConsent(training = true, file).allows(Date()))
        assertTrue(reportConsent(training = false, file).allows(Date()))
    }
}
