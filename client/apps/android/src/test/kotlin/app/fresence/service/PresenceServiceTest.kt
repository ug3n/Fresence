package app.fresence.service

import app.fresence.client.collect.BatteryReading
import app.fresence.model.AccountContent
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.GameTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.Widget
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresenceServiceTest {
    private fun battery(percent: Int, charging: Boolean = false) = BatteryReading(percent, charging)

    @Test
    fun sameBatteryReadingIsNotPublished() {
        assertFalse(shouldPublishBattery(battery(50), battery(50), interactive = true))
        assertFalse(shouldPublishBattery(battery(50), battery(50), interactive = false))
    }

    @Test
    fun percentChangeIsPublishedWhileTheScreenIsOn() {
        assertTrue(shouldPublishBattery(battery(50), battery(51), interactive = true))
    }

    @Test
    fun percentOnlyChangeIsNotPublishedWhileTheScreenIsOff() {
        assertFalse(shouldPublishBattery(battery(50), battery(49), interactive = false))
        assertFalse(shouldPublishBattery(battery(30), battery(31), interactive = false))
    }

    @Test
    fun chargingChangeIsPublishedWhileTheScreenIsOff() {
        assertTrue(shouldPublishBattery(battery(50), battery(50, charging = true), interactive = false))
        assertTrue(shouldPublishBattery(battery(100, charging = true), battery(100), interactive = false))
    }

    @Test
    fun crossingTheLowThresholdIsPublishedWhileTheScreenIsOff() {
        assertTrue(shouldPublishBattery(battery(16), battery(15), interactive = false))
        assertTrue(shouldPublishBattery(battery(15), battery(16), interactive = false))
        assertFalse(shouldPublishBattery(battery(14), battery(13), interactive = false))
    }

    @Test
    fun firstReadingIsPublishedEvenWithTheScreenOff() {
        assertTrue(shouldPublishBattery(null, battery(50), interactive = false))
    }

    private fun contentWith(widget: Widget) = AccountContent(main_card = Card(layout = Layout(row = listOf(widget))))

    private val mediaCard = contentWith(Widget(media = MediaTile(ref = ElementRef(element = "media"))))
    private val gameCard = contentWith(Widget(game = GameTile(ref = ElementRef(element = "game"))))

    @Test
    fun mediaSessionsAreWatchedOnlyWhenTheCardShowsMediaAndAccessIsGranted() {
        assertTrue(shouldWatchMediaSessions(mediaCard, notificationAccess = true))
        assertFalse(shouldWatchMediaSessions(mediaCard, notificationAccess = false))
        assertFalse(shouldWatchMediaSessions(gameCard, notificationAccess = true))
        assertFalse(shouldWatchMediaSessions(null, notificationAccess = true))
    }

    @Test
    fun theForegroundAppIsPolledWhenTheCardShowsTheAppOrAGame() {
        assertTrue(readsForegroundApp(gameCard))
        assertTrue(readsForegroundApp(contentWith(Widget(measure = MeasureTile(ref = ElementRef(element = "app"))))))
        assertFalse(readsForegroundApp(mediaCard))
        assertFalse(readsForegroundApp(null))
    }

    @Test
    fun stepsAreReadAgainWithinAnHourAndAtMidnight() {
        val noon = ZonedDateTime.of(2026, 10, 5, 12, 0, 0, 0, ZoneOffset.UTC)

        assertEquals(noon.plusHours(1), nextStepsRefresh(noon))
        assertEquals(noon.plusHours(12), nextStepsRefresh(noon.plusHours(11).plusMinutes(40)))
    }
}
