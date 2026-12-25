package app.fresence.desktop.windows

import app.fresence.desktop.HelperBinary
import java.io.File

// Keep in agreement with buildHelper in client/apps/desktop/build.gradle.kts.
private const val HELPER_EXE = "fresence-helper.exe"

internal object WindowsHelper : HelperBinary {
    override fun command(override: String?, resourcesDir: String?): List<String> {
        if (override != null) return listOf(override)
        val bundled = resourcesDir?.let { File(it, HELPER_EXE) }?.takeIf { it.isFile }
        return listOf(bundled?.path ?: HELPER_EXE)
    }
}
