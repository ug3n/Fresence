package app.fresence.client.crypto

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.KnownFeatures
import fresence.identity.v1.AddDevice
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import fresence.identity.v1.RevokeDevice
import fresence.identity.v1.SignedLink
import fresence.local.v1.ChainCache
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.local.v1.ChainDevice as StoredDevice

const val CONTEXT_LINK = "fresence/account-link/v1"
const val CONTEXT_ADD_DEVICE = "fresence/add-device"

internal val supportedFeatures: Set<String> get() = KnownFeatures.all

enum class ChainRule(val id: String) {
    SIGNATURE("signature"),
    MALFORMED("malformed"),
    UNKNOWN_FEATURE("unknown_feature"),
    UNKNOWN_BODY("unknown_body"),
    GENESIS_FIRST("genesis_first"),
    GENESIS_SIGNER("genesis_signer"),
    SEQ("seq"),
    PREV("prev"),
    CLOSED("closed"),
    EMPTY("empty"),
    SIGNER_INACTIVE("signer_inactive"),
    DEVICE_KNOWN("device_known"),
    REVOKE_TARGET("revoke_target"),
    CO_SIG("co_sig"),
}

class ChainViolation(val rule: ChainRule, val detail: String) : Exception("chain: ${rule.id}: $detail")

private fun violate(rule: ChainRule, detail: String): Nothing = throw ChainViolation(rule, detail)

fun signLink(link: Link, signer: SigningKey): SignedLink {
    val raw = Link.ADAPTER.encodeByteString(link)
    return SignedLink(link = raw, signer = signer.publicKey, sig = signBytes(CONTEXT_LINK, signer, raw))
}

fun coSignAdd(account: AccountId, device: SigningKey): ByteString = signBytes(CONTEXT_ADD_DEVICE, device, addDeviceMessage(account, device.publicKey))

private fun addDeviceMessage(account: AccountId, deviceKey: ByteString): ByteString = (account.bytes.toByteArray() + deviceKey.toByteArray()).toByteString()

fun verifyAddDevice(account: AccountId, deviceKey: ByteString, coSig: ByteString): Boolean =
    verifyBytes(CONTEXT_ADD_DEVICE, deviceKey, addDeviceMessage(account, deviceKey), coSig)

fun openLink(signed: SignedLink): Link {
    if (!verifyBytes(CONTEXT_LINK, signed.signer, signed.link, signed.sig)) {
        violate(ChainRule.SIGNATURE, "signature does not verify under the signer")
    }
    return try {
        Link.ADAPTER.decode(signed.link)
    } catch (e: IOException) {
        violate(ChainRule.MALFORMED, e.message ?: "link does not parse")
    } catch (e: RuntimeException) {
        violate(ChainRule.MALFORMED, e.message ?: "link does not parse")
    }
}

fun linkHash(link: ByteString): ByteString = sha256(link.toByteArray()).toByteString()

fun accountIdOf(genesis: SignedLink): AccountId = AccountId(linkHash(genesis.link))

enum class LinkKind { GENESIS, ADD_DEVICE, REVOKE_DEVICE, CLOSE }

class LinkEvent(val kind: LinkKind, val device: DeviceId = DeviceId(ByteString.EMPTY))

private class ChainDevice(val device: Device, val addedSeq: Long, val revokedSeq: Long?) {
    val active: Boolean get() = revokedSeq == null
}

