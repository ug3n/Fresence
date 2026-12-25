package app.fresence.client.pushed

import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.Stores
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Fraction
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Widget
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.junit.runner.RunWith
import java.io.File
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val key = SecretKeySpec(ByteArray(32) { 7 }, "AES")
private val device = DeviceId("this".encodeUtf8())
private val room = RoomId("room".encodeUtf8())
private val other = RoomId("other".encodeUtf8())

private fun text(value: String, subtext: String = "") = Value(text = TextValue(text = value, subtext = subtext))

private fun cardWith(vararg refs: ElementRef) =
    Card(layout = Layout(detail = refs.map { Widget(place = Place(cols = 2, rows = 1), measure = MeasureTile(ref = it)) }))

@RunWith(SeededRunner::class)
class PushedValuesTest {
    private val dir = tempDir()
    private var account: PushedAccount? = PushedAccount(AccountContent(), device, emptySet(), Privacy())

    private fun TestScope.open(): PushedValues {
        val env = testEnv()
        return PushedValues(env, Stores.open(env, dir) { key }.pushed, ServerClock(TestClock(testScheduler))) { account }
    }

    private suspend fun PushedValues.refuses(name: String, value: Value = text("x"), ttl: Duration = 1.hours): PushedFailure =
        assertFailsWith<PushedValueException> { set(name, value, ttl) }.failure

    @Test
    fun aValueSurvivesARestartEncrypted() = runTest {
        open().set("build", text("passed-secretly"), 2.minutes)

        val held = open().values.value.getValue("build")

        assertEquals(text("passed-secretly"), held.value)
        assertEquals(2.minutes, checkNotNull(held.expiresAt) - held.setAt)
        assertFalse(String(File(dir, "pushed.pb").readBytes(), Charsets.ISO_8859_1).contains("passed-secretly"))
    }

    @Test
    fun aLifetimeOfZeroNeverExpires() = runTest {
        val pushed = open()
        pushed.set("build", text("passed"), Duration.ZERO)

        assertEquals(null, open().values.value.getValue("build").expiresAt)
    }

    @Test
    fun aNameIsShortLowercase() = runTest {
        val pushed = open()

        for (bad in listOf("", "Build", "a b", "cpu.load", "x".repeat(33))) assertEquals(PushedFailure.INVALID_NAME, pushed.refuses(bad))
        pushed.set("a-b_1" + "x".repeat(27), text("ok"), 1.hours)
    }

    @Test
    fun anOversizedOrMalformedValueIsRefused() = runTest {
        val pushed = open()

        val bad = listOf(
            text("x".repeat(201)),
            text("ok", "ы".repeat(101)),
            Value(),
            Value(fraction = Fraction(fill = 1.5f)),
            Value(fraction = Fraction(parts = List(257) { 0f })),
        )
        for (value in bad) assertEquals(PushedFailure.INVALID_VALUE, pushed.refuses("build", value))
        assertEquals(emptyMap(), pushed.values.value)
        pushed.set("build", text("x".repeat(200), "ы".repeat(100)), 1.hours)
    }

    @Test
    fun aSixtyFifthNameIsOneTooMany() = runTest {
        val pushed = open()
        repeat(64) { pushed.set("n$it", text("x"), 1.hours) }

        assertEquals(PushedFailure.TOO_MANY_NAMES, pushed.refuses("one-more"))
        pushed.set("n0", text("again"), 1.hours)
    }

    @Test
    fun clearRemovesAValueAndRefusesAnUnknownName() = runTest {
        val pushed = open()
        pushed.set("build", text("x"), 1.hours)

        pushed.clear("build")

        assertEquals(emptyMap(), open().values.value)
        assertEquals(PushedFailure.UNKNOWN_NAME, assertFailsWith<PushedValueException> { pushed.clear("build") }.failure)
    }

    @Test
    fun anExpiredValueIsNotListedEvenBeforeItIsDropped() = runTest {
        val pushed = open()
        pushed.set("pulse", text("72"), 1.minutes)
        pushed.set("build", text("passed"), Duration.ZERO)
        assertEquals(listOf("build", "pulse"), pushed.live().map { it.name })

        testScheduler.advanceTimeBy(2.minutes)

        assertEquals(listOf("build"), pushed.live().map { it.name })
    }

    @Test
    fun withNoAccountNothingIsTaken() = runTest {
        account = null
        val pushed = open()

        assertEquals(PushedFailure.NO_ACCOUNT, assertFailsWith<PushedValueException> { pushed.live() }.failure)
        assertEquals(PushedFailure.NO_ACCOUNT, pushed.refuses("build"))
        assertEquals(PushedFailure.NO_ACCOUNT, assertFailsWith<PushedValueException> { pushed.clear("build") }.failure)
    }

    @Test
    fun startOverLeavesNoPushedValue() = runTest {
        open().set("build", text("x"), Duration.ZERO)

        Stores.eraseAccount(dir)

        assertEquals(emptyMap(), open().values.value)
    }

    @Test
    fun theReplyTellsWhetherACardHasTheTileAndIncognitoHidesIt() = runTest {
        val pushed = open()
        assertEquals(PushReply(onCard = false, hidden = false), pushed.set("build", text("x"), 1.hours))

        val elsewhere = cardWith(ElementRef(element = "set_build", device = "that".encodeUtf8()))
        account = PushedAccount(AccountContent(main_card = elsewhere), device, setOf(room), Privacy())
        assertEquals(PushReply(onCard = false, hidden = false), pushed.reach("build"))

        val here = cardWith(ElementRef(element = "set_build", device = device.bytes))
        val content = AccountContent(main_card = here, room_cards = mapOf(other.bytes.hex() to Card(layout = Layout())))
        account = PushedAccount(content, device, setOf(room, other), Privacy(hiddenRooms = setOf(other)))
        assertEquals(PushReply(onCard = true, hidden = false), pushed.reach("build"))

        account = PushedAccount(content, device, setOf(room, other), Privacy(hiddenRooms = setOf(room)))
        assertEquals(PushReply(onCard = true, hidden = true), pushed.reach("build"))

        account = PushedAccount(AccountContent(), device, setOf(room), Privacy(incognito = true))
        assertEquals(PushReply(onCard = false, hidden = true), pushed.reach("build"))
    }
}
