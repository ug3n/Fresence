package app.fresence.client.catalog

import app.fresence.client.NextHarness
import app.fresence.model.ClientError
import fresence.content.v1.Pack
import kotlinx.coroutines.test.runTest
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CatalogPacksTest {
    @Test
    fun aMalformedCodeIsInvalid() = runTest {
        val world = CatalogWorld.create(this, harness)

        assertEquals("pack_code", assertFailsWith<ClientError.InvalidCode> { world.catalog.openPack("short") }.reason)
        assertFailsWith<ClientError.InvalidCode> { world.catalog.openPack("!".repeat(22)) }
    }

    @Test
    fun aCodeNobodyPublishedIsNotFound() = runTest {
        val world = CatalogWorld.create(this, harness)

        assertFailsWith<ClientError.NotFound> { world.catalog.openPack("A".repeat(22)) }
    }

    @Test
    fun aPublishedPackOpensByItsCodeToTheSamePack() = runTest {
        val world = CatalogWorld.create(this, harness)
        val publisher = harness.device("Publisher").also { it.createAccount("Publisher") }
        val pack = Pack(id = "pack-1", name = "Evening")

        val code = publisher.publishPack(pack)

        assertEquals(pack, world.catalog.openPack(code))
        assertEquals(code, publisher.publishPack(pack))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness()
    }
}
