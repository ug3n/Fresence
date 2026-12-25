package app.fresence.client.rpc

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BoundedTextTest {
    @Test
    fun anAddressWithoutTlsIsRefusedBeforeAnyRequestLeaves() = runTest {
        val asked = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain -> error("asked ${chain.request().url}".also(asked::add)) }.build()

        val failure = assertFailsWith<BoundedTextFailure> { BoundedText(http, "test", maxBytes = 1024).fetch("http://192.168.1.1/status") }

        assertEquals("only https:// is allowed", failure.message)
        assertTrue(asked.isEmpty(), "$asked")
    }
}
