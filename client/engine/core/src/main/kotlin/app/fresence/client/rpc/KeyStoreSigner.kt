package app.fresence.client.rpc

import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.signingKey
import app.fresence.client.store.KeyStore
import app.fresence.model.ClientError
import okio.ByteString
import okio.ByteString.Companion.toByteString

// Signs with the device seed in keys.pb; without a seed there is no device to sign in as.
class KeyStoreSigner(private val keys: KeyStore) : DeviceSigner {
    override val deviceId: ByteString get() = key().publicKey

    override fun sign(message: ByteString): ByteString = key().sign(message.toByteArray()).toByteString()

    private fun key(): SigningKey {
        val seed = keys.state.value.device_seed
        if (seed.size == 0) throw ClientError.Failed("no_device_key")
        return keys.signingKey()
    }
}
