package app.fresence.client.tiles

import app.fresence.client.rpc.HttpsAddress
import app.fresence.client.rpc.formEncoded
import app.fresence.model.AccountContent
import app.fresence.model.scene.TileSettingField
import app.fresence.model.tileOrigin
import fresence.content.v1.AllowedHost
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.InputProblem
import fresence.content.v1.TileGrants
import fresence.content.v1.TilePlace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Duration

const val MAX_PRINTED_BYTES = 256 * 1024

private const val KEY_TYPE = "key"
private const val MASK = "***"
private const val LEAST_MASKED_CHARS = 4
private const val E4 = 10_000.0

/** Runs a line the user approved on this device and gives what it printed, at most [MAX_PRINTED_BYTES] of it. */
fun interface TileShell {
    suspend fun run(line: String, timeout: Duration): String
}

/** The data of a named input whose last read failed: what it gave before that, marked. */
internal fun failedInput(last: JsonObject = JsonObject(emptyMap())) = JsonObject(last + ("failed" to JsonPrimitive(true)))

/** `message` is for the agent and may quote the output of the source, so it is never logged. */
class TileSourceFailure(message: String, val status: Int = 0) : Exception(message)

@Serializable
class TileSetting(
    val type: String,
    val value: JsonPrimitive? = null,
    val choices: List<String> = emptyList(),
    val titles: List<String> = emptyList(),
    val label: String? = null,
    val hint: String = "",
    val unit: String = "",
    val min: Double? = null,
    val max: Double? = null,
    val friends: Boolean = false,
)

@Serializable
internal class MadeAddress(val url: String, val headers: Map<String, String> = emptyMap())

/** An address that passed the permission of its host. It prints no more than the host, the rest may hold a key. */
internal class TileAddress(val url: HttpsAddress, val headers: Map<String, String> = emptyMap()) {
    override fun toString() = "TileAddress(${url.hostPort})"
}

internal fun TileDeclaration.settingsFault(): String? {
    needs.forEach { (name, need) ->
        need.uses.firstOrNull { it !in settings }?.let { return "needs.$name.uses: there is no setting \"$it\"" }
    }
    val (key, users) = settings.filterValues { it.type == KEY_TYPE }.keys
        .map { key -> key to needs.filterValues { key in it.uses }.keys }
        .firstOrNull { it.second.size > 1 } ?: return null
    return "needs.${users.joinToString()}: the key \"$key\" goes to one input only"
}

internal fun TileDeclaration.settingDefaults(): Map<String, JsonElement> = settings.mapNotNull { (name, setting) -> setting.value?.let { name to it } }.toMap()

internal fun FieldValue.toSettingJson(): JsonElement? = number?.let(::JsonPrimitive)
    ?: (text ?: choice ?: key)?.let(::JsonPrimitive)
    ?: on?.let(::JsonPrimitive)
    ?: time?.let(::JsonPrimitive)
    ?: date?.let(::dateJson)
    ?: place?.let(::placeJson)

internal fun TileDeclaration.settingFields(stored: Map<String, FieldValue>): Map<String, FieldValue> =
    settings.mapNotNull { (name, setting) -> (stored[name]?.takeIf(setting::takes) ?: setting.field())?.let { name to it } }.toMap()

internal fun TileDeclaration.settingValues(stored: Map<String, FieldValue>): Map<String, JsonElement> =
    settingFields(stored).mapNotNull { (name, value) -> value.toSettingJson()?.let { name to it } }.toMap()

/** The fields the owner fills on this device; a picture has none yet. */
internal fun TileDeclaration.settingsShown(stored: Map<String, FieldValue>): List<TileSettingField> {
    val held = settingFields(stored)
    return settings.filterValues { it.type != "picture" }.map { (name, setting) ->
        TileSettingField(
            name = name,
            type = setting.type,
            label = setting.label ?: name,
            value = held[name],
            hint = setting.hint,
            unit = setting.unit,
            min = setting.min,
            max = setting.max,
            choices = setting.choices.zip(setting.titles).toMap(),
        )
    }
}

/** What the program may draw from: a key goes into an address only. */
internal fun TileDeclaration.drawnSettings(stored: Map<String, FieldValue>) = JsonObject(settingValues(stored).filterKeys { settings[it]?.type != KEY_TYPE })

