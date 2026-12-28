package app.fresence.platform.collect

import android.Manifest.permission.BLUETOOTH_CONNECT
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import app.fresence.client.collect.AccessoryTracker
import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.model.ElementId
import app.fresence.platform.photo.ResultLauncher
import app.fresence.platform.settings.granted
import app.fresence.platform.settings.openAppDetailsIfBlocked
import app.fresence.platform.settings.rationaleShown
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AccessoryOffer
import app.fresence.ui.platform.AccessorySearch
import fresence.content.v1.Element
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class AndroidAccessories(private val activity: ComponentActivity, private val tracker: AccessoryTracker, private val blocking: CoroutineDispatcher) :
    Accessories {
    private val permission = ResultLauncher(activity, RequestPermission())

    override val kind = ACCESSORY_HEADPHONES

    override val known: Flow<Map<ElementId, Element>> = tracker.known.map { it.mapKeys { (id) -> ElementId(id) } }

    override suspend fun find(): AccessorySearch {
        if (!granted(activity, BLUETOOTH_CONNECT)) {
            val rationaleBefore = activity.rationaleShown(BLUETOOTH_CONNECT)
            if (!permission.launch(BLUETOOTH_CONNECT)) {
                activity.openAppDetailsIfBlocked(activity, BLUETOOTH_CONNECT, rationaleBefore)
                return AccessorySearch.Denied
            }
        }
        val offers = withContext(blocking) { tracker.offers() }
        return AccessorySearch.Found(offers.map { audio -> AccessoryOffer(audio.name) { withContext(blocking) { ElementId(tracker.add(audio)) } } })
    }
}
