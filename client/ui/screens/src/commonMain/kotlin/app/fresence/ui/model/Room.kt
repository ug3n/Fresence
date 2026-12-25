package app.fresence.ui.model

import app.fresence.model.AccountId
import kotlin.time.Instant

sealed interface Presence {
    data object Online : Presence
    data class Incognito(val note: String?, val until: Instant?) : Presence
    data class Offline(val seenAt: Instant?) : Presence
    data object Unknown : Presence
}

private const val CROCKFORD_BASE32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val TAG_LENGTH = 6
private const val TAG_BITS = TAG_LENGTH * 5

fun accountTag(account: AccountId): String? = tagOf(account.bytes.toByteArray())

private fun tagOf(bytes: ByteArray): String? {
    if (bytes.size < 4) return null
    val head = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (bytes[i].toLong() and 0xFF) } ushr (32 - TAG_BITS)
    return (TAG_LENGTH - 1 downTo 0).joinToString("") { i -> CROCKFORD_BASE32[((head ushr (5 * i)) and 31).toInt()].toString() }
}
