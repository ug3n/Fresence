package app.fresence.model

import app.fresence.protocol.APP_CATALOG
import app.fresence.protocol.AppTile
import app.fresence.protocol.KnownApp
import app.fresence.protocol.PlayerKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private val WORD_BREAKS = Regex("[^\\p{L}\\p{N}]+")

class AppCatalog(val apps: List<KnownApp>) {
    private val players = apps.filter { it.player != null }
    private val playerIds = players.flatMap { it.android + it.desktop + it.smtc }.toSet()
    private val musicOnlyIds = players.filter { it.musicOnly }.flatMap { it.android + it.desktop + it.smtc }.toSet()
    private val videoSites = players.filter { it.player == PlayerKind.VIDEO }.flatMap { it.sites }.toSet()
    private val mediaSites = players.flatMap { it.sites }.toSet()
    private val smtcNames = apps.flatMap { app -> app.smtc.map { it to app.name } }.toMap()
    private val musicPrefixes = players.mapNotNull { it.mprisPrefix }
    private val windowNames = apps.flatMap { app -> app.windowClasses.map { it to app.name } }.toMap()
    private val windowPrefixes = windowNames.keys.sortedWith(compareByDescending<String> { it.length }.thenBy { it })
    private val tileWords = apps.flatMap { app ->
        val tile = app.tile ?: return@flatMap emptyList()
        app.matchedTileNames().map { it.split(' ') to tile }
    }.sortedByDescending { (words, _) -> words.size }

    fun isKnownPlayer(id: String): Boolean = id.lowercase() in playerIds

    fun isMusicOnlyPlayer(id: String): Boolean = id.lowercase() in musicOnlyIds

    fun isMediaSite(address: String?): Boolean = address.isOn(mediaSites)

    fun isVideoSite(address: String?): Boolean = address.isOn(videoSites)

    fun smtcName(appId: String): String? = smtcNames[appId.lowercase()]

    fun isMprisMusicPlayer(player: String): Boolean = musicPrefixes.any(player.lowercase()::startsWith)

    fun windowName(windowClass: String): String? = windowNames[windowClass]

    fun windowNameByPrefix(windowClass: String): String? = windowPrefixes.firstOrNull { windowClass.startsWith(it) }?.let(windowNames::get)

    fun tileOf(appName: String): AppTile? {
        val words = appName.lowercase().split(WORD_BREAKS).filter(String::isNotEmpty)
        return tileWords.firstOrNull { (known, _) -> words.take(known.size) == known }?.second
    }

    private fun String?.isOn(sites: Set<String>): Boolean {
        val host = this?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')?.lowercase() ?: return false
        return sites.any { host == it || host.endsWith(".$it") }
    }
}

private var startingApps = APP_CATALOG
private val installed = lazy { AppCatalog(startingApps) }

val appCatalog: AppCatalog get() = installed.value

fun installAppCatalog(apps: List<KnownApp>) {
    check(!installed.isInitialized()) { "the app catalog is already in use" }
    startingApps = apps
}

private fun KnownApp.matchedTileNames(): List<String> = tileNames.ifEmpty { listOf(name.lowercase()) }

fun overlaidApps(builtIn: List<KnownApp>, local: String): List<KnownApp> {
    val entries = Json.parseToJsonElement(local.removePrefix("\uFEFF")).jsonArray.map { it.jsonObject }
    val written = entries.map { knownApp(JsonObject(mapOf("name" to JsonPrimitive("")) + it)) }
    requireUsableIds(written)
    val byId = builtIn.associateBy { it.id }
    val own = entries.zip(written).map { (entry, app) -> app.over(byId[app.id], entry) }
    val replaced = written.map { it.id }.toSet()
    val ids = written.flatMap { it.android + it.desktop + it.smtc }.toSet()
    val sites = written.flatMap { it.sites }.toSet()
    val windowClasses = written.flatMap { it.windowClasses }.toSet()
    val writtenById = written.associateBy { it.id }
    return (own + builtIn.filterNot { it.id in replaced }).map { app ->
        val kept = writtenById[app.id]
        app.copy(
            android = app.android.filter { it !in ids || it in kept?.android.orEmpty() },
            desktop = app.desktop.filter { it !in ids || it in kept?.desktop.orEmpty() },
            smtc = app.smtc.filter { it !in ids || it in kept?.smtc.orEmpty() },
            sites = app.sites.filter { it !in sites || it in kept?.sites.orEmpty() },
            windowClasses = app.windowClasses.filter { it !in windowClasses || it in kept?.windowClasses.orEmpty() },
        )
    }
}

private fun knownApp(entry: JsonObject): KnownApp = Json.decodeFromJsonElement(KnownApp.serializer(), entry)

private fun KnownApp.over(base: KnownApp?, entry: JsonObject): KnownApp {
    val fields = base?.let { Json.encodeToJsonElement(KnownApp.serializer(), it).jsonObject }.orEmpty()
    val app = knownApp(JsonObject(fields + entry))
    require(app.name.isNotBlank()) { "id \"$id\": a name is required" }
    val renamed = base != null && app.name != base.name && "tile_names" !in entry && app.tile != null
    return if (renamed) app.copy(tileNames = (base.matchedTileNames() + app.name.lowercase()).distinct()) else app
}

private fun requireUsableIds(apps: List<KnownApp>) {
    for (app in apps) {
        val lowerCase = listOf(app.id) + app.android + app.desktop + app.smtc + app.sites + app.tileNames +
            listOfNotNull(app.mprisPrefix, app.playerContains)
        require(lowerCase.all { it.isNotBlank() && it == it.lowercase() }) { "id \"${app.id}\": ids must be lower-case and not empty" }
        require(app.windowClasses.none(String::isBlank)) { "id \"${app.id}\": a window class is empty" }
    }
    val columns = listOf<(KnownApp) -> List<String>>(
        { listOf(it.id) },
        { it.android + it.desktop + it.smtc },
        { it.sites },
        { it.windowClasses },
        { it.tileNames },
    )
    for (column in columns) {
        val twice = apps.flatMap(column).groupBy { it }.filterValues { it.size > 1 }.keys
        require(twice.isEmpty()) { "duplicate ids: ${twice.joinToString()}" }
    }
}
