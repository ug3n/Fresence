package app.fresence.client.catalog

import app.fresence.client.FakeReleaseHost
import app.fresence.client.NextHarness
import app.fresence.client.selfupdate.ANDROID_APK
import app.fresence.client.selfupdate.ReleaseUpdater
import app.fresence.model.SessionState
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MINIMUM = "99.0.0"

private class GatedUpdater(private val failure: IOException? = null) : Updater {
    val gate = CompletableDeferred<Unit>()
    var started = 0
    override val download: StateFlow<UpdateDownload?> = MutableStateFlow(null)

    override suspend fun update(): String {
        started++
        gate.await()
        failure?.let { throw it }
        return MINIMUM
    }
}

class CatalogUpgradeTest {
    @Test
    fun aServerThatRequiresANewerClientOffersTheUpdateAndInstallsItFromTheMirror() = runTest {
        val apk = Random.nextBytes(2 shl 20)
        releases.publish(mapOf("fresence-android.apk" to apk))
        val installed = CompletableDeferred<Pair<File, String>>()
        val dir = kotlin.io.path.createTempDirectory("fresence-catalog-update").toFile()
        val world = CatalogWorld.create(this, harness) { http ->
            ReleaseUpdater(
                http,
                dir,
                { file, version -> installed.complete(file to version) },
                "0.1.0",
                Dispatchers.IO,
                listOf(harness.url),
                ANDROID_APK,
                releases.keys.publicKey,
            )
        }

        world.catalog.follow(flowOf(SessionState.UpgradeRequired(MINIMUM)))
        runCurrent()

        assertEquals(MINIMUM, world.catalog.state.value.updateOffer)
        val (file, version) = installed.await()
        assertEquals("1.2.0", version)
        assertContentEquals(apk, file.readBytes())
        dir.deleteRecursively()
    }

    @Test
    fun withAutomaticUpdatesOffTheNewVersionIsReportedAndOnlyAPressDownloadsIt() = runTest {
        val updater = GatedUpdater().apply { gate.complete(Unit) }
        val world = CatalogWorld.create(this, harness, automaticUpdates = { false }) { updater }

        world.catalog.onUpgradeRequired(MINIMUM)
        runCurrent()

        assertEquals(MINIMUM, world.catalog.state.value.updateOffer)
        assertEquals(0, updater.started)

        updater.update()

        assertEquals(1, updater.started)
    }

    @Test
    fun withoutAnUpdaterTheOfferIsShownAndNothingElseHappens() = runTest {
        val world = CatalogWorld.create(this, harness)

        world.catalog.onUpgradeRequired(MINIMUM)

        assertEquals(MINIMUM, world.catalog.state.value.updateOffer)
        assertTrue(world.log.events.isEmpty())
    }

    @Test
    fun repeatedRefusalsRunOneUpdateAtATimeAndAFailedOneIsLoggedAndRetried() = runTest {
        val updater = GatedUpdater(IOException("offline"))
        val world = CatalogWorld.create(this, harness) { updater }

        repeat(3) { world.catalog.onUpgradeRequired(MINIMUM) }
        runCurrent()
        assertEquals(1, updater.started)

        updater.gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("warn:catalog_update_failed"), world.log.events)

        world.catalog.onUpgradeRequired(MINIMUM)
        runCurrent()
        assertEquals(2, updater.started)
    }

    companion object {
        private val releases = FakeReleaseHost()

        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(
            mapOf(
                "FRESENCE_MIN_CLIENT" to "desktop-linux=$MINIMUM",
                "FRESENCE_GITHUB_URL" to releases.url,
            ),
        )
    }
}
