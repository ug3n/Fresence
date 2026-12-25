package app.fresence.client.server

import app.fresence.model.ClientError
import app.fresence.model.REASON_SERVER_ADDRESS
import app.fresence.model.REASON_SERVER_INSECURE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ServerFileTest {
    @Test
    fun a_typed_address_becomes_the_origin_the_server_names_itself() {
        assertEquals("https://example.org", serverOrigin("  Example.org/ ", cleartext = false))
        assertEquals("https://example.org", serverOrigin("https://example.org:443/join", cleartext = false))
        assertEquals("https://example.org:8443", serverOrigin("https://example.org:8443", cleartext = false))
        assertEquals("http://10.0.2.2:18080", serverOrigin("http://10.0.2.2:18080", cleartext = true))
    }

    @Test
    fun plain_http_is_refused_outside_a_dev_build() {
        val refused = assertFailsWith<ClientError.Failed> { serverOrigin("http://example.org", cleartext = false) }

        assertEquals(REASON_SERVER_INSECURE, refused.reason)
    }

    @Test
    fun what_is_not_an_address_is_refused() {
        for (typed in listOf("", "two words", "ftp://example.org")) {
            val refused = assertFailsWith<ClientError.Failed>(typed) { serverOrigin(typed, cleartext = false) }

            assertEquals(REASON_SERVER_ADDRESS, refused.reason, typed)
        }
    }
}
