package app.fresence.client.store

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val NONCE_SIZE = 12
private const val TAG_BITS = 128

class AesGcmCipher(private val aad: ByteArray = ByteArray(0), private val key: () -> SecretKey) {
    fun seal(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.addAad(aad)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    fun open(sealed: ByteArray): ByteArray {
        require(sealed.size >= NONCE_SIZE + TAG_BITS / Byte.SIZE_BITS) { "sealed state shorter than a nonce and a tag" }
        val nonce = sealed.copyOfRange(0, NONCE_SIZE)
        val ct = sealed.copyOfRange(NONCE_SIZE, sealed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.addAad(aad)
        return cipher.doFinal(ct)
    }
}

private fun Cipher.addAad(aad: ByteArray) {
    if (aad.isNotEmpty()) updateAAD(aad)
}
