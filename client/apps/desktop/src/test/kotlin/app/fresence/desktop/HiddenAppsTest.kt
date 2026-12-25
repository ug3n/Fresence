package app.fresence.desktop

import app.fresence.client.readVectors
import app.fresence.protocol.HelperApp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

@Serializable
private class AppsVector(
    val name: String,
    @SerialName("install_dir") val installDir: String? = null,
    val installed: List<HelperApp> = emptyList(),
    @SerialName("hide_apps") val hideApps: List<String> = emptyList(),
    val windows: List<WindowHideVector> = emptyList(),
    val media: List<MediaHideVector> = emptyList(),
    val apps: List<HelperApp>,
)

@Serializable
private class WindowHideVector(@SerialName("app_id") val appId: String, val exe: String, val hidden: Boolean)

@Serializable
private class MediaHideVector(@SerialName("app_id") val appId: String, val hidden: Boolean)

class HiddenAppsTest {
    private val vectors = readVectors<List<AppsVector>>("collect_apps")

    @Test
    fun `hide_apps matches windows and media like the go vectors`() {
        val differing = vectors.flatMap { v ->
            val hidden = HiddenApps(v.hideApps, v.installed)
            v.windows.filter { hidden.hidesWindow(it.appId, it.exe) != it.hidden }.map { "${v.name}: window ${it.appId} ${it.exe}" } +
                v.media.filter { hidden.hidesMedia(it.appId) != it.hidden }.map { "${v.name}: media ${it.appId}" }
        }

        assertEquals(emptyList(), differing)
    }

    @Test
    fun `the installed apps list matches the go vectors`() {
        val differing = vectors.filter { installedAppsOf(it.installed, it.installDir).map { app -> app.copy(exe = null) } != it.apps }

        assertEquals(emptyList(), differing.map { it.name })
    }
}
