package app.fresence.mls

import kotlin.test.Test
import kotlin.test.assertFalse

class ShippedLibraryContractTest {
    @Test
    fun bindingsResolveEverySymbolOfTheReleaseLibrary() {
        assertFalse(System.getProperty("jna.library.path").contains("/debug"))
        epochTag(1uL, ByteArray(32))
    }
}
