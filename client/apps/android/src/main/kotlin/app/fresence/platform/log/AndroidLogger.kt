package app.fresence.platform.log

import android.util.Log
import app.fresence.BuildConfig
import app.fresence.client.runtime.Logger
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogLevel
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.logBody

internal const val TAG = "fresence"

class AndroidLogger(private val reports: LogReports, private val file: LogFile, private val debugLines: Boolean = BuildConfig.BUILD_TYPE != "release") :
    Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        if (debugLines) Log.d(TAG, logBody(event, fields, cause, dev = true, level = LogLevel.DEBUG))
    }

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.i(TAG, logBody(event, fields, cause, dev = debugLines, level = LogLevel.INFO))
        file.append(LogLevel.INFO, event, fields, cause)
    }

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.w(TAG, logBody(event, fields, cause, dev = debugLines))
        file.append(LogLevel.WARN, event, fields, cause)
    }

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.e(TAG, logBody(event, fields, cause, dev = debugLines))
        file.append(LogLevel.ERROR, event, fields, cause)
        reports.report(event, fields, cause)
    }
}