internal fun TileDeclaration.usedSettings(need: TileNeed, stored: Map<String, FieldValue>): Map<String, FieldValue> =
    settingFields(stored).filterKeys { it in need.uses }

internal fun TileSetting.takes(value: FieldValue) = when (type) {
    "number" -> value.number != null
    "switch" -> value.on != null
    "time" -> value.time != null
    "choice" -> value.choice in choices
    "date" -> value.date != null
    "place" -> value.place != null
    "picture" -> value.picture != null
    KEY_TYPE -> value.key != null
    else -> value.text != null
}

private fun TileSetting.field(): FieldValue? {
    val held = value ?: return null
    return when (type) {
        "number" -> FieldValue(number = held.doubleOrNull)
        "switch" -> FieldValue(on = held.booleanOrNull)
        "time" -> FieldValue(time = held.intOrNull)
        "choice" -> FieldValue(choice = held.content)
        else -> FieldValue(text = held.content)
    }
}

internal fun TileSourceFailure.problem() = if (status == 0) InputProblem.INPUT_PROBLEM_UNREACHABLE else InputProblem.INPUT_PROBLEM_STATUS

private fun dateJson(date: Date) = buildJsonObject {
    put("year", date.year)
    put("month", date.month)
    put("day", date.day)
}

private fun placeJson(place: TilePlace) = buildJsonObject {
    put("name", place.name)
    put("lat", place.lat_e4 / E4)
    put("lon", place.lon_e4 / E4)
}

private fun TileDeclaration.keysIn(values: Map<String, JsonElement>): List<String> = values
    .filterKeys { settings[it]?.type == KEY_TYPE }
    .map { it.value.jsonPrimitive.content }
    .filter { it.length >= LEAST_MASKED_CHARS }

private fun String.without(keys: List<String>): String = keys.flatMap(::formsOf).fold(this) { text, key -> text.replace(key, MASK) }

private fun formsOf(key: String): List<String> {
    val encoded = formEncoded(key)
    val quoted = JsonPrimitive(key).toString().removeSurrounding("\"")
    return listOf(key, encoded, encoded.replace("+", "%20"), quoted)
}

private fun TileSetting.sample(round: Int): JsonElement {
    val first = round == 0
    // The second text moves the host wherever the program lets a setting reach it.
    val text = if (first) "one" else ".two@three.invalid"
    return when (type) {
        "number" -> JsonPrimitive(if (first) 1 else 7919)
        "switch" -> JsonPrimitive(!first)
        "choice" -> JsonPrimitive(choices.getOrNull(round % choices.size.coerceAtLeast(1)) ?: text)
        "time" -> JsonPrimitive(if (first) 0 else 1439)
        "date" -> dateSample(first)
        "place" -> placeSample(text, first)
        "picture" -> pictureSample(text)
        else -> JsonPrimitive(text)
    }
}

private fun dateSample(first: Boolean) = buildJsonObject {
    put("year", if (first) 2001 else 2037)
    put("month", if (first) 1 else 11)
    put("day", if (first) 2 else 28)
}

private fun placeSample(name: String, first: Boolean) = buildJsonObject {
    put("name", name)
    put("lat", if (first) 0 else 55)
    put("lon", if (first) 0 else 82)
}

private fun pictureSample(name: String) = buildJsonObject {
    put("picture", name)
    put("w", 1)
    put("h", 1)
}

/**
 * The host of each address of the program, by input name. Two sets of values, and every choice, have to give the same
 * scheme and host.
 */
internal suspend fun TileRunner.fixedHosts(declared: TileDeclaration, now: Long): TileResult<Map<String, String>> {
    val hosts = declared.needs.filterValues { it.url != null }.map { (name, need) ->
        val used = need.uses.mapNotNull { key -> declared.settings[key]?.let { key to it } }
        val rounds = maxOf(2, used.maxOfOrNull { it.second.choices.size } ?: 0)
        val seen = (0 until rounds).map { round ->
            val made = if (need.asks) {
                when (val made = address(name, used.associate { (key, setting) -> key to setting.sample(round) }, now)) {
                    is TileResult.Failed -> return made
                    is TileResult.Ok -> made.value.url
                }
            } else {
                need.url.orEmpty()
            }
            HttpsAddress.of(made)?.takeUnless { it.namesUser }?.hostPort
        }
        val host = seen.first()?.takeIf { first -> seen.all { it == first } }
            ?: return TileResult.Failed(TileProblem.Thrown("needs.$name.url: https with a host that no setting changes", null, SOURCE_FILE))
        name to host
    }
    return TileResult.Ok(hosts.toMap())
}

