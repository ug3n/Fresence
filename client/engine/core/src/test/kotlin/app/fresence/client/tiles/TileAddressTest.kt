package app.fresence.client.tiles

import app.fresence.client.rpc.BoundedText
import app.fresence.client.rpc.BoundedTextFailure
import app.fresence.client.rpc.HttpsAddress
import fresence.content.v1.AllowedHost
import fresence.content.v1.FieldValue
import fresence.content.v1.TilePackage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val NOW = 1_766_400_000_000L
private const val KEY = "sk-live 0123/456"

private const val VIEW = """
tile({ name: 'T',
  settings: {
    nick: { type: 'text', label: 'Nick' },
    token: { type: 'key', label: 'Key' },
    units: { type: 'choice', label: 'Units', choices: ['c', 'f'], value: 'c' },
  },
  sample: { weather: { said: 'x' }, art: { said: 'y' } },
  render(t) { return { nodes: [text(String(t.data.weather.said), 0, 0, 12)] }; },
});
"""

private const val SOURCE = """
source({ needs: {
  weather: { uses: ['token', 'units'], every: '1h',
    url: s => 'https://weather.example.com/now?units=' + s.units + '&key=' + encodeURIComponent(s.token),
    headers: s => ({ 'X-Key': s.token, 'X-Seen': Object.keys(s).join() }),
    read: a => ({ said: a.said }) },
  art: { uses: ['nick'], every: '1h', url: s => 'https://art.example.org/of/' + s.nick, read: a => ({ said: a.said }) },
} });
"""

private val values: Map<String, JsonElement> = mapOf("nick" to JsonPrimitive("anna64"), "token" to JsonPrimitive(KEY), "units" to JsonPrimitive("f"))
private val allowed = listOf(AllowedHost("weather.example.com", listOf("token", "units")), AllowedHost("art.example.org", listOf("nick")))

private suspend fun declared(runner: TileRunner) = assertIs<TileResult.Ok<TileDeclaration>>(runner.describe(NOW)).value

private fun runner(source: String = SOURCE) = TileRunner("a", VIEW, source)

private suspend fun hostsOf(url: String): TileResult<Map<String, String>> {
    val runner = runner("source({ needs: { art: { uses: ['nick', 'units'], every: '1h', url: $url } } });")
    return runner.fixedHosts(declared(runner), NOW)
}

class TileAddressTest {
    @Test
    fun anInputGetsOnlyTheSettingsItNames() = runTest {
        val runner = runner()
        val asked = mutableListOf<TileAddress>()
        for (name in listOf("weather", "art")) {
            runner.answerOf(declared(runner), name, values, allowed, NOW) { "{}".also { _ -> asked += it } }
        }
        val (weather, art) = asked

        assertEquals(mapOf("X-Key" to KEY, "X-Seen" to "token,units"), weather.headers)
        assertEquals("https://art.example.org/of/anna64", art.url.toString())
        assertEquals(emptyMap(), art.headers)
    }

    @Test
    fun aHostThatASettingReachesIsRefused() = runTest {
        assertIs<TileResult.Failed>(hostsOf("s => 'https://' + s.nick + '.example.com/'"))
        assertIs<TileResult.Failed>(hostsOf("s => 'https://example.com' + s.nick"))
        assertIs<TileResult.Failed>(hostsOf("s => s.units === 'f' ? 'https://a.example.com/' : 'https://b.example.com/'"))
        assertIs<TileResult.Failed>(hostsOf("s => 'http://example.com/' + s.nick"))
        assertEquals(TileResult.Ok(mapOf("art" to "example.com")), hostsOf("s => 'https://example.com/users/' + s.nick + '?u=' + s.units"))
    }

    @Test
    fun nothingLeavesForAHostWithoutThePermissionForEverySetting() = runTest {
        val runner = runner("source({ needs: { art: { uses: ['nick'], every: '1h', url: s => 'https://example.com' + s.nick } } });")
        val declared = declared(runner)
        val asked = mutableListOf<TileAddress>()
        val grants = listOf(AllowedHost("example.com", listOf("nick")))

        for ((nick, held) in listOf("@evil.example/" to grants, "/me" to listOf(AllowedHost("example.com")), "/me" to emptyList())) {
            assertFailsWith<TileSourceFailure> {
                runner.answerOf(declared, "art", mapOf("nick" to JsonPrimitive(nick)), held, NOW) { "{}".also { _ -> asked += it } }
            }
        }

        assertEquals(emptyList(), asked)
    }

    @Test
    fun aKeyServesOneInputOnly() = runTest {
        val twice = SOURCE.replace("uses: ['nick']", "uses: ['nick', 'token']")

        val failed = assertIs<TileResult.Failed>(runner(twice).describe(NOW))

        assertEquals("needs.weather, art: the key \"token\" goes to one input only", assertIs<TileProblem.Thrown>(failed.problem).message)
    }

    @Test
    fun aKeyIsInNoDrawingLogOrPackage() = runTest {
        val runner = runner()
        val declared = declared(runner)
        var asked: TileAddress? = null

        val answer = runner.answerOf(declared, "weather", values, allowed, NOW) {
            asked = it
            """{"said": "$KEY at ${it.url}"}"""
        }
        val data = assertIs<TileResult.Ok<JsonObject>>(runner.read(answer, emptyList(), NOW, "weather")).value
        val drawing = runner.render(TileInput(2, 1, NOW, JsonObject(mapOf("weather" to data))))
        val failure = assertFailsWith<TileSourceFailure> {
            runner.answerOf(declared, "weather", values, allowed, NOW) { throw TileSourceFailure("no answer from ${it.url} with ${it.headers}") }
        }
        val packaged = TilePackage(code = VIEW.encodeUtf8(), source = SOURCE)

        for (shown in listOf(data, drawing, failure.message, asked, packaged)) {
            val text = shown.toString()
            assertNull(listOf(KEY, "0123%2F456", "0123/456").firstOrNull { it in text }, text)
        }
    }

    @Test
    fun aSettingNamedKeyIsReadAsItsText() {
        assertEquals(JsonPrimitive(KEY), FieldValue(key = KEY).toSettingJson())
    }

    @Test
    fun aRedirectNeverTakesTheHeadersToAnotherHost() = runTest {
        val asked = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            asked += url.toString()
            val to = if (url.encodedPath == "/one") "/two" else "https://evil.example/take"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(302).message("moved")
                .header("Location", to).body("".toResponseBody()).build()
        }.build()

        assertFailsWith<BoundedTextFailure> {
            val address = checkNotNull(HttpsAddress.of("https://example.com/one"))
            BoundedText(http, "test", maxBytes = 1024).fetchOfHost(address, mapOf("X-Key" to KEY), taken = false)
        }

        assertEquals(listOf("https://example.com/one", "https://example.com/two"), asked)
    }
}
