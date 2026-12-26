package app.fresence.platform.location

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.annotation.SuppressLint
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import app.fresence.platform.photo.ResultLauncher
import app.fresence.platform.settings.granted
import app.fresence.platform.settings.openAppDetailsIfBlocked
import app.fresence.platform.settings.rationaleShown
import app.fresence.ui.platform.CityFix
import app.fresence.ui.platform.CityLocator
import app.fresence.uikit.attempt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

private val FixTimeout = 10.seconds
private val Providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)

class AndroidCityLocator(private val activity: ComponentActivity, private val blocking: CoroutineDispatcher) : CityLocator {
    private val permission = ResultLauncher(activity, RequestPermission())

    override suspend fun locate(): CityFix {
        if (!granted(activity, ACCESS_COARSE_LOCATION)) {
            val rationaleBefore = activity.rationaleShown(ACCESS_COARSE_LOCATION)
            if (!permission.launch(ACCESS_COARSE_LOCATION)) {
                activity.openAppDetailsIfBlocked(activity, ACCESS_COARSE_LOCATION, rationaleBefore)
                return CityFix.Denied
            }
        }
        val location = current() ?: return CityFix.Unavailable
        val city = cityAt(location) ?: return CityFix.Unavailable
        return CityFix.Found(city, location.latitude, location.longitude)
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(): Location? {
        val manager = activity.getSystemService(LocationManager::class.java) ?: return null
        val provider = Providers.firstOrNull { manager.hasProvider(it) && manager.isProviderEnabled(it) } ?: return null
        val fresh = withTimeoutOrNull(FixTimeout) {
            suspendCancellableCoroutine { continuation ->
                val cancel = CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                manager.getCurrentLocation(provider, cancel, activity.mainExecutor) { continuation.resume(it) }
            }
        }
        return fresh ?: manager.getLastKnownLocation(provider)
    }

    @Suppress("DEPRECATION")
    private suspend fun cityAt(location: Location): String? = withContext(blocking) {
        if (!Geocoder.isPresent()) return@withContext null
        val found = attempt { Geocoder(activity).getFromLocation(location.latitude, location.longitude, 1) }.getOrNull()?.firstOrNull()
        found?.run { locality ?: subAdminArea ?: adminArea }
    }
}
