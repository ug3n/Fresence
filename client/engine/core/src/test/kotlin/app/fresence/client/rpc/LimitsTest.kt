package app.fresence.client.rpc

import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.SERVER_LIMITS
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SERVER = "../../../server"

// The shapes the server writes a limit refusal in; the first group names the reason.
private val refusalForms = listOf(
    """connect\.CodeResourceExhausted,\s*(?:"[^"]*"|message),\s*([\w.]+)""",
    """connect\.Code\w+,\s*"[^"]*",\s*([\w.]+),\s*meta\)""",
    """\bretryAfter\("[^"]*",\s*(\w+)""",
    """RateLimitedError\{Reason:\s*([\w.]+)""",
    """tus\.NewError\(([^,]+),.*http\.Status(?:TooManyRequests|RequestEntityTooLarge)\)""",
    """http\.Error\(\w+,\s*("\w+"),\s*http\.Status(?:TooManyRequests|RequestEntityTooLarge)\)""",
    """\b(ReasonAccountUnlinked)\b""",
).map(::Regex)

private val refusalMarker = Regex("""CodeResourceExhausted|http\.Status(?:TooManyRequests|RequestEntityTooLarge)""")
private val reasonConstant = Regex("""\b([Rr]eason\w+)\s*=\s*"(\w+)"""")

// Variables of a helper that passes a reason on; its callers match a form of their own.
private val passedOn = setOf("reason", "limited.Reason")

// Downloads are read by their status alone.
private val readByStatus = setOf("release_download_rate_limited", "media_download_rate_limited")

private class GoSource(val file: File) {
    val text = file.readText()
}

private fun serverReasons(): Set<String> {
    val sources = File(SERVER).walkTopDown().filter { it.extension == "go" && !it.name.endsWith("_test.go") }.map(::GoSource).toList()
    assertTrue(sources.isNotEmpty(), "no Go sources under $SERVER")
    val constants = sources
        .flatMap { source -> reasonConstant.findAll(source.text).map { Triple(it.groupValues[1], source.file.parentFile, it.groupValues[2]) } }
        .groupBy { it.first }
    val reasons = mutableSetOf<String>()
    for (source in sources) {
        val matches = refusalForms.flatMap { it.findAll(source.text).toList() }
        for (marker in refusalMarker.findAll(source.text)) {
            assertTrue(matches.any { marker.range.first in it.range }, "${source.file}: a limit refusal in a shape this test cannot read")
        }
        for (token in matches.map { it.groupValues[1].trim() }.filterNot { it in passedOn }) {
            if (token.startsWith('"')) {
                reasons += token.trim('"')
                continue
            }
            val declared = constants[token.substringAfterLast('.')].orEmpty()
            val value = declared.firstOrNull { it.second == source.file.parentFile }?.third ?: declared.map { it.third }.distinct().singleOrNull()
            reasons += requireNotNull(value) { "${source.file}: no single value of $token" }
        }
    }
    return reasons - readByStatus
}

class LimitsTest {
    @Test
    fun `every limit the server refuses with is classified`() {
        assertEquals(serverReasons().sorted(), SERVER_LIMITS.keys.sorted())
    }

    @Test
    fun `a full room log is the room's and a full server is the server's`() {
        assertEquals(LimitKind(LimitPasses.WhenFreed, LimitOwner.Room), ClientError.Limit("room_log_quota", null).limitKind())
        assertEquals(LimitKind(LimitPasses.WhenFreed, LimitOwner.Server), ClientError.Limit("room_log_server_quota", null).limitKind())
        assertEquals(LimitKind(LimitPasses.WhenFreed, LimitOwner.Account), ClientError.Limit("account_log_quota", null).limitKind())
    }

    @Test
    fun `an unlinked account is a limit of the account and another denial is none`() {
        assertEquals(LimitOwner.Account, ClientError.NotAllowed(REASON_ACCOUNT_UNLINKED, "room_log").limitKind()?.owner)
        assertNull(ClientError.NotAllowed("forbidden").limitKind())
        assertNull(ClientError.Offline.limitKind())
    }

    @Test
    fun `an unknown limit waits only as long as the server said`() {
        val told = ClientError.Limit("some_new_quota", 2.seconds)
        val silent = ClientError.Limit("some_new_quota", null)
        assertEquals(LimitKind(LimitPasses.AfterWait, owner = null), told.limitKind())
        assertEquals(LimitKind(LimitPasses.Never, owner = null), silent.limitKind())
        assertTrue(told.clears())
        assertTrue(!silent.clears())
    }
}
