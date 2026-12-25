package app.fresence.client.crypto

import app.fresence.client.runtime.RandomSource
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val KEY_SIZE = 32

private const val TAG_BITS = TAG_SIZE * 8

internal fun gcmSeal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): ByteArray =
    gcm(Cipher.ENCRYPT_MODE, checkedKey(key), GCMParameterSpec(TAG_BITS, nonce), aad).doFinal(plaintext)

internal fun gcmOpen(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray? = null): ByteArray {
    checkedKey(key)
    if (nonce.size != NONCE_SIZE) malformed("nonce of ${nonce.size} bytes")
    return try {
        gcm(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce), aad).doFinal(ciphertext)
    } catch (e: GeneralSecurityException) {
        throw CryptoException(CryptoError.DECRYPT, cause = e)
    }
}

internal fun sealBlob(random: RandomSource, key: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): ByteArray {
    val nonce = random.bytes(NONCE_SIZE)
    return nonce + gcmSeal(key, nonce, plaintext, aad)
}

internal fun openBlob(key: ByteArray, blob: ByteArray, aad: ByteArray? = null): ByteArray {
    checkedKey(key)
    if (blob.size < NONCE_SIZE) malformed("blob of ${blob.size} bytes")
    return gcmOpen(key, blob.copyOfRange(0, NONCE_SIZE), blob.copyOfRange(NONCE_SIZE, blob.size), aad)
}

internal class NonceFirstOpener(private val key: ByteArray) {
    private val nonce = ByteArray(NONCE_SIZE)
    private var nonceLength = 0
    private var cipher: Cipher? = null
    private var released: ByteArrayOutputStream? = null

    fun update(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size) {
        val toNonce = minOf(NONCE_SIZE - nonceLength, length)
        chunk.copyInto(nonce, nonceLength, offset, offset + toNonce)
        nonceLength += toNonce
        if (toNonce == length) return
        val out = started().update(chunk, offset + toNonce, length - toNonce)
        if (out != null && out.isNotEmpty()) (released ?: ByteArrayOutputStream().also { released = it }).write(out)
    }

    fun finish(): ByteArray {
        if (nonceLength < NONCE_SIZE) malformed("blob of $nonceLength bytes")
        val last = try {
            started().doFinal()
        } catch (e: GeneralSecurityException) {
            throw CryptoException(CryptoError.DECRYPT, cause = e)
        }
        val head = released ?: return last
        head.write(last)
        return head.toByteArray()
    }

    private fun started(): Cipher = cipher ?: gcm(Cipher.DECRYPT_MODE, checkedKey(key), GCMParameterSpec(TAG_BITS, nonce), null).also { cipher = it }
}

private fun checkedKey(key: ByteArray): ByteArray {
    if (key.size != KEY_SIZE) malformed("key of ${key.size} bytes")
    return key
}

private fun gcm(mode: Int, key: ByteArray, spec: GCMParameterSpec, aad: ByteArray?): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, SecretKeySpec(key, "AES"), spec)
    aad?.let(::updateAAD)
}
