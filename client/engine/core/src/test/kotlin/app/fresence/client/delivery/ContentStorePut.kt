package app.fresence.client.delivery

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.Content
import okio.ByteString
import kotlin.time.Instant

// False when a write with a later or the same log position is held.
internal fun ContentStore.put(group: ByteString, author: AccountId, device: DeviceId, key: String, seq: Long, receivedAt: Instant, content: Content): Boolean {
    val write = stage(group, author, device, key, seq, receivedAt, content) ?: return false
    store.writeRows(listOf(write))
    notifyChanged(group)
    return true
}
