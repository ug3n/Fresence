package app.fresence.client.store

import app.fresence.client.runtime.Logger
import app.fresence.model.overlaidApps
import app.fresence.protocol.APP_CATALOG
import app.fresence.protocol.ApiDoctorLocalApps
import app.fresence.protocol.ApiDoctorLocalAppsState
import app.fresence.protocol.KnownApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException

const val LOCAL_APPS_FILE = "apps.json"

// How the last read went. The reason is public: it never takes text from an exception, which holds the path or the file.
private val status = MutableStateFlow(ApiDoctorLocalApps(state = ApiDoctorLocalAppsState.ABSENT))
val localAppsStatus: ApiDoctorLocalApps get() = status.value

fun readLocalApps(file: File, log: Logger): List<KnownApp> {
    if (!file.exists()) {
        status.value = ApiDoctorLocalApps(state = ApiDoctorLocalAppsState.ABSENT)
        return APP_CATALOG
    }
    return try {
        overlaidApps(APP_CATALOG, file.readText()).also {
            status.value = ApiDoctorLocalApps(state = ApiDoctorLocalAppsState.READ)
            log.info("collect_local_apps_read")
        }
    } catch (e: IOException) {
        ignored(log, e, "the file cannot be read")
    } catch (e: SerializationException) {
        ignored(log, e, "not valid JSON, or a field has a wrong type")
    } catch (e: IllegalArgumentException) {
        ignored(log, e, "not a list of entries, or an entry breaks a rule; the app log says which")
    }
}

private fun ignored(log: Logger, cause: Exception, reason: String): List<KnownApp> {
    status.value = ApiDoctorLocalApps(state = ApiDoctorLocalAppsState.IGNORED, reason = reason)
    log.warn("collect_local_apps_ignored", cause = cause)
    return APP_CATALOG
}
