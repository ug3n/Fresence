package app.fresence.client.identity

import app.fresence.client.crypto.KEY_SIZE
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.coSignAdd
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.verifyAddDevice
import app.fresence.client.rpc.Session
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.mls.MlsException
import app.fresence.mls.ProvisionDirection
import app.fresence.mls.ProvisionKey
import app.fresence.mls.ProvisionSealed
import app.fresence.mls.provisionInfo
import app.fresence.mls.provisionSeal
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ProvisionMessage
import fresence.identity.v1.ReceiveProvisionRequest
import fresence.identity.v1.SendProvisionRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CHANNEL_ID_SIZE = 16
private const val PSK_SIZE = 32
private const val ENC_SIZE = 32
private const val CODE_VERSION = 2
internal val PROVISION_WINDOW = 10.minutes
private val SERVER_TIME_WAIT = 3.seconds
private val UNKNOWN_EXPIRY = Instant.fromEpochMilliseconds(0)

// The relay has no delete, so a cancelled code says so in its own channel.
private val WITHDRAWN = "withdrawn".encodeUtf8()

enum class Side(val id: Int) { LIVE(1), NEW(2) }

// What a QR code carries. subject is the account id when the live device shows it and the device key when the new one does.
// expires is server time.
class ProvisionCode(
    val server: String,
    val shownBy: Side,
    val channelId: ByteString,
    val hpkePk: ByteString,
    val psk: ByteString,
    val subject: ByteString,
    val expires: Instant,
) {
    fun toText(): String = Buffer().writeByte(CODE_VERSION).writeByte(shownBy.id).also {
        it.frame(server.encodeToByteArray().toByteString()).frame(channelId).frame(hpkePk).frame(psk).frame(subject)
        it.writeLong(expires.toEpochMilliseconds())
    }.readByteString().base64Url().trimEnd('=')
}

fun parseProvisionCode(text: String): ProvisionCode {
    val bytes = text.trim().substringAfterLast('#').let { it.decodeBase64() } ?: throw ClientError.InvalidCode(CODE_MALFORMED)
    val buffer = Buffer().write(bytes)
    try {
        if (buffer.readByte().toInt() != CODE_VERSION) throw ClientError.InvalidCode(CODE_MALFORMED)
        val sideId = buffer.readByte().toInt()
        val side = Side.entries.firstOrNull { it.id == sideId } ?: throw ClientError.InvalidCode(CODE_MALFORMED)
        val server = buffer.unframe().utf8()
        val channel = buffer.unframe()
        val pk = buffer.unframe()
        val psk = buffer.unframe()
        val subject = buffer.unframe()
        val expires = Instant.fromEpochMilliseconds(buffer.readLong())
        if (channel.size != CHANNEL_ID_SIZE || pk.size != KEY_SIZE || psk.size != PSK_SIZE || subject.size != KEY_SIZE || !buffer.exhausted()) {
            throw ClientError.InvalidCode(CODE_MALFORMED)
        }
        return ProvisionCode(server, side, channel, pk, psk, subject, expires)
    } catch (e: java.io.EOFException) {
        throw ClientError.InvalidCode(CODE_MALFORMED)
    }
}

private const val CODE_MALFORMED = "provision_code_malformed"

private fun Buffer.frame(bytes: ByteString): Buffer = writeShort(bytes.size).write(bytes)

private fun Buffer.unframe(): ByteString = readByteString(readShort().toLong() and 0xffff)

private inline fun <T : Any> unframed(bytes: ByteString, read: (Buffer) -> T?): T? = try {
    read(Buffer().write(bytes))
} catch (_: java.io.EOFException) {
    null
}

internal class Join(val deviceKey: ByteString, val coSig: ByteString) {
    fun toBytes(): ByteString = Buffer().frame(deviceKey).frame(coSig).readByteString()

    companion object {
        fun parse(bytes: ByteString): Join? = unframed(bytes) { Join(it.unframe(), it.unframe()) }
    }
}

private class Ready(val deviceKey: ByteString) {
    fun toBytes(): ByteString = Buffer().frame(deviceKey).readByteString()

    companion object {
        fun parse(bytes: ByteString): Ready? = unframed(bytes) { b -> Ready(b.unframe()).takeIf { b.exhausted() } }
    }
}

internal fun linkCheck(code: ProvisionCode, deviceKey: ByteString): String =
    Buffer().write(code.toText().encodeUtf8()).write(deviceKey).readByteString().sha256().base64Url().trimEnd('=')

internal suspend fun <T> throughOffline(pause: Duration, action: suspend () -> T): T {
    var done: Result<T>? = null
    withTimeoutOrNull(PROVISION_WINDOW) {
        while (done == null) {
            try {
                done = Result.success(action())
            } catch (e: ClientError) {
                if (e != ClientError.Offline && e != ClientError.NotSent) throw e
                delay(pause)
            }
        }
    }
    return (done ?: throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)).getOrThrow()
}

