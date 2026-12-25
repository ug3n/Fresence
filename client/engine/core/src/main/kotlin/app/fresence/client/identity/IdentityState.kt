package app.fresence.client.identity

import app.fresence.client.crypto.ChainState
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.GoneReason
import app.fresence.model.Me
import app.fresence.model.SyncBroken
import app.fresence.model.incognitoInEffect
import fresence.content.v1.DeviceKind
import fresence.local.v1.RemovalReason
import kotlin.time.Instant

sealed interface IdentityState {
    data object NoAccount : IdentityState

    // chains: every verified chain this device holds, replayed without expiry. content is the
    // account data of the last write per object, filled in by the facade that owns AccountData.
    data class Ready(
        val account: AccountId,
        val device: DeviceId,
        val chains: Map<AccountId, ChainState>,
        val content: AccountContent = AccountContent(),
        val sync: AccountSync = AccountSync.Working,
    ) : IdentityState {
        val shown: AccountContent get() = content
    }

    data class Gone(val why: GoneReason) : IdentityState
}

// The account group on this device. Broken: the device no longer reads or writes it and shows account sync as broken.
// pairNewAccount: no own device can repair it (every honest device refuses the commit, or this is the only device), so the
// user is offered pairing the devices into a new account; the group is never replaced by a new one.
sealed interface AccountSync {
    data object Working : AccountSync

    data class Broken(val reason: String, val pairNewAccount: Boolean) : AccountSync
}

internal val GoneReason.removal: RemovalReason
    get() = when (this) {
        GoneReason.DeviceRevoked -> RemovalReason.REMOVAL_REASON_DEVICE_REVOKED
        GoneReason.AccountClosed, GoneReason.AccountErased -> RemovalReason.REMOVAL_REASON_ACCOUNT_CLOSED
        GoneReason.AccountDeletedHere -> RemovalReason.REMOVAL_REASON_DELETED_HERE
    }

internal val RemovalReason.goneReason: GoneReason?
    get() = when (this) {
        RemovalReason.REMOVAL_REASON_UNSPECIFIED -> null
        RemovalReason.REMOVAL_REASON_DEVICE_REVOKED -> GoneReason.DeviceRevoked
        RemovalReason.REMOVAL_REASON_ACCOUNT_CLOSED -> GoneReason.AccountClosed
        RemovalReason.REMOVAL_REASON_DELETED_HERE -> GoneReason.AccountDeletedHere
    }

internal fun IdentityState.requireReady(): IdentityState.Ready = when (this) {
    is IdentityState.Ready -> this
    IdentityState.NoAccount -> throw ClientError.Failed("no_account")
    is IdentityState.Gone -> throw ClientError.Gone(why)
}

internal fun Map<AccountId, ChainState>.lists(account: AccountId, device: DeviceId): Boolean = this[account]?.isActive(device) == true

internal fun IdentityState.Ready.toMe(content: AccountContent, now: Instant): Me {
    val described = content.devices.associateBy { DeviceId(it.device_id) }
    val devices = chains[account]?.activeDevices().orEmpty().map { d ->
        val id = DeviceId(d.sign_key)
        DeviceView(id, DeviceName(described[id]?.name.orEmpty()), described[id]?.kind ?: DeviceKind.DEVICE_KIND_UNSPECIFIED)
    }
    val broken = (sync as? AccountSync.Broken)?.let { SyncBroken(it.reason, it.pairNewAccount) }
    return Me(account, device, devices, content, 0, incognitoInEffect(content, now), broken)
}
