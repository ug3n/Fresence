package app.fresence.client.tiles

import app.fresence.client.testEnv
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class TileAheadTest {
    private val media = "source({ needs: { media: { app: 'media' } } });"
    private val game = "source({ needs: { game: { app: 'game' } } });"

    private fun TestScope.now() = testEnv().clock.now().toEpochMilliseconds()

    private fun TestScope.track() = "{ playing: true, title: 'Song', length: 7200000, position: 60000, positionAt: ${now()} }"

    private suspend fun TestScope.findings(source: String, sample: String, render: String, more: String = ""): List<TileLook> {
        TileApi.builtAs("0-dev")
        val code = "tile({ api: 2, sample: $sample, $more render: ({ data, inputs, now }) => $render });"
        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code, source = source))
        return put.findings.map { it.problem }.filterIsInstance<TileLook>()
    }

    private suspend fun TestScope.standing(source: String, sample: String, render: String) =
        findings(source, sample, render).filterIsInstance<TileLook.Standing>()

    @Test
    fun aTrackPositionShownAsAFixedBarIsReportedWithTheHelperThatMovesIt() = runTest {
        val sample = "{ media: ${track()} }"
        val fixed = standing(media, sample, "[{ k: 'liquid', id: 'bar', level: data.media.position / data.media.length || 0 }]")

        assertEquals(listOf("bar"), fixed.map { it.node })
        assertTrue("progress(data.media)" in fixed.single().line(), fixed.single().line())
        assertEquals(emptyList(), standing(media, sample, "[{ k: 'liquid', id: 'bar', level: progress(data.media) }]"))
    }

    @Test
    fun aGameTimeWrittenAsTextIsReportedAndOneCountedByTheAppIsNot() = runTest {
        val since = Workbench(this).env.clock.now().toEpochMilliseconds() - 5.minutes.inWholeMilliseconds
        val sample = "{ game: { playing: true, name: 'Chess', since: $since } }"
        val counted = "String(Math.floor((now - data.game.since) / 60000))"

        val fixed = standing(game, sample, "[text(data.game.playing ? $counted : '-', 16, 16, 24, { id: 'time' })]")

        assertEquals(listOf("time"), fixed.map { it.node })
        assertTrue("elapsed(data.game)" in fixed.single().line(), fixed.single().line())
        assertEquals(emptyList(), standing(game, sample, "[text(elapsed(data.game) || '-', 16, 16, 24)]"))
    }

    @Test
    fun aClockBesideAMovingTrackAndARatingWithItsTimeAreNotReported() = runTest {
        val bar = "{ k: 'liquid', id: 'bar', level: progress(data.media) }"

        assertEquals(emptyList(), standing(media, "{ media: ${track()} }", "[$bar, text(String(new Date(now).getUTCMinutes()), 16, 16, 24)]"))
        assertEquals(
            emptyList(),
            standing("source({ needs: { chess: { app: 'chess' } } });", "{ chess: { rating: 1500, at: 1 } }", "[text(data.chess.rating, 16, 16, 24)]"),
        )
    }

    @Test
    fun aDrawingThatFollowsTheMomentsItNamesIsNotReported() = runTest {
        val since = Workbench(this).env.clock.now().toEpochMilliseconds()
        val sample = "{ game: { playing: true, since: $since } }"
        val render = "[text(data.game.playing ? String(Math.min(3, Math.floor((now - data.game.since) / 60000))) : '-', 16, 16, 24, { id: 'n' })]"
        val moments = "moments: ({ now }) => [1, 2, 3].map(i => $since + i * 60000).filter(at => at > now),"

        val followed = findings(game, sample, render, moments).filterIsInstance<TileLook.Standing>()
        val left = standing(game, sample, render)

        assertEquals(emptyList(), followed)
        assertEquals(listOf("n"), left.map { it.node })
    }

    @Test
    fun momentsPastOutOfOrderAndNotFiniteAreReported() = runTest {
        suspend fun wrong(moments: String) = findings(media, "{ media: { playing: false } }", "[]", "moments: ({ now }) => $moments,")
            .filterIsInstance<TileLook.Moments>().map { it.wrong }

        assertEquals(listOf(MomentFault.PAST), wrong("[now - 1000, now + 1000]"))
        assertEquals(listOf(MomentFault.OUT_OF_ORDER), wrong("[now + 2000, now + 1000]"))
        assertEquals(listOf(MomentFault.NOT_FINITE), wrong("[now + 1000, NaN]"))
        assertEquals(emptyList(), wrong("[now + 1000, now + 2000]"))
    }

    @Test
    fun aProgramThatDoesNotExpectAnOldReadingOfTheAppIsToldSo() = runTest {
        val sample = "{ power: { level: 3 } }"
        TileApi.builtAs("0-dev")
        val code = "tile({ api: 2, sample: $sample, render: ({ data, inputs }) => " +
            "[text(inputs.power.stale ? data.gone.level : data.power.level, 16, 16, 24)] });"

        val put = assertIs<TilePut.Added>(Workbench(this).bench.put("cups", code, source = "source({ needs: { power: { app: 'battery' } } });"))

        assertEquals(setOf("power is old"), put.findings.filter { it.problem is TileProblem.Thrown }.flatMap { it.seen }.map { it.state }.toSet())
    }
}