fun interface Staying {
    suspend fun run(action: suspend () -> Unit)
}

internal class Offer(val account: ByteString, val liveKey: ByteString) {
    fun toBytes(): ByteString = Buffer().frame(account).frame(liveKey).readByteString()

    companion object {
        fun parse(bytes: ByteString): Offer? = unframed(bytes) { Offer(it.unframe(), it.unframe()) }
    }
}

class Shown(val code: ProvisionCode, internal val key: ProvisionKey)

// Signal-style linked-device provisioning over the relay of AccountService: the QR is the out-of-band channel, each message
// is one RFC 9180 mode_psk seal made by the MLS crate. A message that does not open is skipped; a failed or expired
// exchange starts over with a new QR.
class Provisioning(
    private val accounts: AccountServiceClient,
    private val session: Session,
    private val random: RandomSource,
    private val serverClock: ServerClock,
    private val origin: String,
    private val poll: Duration,
    private val appendAddDevice: suspend (deviceKey: ByteString, coSig: ByteString) -> Unit,
    private val confirmed: suspend (action: suspend () -> Unit) -> Unit,
) {
    suspend fun showNew(deviceKey: ByteString): Shown = show(Side.NEW, deviceKey)

    suspend fun showLive(account: AccountId): Shown {
        catchNonCancel({}) { withTimeoutOrNull(SERVER_TIME_WAIT) { readWithServerTime(newChannel()) } }
        return show(Side.LIVE, account.bytes)
    }

    private fun newChannel(): ByteString = random.bytes(CHANNEL_ID_SIZE).toByteString()

    // The live device scans the new device's QR, offers its own key, waits for the Join, appends the link and stays on the
    // channel until the new device reports Ready (active, KeyPackages published); then onReady adds the leaves.
    suspend fun scanNew(code: ProvisionCode, account: AccountId, onReady: suspend () -> Unit, staying: Staying) {
        require(code.shownBy == Side.NEW)
        val mine = ProvisionKey.generate()
        val offer = Offer(account.bytes, mine.publicKey().toByteString())
        send(code, ProvisionDirection.TO_NEW_DEVICE, offer.toBytes())
        val join = receiveFor(code, mine, ProvisionDirection.TO_LIVE_DEVICE) { Join.parse(it)?.takeIf { j -> j.deviceKey == code.subject } }
        admit(code, mine, join, onReady, staying)
    }

    internal suspend fun awaitJoin(shown: Shown): Join {
        val account = AccountId(shown.code.subject)
        return receiveFor(shown.code, shown.key, ProvisionDirection.TO_LIVE_DEVICE) {
            Join.parse(it)?.takeIf { j -> j.deviceKey.size == KEY_SIZE && verifiesCoSig(account, j.deviceKey, j.coSig) }
        }
    }

    suspend fun watch(code: ProvisionCode): Nothing = receive<Nothing>(code.channelId) { null }

    internal suspend fun admit(code: ProvisionCode, key: ProvisionKey, join: Join, onReady: suspend () -> Unit, staying: Staying) = confirmed {
        staying.run {
            if (code.shownBy == Side.LIVE) appendForScanner(code, join) else appendAddDevice(join.deviceKey, join.coSig)
            receive(code.channelId, throughOffline = true) { message ->
                open(key, code, ProvisionDirection.TO_LIVE_DEVICE, message)?.let(Ready::parse)?.takeIf { it.deviceKey == join.deviceKey }
            }
            onReady()
        }
    }

    // The device that scanned waits for this link, so giving up on it withdraws the code.
    private suspend fun appendForScanner(code: ProvisionCode, join: Join) {
        try {
            throughOffline(poll) {
                refuseWithdrawn(code)
                appendAddDevice(join.deviceKey, join.coSig)
            }
        } catch (e: ClientError) {
            catchNonCancel({}) { withdraw(code) }
            throw e
        }
    }

    suspend fun refuseWithdrawn(code: ProvisionCode) {
        if (read(code.channelId, after = null).messages.any { it.message == WITHDRAWN }) throw ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN)
    }

    private fun expired(code: ProvisionCode) = code.expires != UNKNOWN_EXPIRY && code.expires <= serverClock.now()

    // An older server answers without its time.
    private suspend fun readWithServerTime(channel: ByteString): List<ProvisionMessage> {
        val answer = read(channel, after = null)
        answer.server_time?.let { serverClock.learn(instantOf(it)) }
        return answer.messages
    }

    // The device that showed the code withdraws it at the expiry too.
    suspend fun refuseSpent(code: ProvisionCode) {
        val messages = readWithServerTime(code.channelId)
        if (serverClock.sampled.value && expired(code)) throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
        if (messages.any { it.message == WITHDRAWN }) {
            throw ClientError.InvalidCode(if (expired(code)) REASON_PROVISION_EXPIRED else REASON_PROVISION_WITHDRAWN)
        }
        if (messages.isNotEmpty()) throw ClientError.InvalidCode(REASON_PROVISION_USED)
    }

    internal suspend fun sendJoin(code: ProvisionCode, device: SigningKey, posting: () -> Unit) {
        refuseSpent(code)
        posting()
        val join = Join(device.publicKey, coSignAdd(AccountId(code.subject), device))
        if (sealToLive(code, code.hpkePk, join.toBytes()) != 1) throw ClientError.InvalidCode(REASON_PROVISION_USED)
    }

    internal suspend fun reportReady(code: ProvisionCode, device: SigningKey) {
        sealToLive(code, code.hpkePk, Ready(device.publicKey).toBytes())
    }

    // The new device shows its QR and waits for the live device's Offer.
    internal suspend fun awaitOffer(shown: Shown): Offer =
        receive(shown.code.channelId) { message -> open(shown.key, shown.code, ProvisionDirection.TO_NEW_DEVICE, message)?.let(Offer::parse) }

    suspend fun withdraw(code: ProvisionCode) = post(code.channelId, WITHDRAWN)

    // It answers the Offer with its Join; once activate returns (the device is active on the chain and its KeyPackages are
    // published) it tells the live device with Ready.
    internal suspend fun join(shown: Shown, offer: Offer, device: SigningKey, activate: suspend (AccountId) -> Unit): AccountId {
        val account = AccountId(offer.account)
        sealToLive(shown.code, offer.liveKey, Join(device.publicKey, coSignAdd(account, device)).toBytes())
        activate(account)
        sealToLive(shown.code, offer.liveKey, Ready(device.publicKey).toBytes())
        return account
    }

    private suspend fun sealToLive(code: ProvisionCode, liveKey: ByteString, plaintext: ByteString): Int {
        val info = provisionInfo(code.channelId.toByteArray(), ProvisionDirection.TO_LIVE_DEVICE)
        val sealed = provisionSeal(liveKey.toByteArray(), info, code.psk.toByteArray(), plaintext.toByteArray())
        return post(code.channelId, (sealed.enc + sealed.ct).toByteString())
    }

    private suspend fun show(side: Side, subject: ByteString): Shown {
        val key = ProvisionKey.generate()
        val code =
            ProvisionCode(
                origin,
                side,
                newChannel(),
                key.publicKey().toByteString(),
                random.bytes(PSK_SIZE).toByteString(),
                subject,
                expires = if (serverClock.sampled.value) serverClock.now() + PROVISION_WINDOW else UNKNOWN_EXPIRY,
            )
        return Shown(code, key)
    }

    private suspend fun send(code: ProvisionCode, direction: ProvisionDirection, plaintext: ByteString) {
        val info = provisionInfo(code.channelId.toByteArray(), direction)
        val sealed = provisionSeal(code.hpkePk.toByteArray(), info, code.psk.toByteArray(), plaintext.toByteArray())
        post(code.channelId, (sealed.enc + sealed.ct).toByteString())
    }

    private suspend fun post(channel: ByteString, message: ByteString): Int =
        session.callPublic { accounts.SendProvision().execute(SendProvisionRequest(channel_id = channel, message = message)) }.seq

    private suspend fun read(channel: ByteString, after: Int?) =
        session.callPublic { accounts.ReceiveProvision().execute(ReceiveProvisionRequest(channel_id = channel, after_seq = after)) }

    private fun open(key: ProvisionKey, code: ProvisionCode, direction: ProvisionDirection, message: ByteString): ByteString? {
        if (message.size <= ENC_SIZE) return null
        val info = provisionInfo(code.channelId.toByteArray(), direction)
        val sealed = ProvisionSealed(message.substring(0, ENC_SIZE).toByteArray(), message.substring(ENC_SIZE).toByteArray())
        return try {
            key.open(sealed, info, code.psk.toByteArray()).toByteString()
        } catch (e: MlsException) {
            null
        }
    }

    private suspend fun <T : Any> receiveFor(code: ProvisionCode, key: ProvisionKey, direction: ProvisionDirection, parse: (ByteString) -> T?): T =
        receive(code.channelId) { message -> open(key, code, direction, message)?.let(parse) }

    private suspend fun <T : Any> receive(channel: ByteString, throughOffline: Boolean = false, parse: (ByteString) -> T?): T {
        var after: Int? = null
        var found: T? = null
        withTimeoutOrNull(PROVISION_WINDOW) {
            while (found == null) {
                val messages = try {
                    read(channel, after).messages
                } catch (e: ClientError) {
                    if (!throughOffline || e != ClientError.Offline) throw e
                    emptyList()
                }
                for (entry in messages) {
                    after = maxOf(after ?: 0, entry.seq)
                    if (entry.message == WITHDRAWN) throw ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN)
                    found = found ?: parse(entry.message)
                }
                if (found == null) delay(poll)
            }
        }
        return found ?: throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
    }
}

internal fun verifiesCoSig(account: AccountId, deviceKey: ByteString, coSig: ByteString): Boolean = verifyAddDevice(account, deviceKey, coSig)
