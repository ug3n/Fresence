package app.fresence.client.store

import java.security.GeneralSecurityException
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val KEY = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
private val DESKTOP_STATE_AAD = "fresence/state/v1".encodeToByteArray()

private const val GO_KEYSTORE_SEALED =
    "7870e705fb935ff15697f0a7b78d829e18cd986fc69be5de4da76eb39dd65583b85fcfaa22d590bd1b2706d6c88f80"
private const val GO_KEYSTORE_PLAINTEXT = """{"name":"fresence"}"""

class AesGcmCipherTest {
    @Test
    fun `opens a state sealed by the Go keystore`() {
        val sealed = GO_KEYSTORE_SEALED.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val plaintext = AesGcmCipher(DESKTOP_STATE_AAD) { KEY }.open(sealed)

        assertEquals(GO_KEYSTORE_PLAINTEXT, plaintext.decodeToString())
    }

    @Test
    fun `a state sealed with the desktop AAD does not open without it`() {
        val sealed = AesGcmCipher(DESKTOP_STATE_AAD) { KEY }.seal("data".encodeToByteArray())

        assertFailsWith<GeneralSecurityException> { AesGcmCipher { KEY }.open(sealed) }
    }

    @Test
    fun `a state sealed without AAD does not open with the desktop AAD`() {
        val sealed = AesGcmCipher { KEY }.seal("data".encodeToByteArray())

        assertFailsWith<GeneralSecurityException> { AesGcmCipher(DESKTOP_STATE_AAD) { KEY }.open(sealed) }
    }

    @Test
    fun `seal prefixes a 12-byte nonce and round-trips with the desktop AAD`() {
        val cipher = AesGcmCipher(DESKTOP_STATE_AAD) { KEY }
        val data = "data".encodeToByteArray()

        val sealed = cipher.seal(data)

        assertEquals(12 + data.size + 16, sealed.size)
        assertContentEquals(data, cipher.open(sealed))
    }
}
