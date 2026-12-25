package app.fresence.desktop.api

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CoverStoreApiTest {
    @Test
    fun theCoverIsAPngFileOnACallAfterTheOneThatAskedForIt() = runBlocking {
        val temp = Files.createTempDirectory("covers")
        try {
            val source = temp.resolve("art.png")
            val art = Surface.makeRasterN32Premul(8, 8).use { it.makeImageSnapshot().encodeToData() }
            Files.write(source, requireNotNull(art).bytes)
            val url = source.toUri().toString()

            val covers = coroutineScope {
                CoverStore({ temp.resolve("covers") }, this, SilentLog).also { assertNull(it.path(url)) }
            }
            val written = assertNotNull(covers.path(url))

            assertEquals(8, Image.makeFromEncoded(Files.readAllBytes(Path.of(written))).width)
        } finally {
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun aCoverStillLoadingWhenTheStoreIsClearedIsNotWritten() = runBlocking {
        val temp = Files.createTempDirectory("covers")
        try {
            val source = temp.resolve("art.png")
            val art = Surface.makeRasterN32Premul(8, 8).use { it.makeImageSnapshot().encodeToData() }
            Files.write(source, requireNotNull(art).bytes)
            val dir = temp.resolve("covers")

            coroutineScope {
                val covers = CoverStore({ dir }, this, SilentLog)
                covers.path(source.toUri().toString())
                covers.clear()
            }

            assertEquals(emptyList(), dir.toFile().list().orEmpty().toList())
        } finally {
            temp.toFile().deleteRecursively()
        }
    }
}
