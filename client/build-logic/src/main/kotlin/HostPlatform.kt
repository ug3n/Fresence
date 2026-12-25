enum class HostOs { LINUX, WINDOWS }

val hostOs: HostOs = if (System.getProperty("os.name").startsWith("Windows")) HostOs.WINDOWS else HostOs.LINUX

private val hostArch: String = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x86_64"

private val javacppOs: String = when (hostOs) {
    HostOs.LINUX -> "linux"
    HostOs.WINDOWS -> "windows"
}

val javacppPlatform: String = "$javacppOs-$hostArch"
