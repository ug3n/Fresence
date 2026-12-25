package app.fresence.client.crypto

import app.fresence.client.runtime.RandomSource
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString

private const val PACK_SECRET_LABEL = "fresence/pack/secret/v1"
private const val PACK_ID_LABEL = "fresence/pack/id/v1"
private const val PACK_ENC_LABEL = "fresence/pack/enc/v1"
private const val PACK_SECRET_SIZE = 16
private const val PACK_ID_SIZE = 32
const val PACK_CODE_LENGTH = 22

class PackBox private constructor(val secret: ByteString, private val enc: ByteArray) {
    val code: String = secret.base64Url().trimEnd('=')

    val id: ByteString = hkdfSha256(secret.toByteArray(), PACK_ID_LABEL, PACK_ID_SIZE).toByteString()

    fun seal(random: RandomSource, plaintext: ByteArray): ByteArray = sealBlob(random, enc, plaintext)

    fun open(sealed: ByteArray): ByteArray = openBlob(enc, sealed)

    companion object {
        fun of(plaintext: ByteArray): PackBox = fromSecret(hkdfSha256(plaintext, PACK_SECRET_LABEL, PACK_SECRET_SIZE).toByteString())

        fun of(code: String): PackBox {
            if (code.length != PACK_CODE_LENGTH) malformed("pack code of ${code.length} chars")
            return fromSecret(code.decodeBase64() ?: malformed("pack code"))
        }

        fun fromSecret(secret: ByteString): PackBox {
            if (secret.size != PACK_SECRET_SIZE) malformed("pack secret of ${secret.size} bytes")
            return PackBox(secret, hkdfSha256(secret.toByteArray(), PACK_ENC_LABEL, KEY_SIZE))
        }
    }
}
