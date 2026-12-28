package app.fresence.ui.editor.battery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.accessoryIcon
import app.fresence.card.tile.deviceKindName
import app.fresence.model.ACCESSORY_MOUSE
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.editor.SettingTile
import app.fresence.ui.groupPosition
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AccessoryOffer
import app.fresence.ui.platform.AccessorySearch
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_battery_add
import app.fresence.ui.resources.editor_battery_add_mouse
import app.fresence.ui.resources.editor_battery_denied
import app.fresence.ui.resources.editor_battery_no_mouse
import app.fresence.ui.resources.editor_battery_none_paired
import app.fresence.uikit.Disclosed
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val FIND = "editor.battery.find"
private const val ADD = "editor.battery.add"

class AccessoryAdder(val accessories: Accessories, val device: ByteString, val hasRoom: Boolean)

private class AdderTexts(val add: StringResource, val noneFound: StringResource)

private val HeadphonesTexts = AdderTexts(Res.string.editor_battery_add, Res.string.editor_battery_none_paired)
private val MouseTexts = AdderTexts(Res.string.editor_battery_add_mouse, Res.string.editor_battery_no_mouse)

private val Accessories.texts get() = if (kind == ACCESSORY_MOUSE) MouseTexts else HeadphonesTexts

private class AccessoryOffers {
    var search by mutableStateOf<AccessorySearch?>(null)
        private set

    fun show(found: AccessorySearch) {
        search = found
    }

    operator fun contains(offer: AccessoryOffer) = offer in (search as? AccessorySearch.Found)?.offers.orEmpty()

    fun take(offer: AccessoryOffer) {
        val left = (search as? AccessorySearch.Found)?.offers.orEmpty() - offer
        search = if (left.isEmpty()) null else AccessorySearch.Found(left)
    }
}

@Composable
internal fun AddAccessory(adder: AccessoryAdder, onAdd: (ElementRef) -> Unit) {
    val runner = LocalRunner.current
    val turnOn by rememberUpdatedState(onAdd)
    val offers = remember { AccessoryOffers() }
    Column {
        SettingTile(
            stringResource(adder.accessories.texts.add),
            { if (!runner.busy(FIND)) runner.run(FIND, adder.accessories::find) { offers.show(it) } },
            Modifier.fillMaxWidth(),
            enabled = adder.hasRoom,
        ) { Symbol("add", size = 18.dp) }
        Disclosed(offers.search.takeIf { adder.hasRoom }, gap = 4.dp) { search ->
            when (search) {
                AccessorySearch.Denied -> Missing(stringResource(Res.string.editor_battery_denied))
                is AccessorySearch.Found -> if (search.offers.isEmpty()) {
                    Missing(stringResource(adder.accessories.texts.noneFound))
                } else {
                    Offers(search.offers, accessoryIcon(adder.accessories.kind)) { offer ->
                        if (!runner.busy(ADD) && offer in offers) {
                            runner.run(ADD, offer.add) { id ->
                                offers.take(offer)
                                turnOn(ElementRef(element = id.value, device = adder.device))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Offers(offers: List<AccessoryOffer>, icon: String, onPick: (AccessoryOffer) -> Unit) {
    SettingsGroup {
        offers.forEachIndexed { index, offer ->
            SettingsItem(
                groupPosition(index, offers.size),
                icon,
                IconTone.NEUTRAL,
                offer.name.ifBlank { deviceKindName(DeviceKind.DEVICE_KIND_UNSPECIFIED) },
                summary = null,
                onClick = { onPick(offer) },
                trailing = { Symbol("add") },
            )
        }
    }
}

@Composable
private fun Missing(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
