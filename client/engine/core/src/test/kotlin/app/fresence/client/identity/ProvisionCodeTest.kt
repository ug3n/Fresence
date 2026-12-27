package app.fresence.client.identity

import app.fresence.model.ClientError
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class ProvisionCodeTest {
    private fun bytes(size: Int, seed: Int) = ByteArray(size) { (it + seed).toByte() }.toByteString()

    private val expires = Instant.fromEpochSeconds(1_798_000_000)
    private val code = ProvisionCode("https://fresence.example", Side.NEW, bytes(16, 1), bytes(32, 2), bytes(32, 3), bytes(32, 4), expires)

    @Test
    fun codeSurvivesItsTextAndALinkPrefix() {
        for (text in listOf(code.toText(), "https://fresence.example/join#" + code.toText())) {
            val parsed = parseProvisionCode(text)
            assertEquals(code.server, parsed.server)
            assertEquals(Side.NEW, parsed.shownBy)
            assertEquals(code.channelId, parsed.channelId)
            assertEquals(code.hpkePk, parsed.hpkePk)
            assertEquals(code.psk, parsed.psk)
            assertEquals(code.subject, parsed.subject)
            assertEquals(expires, parsed.expires)
        }
    }

    @Test
    fun aCodeOfTheFirstVersionIsRefused() {
        val bytes = checkNotNull(code.toText().decodeBase64()).toByteArray().also { it[0] = 1 }
        assertFailsWith<ClientError.InvalidCode> { parseProvisionCode(bytes.toByteString().base64Url()) }
    }

    @Test
    fun malformedCodesAreRefused() {
        val text = code.toText()
        for (bad in listOf("", "!!", text.dropLast(8), text + "AAAA")) {
            assertFailsWith<ClientError.InvalidCode>(bad) { parseProvisionCode(bad) }
        }
    }

    @Test
    fun aCodeWithAShortChannelIsRefused() {
        val short = ProvisionCode("s", Side.LIVE, bytes(15, 1), bytes(32, 2), bytes(32, 3), bytes(32, 4), expires)
        assertFailsWith<ClientError.InvalidCode> { parseProvisionCode(short.toText()) }
    }
}
