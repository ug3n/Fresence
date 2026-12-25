package app.fresence.client.crypto

import app.fresence.client.runtime.RandomSource
import app.fresence.client.store.KeyStore
import app.fresence.model.DeviceId
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import com.google.crypto.tink.subtle.Hkdf
import fresence.local.v1.Keys
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.security.GeneralSecurityException
import java.security.MessageDigest

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

internal fun hkdfSha256(input: ByteArray, info: String, size: Int): ByteArray = Hkdf.computeHkdf("HMACSHA256", input, null, info.encodeToByteArray(), size)

class SigningKey private constructor(private val rawSeed: ByteArray) {
    private val signer = Ed25519Sign(rawSeed)

    val publicKey: ByteString = Ed25519Sign.KeyPair.newKeyPairFromSeed(rawSeed).publicKey.toByteString()

    val seed: ByteArray get() = rawSeed.copyOf()

    fun sign(message: ByteArray): ByteArray = signer.sign(message)

    companion object {
        fun fromSeed(seed: ByteArray): SigningKey {
            if (seed.size != KEY_SIZE) malformed("seed of ${seed.size} bytes")
            return SigningKey(seed.copyOf())
        }

        fun generate(random: RandomSource): SigningKey = SigningKey(random.bytes(KEY_SIZE))
    }
}

fun Keys.signingKey(): SigningKey = SigningKey.fromSeed(device_seed.toByteArray())

fun KeyStore.signingKey(): SigningKey = state.value.signingKey()

fun KeyStore.deviceId(): DeviceId = DeviceId(signingKey().publicKey)

internal fun ed25519Verify(publicKey: ByteArray, message: ByteArray, sig: ByteArray): Boolean {
    if (publicKey.size != KEY_SIZE) return false
    return try {
        Ed25519Verify(publicKey).verify(sig, message)
        true
    } catch (_: GeneralSecurityException) {
        false
    }
}

internal fun signingBytes(context: String, payload: ByteArray): ByteArray = context.encodeToByteArray() + 0 + payload

internal fun signBytes(context: String, key: SigningKey, payload: ByteArray): ByteArray = key.sign(signingBytes(context, payload))

internal fun verifyBytes(context: String, publicKey: ByteArray, payload: ByteArray, sig: ByteArray): Boolean =
    ed25519Verify(publicKey, signingBytes(context, payload), sig)

internal fun signBytes(context: String, key: SigningKey, payload: ByteString): ByteString = signBytes(context, key, payload.toByteArray()).toByteString()

internal fun verifyBytes(context: String, publicKey: ByteString, payload: ByteString, sig: ByteString): Boolean =
    verifyBytes(context, publicKey.toByteArray(), payload.toByteArray(), sig.toByteArray())
