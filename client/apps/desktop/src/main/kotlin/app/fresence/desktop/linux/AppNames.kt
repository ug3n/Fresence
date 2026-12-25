package app.fresence.desktop.linux

import app.fresence.model.AppCatalog
import app.fresence.model.appCatalog
import app.fresence.protocol.APP_CATALOG
import app.fresence.protocol.ApiDoctorItemNamedBy
import app.fresence.protocol.AppTile
import app.fresence.protocol.KnownApp

private const val MAX_WINDOW_CLASS_COMPONENT_BYTES = 40

private val VENDOR_PREFIXES = listOf("org.", "com.", "io.", "net.")

internal data class WindowName(val name: String, val by: ApiDoctorItemNamedBy)

internal fun appName(windowClass: String, desktopName: (String) -> String? = installedDesktopEntries::name): String = windowName(windowClass, desktopName).name

// A prefix is a guess (`codeblocks` starts with `code`), so the app's own desktop entry goes before it.
internal fun windowName(windowClass: String, desktopName: (String) -> String?, catalog: AppCatalog = appCatalog): WindowName {
    catalog.windowName(windowClass)?.let { name ->
        val app = catalog.apps.first { windowClass in it.windowClasses && it.name == name }
        return WindowName(name, namedBy(app) { windowClass in it.windowClasses })
    }
    return desktopName(windowClass)?.let { WindowName(it, ApiDoctorItemNamedBy.DESKTOP_ENTRY) }
        ?: catalog.windowNameByPrefix(windowClass)?.let { WindowName(it, ApiDoctorItemNamedBy.PREFIX) }
        ?: if (holdsWebAddress(windowClass)) {
            WindowName(browserName(windowClass, catalog), ApiDoctorItemNamedBy.PREFIX)
        } else {
            WindowName(shortened(windowClass), ApiDoctorItemNamedBy.SHORTENED)
        }
}

// Chromium based browsers put `<host>_<path>` into the window class of a one-site window, the path starts with `/` turned into `_`.
internal fun holdsWebAddress(windowClass: String) = "__" in windowClass

private fun browserName(windowClass: String, catalog: AppCatalog): String {
    val program = windowClass.substringBefore('-').lowercase()
    return catalog.apps.firstOrNull { it.tile == AppTile.WEB && (it.id == program || program in it.smtc) }?.name.orEmpty()
}

// The built-in entry says the same about the matched id, or the user's apps.json wrote it.
internal fun namedBy(app: KnownApp, matches: (KnownApp) -> Boolean): ApiDoctorItemNamedBy {
    val builtIn = APP_CATALOG.firstOrNull { it.id == app.id }
    val same = builtIn != null && builtIn.name == app.name && matches(builtIn)
    return if (same) ApiDoctorItemNamedBy.CATALOG else ApiDoctorItemNamedBy.LOCAL_FILE
}

private fun shortened(windowClass: String): String {
    val lastComponent = windowClass.substringAfterLast('.')
    var name = if (lastComponent.toByteArray().size < MAX_WINDOW_CLASS_COMPONENT_BYTES) lastComponent else windowClass
    VENDOR_PREFIXES.forEach { name = name.removePrefix(it) }
    return name.substringBefore('_')
}
