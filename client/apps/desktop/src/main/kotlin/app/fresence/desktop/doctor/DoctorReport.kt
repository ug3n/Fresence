package app.fresence.desktop.doctor

import app.fresence.client.collect.hideRulesOf
import app.fresence.client.store.localAppsStatus
import app.fresence.desktop.HiddenApps
import app.fresence.desktop.linux.holdsWebAddress
import app.fresence.desktop.linux.installedDesktopEntries
import app.fresence.desktop.linux.namedBy
import app.fresence.desktop.linux.windowName
import app.fresence.model.AppCatalog
import app.fresence.model.appCatalog
import app.fresence.protocol.ApiDoctor
import app.fresence.protocol.ApiDoctorItem
import app.fresence.protocol.ApiDoctorItemNamedBy
import app.fresence.protocol.ApiDoctorLocalApps
import app.fresence.protocol.ApiDoctorSource
import app.fresence.protocol.ApiDoctorSourceState
import app.fresence.protocol.KnownApp
import fresence.content.v1.HideSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val PATH_SEPARATORS = charArrayOf('/', '\\')
private val NOT_IN_ID = Regex("[^\\p{L}\\p{N}]+")
private val SHARED_BUS_NAMES = setOf("chromium")
private val NAMED_BY_AN_ENTRY = setOf(ApiDoctorItemNamedBy.CATALOG, ApiDoctorItemNamedBy.LOCAL_FILE)

// The report goes into public issues: ids and names of apps only, nothing hidden, no paths and no user name.
internal class DoctorReport(
    private val seen: SeenThings = seenThings,
    private val os: String = systemName(),
    private val desktop: String? = System.getenv("XDG_CURRENT_DESKTOP"),
    private val user: String = System.getProperty("user.name").orEmpty(),
    private val localApps: () -> ApiDoctorLocalApps = { localAppsStatus },
    private val catalog: () -> AppCatalog = { appCatalog },
    private val desktopName: (String) -> String? = { installedDesktopEntries.name(it) },
) {
    fun of(hide: HideSettings?): ApiDoctor {
        val hiddenApps = HiddenApps(hide?.apps.orEmpty(), emptyList())
        val rules = hideRulesOf(hide, apps = hiddenApps.players)
        return ApiDoctor(
            os = os,
            desktop = desktop?.takeIf { it.isNotEmpty() },
            localApps = localApps(),
            windows = source(SeenKind.WINDOWS, ::window) { thing ->
                rules.hides(thing.title, thing.name, catalog().windowNameByPrefix(thing.ids.first()), *thing.ids.toTypedArray()) ||
                    thing.ids.any { hiddenApps.hidesWindow(it, it) || rules.hidesApp(it) }
            },
            players = source(SeenKind.PLAYERS, ::player) { thing ->
                rules.hides(*thing.ids.toTypedArray()) || thing.ids.any { hiddenApps.hidesMedia(it) || rules.hidesApp(it) }
            },
            games = source(SeenKind.GAMES, ::game) { thing -> rules.hidesGame(thing.name.orEmpty(), thing.ids.first()) },
        )
    }

    private fun source(kind: SeenKind, item: (SeenThing) -> ApiDoctorItem, hidden: (SeenThing) -> Boolean): ApiDoctorSource {
        val source = seen.source(kind)
        if (!source.supported) return ApiDoctorSource(state = ApiDoctorSourceState.UNSUPPORTED)
        return ApiDoctorSource(
            state = if (source.failing) ApiDoctorSourceState.FAILING else ApiDoctorSourceState.ANSWERS,
            source = source.label,
            items = source.things?.values?.filterNot(hidden)?.map(item)?.distinct(),
        )
    }

    private fun window(thing: SeenThing): ApiDoctorItem {
        val id = thing.ids.first()
        val name = thing.name?.let(::publishable)
        val known = windowName(id, desktopName, catalog()).takeIf { it.name == thing.name }
        if (thing.ids.any(::holdsWebAddress)) {
            return ApiDoctorItem(ids = emptyList(), name = name.takeIf { known != null }, namedBy = known?.by)
        }
        val entry = name?.takeIf { known != null && known.by !in NAMED_BY_AN_ENTRY }?.let {
            val windowClass = publishable(id)
            entry(freeId(it, windowClass) { app -> app.windowClasses }, it, "window_classes" to array(windowClass))
        }
        return ApiDoctorItem(ids = thing.ids.map(::publishable), name = name, namedBy = known?.by, entry = entry)
    }

    private fun player(thing: SeenThing): ApiDoctorItem {
        val ids = thing.ids.map(::publishable)
        val candidates = thing.ids.flatMap { listOf(it, it.substringAfterLast('.')) }.map(String::lowercase)
        val known = catalog().apps.firstOrNull { app -> app.player != null && candidates.any { it in app.desktop } }
        if (known != null) {
            val id = candidates.first { it in known.desktop }
            return ApiDoctorItem(ids = ids, name = publishable(known.name), namedBy = namedBy(known) { id in it.desktop })
        }
        val own = ids.firstOrNull { it.lowercase() !in SHARED_BUS_NAMES } ?: ids.first()
        val name = ids.firstOrNull { id -> id.any(Char::isUpperCase) && ' ' in id } ?: own.replaceFirstChar(Char::uppercase)
        val desktopId = own.lowercase()
        val appId = freeId(name, desktopId) { it.desktop }
        return ApiDoctorItem(ids = ids, entry = entry(appId, name, "desktop" to array(desktopId), "player" to JsonPrimitive("music")))
    }

    private fun game(thing: SeenThing) =
        ApiDoctorItem(ids = thing.ids.map(::publishable), name = thing.name?.let(::publishable), namedBy = ApiDoctorItemNamedBy.LAUNCHER)

    private fun publishable(text: String): String {
        val path = text.trimEnd(*PATH_SEPARATORS)
        val name = path.substring(path.lastIndexOfAny(PATH_SEPARATORS) + 1)
        if (user.isEmpty()) return name
        return name.replace(Regex("(?<![\\p{L}\\p{N}])${Regex.escape(user)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE), "user")
    }

    // An entry with a built-in id replaces that app's field, so a suggested id must not have the field yet.
    private fun freeId(name: String, fallback: String, field: (KnownApp) -> List<String>): String {
        val taken = catalog().apps.filter { field(it).isNotEmpty() }.map { it.id }.toSet()
        val slugs = listOf(name, fallback).map { it.lowercase().replace(NOT_IN_ID, "-").trim('-') }.filter { it.isNotEmpty() }
        return slugs.firstOrNull { it !in taken } ?: "my-${slugs.firstOrNull() ?: "app"}"
    }

    private fun array(value: String) = JsonArray(listOf(JsonPrimitive(value)))

    private fun entry(id: String, name: String, vararg fields: Pair<String, kotlinx.serialization.json.JsonElement>): String =
        JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name)) + fields).toString()
}
