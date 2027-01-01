package app.fresence.client.identity

import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.mls.WelcomeView
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

private const val EARLIER_DEVICE = "earlier_device"
private const val MADE_TILE = "made_tile"

internal fun earlierDevices(group: ByteString, welcome: WelcomeView?, me: IdentityState.Ready): List<RowWrite> {
    if (group != accountGroupId(me.account).toByteString()) return emptyList()
    return welcome?.members.orEmpty().map { it.key.toByteString() }.filter { it != me.device.bytes }
        .map { RowWrite(EARLIER_DEVICE, it, ByteString.EMPTY) }
}

// What the account wrote before this device's Add comes as repeats in any order, and a tile drawn from a part of it would
// stand over the right one. A device that joined before the rows of earlier devices existed has none and never waits.
internal class AddedDevice(private val store: MlsStore, private val objects: AccountObjects, private val identity: StateFlow<IdentityState>) {
    fun waits(): Boolean {
        val me = identity.value as? IdentityState.Ready ?: return false
        val earlier = store.rows(EARLIER_DEVICE).keys
        if (earlier.isEmpty()) return false
        val linked = me.chains[me.account]?.linkedDevices()?.map { it.sign_key }
        if (linked != null && linked.none { it in earlier }) return false
        return objects.logged(accountGroupId(me.account).toByteString()).none { it.content.repeats_done?.device == me.device.bytes }
    }

    fun draws(): (tile: String) -> Boolean {
        if (!waits()) return { true }
        val made = store.rows(MADE_TILE).keys
        return { it.encodeUtf8() in made }
    }

    fun made(tiles: Set<String>) {
        if (tiles.isNotEmpty() && waits()) store.writeRows(tiles.map { RowWrite(MADE_TILE, it.encodeUtf8(), ByteString.EMPTY) })
    }
}