/** What the addresses of a program send and where, one entry a host; `hosts` are its `fixedHosts`. */
internal fun TileDeclaration.sentTo(hosts: Map<String, String>): List<AllowedHost> =
    emptyList<AllowedHost>().joined(hosts.map { (input, host) -> AllowedHost(host = host, settings = needs.getValue(input).uses) })

internal fun List<AllowedHost>.allows(sent: AllowedHost) = any { it.host == sent.host && it.settings.containsAll(sent.settings) }

internal fun List<AllowedHost>.joined(more: Collection<AllowedHost>): List<AllowedHost> =
    (this + more).groupBy { it.host }.values.map { same -> same.first().copy(settings = same.flatMap { it.settings }.distinct()) }

/** A copy a saved card made has the permissions of the tile it was made from until it gets its own. */
internal fun AccountContent.allowedHosts(tile: String): List<AllowedHost> = decidedHosts(tile).orEmpty()

/** Null when nothing was ever decided for the tile, as for one stored before there were permissions. */
internal fun AccountContent.decidedHosts(tile: String): List<AllowedHost>? = (tile_grants[tile] ?: tile_grants[tile.tileOrigin])?.hosts

internal fun AccountContent.allowing(tile: String, hosts: List<AllowedHost>): AccountContent {
    val grants = (tile_grants[tile] ?: TileGrants()).copy(hosts = allowedHosts(tile).joined(hosts))
    return copy(tile_grants = tile_grants + (tile to grants))
}

/**
 * Allows the first hosts of a tile, null for one whose hosts are not known. With a host allowed before or a setting typed
 * the owner is asked instead: a new program must not choose where a typed key goes.
 */
internal fun AccountContent.allowingFirst(tile: String, declared: TileDeclaration, hosts: List<AllowedHost>?): AccountContent {
    val decided = listOf(tile, tile.tileOrigin).any {
        tile_grants[it]?.hosts.orEmpty().isNotEmpty() || tile_setups[it]?.settings.orEmpty().isNotEmpty()
    }
    val sendsNothing = hosts.isNullOrEmpty() && declared.settings.isEmpty()
    return if (hosts == null || decided || sendsNothing) this else allowing(tile, hosts)
}

/**
 * The answer of the address of an input, every key in it masked. Nothing leaves for a host that [allowed] does not let
 * have each setting the input uses. A failure never quotes a key.
 */
internal suspend fun TileRunner.answerOf(
    declared: TileDeclaration,
    name: String,
    values: Map<String, JsonElement>,
    allowed: List<AllowedHost>,
    now: Long,
    ask: suspend (TileAddress) -> String,
): String {
    val need = declared.needs.getValue(name)
    need.uses.firstOrNull { it !in values }?.let { throw TileSourceFailure("the setting \"$it\" has no value") }
    val used = values.filterKeys { it in need.uses }
    val keys = declared.keysIn(used)
    val made = if (need.asks) {
        when (val made = address(name, used, now)) {
            is TileResult.Failed -> throw TileSourceFailure("the address could not be made: ${made.problem.describe().without(keys)}")
            is TileResult.Ok -> made.value
        }
    } else {
        MadeAddress(need.url.orEmpty())
    }
    val url = HttpsAddress.of(made.url) ?: throw TileSourceFailure("only https:// is allowed")
    if (!allowed.allows(AllowedHost(host = url.hostPort, settings = need.uses))) throw TileSourceFailure("${url.hostPort} is not allowed for this input")
    return try {
        ask(TileAddress(url, made.headers)).without(keys)
    } catch (e: TileSourceFailure) {
        throw TileSourceFailure(e.message.orEmpty().without(keys), e.status)
    }
}
