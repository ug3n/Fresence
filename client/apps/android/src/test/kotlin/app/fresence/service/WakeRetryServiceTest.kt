package app.fresence.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.os.Looper
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = RecordingPushHost::class, sdk = [35])
class WakeRetryServiceTest {
    private val host = RuntimeEnvironment.getApplication() as RecordingPushHost
    private val jobs = host.getSystemService(JobScheduler::class.java)

    private fun runPlanned(): Boolean {
        val service = Robolectric.setupService(WakeRetryService::class.java)
        val params = Shadow.newInstanceOf(JobParameters::class.java)
        assertTrue(service.onStartJob(params))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(service).isJobFinished)
        return shadowOf(service).isRescheduleNeeded
    }

    @Test
    fun aWakeThatLeftSomethingBehindIsRetriedOnceThereIsANetwork() {
        planWakeRetry(host)

        val job = assertNotNull(jobs.getPendingJob(WAKE_RETRY_JOB))
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.networkType)
    }

    @Test
    fun aLaterWakeThatSentEverythingDropsTheRetry() {
        planWakeRetry(host)
        dropWakeRetry(host)

        assertNull(jobs.getPendingJob(WAKE_RETRY_JOB))
    }

    @Test
    fun aRetryAsksForAnotherUntilNothingIsLeft() {
        host.retriesLeft = 2

        assertTrue(runPlanned())
        assertFalse(runPlanned())
    }
}
