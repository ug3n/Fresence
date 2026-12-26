package app.fresence.client.rpc

import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_UNLINKED
import app.fresence.model.SERVER_LIMITS
import app.fresence.model.wire
import fresence.errors.v1.ErrorReason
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
    """\bretryAfter\("[^"]*",\s*([\w.]+)""",
    """RateLimitedError\{Reason:\s*([\w.]+)""",
    """\btusRefusal\(([\w.]+),.*http\.Status(?:TooManyRequests|RequestEntityTooLarge)\)""",
    """http\.Error\(\w+,\s*platform\.WireReason\(([\w.]+)\),\s*http\.Status(?:TooManyRequests|RequestEntityTooLarge)\)""",
    """\b(errorsv1\.ErrorReason_ERROR_REASON_(?:ACCOUNT_UNLINKED|REGISTRATION_INTEGRITY_UNAVAILABLE))\b""",
).map(::Regex)

private val refusalMarker = Regex("""CodeResourceExhausted|http\.Status(?:TooManyRequests|RequestEntityTooLarge)""")

private const val GO_REASON = "errorsv1.ErrorReason_"

// Variables of a helper that passes a reason on; its callers match a form of their own.
private val passedOn = setOf("reason", "limited.Reason")

// Downloads are read by their status alone.
private val readByStatus = setOf(ErrorReason.ERROR_REASON_RELEASE_DOWNLOAD_RATE_LIMITED, ErrorReason.ERROR_REASON_MEDIA_DOWNLOAD_RATE_LIMITED)

private fun serverReasons(): Set<String> {
    val sources = File(SERVER).walkTopDown().filter { it.extension == "go" && !it.name.endsWith("_test.go") }.toList()
    assertTrue(sources.isNotEmpty(), "no Go sources under $SERVER")
    val reasons = mutableSetOf<ErrorReason>()
    for (source in sources) {
        val text = source.readText()
        val matches = refusalForms.flatMap { it.findAll(text).toList() }
        for (marker in refusalMarker.findAll(text)) {
            assertTrue(matches.any { marker.range.first in it.range }, "$source: a limit refusal in a shape this test cannot read")
        }
        for (token in matches.map { it.groupValues[1] }.filterNot { it in passedOn }) {
            assertTrue(token.startsWith(GO_REASON), "$source: $token is no reason of the contract")
            reasons += ErrorReason.valueOf(token.removePrefix(GO_REASON))
        }
    }
    return (reasons - readByStatus).map { it.wire }.toSet()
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
