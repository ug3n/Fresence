package app.fresence.desktop.windows

import app.fresence.desktop.MachineInfo
import java.net.InetAddress

internal object WindowsMachine : MachineInfo {
    override fun hostName(): String? = InetAddress.getLocalHost().hostName

    override fun model(): String? = localMachineString("""HARDWARE\DESCRIPTION\System\BIOS""", "SystemProductName")
}
