package app.fresence.platform.collect

import android.Manifest
import app.fresence.client.collect.SleepSession
import app.fresence.platform.clip.SilentLog
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SleepSegmentsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val morning = ZonedDateTime.of(2026, 10, 6, 9, 0, 0, 0, ZoneOffset.UTC)

    private fun night(wakeUp: ZonedDateTime, hours: Long) = SleepSession(wakeUp.minusHours(hours).toInstant(), wakeUp.toInstant())

    @Test
    fun aReportedNightIsReadByALaterProcess() {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val log = SilentLog
        SleepSegments(app, log).record(listOf(night(morning.minusDays(1).withHour(7), 6)), morning.toInstant())
        SleepSegments(app, log).record(listOf(night(morning.withHour(8), 7)), morning.toInstant())

        val reading = SleepSegments(app, log).read(morning)

        assertEquals(420, reading?.minutes)
        assertEquals(360, reading?.past?.last())
    }
}
