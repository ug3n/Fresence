package app.fresence.desktop.snapshot

import app.fresence.desktop.RenderNow
import app.fresence.ui.builtinSources
import app.fresence.ui.platform.mark
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

class SnapshotSuiteTest {
    @Test
    fun everySnapshotLinksToASpecRequirement() {
        val notes = System.getProperty("fresence.notes")
        assumeTrue("no private notes checkout beside this one", notes != null)
        val specs = SpecIndex(File(notes, "openspec"))
        val methods = snapshotMethods()
        assertTrue(methods.isNotEmpty(), "snapshot_methods_missing")
        val broken = methods.filterNot { it.spec != null && specs.resolves(it.spec) }
        assertTrue(broken.isEmpty(), "snapshot_spec_link_invalid: " + broken.joinToString { "${it.owner.simpleName}.${it.name} -> ${it.spec}" })
    }

    @Test
    fun snapshotsAreIdenticalBetweenRuns() {
        val runs = List(2) {
            SnapshotRule.captured.clear()
            SnapshotRule.bytesOnly = true
            try {
                val failures = snapshotClasses().flatMap { JUnitCore().run(Request.aClass(it)).failures }
                assertTrue(failures.isEmpty(), "snapshot_run_failed: ${failures.joinToString { it.description.displayName + " " + it.message }}")
            } finally {
                SnapshotRule.bytesOnly = false
            }
            SnapshotRule.captured.toMap()
        }
        assertTrue(runs[0].isNotEmpty(), "snapshot_captures_missing")
        assertEquals(runs[0].keys, runs[1].keys)
        runs[0].forEach { (name, bytes) -> assertContentEquals(bytes, runs[1].getValue(name), "snapshot_bytes_differ: $name") }
    }

    @Test
    fun platformIgnoresHostBattery() {
        val tiles = SnapshotPlatform().builtinSources
        assertEquals(DeviceKind.DEVICE_KIND_DESKTOP.builtinSources(), tiles)
        assertNotEquals(DeviceKind.DEVICE_KIND_LAPTOP.builtinSources(), tiles)
    }

    @Test
    fun mediaSeenInOneSnapshotStaysFreshInTheNext() = runBlocking {
        SnapshotPlatform().seenMedia.mark(mapOf("snapshot-suite-seen-probe" to RenderNow + 1.days), RenderNow)
        assertEquals(emptyMap(), SnapshotPlatform().seenMedia.expiries.value)
    }
}
