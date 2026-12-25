package app.fresence.client.store

import app.fresence.client.RecordingLogger
import app.fresence.protocol.APP_CATALOG
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalAppsTest {
    private val log = RecordingLogger()
    private val dir = createTempDirectory().toFile().apply { deleteOnExit() }
    private val file = dir.resolve(LOCAL_APPS_FILE)

    @Test
    fun withoutALocalFileTheBuiltInAppsAreUsedSilently() {
        assertEquals(APP_CATALOG, readLocalApps(file, log))
        assertEquals(emptyList(), log.events)
    }

    @Test
    fun aLocalEntryIsReadOverTheBuiltInApps() {
        file.writeText("\uFEFF[{\"id\": \"mine\", \"name\": \"Mine\", \"window_classes\": [\"mine\"]}]")

        assertEquals("Mine", readLocalApps(file, log).first().name)
        assertEquals(listOf("info:collect_local_apps_read"), log.events)
    }

    @Test
    fun aBrokenFileChangesNothingAndIsLogged() {
        file.writeText("[{\"id\": \"mine\", ")

        assertEquals(APP_CATALOG, readLocalApps(file, log))
        assertEquals(listOf("warn:collect_local_apps_ignored"), log.events)
    }
}
