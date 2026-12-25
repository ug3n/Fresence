package app.fresence.ui.room.sticker

import app.fresence.ui.room.sticker.PileEvent.Dismissed
import app.fresence.ui.room.sticker.PileEvent.FadeArrived
import app.fresence.ui.room.sticker.PileEvent.FadeInterrupted
import app.fresence.ui.room.sticker.PileEvent.TearAnswered
import app.fresence.ui.room.sticker.PileEvent.TearFaded
import app.fresence.ui.room.sticker.PileEvent.TearSequenced
import app.fresence.ui.room.sticker.PileEvent.TearStarted
import app.fresence.ui.room.sticker.PileState.Closed
import app.fresence.ui.room.sticker.PileState.Closing
import app.fresence.ui.room.sticker.PileState.Open
import app.fresence.ui.room.sticker.on
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PileStateTest {
    private val a = "a".encodeUtf8()
    private val b = "b".encodeUtf8()
    private val c = "c".encodeUtf8()

    private val rest = Tears()
    private val flyingA = TornNote(a)
    private val answeredA = TornNote(a, answered = true)
    private val fadedA = TornNote(a, airborne = false)
    private val fadedB = TornNote(b, airborne = false)

    private val tearing = Tears(listOf(flyingA), sequencing = true)
    private val waiting = Tears(listOf(fadedA, fadedB))

    private val states: List<PileState> = listOf(
        Open(),
        Open(tearing),
        Open(waiting),
        Closing(rest),
        Closing(tearing, attempt = 1),
        Closed(),
        Closed(waiting),
    )

    private val events: List<PileEvent> = listOf(
        TearStarted(c),
        TearAnswered(a, ok = true),
        TearAnswered(a, ok = false),
        TearFaded(a),
        TearSequenced,
        Dismissed,
        FadeInterrupted,
        FadeArrived,
    )

    private val startedAlone = Tears(listOf(TornNote(c)), sequencing = true)
    private val answeredSequencing = Tears(listOf(answeredA), sequencing = true)
    private val refusedSequencing = Tears(sequencing = true)
    private val fadedSequencing = Tears(listOf(fadedA), sequencing = true)
    private val sequenced = Tears(listOf(flyingA))
    private val answeredWaiting = Tears(listOf(TornNote(a, answered = true, airborne = false), fadedB))
    private val refusedWaiting = Tears(listOf(fadedB))

    private val table: List<Pair<PileState, List<PileState>>> = listOf(
        Open() to listOf(Open(startedAlone), Open(), Open(), Open(), Open(), Closing(rest), Open(), Open()),
        Open(tearing) to listOf(
            Open(Tears(listOf(flyingA, TornNote(c)), sequencing = true)),
            Open(answeredSequencing),
            Open(refusedSequencing),
            Open(fadedSequencing),
            Open(sequenced),
            Closing(tearing),
            Open(tearing),
            Open(tearing),
        ),
        Open(waiting) to listOf(
            Open(Tears(listOf(fadedA, fadedB, TornNote(c)), sequencing = true)),
            Open(answeredWaiting),
            Open(refusedWaiting),
            Open(waiting),
            Open(waiting),
            Closing(waiting),
            Open(waiting),
            Open(waiting),
        ),
        Closing(rest) to listOf(
            Closing(rest),
            Closing(rest),
            Closing(rest),
            Closing(rest),
            Closing(rest),
            Closing(rest),
            Closing(rest, attempt = 1),
            Closed(),
        ),
        Closing(tearing, attempt = 1) to listOf(
            Closing(tearing, attempt = 1),
            Closing(answeredSequencing, attempt = 1),
            Closing(refusedSequencing, attempt = 1),
            Closing(fadedSequencing, attempt = 1),
            Closing(sequenced, attempt = 1),
            Closing(tearing, attempt = 1),
            Closing(tearing, attempt = 2),
            Closed(tearing),
        ),
        Closed() to List(8) { Closed() },
        Closed(waiting) to listOf(
            Closed(waiting),
            Closed(answeredWaiting),
            Closed(refusedWaiting),
            Closed(waiting),
            Closed(waiting),
            Closed(waiting),
            Closed(waiting),
            Closed(waiting),
        ),
    )

    @Test
    fun theTableNamesEveryStateAndEventOnce() {
        assertEquals(states, table.map { it.first })
        table.forEach { (state, after) -> assertEquals(events.size, after.size, "$state") }
    }

    @Test
    fun everyStateAndEventFollowsTheEdgeTable() {
        for ((state, after) in table) {
            for ((event, expected) in events.zip(after)) assertEquals(expected, state.on(event), "$state on $event")
        }
    }

    @Test
    fun aDismissedPileKeepsTheTearsInFlightAndClosesOnlyAfterTheFadeArrives() {
        val closing = Open().on(TearStarted(a)).on(Dismissed)
        assertEquals(Closing(tearing), closing)
        assertFalse(closing.interactive)
        assertFalse(closing.settled)
        assertTrue(closing.on(TearAnswered(a, ok = true)).on(TearSequenced).settled)
        assertEquals(Closed(tearing), closing.on(FadeArrived))
    }

    @Test
    fun aClosedPileKeepsItsTornNotesAndWaitsForNothing() {
        val closed = Open().on(TearStarted(a)).on(TearFaded(a)).on(Dismissed).on(FadeArrived)
        assertTrue(closed.tears.isTorn(a))
        assertTrue(closed.settled)
    }

    @Test
    fun aSecondTearBeforeTheFirstAnswerKeepsBothInTearOrder() {
        val both = Open().on(TearStarted(b)).on(TearSequenced).on(TearStarted(a))
        assertEquals(listOf(b, a), both.tears.flying)
        val first = both.on(TearAnswered(b, ok = false)).on(TearSequenced)
        assertEquals(listOf(a), first.tears.flying)
        assertFalse(first.tears.isTorn(b))
        assertFalse(first.settled)
        assertTrue(first.on(TearAnswered(a, ok = true)).settled)
    }

    @Test
    fun aFailedAnswerAfterTheDismissGivesTheNoteBack() {
        val closing = Open().on(TearStarted(a)).on(Dismissed)
        assertFalse(closing.on(TearAnswered(a, ok = false)).tears.isTorn(a))
        assertFalse(closing.on(TearFaded(a)).on(FadeArrived).on(TearAnswered(a, ok = false)).tears.isTorn(a))
    }

    @Test
    fun aRefusedNoteTornAgainIsAirborneAgain() {
        val again = Open().on(TearStarted(a)).on(TearSequenced).on(TearAnswered(a, ok = false)).on(TearStarted(a))
        assertEquals(tearing, again.tears)
    }

    @Test
    fun anInterruptedFadeAsksForAnotherAttemptAndStaysClosing() {
        assertEquals(Closing(rest, attempt = 1), Closing(rest).on(FadeInterrupted))
    }

    @Test
    fun aPileSettlesOnlyWhenEveryTearIsAnsweredAndSequenced() {
        val twice = Open().on(TearStarted(a)).on(TearSequenced).on(TearStarted(b))
        assertFalse(twice.settled)
        assertFalse(twice.on(TearAnswered(a, ok = true)).on(TearSequenced).settled)
        assertTrue(twice.on(TearAnswered(a, ok = true)).on(TearAnswered(b, ok = true)).on(TearSequenced).settled)
    }

    @Test
    fun anAnswerForANoteNobodyToreChangesNothing() {
        assertEquals(Open(rest), Open().on(TearAnswered(a, ok = true)))
    }
}
