package app.fresence.card.media

import app.fresence.card.tile.artlessSeed
import app.fresence.card.tile.kind
import app.fresence.card.tile.shortArtist
import app.fresence.card.tile.shortArtistName
import app.fresence.card.tile.shortTitle
import app.fresence.card.tile.shortTrackTitle
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlin.time.measureTime

class MediaTilesTest {
    @Test
    fun artlessSeedFollowsTheArtist() {
        fun track(title: String, artist: String?) = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = title, artist = artist.orEmpty())
        assertEquals(artlessSeed(track("Windowlicker", "Aphex Twin")), artlessSeed(track("Xtal", "Aphex Twin")))
        assertEquals(artlessSeed(track("Track 07", null)), artlessSeed(track("Track 07", "")))
        assertNotEquals(artlessSeed(track("Windowlicker", "Aphex Twin")), artlessSeed(track("Roygbiv", "Boards of Canada")))
    }

    @Test
    fun playerLayoutGrowsASessionSectionOnlyOnTheTallWideTile() {
        assertEquals(PlayerLayout.ROW, playerLayout(2, 1))
        assertEquals(PlayerLayout.ROW, playerLayout(4, 1))
        assertEquals(PlayerLayout.SESSION, playerLayout(4, 2))
    }

    @Test
    fun shortTitleDropsOnlyNoise() {
        val cases = listOf(
            "Windowlicker" to "Windowlicker",
            "Song (feat. Bob)" to "Song",
            "Song (Feat. Bob) (Live)" to "Song (Live)",
            "Song [ft. Bob]" to "Song",
            "Song feat. Bob" to "Song",
            "Song feat. Bob (Remix)" to "Song (Remix)",
            "Song feat. Bob - Live" to "Song - Live",
            "Song - Remastered 2011" to "Song",
            "Song - Remastered" to "Song",
            "Song - 2011 Remaster" to "Song",
            "Song (Remastered 2011)" to "Song",
            "Song - Remastered 2011 - Single Version" to "Song",
            "Song (Official Video)" to "Song",
            "Song [Official Audio]" to "Song",
            "Song (Radio Edit)" to "Song",
            "Song (Single Version)" to "Song",
            "Song (Remastered 2011 (Stereo))" to "Song",
            "Song (feat. Bob (Alice))" to "Song",
            "Song (Live (Remastered))" to "Song (Live (Remastered))",
            "Song (Live) [Official Audio]" to "Song (Live)",
            "Song (Live)" to "Song (Live)",
            "(Live)" to "(Live)",
            "(Remastered)" to "(Remastered)",
            "Song Pt. 2" to "Song Pt. 2",
            "Song - Part 2 (Remix)" to "Song - Part 2 (Remix)",
            "Soft Left" to "Soft Left",
            "Song (feat. Bob" to "Song (feat. Bob",
            "Song - Remastered 2011 (Live)" to "Song (Live)",
            "Song - feat. Bob (Remix)" to "Song (Remix)",
            "Song - Official Video (Live)" to "Song (Live)",
            "Song feat. Bob, Al - 2011 Remaster (Live)" to "Song (Live)",
            "Song (Remastered 2011 (Live))" to "Song (Remastered 2011 (Live))",
            "Song (Stereo)" to "Song",
            "Song (Remastered)" to "Song",
            "Song (ft. Bob)" to "Song",
            "Song (Feat Bob)" to "Song",
            "Song featuring Bob" to "Song",
            "Song - ft. Bob" to "Song",
            "Song ft. Bob" to "Song",
            "Song ft. Bob, Al - 2011 Remaster (Live)" to "Song (Live)",
            "Nothing Feat Something" to "Nothing Feat Something",
            "Defeat. Again" to "Defeat. Again",
            "Song (Lyrics)" to "Song",
            "Song (Explicit)" to "Song",
            "Song - Single Version" to "Song",
        )
        cases.forEach { (full, short) -> assertEquals(short, full.shortTrackTitle(), full) }
    }

    @Test
    fun shortArtistDropsOnlyFeaturing() {
        val cases = listOf(
            "Aphex Twin" to "Aphex Twin",
            "Artist feat. Bob" to "Artist",
            "Artist Ft. Bob" to "Artist",
            "Artist featuring Bob" to "Artist",
            "Artist (feat. Bob)" to "Artist",
            "Artist [ft. Bob]" to "Artist",
            "Artist & Bob" to "Artist & Bob",
            "Artist, Bob" to "Artist, Bob",
            "Artist; Bob" to "Artist; Bob",
            "AC/DC" to "AC/DC",
            "Of Monsters and Men" to "Of Monsters and Men",
            "Tyler, The Creator" to "Tyler, The Creator",
            "Simon & Garfunkel feat. Bob" to "Simon & Garfunkel",
            "Soft Machine" to "Soft Machine",
            "feat. Bob" to "feat. Bob",
            "Little Feat & Bonnie Raitt" to "Little Feat & Bonnie Raitt",
            "Little Feat" to "Little Feat",
            "Artist (feat Bob)" to "Artist",
            "A & B" to "A & B",
        )
        cases.forEach { (full, short) -> assertEquals(short, full.shortArtistName(), full) }
    }

    @Test
    fun shortFormOfMediaDiffersOnlyWhenSomethingIsCut() {
        val media = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song (feat. Bob) - Remastered 2011", artist = "Artist feat. Bob")
        assertEquals("Song", media.shortTitle())
        assertEquals("Artist", media.shortArtist())
        assertEquals("", media.copy(artist = "").shortArtist())
        assertEquals("Song (Live)", media.copy(title = "Song (Live)").shortTitle())
    }

    @Test
    fun shortFormsTakeLinearTimeOnHugeInput() {
        val spaces = " ".repeat(50_000)
        val inputs = listOf("A feat. ${spaces}x", "A - feat. ${spaces}x", "(".repeat(50_000), "A (Live${spaces}x", "A${spaces}x")
        val nearLimit = listOf("A feat. ${" ".repeat(990)}x", "(".repeat(990), "(Remastered ".repeat(80))
        val took = TimeSource.Monotonic.measureTime {
            (inputs + nearLimit).forEach { it.shortTrackTitle() }
            inputs.forEach { it.shortArtistName() }
            "A ($spaces x".shortArtistName()
        }
        assertTrue(took < 200.milliseconds, "took $took")
    }
}
