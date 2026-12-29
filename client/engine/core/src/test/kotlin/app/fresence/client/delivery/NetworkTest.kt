package app.fresence.client.delivery

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkTest {
    private val wifi = Network(available = true, metered = false, handle = 1)
    private val unnamed = Network(available = true, metered = false)

    @Test
    fun aNamedNetworkIsReplacedOnlyByAnotherName() {
        assertTrue(wifi.copy(handle = 2).replaces(wifi, afterAGap = false))
        assertFalse(wifi.copy(metered = true).replaces(wifi, afterAGap = false))
        assertFalse(wifi.replaces(wifi, afterAGap = true))
    }

    @Test
    fun aNetworkWithoutANameIsReplacedOnlyAfterAGap() {
        assertTrue(unnamed.replaces(unnamed, afterAGap = true))
        assertFalse(unnamed.copy(metered = true).replaces(unnamed, afterAGap = false))
    }
}
