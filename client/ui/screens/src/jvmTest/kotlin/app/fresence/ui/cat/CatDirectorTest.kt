package app.fresence.ui.cat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import app.fresence.card.cat.CatAct
import app.fresence.card.cat.CatCard
import app.fresence.card.cat.CatHost
import app.fresence.card.cat.CatOffer
import app.fresence.card.cat.CatPace
import app.fresence.card.cat.CatReason
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.local.v1.Config
import fresence.local.v1.RoomCat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val LongCalm = 30.minutes
private val Baseline = 4.seconds

private object Eager : Random() {
    override fun nextBits(bitCount: Int): Int = 0

    override fun nextDouble(): Double = 1.0 - 1e-15
}

private class FakePage : CatPage {
    override var room by mutableStateOf("friends")
    override var watched by mutableStateOf(true)
    override var attended by mutableStateOf(true)
    override var busy by mutableStateOf(false)
    override var calm by mutableStateOf(true)
    override var presses by mutableIntStateOf(0)
    override var pressedAt by mutableStateOf(Offset.Zero)
}

private class FakeCard(online: Boolean) : CatCard {
    override var online by mutableStateOf(online)
}

private class FakeCat : CatHost {
    val played = mutableListOf<CatAct>()
    var playedOn: CatCard? = null
    var disturbed = 0
    val noticed = mutableListOf<Offset>()
    var seated = true
    val friend = FakeCard(false)

    override var out by mutableStateOf(false)
    override val friends = listOf<CatCard>(FakeCard(true), friend)
    override var headPresses by mutableIntStateOf(0)

    override fun offers(on: CatCard?): List<CatOffer> = if (seated) CatAct.entries.map { Offer(it, on) } else emptyList()

    override fun notice(press: Offset) {
        noticed += press
    }

    override fun disturb() {
        disturbed++
    }

    override fun sendAway() {
        out = false
    }

    private inner class Offer(override val act: CatAct, private val on: CatCard?) : CatOffer {
        override val reason = if (act == CatAct.WAKE) CatReason.CAME_ONLINE else CatReason.QUIET
        override val particular = act != CatAct.TAPS

        override fun play(): Boolean {
            played += act
            playedOn = on
            out = true
            return true
        }
    }
}

private class FixedScale(override val scaleFactor: Float) : MotionDurationScale

private class Switchable(sample: SampleAgent) : Agent by sample {
    override val model = MutableStateFlow(sample.model.value)
    var refuses = false

    fun change(edit: (AppModel) -> AppModel) {
        model.value = edit(model.value)
    }

    override suspend fun editConfig(edit: (Config) -> Config) {
        if (refuses) throw ClientError.Offline
        change { it.copy(config = edit(it.config)) }
    }
}

class CatDirectorTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = Switchable(SampleAgent(clock, sampleModel(clock.now(), sampleConfig().copy(room_cat = RoomCat()))))
    private val page = FakePage()
    private val cat = FakeCat()
    private val visits get() = agent.model.value.config.room_cat!!.visits

    private fun directed(random: Random = Random(1), scale: Float? = null, pace: CatPace = CatPace.Rare, test: suspend TestScope.(Job) -> Unit) =
        runTestOnMain {
            val following = launch(scale?.let(::FixedScale) ?: EmptyCoroutineContext) { CatDirector(agent, clock, random).follow(cat, page, pace) }
            runCurrent()
            test(following)
            following.cancel()
        }

    private fun TestScope.wait(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun TestScope.now(change: () -> Unit) {
        Snapshot.withMutableSnapshot(change)
        runCurrent()
    }

    private fun TestScope.goesHome() = now { cat.out = false }

    private fun TestScope.touches() {
        now { page.calm = false }
        now { page.calm = true }
    }

    private fun TestScope.connection(to: Connection) {
        agent.change { it.copy(connection = to) }
        runCurrent()
    }

    @Test
    fun theCatComesToACalmRoomAndTheVisitIsWrittenDown() = directed {
        wait(LongCalm)

        assertEquals(1, cat.played.size)
        assertEquals(listOf(cat.played.single().id), visits.map { it.scene })
    }

    @Test
    fun aRestartKeepsTheRest() = directed { first ->
        wait(LongCalm)
        goesHome()
        first.cancel()

        val again = launch { CatDirector(agent, clock, Random(2)).follow(cat, page) }
        wait(LongCalm)
        assertEquals(1, cat.played.size)

        clock.advance(4.hours)
        touches()
        wait(LongCalm)
        assertEquals(2, cat.played.size)
        again.cancel()
    }

    @Test
    fun theSameSceneDoesNotComeTwiceInARow() = directed {
        repeat(3) {
            wait(LongCalm)
            goesHome()
            clock.advance(5.hours)
            touches()
        }

        assertEquals(3, cat.played.size)
        cat.played.zipWithNext().forEach { (before, after) -> assertNotEquals(before, after) }
    }

    @Test
    fun atTheFrequentPaceTheCatComesWithinSecondsAndAgainAfterAMinute() = directed(pace = CatPace.Often) {
        wait(5.seconds)
        assertEquals(1, cat.played.size)

        goesHome()
        touches()
        wait(5.seconds)
        assertEquals(1, cat.played.size)

        clock.advance(1.minutes)
        touches()
        wait(5.seconds)
        assertEquals(2, cat.played.size)
    }

    @Test
    fun theCatStaysAwayWhileThePageMoves() {
        page.busy = true
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun theCatStaysAwayWhileThePersonTouchesThePage() {
        page.calm = false
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun touchesDoNotPutTheVisitOff() = directed(pace = CatPace.Often) {
        page.calm = false
        repeat(4) {
            wait(1.seconds)
            touches()
            assertEquals(if (it < 3) 0 else 1, cat.played.size)
            now { page.calm = false }
        }
    }

    @Test
    fun theCatStaysAwayFromARoomLeftAlone() {
        page.attended = false
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun theCatStaysAwayWhileNobodyWatches() {
        page.watched = false
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun aRoomWithNoSeatLeavesNoVisitBehind() {
        cat.seated = false
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), visits)
        }
    }

    @Test
    fun aVisitThatCouldNotBeWrittenDoesNotHappen() {
        agent.refuses = true
        directed {
            wait(LongCalm)
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun theCatDoesNotComeWithAnimationsOff() = directed(scale = 0f) {
        wait(LongCalm)
        assertEquals(emptyList(), cat.played)
    }

    @Test
    fun switchingTheCatOffSendsItAwayAtOnce() = directed {
        wait(LongCalm)
        assertTrue(cat.out)

        agent.change { it.copy(config = it.config.copy(room_cat = it.config.room_cat!!.copy(off = true))) }
        runCurrent()
        assertFalse(cat.out)

        clock.advance(5.hours)
        touches()
        wait(LongCalm)
        assertEquals(1, cat.played.size)
    }

    @Test
    fun aFriendComingOnlineBringsTheCatToTheirCard() {
        page.calm = false
        directed(Eager) {
            wait(Baseline)
            now { cat.friend.online = true }
            assertEquals(emptyList(), cat.played)

            now { page.calm = true }
            assertEquals(listOf(CatAct.WAKE), cat.played)
            assertEquals<CatCard?>(cat.friend, cat.playedOn)
        }
    }

    @Test
    fun aFriendGoneAgainBeforeThePageIsCalmIsNotGreeted() {
        page.calm = false
        directed(Eager) {
            wait(Baseline)
            now { cat.friend.online = true }
            now { cat.friend.online = false }
            now { page.calm = true }
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun aQuietVisitNeverGreetsAFriend() = directed {
        repeat(12) {
            wait(LongCalm)
            goesHome()
            clock.advance(7.hours)
            touches()
        }

        assertTrue(cat.played.size > 3, "the cat came ${cat.played.size} times")
        assertFalse(CatAct.WAKE in cat.played)
    }

    @Test
    fun aFriendWhoCameOnlineAWhileAgoIsNotNews() {
        page.calm = false
        directed(Eager) {
            wait(Baseline)
            now { cat.friend.online = true }
            wait(11.seconds)
            now { page.calm = true }
            assertEquals(emptyList(), cat.played)
        }
    }

    private fun notNewsAfter(start: TestScope.() -> Unit) {
        page.calm = false
        directed(Eager) {
            start()
            wait(1.seconds)
            now { cat.friend.online = true }
            wait(Baseline)
            now { page.calm = true }
            assertEquals(emptyList(), cat.played)
        }
    }

    @Test
    fun aFriendFoundOnlineOnOpeningTheRoomIsNotNews() = notNewsAfter {}

    @Test
    fun aFriendFoundOnlineAfterARoomSwitchIsNotNews() = notNewsAfter {
        wait(Baseline)
        now { page.room = "office" }
    }

    @Test
    fun aFriendFoundOnlineAfterAReconnectIsNotNews() = notNewsAfter {
        wait(Baseline)
        connection(Connection.Connecting)
        connection(Connection.Connected)
    }

    @Test
    fun aFriendFoundOnlineOnComingBackToTheWindowIsNotNews() = notNewsAfter {
        wait(Baseline)
        now { page.watched = false }
        now { page.watched = true }
    }

    @Test
    fun theCatNoticesAPressBesideItsHeadAndIsNotDisturbed() = directed {
        now {
            page.presses++
            cat.headPresses++
        }
        assertEquals(emptyList(), cat.noticed)

        now {
            page.pressedAt = Offset(40f, 60f)
            page.presses++
        }
        assertEquals(listOf(Offset(40f, 60f)), cat.noticed)
        assertEquals(0, cat.disturbed)
    }

    @Test
    fun movementOnThePageDisturbsTheCatAndLosingTheFocusDoesNot() = directed {
        now { page.watched = false }
        assertEquals(0, cat.disturbed)

        now { page.busy = true }
        assertEquals(1, cat.disturbed)
    }
}
