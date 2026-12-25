package app.fresence.ui.app

import java.io.File

internal val uiModules = listOf("", "../../ui/design/", "../../ui/card/")

internal fun inUiModules(path: String): List<File> = uiModules.map { File(it + path) }.filter { it.exists() }
