package app.fresence.client.integrations

import app.fresence.client.FakeHost
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val NEAREST_CITY = "/v2/nearest_city"
private const val INVALID_KEY = """{"status":"fail","data":{"message":"incorrect_api_key"}}"""
private const val LIMITED = """{"status":"fail","data":{"message":"call_limit_reached"}}"""

class KeyProvidersTest {
    private val host = FakeHost()
    private val checker = iqairChecker(OkHttpClient(), host.url)

    @AfterTest
    fun stop() = host.close()

    @Test
    fun aKeyIqairAcceptsIsOk() = runTest {
        host.serve(NEAREST_CITY, """{"status":"success","data":{"city":"Berlin"}}""")

        assertEquals(KeyAnswer.Ok(Unit), checker.check("good"))
        assertEquals(1, host.requests[NEAREST_CITY])
    }

    @Test
    fun anInvalidKeyIsRejectedWhetherTheAnswerCarriesA401OrOnlyTheMessage() = runTest {
        host.statuses[NEAREST_CITY] = 401
        assertEquals(KeyAnswer.Rejected, checker.check("bad"))

        host.statuses.clear()
        host.serve(NEAREST_CITY, INVALID_KEY)
        assertEquals(KeyAnswer.Rejected, checker.check("bad"))
    }

    @Test
    fun aRateLimitAnswerIsRateLimitedNotRejected() = runTest {
        host.statuses[NEAREST_CITY] = 429
        assertEquals(KeyAnswer.RateLimited, checker.check("busy"))

        host.statuses.clear()
        host.serve(NEAREST_CITY, LIMITED)
        assertEquals(KeyAnswer.RateLimited, checker.check("busy"))
    }

    @Test
    fun aServerErrorOrAnUnreachableHostFailsWithoutJudgingTheKey() = runTest {
        host.statuses[NEAREST_CITY] = 503
        assertIs<KeyAnswer.Failed>(checker.check("any"))

        host.close()
        assertIs<KeyAnswer.Failed>(checker.check("any"))
    }
}
