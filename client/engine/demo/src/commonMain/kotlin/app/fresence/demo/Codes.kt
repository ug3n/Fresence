package app.fresence.demo

import app.fresence.model.ClientError
import app.fresence.model.toText
import app.fresence.ui.onboarding.sample.sampleBytes
import fresence.content.v1.Pack
import fresence.identity.v1.DeviceCode
import fresence.rooms.v1.InviteLink
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.IOException

internal fun ByteString.toCode(): String = base64Url().trimEnd('=')

private fun <T> decoded(text: String, reason: String, complete: (T) -> Boolean, decode: (ByteString) -> T): T {
    val bytes = text.trim().substringAfterLast('#').decodeBase64() ?: throw ClientError.InvalidCode(reason)
    val value = try {
        decode(bytes)
    } catch (e: IOException) {
        throw ClientError.InvalidCode(reason)
    }
    if (!complete(value)) throw ClientError.InvalidCode(reason)
    return value
}

fun demoInviteLink(link: InviteLink): String = link.toText()

fun demoInviteLink(server: String, room: ByteString, seq: Long, roomName: String, inviterName: String): String = demoInviteLink(
    InviteLink(
        server = server,
        group_id = room,
        invite_id = Buffer().writeLong(0).writeLong(seq).readByteString(),
        secret = sampleBytes((seq + 700).toInt()),
        inviter_account_id = sampleBytes((seq + 900).toInt()),
        room_name = roomName,
        inviter_name = inviterName,
    ),
)

internal fun InviteLink.seq(): Long = Buffer().write(invite_id).also { it.readLong() }.readLong()

internal fun DeviceCode.toText(): String = DeviceCode.ADAPTER.encodeByteString(this).toCode()

internal fun parseDeviceCode(text: String): DeviceCode =
    decoded(text, "device_code_malformed", { it.server.isNotEmpty() && it.device != null }, DeviceCode.ADAPTER::decode)

fun demoPackCode(pack: Pack): String = Pack.ADAPTER.encodeByteString(pack).toCode()

internal fun parsePackCode(text: String): Pack = decoded(text, "pack_code_malformed", { it.id.isNotEmpty() }, Pack.ADAPTER::decode)
