package app.fresence.client.rooms

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.runtime.CoreClock
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import fresence.local.v1.OpenJoin
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val ASKED_AT = com.squareup.wire.Instant.ofEpochSecond(1_000)
private val GROUP_ID = "room".encodeUtf8()
private val ANN = "ann".encodeUtf8()
private val CAT = "cat".encodeUtf8()

private class SetClock : CoreClock {
    var sinceAsk = Duration.ZERO

    override fun now() = Instant.fromEpochSeconds(1_000) + sinceAsk

    override fun monotonic() = sinceAsk
}

private fun askOf(inviter: ByteString, withdrawn: Boolean = false) =
    OpenJoin(group_id = GROUP_ID, inviter_account = inviter, asked_at = ASKED_AT, withdrawn = withdrawn)

class AskedInvitersTest {
    private val key = aesKey()
    private val file = File(tempDir(), "mls.db")
    private val store = open()
    private val clock = SetClock()
    private val asked = AskedInviters(store, clock)

    private fun open() = MlsStore(file, AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger())

    private fun ask(inviter: ByteString) = store.writeRows(listOf(asked.asking(GROUP_ID, askOf(inviter), replaced = null)))

    private fun ended(open: OpenJoin? = null) = asked.of(GROUP_ID, open).associate { it.account to it.ended }

    @Test
    fun theFirstInviterIsStillExpectedAfterARestart() {
        ask(ANN)
        ask(CAT)
        store.close()

        val restarted = AskedInviters(open(), clock)

        assertEquals(listOf(ANN, CAT), restarted.of(GROUP_ID, askOf(CAT)).map { it.account })
    }

    @Test
    fun aLinkResentAfterALaterOneKeepsTheLaterInviterExpected() {
        ask(ANN)
        ask(CAT)

        store.writeRows(listOf(asked.asking(GROUP_ID, askOf(ANN), replaced = askOf(CAT))))

        assertEquals(mapOf(ANN to false, CAT to false), ended())
    }

    @Test
    fun anAskExpiresAfterTheLongestLifeOfAnInviteAndAWelcome() {
        ask(ANN)

        clock.sinceAsk = 119.days
        assertEquals(mapOf(ANN to false), ended())
        clock.sinceAsk = 120.days
        assertEquals(emptyMap(), ended())
    }

    @Test
    fun aClockJumpKeepsTheInviterOfTheOpenJoin() {
        ask(ANN)
        ask(CAT)

        clock.sinceAsk = 200.days

        assertEquals(mapOf(CAT to false), ended(askOf(CAT)))
    }

    @Test
    fun anOpenJoinKeptWithoutTheRowIsAskedAsItStands() {
        assertEquals(mapOf(ANN to false), ended(askOf(ANN)))
        assertEquals(mapOf(ANN to true), ended(askOf(ANN, withdrawn = true)))
    }

    @Test
    fun askingAgainMakesOnlyThatInviterLive() {
        ask(ANN)
        ask(CAT)
        store.writeRows(listOf(asked.ended(GROUP_ID)))

        ask(ANN)

        assertEquals(mapOf(ANN to false, CAT to true), ended())
    }
}