class ChainState private constructor(
    val started: Boolean,
    val closed: Boolean,
    val closedBy: DeviceId?,
    val seq: Long,
    private val headHash: ByteString,
    val accountId: AccountId,
    private val devices: Map<ByteString, ChainDevice>,
    private val hashes: Map<Long, ByteString>,
    val last: LinkEvent?,
) {
    val activeCount: Int get() = devices.values.count { it.active }

    // No chain, a closed one or one without active devices: the account is gone (an erased one reads as empty).
    val gone: Boolean get() = !started || closed || activeCount == 0

    fun head(): Pair<Long, ByteString> = seq to headHash

    fun hashAt(chainSeq: Long): ByteString? = hashes[chainSeq]

    fun isActive(device: DeviceId): Boolean = devices[device.bytes]?.active == true

    fun owns(device: DeviceId): Boolean = device.bytes in devices

    fun revoked(device: DeviceId): Boolean = devices[device.bytes]?.active == false

    fun isActiveAt(device: DeviceId, chainSeq: Long): Boolean {
        val d = devices[device.bytes] ?: return false
        return d.addedSeq <= chainSeq && (d.revokedSeq == null || chainSeq < d.revokedSeq)
    }

    fun addedBy(device: DeviceId, chainSeq: Long): Boolean = devices[device.bytes]?.let { it.addedSeq <= chainSeq } == true

    fun revokedAfter(chainSeq: Long): Boolean = devices.values.any { (it.revokedSeq ?: 0) > chainSeq }

    fun activeDevices(): List<Device> = devices.values.filter { it.active }.map { it.device }.sortedWith { a, b -> a.sign_key.compareTo(b.sign_key) }

    fun linkedDevices(): List<Device> = devices.values.filter { it.active }.sortedBy { it.addedSeq }.map { it.device }

    fun replay(signed: SignedLink): ChainState = apply(signed)

    fun append(signed: SignedLink): ChainState = apply(signed)

    private fun apply(signed: SignedLink): ChainState {
        if (closed) violate(ChainRule.CLOSED, "the account is closed")
        if (started && activeCount == 0) violate(ChainRule.EMPTY, "the account has no active devices")
        val link = openLink(signed)
        for (f in link.required_features) if (f !in supportedFeatures) violate(ChainRule.UNKNOWN_FEATURE, f)
        checkPosition(link)
        val body = Body(this)
        val genesis = link.genesis
        val addDevice = link.add_device
        val revokeDevice = link.revoke_device
        when {
            genesis != null -> body.genesis(signed, genesis)
            addDevice != null -> body.addDevice(signed, link, addDevice)
            revokeDevice != null -> body.revokeDevice(signed, link, revokeDevice)
            link.close != null -> {
                body.requireActive(signed.signer)
                body.closed = true
                body.closedBy = DeviceId(signed.signer)
            }
            else -> violate(ChainRule.UNKNOWN_BODY, "no body this validator knows")
        }
        return ChainState(
            started = true,
            closed = body.closed,
            closedBy = body.closedBy,
            seq = link.seq,
            headHash = linkHash(signed.link),
            accountId = body.accountId,
            devices = body.devices,
            hashes = hashes + (link.seq to linkHash(signed.link)),
            last = eventOf(link, signed),
        )
    }

    private fun checkPosition(link: Link) {
        val isGenesis = link.genesis != null
        if (isGenesis == started) violate(ChainRule.GENESIS_FIRST, "the genesis must be the first link and only the first")
        if (!started) {
            if (link.seq != 0L) violate(ChainRule.SEQ, "the genesis has seq 0")
            if (link.prev.size != 0) violate(ChainRule.PREV, "the genesis has no prev")
            return
        }
        if (link.seq != seq + 1) violate(ChainRule.SEQ, "seq ${link.seq} after head $seq")
        if (link.prev != headHash) violate(ChainRule.PREV, "prev is not the hash of the head")
    }

    private class Body(state: ChainState) {
        var closed = state.closed
        var closedBy = state.closedBy
        var accountId = state.accountId
        val devices = state.devices.toMutableMap()

        fun requireActive(signer: ByteString) {
            if (devices[signer]?.active != true) violate(ChainRule.SIGNER_INACTIVE, "the signer is not an active device")
        }

        fun genesis(signed: SignedLink, body: Genesis) {
            val device = deviceOf(body.device)
            if (signed.signer != device.sign_key) violate(ChainRule.GENESIS_SIGNER, "the genesis is signed by another key than its device")
            accountId = accountIdOf(signed)
            devices[device.sign_key] = ChainDevice(device, 0, null)
        }

        fun addDevice(signed: SignedLink, link: Link, body: AddDevice) {
            requireActive(signed.signer)
            val device = deviceOf(body.device)
            if (devices.containsKey(device.sign_key)) violate(ChainRule.DEVICE_KNOWN, "the device is or was in the chain")
            if (!verifyAddDevice(accountId, device.sign_key, body.co_sig)) {
                violate(ChainRule.CO_SIG, "the added key did not sign account_id || device_key")
            }
            devices[device.sign_key] = ChainDevice(device, link.seq, null)
        }

        fun revokeDevice(signed: SignedLink, link: Link, body: RevokeDevice) {
            requireActive(signed.signer)
            val target = devices[body.device_id]
            if (target == null || !target.active) violate(ChainRule.REVOKE_TARGET, "the device is not active")
            devices[body.device_id] = ChainDevice(target.device, target.addedSeq, link.seq)
        }
    }

    fun toCache(): ChainCache = ChainCache(
        account_id = accountId.bytes,
        seq = seq,
        head = headHash,
        closed = closed,
        devices = devices.values.map { StoredDevice(it.device, it.addedSeq, it.revokedSeq) },
        link_hashes = (0..seq).mapNotNull { hashes[it] },
        closed_by = closedBy?.bytes ?: ByteString.EMPTY,
    )

    companion object {
        fun empty(): ChainState = ChainState(false, false, null, 0, ByteString.EMPTY, AccountId(ByteString.EMPTY), emptyMap(), emptyMap(), null)

        fun fromCache(cache: ChainCache): ChainState = ChainState(
            started = true,
            closed = cache.closed,
            closedBy = cache.closed_by.takeIf { it.size > 0 }?.let(::DeviceId),
            seq = cache.seq,
            headHash = cache.head,
            accountId = AccountId(cache.account_id),
            devices = cache.devices.associate { d ->
                val device = checkNotNull(d.device) { "cached chain device without keys" }
                device.sign_key to ChainDevice(device, d.added_seq, d.revoked_seq)
            },
            hashes = cache.link_hashes.withIndex().associate { (i, h) -> i.toLong() to h } + (cache.seq to cache.head),
            last = null,
        )

        fun validate(links: List<SignedLink>): ChainState = links.fold(empty()) { state, link -> state.replay(link) }
    }
}

