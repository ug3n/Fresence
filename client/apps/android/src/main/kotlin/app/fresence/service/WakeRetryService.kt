package app.fresence.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

internal const val WAKE_RETRY_JOB = 1
private val RETRY_AFTER = 30.seconds

fun planWakeRetry(context: Context) {
    context.getSystemService(JobScheduler::class.java).schedule(
        JobInfo.Builder(WAKE_RETRY_JOB, ComponentName(context, WakeRetryService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(RETRY_AFTER.inWholeMilliseconds)
            .build(),
    )
}

fun dropWakeRetry(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(WAKE_RETRY_JOB)

class WakeRetryService : JobService() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            val done = (application as PushHost).retryWake()
            jobFinished(params, !done)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext.cancelChildren()
        return true
    }
}
