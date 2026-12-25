package app.fresence.desktop.os

internal enum class HostOs(val label: String, val clientName: String) {
    LINUX("Linux", "desktop-linux"),
    WINDOWS("Windows", "desktop-windows"),
    ;

    companion object {
        val reportedName: String = System.getProperty("os.name").orEmpty()

        val current: HostOs = of(reportedName)

        fun of(osName: String): HostOs = if (osName.startsWith("Windows", ignoreCase = true)) WINDOWS else LINUX
    }
}
