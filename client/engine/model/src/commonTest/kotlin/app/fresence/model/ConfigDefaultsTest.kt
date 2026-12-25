package app.fresence.model

import fresence.local.v1.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfigDefaultsTest {
    @Test
    fun aFreshConfigSharesKnownPlayersAndNoOtherPlayerOrApp() {
        val fresh = Config()

        assertTrue(fresh.sharesPlayer("com.spotify.music", known = true))
        assertFalse(fresh.sharesPlayer("com.example.podcasts", known = false))
        assertFalse(fresh.sharesApp("com.google.android.apps.maps"))
    }

    @Test
    fun aKnownPlayerSwitchedOffIsNotSharedUntilSwitchedOnAgain() {
        val off = Config().withPlayer("com.spotify.music", on = false, known = true)

        assertFalse(off.sharesPlayer("com.spotify.music", known = true))
        assertTrue(off.withPlayer("com.spotify.music", on = true, known = true).sharesPlayer("com.spotify.music", known = true))
        assertTrue(off.withPlayer("com.spotify.music", on = true, known = true).players_off.isEmpty())
    }

    @Test
    fun anAddedPlayerAndAppAreSharedOnceAndDropOnSwitchOff() {
        val on = Config()
            .withPlayer("com.example.podcasts", on = true, known = false)
            .withPlayer("com.example.podcasts", on = true, known = false)
            .withShownApp("com.strava", on = true)
            .withShownApp("com.strava", on = true)

        assertTrue(on.players == listOf("com.example.podcasts") && on.shown_apps == listOf("com.strava"))
        assertTrue(on.sharesPlayer("com.example.podcasts", known = false) && on.sharesApp("com.strava"))
        assertFalse(on.withShownApp("com.strava", on = false).sharesApp("com.strava"))
    }

    @Test
    fun aFreshConfigHasDndOn() {
        val fresh = Config()

        assertTrue(fresh.detectsDnd)
    }

    @Test
    fun anExplicitValueWinsOverTheDefault() {
        val off = Config(detect_dnd = false)

        assertFalse(off.detectsDnd)
    }
}