private fun deviceOf(device: Device?): Device {
    if (device == null || device.sign_key.size != KEY_SIZE) {
        violate(ChainRule.MALFORMED, "a device key is 32 bytes")
    }
    return device
}

private fun eventOf(link: Link, signed: SignedLink): LinkEvent {
    val addDevice = link.add_device
    val revokeDevice = link.revoke_device
    return when {
        link.genesis != null -> LinkEvent(LinkKind.GENESIS, DeviceId(signed.signer))
        addDevice != null -> LinkEvent(LinkKind.ADD_DEVICE, DeviceId(addDevice.device?.sign_key ?: ByteString.EMPTY))
        revokeDevice != null -> LinkEvent(LinkKind.REVOKE_DEVICE, DeviceId(revokeDevice.device_id))
        else -> LinkEvent(LinkKind.CLOSE)
    }
}

internal fun instantOf(wire: com.squareup.wire.Instant): Instant = Instant.fromEpochSeconds(wire.epochSecond, wire.nano)

internal fun wireOf(t: Instant): com.squareup.wire.Instant = com.squareup.wire.Instant.ofEpochSecond(t.epochSeconds, t.nanosecondsOfSecond.toLong())

internal fun durationOf(wire: com.squareup.wire.Duration): Duration = wire.seconds.seconds + wire.nano.nanoseconds

internal fun wireDuration(d: Duration): com.squareup.wire.Duration {
    val whole = d.inWholeSeconds
    return com.squareup.wire.Duration.ofSeconds(whole, (d - whole.seconds).inWholeNanoseconds)
}
