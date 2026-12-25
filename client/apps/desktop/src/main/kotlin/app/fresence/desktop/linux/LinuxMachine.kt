package app.fresence.desktop.linux

import app.fresence.desktop.MachineInfo
import java.io.File

internal object LinuxMachine : MachineInfo {
    // InetAddress.getLocalHost() resolves the name it returns: seconds of DNS timeout, then a throw, on a Linux whose name is not in /etc/hosts.
    override fun hostName(): String = File("/proc/sys/kernel/hostname").readText().trim()

    override fun model(): String? = File("/sys/devices/virtual/dmi/id/product_name").takeIf { it.canRead() }?.readText()
}
