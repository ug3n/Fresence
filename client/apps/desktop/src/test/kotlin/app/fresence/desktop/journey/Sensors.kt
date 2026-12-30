package app.fresence.desktop.journey

import app.fresence.client.collect.HideRules
import app.fresence.desktop.HiddenApps
import app.fresence.desktop.MediaSource
import app.fresence.desktop.SystemSource
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import fresence.content.v1.Battery
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Load
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Steps
import fresence.local.v1.Config
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private data class Sensed(val song: String?, val steps: Int?)

/** What a device reads of itself: a device with sensors is a phone or a laptop to the engine too, whatever runs the test. */
internal class Sensors(private val battery: Float, private val load: Float? = null, song: String? = null) :
    SystemSource,
    MediaSource {
    private val sensed = MutableStateFlow(Sensed(song, steps = null))

    override val label: String? = null
    override val values = setOf("battery", "cpu", "steps")

    override suspend fun reading(id: String): Element? = when (id) {
        "battery" -> Element(id = id, battery = Battery(level = battery))
        "cpu" -> load?.let { Element(id = id, load = Load(fraction = it)) }
        "steps" -> sensed.value.steps?.let { Element(id = id, steps = Steps(count = it)) }
        else -> null
    }

    override suspend fun media(config: Config, hidden: HideRules, hiddenApps: HiddenApps): Media? =
        sensed.value.song?.let { Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = it) }

    override fun changes(): Flow<Unit> = sensed.drop(1).map { }

    fun plays(song: String?) = sensed.update { it.copy(song = song) }

    fun counts(steps: Int) = sensed.update { it.copy(steps = steps) }
}

internal fun DeviceSpec.asItself() = DeviceInfo(DeviceName(name), if (phone) DeviceKind.DEVICE_KIND_PHONE else DeviceKind.DEVICE_KIND_LAPTOP)
