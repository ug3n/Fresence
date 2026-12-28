package app.fresence.desktop.linux

import java.io.IOException
import java.nio.file.Path

private const val DEVICE_SCOPE = "Device"
private const val OFFLINE = "0"
private const val HEX = 16
private const val REL_X_BIT = 0b01L
private const val REL_Y_BIT = 0b10L
private const val POINTER_AXES = REL_X_BIT or REL_Y_BIT
private val Percent = 0..100

// Not a data class: a generated toString would carry the hardware id into a log.
internal class PoweredMouse(val hardwareId: String, val name: String, val percent: Int?)

// A mouse asleep behind its receiver stays in the directory with online = 0 and its old capacity; one unplugged is gone from it.
internal class PoweredMice(private val powerSupply: Path = Path.of("/sys/class/power_supply")) {
    fun read(): List<PoweredMouse> = powerSupply.children().filter { it.text("scope") == DEVICE_SCOPE }.mapNotNull(::mouse).distinctBy { it.hardwareId }

    private fun mouse(supply: Path): PoweredMouse? {
        val inputs = supply.resolve("device/input").children().ifEmpty { return null }
        if (inputs.none { it.movesPointer() }) return null
        val hardwareIds = (listOf(supply.text("serial_number")) + inputs.map { it.text("uniq") }).filter { it.isNotEmpty() }
        val model = supply.text("model_name")
        val id = hardwareIds.firstOrNull() ?: model.ifEmpty { return null }
        val name = model.takeUnless { hardwareIds.any { id -> model.contains(id, ignoreCase = true) } }.orEmpty()
        val percent = if (supply.text("online") == OFFLINE) null else supply.text("capacity").toIntOrNull()?.takeIf { it in Percent }
        return PoweredMouse(id, name, percent)
    }
}

private fun Path.movesPointer(): Boolean {
    val axes = text("capabilities/rel").substringAfterLast(' ').toLongOrNull(HEX) ?: return false
    return axes and POINTER_AXES == POINTER_AXES
}

private fun Path.children(): List<Path> = toFile().listFiles().orEmpty().sortedBy { it.name }.map { it.toPath() }

private fun Path.text(name: String): String = try {
    resolve(name).toFile().readText().trim()
} catch (_: IOException) {
    ""
}
