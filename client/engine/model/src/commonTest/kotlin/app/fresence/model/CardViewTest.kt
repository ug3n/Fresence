package app.fresence.model

import app.fresence.model.scene.sceneElement
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.ProtoWriter
import fresence.content.v1.Accessory
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.App
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Clip
import fresence.content.v1.ClockTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameSource
import fresence.content.v1.GameTile
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.RecentTrack
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.TimeMode
import fresence.content.v1.TimeZone
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.fromEpochSeconds(1_800_000_000)
private const val GAME_SOURCE_FIELD = 2

private fun wire(t: Instant) = com.squareup.wire.Instant.ofEpochSecond(t.epochSeconds, 0)

private fun element(id: String, ago: Duration, validFor: Duration = 3.minutes, body: Element.() -> Element = { this }) =
    Element(id = id, observed_at = wire(NOW - ago), valid_for = com.squareup.wire.Duration.ofSeconds(validFor.inWholeSeconds, 0)).body()

private fun track(title: String) = Media(title = title, playing = true)

class CardViewTest {
    @Test
    fun aStaticDateShowsWithNoDevicesOrElementsAndSurvivesBounding() {
        val at = wire(NOW + 30.hours)
        val tile = Widget(measure = MeasureTile(at = at, time_mode = TimeMode.TIME_MODE_UNTIL), forms = listOf(Form.FORM_TIMER))
        val view = resolve(card(tile, devices = emptyList()), active = emptySet())
        val shown = shown(view)
        assertEquals(emptyMap(), shown.elements)
        assertEquals(null, shown.lastSeen)
        assertEquals(false, shown.offline)
        assertNull(view.row.single().device)
        assertEquals(tile.measure, view.row.single().widget.measure)
    }

    private val pc = DeviceId("pc".encodeUtf8())
    private val phone = DeviceId("phone".encodeUtf8())
    private val tablet = DeviceId("tablet".encodeUtf8())
    private val old = DeviceId("old-phone".encodeUtf8())

    private fun entry(id: DeviceId, name: String, kind: DeviceKind) = Device(device_id = id.bytes, name = name, kind = kind)

    private val devices = listOf(
        entry(pc, "Work PC", DeviceKind.DEVICE_KIND_DESKTOP),
        entry(phone, "Pixel", DeviceKind.DEVICE_KIND_PHONE),
    )

    private val music = Widget(media = MediaTile(ref = ElementRef(element = "media")))

    private fun card(vararg widgets: Widget, devices: List<Device> = this.devices) =
        Card(name = "Ann", devices = devices, layout = Layout(row = widgets.mapIndexed { i, w -> w.copy(place = Place(col = i, row = 0, cols = 1, rows = 1)) }))

    private fun resolve(
        card: Card,
        elements: Map<DeviceId, Map<ElementId, Element>> = emptyMap(),
        active: Set<DeviceId> = setOf(pc, phone),
        now: Instant = NOW,
    ) = resolveCard(card, active, elements, now)

    @Test
    fun aDrawingNobodyRenewsIsDimmedAfterItsValidityAndStays() {
        val tile = Widget(scene = SceneTile(ref = ElementRef(element = "tile_gpu", device = pc.bytes)))
        fun stateAt(now: Instant, until: Instant?): WidgetState {
            val drawing = SceneDrawing(tile = "gpu", scene = Scene(), observed_at = wire(NOW), cols = 1, rows = 1, valid_until = until?.let(::wire))
            val element = checkNotNull(sceneElement("gpu", listOf(drawing)))
            return resolve(card(tile), mapOf(pc to mapOf(ElementId(element.id) to element)), now = now).row.single().state
        }
        val until = NOW + 9.hours + 30.minutes

        assertEquals(false, (stateAt(until - 1.seconds, until) as WidgetState.Shown).offline)
        val dimmed = stateAt(until + 24.hours - 1.seconds, until) as WidgetState.Shown
        assertEquals(true, dimmed.offline)
        assertEquals(NOW, dimmed.lastSeen)
        assertEquals(true, (stateAt(until + 30.days, until) as WidgetState.Shown).offline)
        assertEquals(false, (stateAt(NOW + 300.days, null) as WidgetState.Shown).offline)
    }

    private fun shown(view: PersonCardView) = assertIs<WidgetState.Shown>(view.row.single().state)

    @Test
    fun theCardKeepsTheOwnersLayoutWhetherOrNotAnythingIsLive() {
        val view = resolve(card(music, Widget(battery = BatteryTile(devices = listOf(phone.bytes)))))

        assertEquals(2, view.row.size)
        assertEquals(WidgetState.Absent, view.row[0].state)
        assertEquals(WidgetState.Absent, view.row[1].state)
    }

    @Test
    fun aDeviceLessWidgetTakesTheNewestElementAmongTheDevices() {
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 10.minutes, 30.minutes) { copy(media = track("pc")) }),
            phone to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = track("phone")) }),
        )

        val picked = shown(resolve(card(music), elements)).elements.getValue("media")

        assertEquals(phone, picked.device)
        assertEquals("phone", picked.element.media?.title)
    }

    @Test
    fun anOlderTrackDoesNotComeBackWhenItsDeviceRepeatsTheReading() {
        fun stopped(title: String, ago: Duration) = Media(recent = listOf(RecentTrack(title = title, ended_at = wire(NOW - ago))))
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = stopped("older", 5.minutes)) }),
            phone to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = stopped("newer", 2.minutes)) }),
        )

        assertEquals(phone, shown(resolve(card(music), elements)).elements.getValue("media").device)
    }

    @Test
    fun ofTwoTracksPlayingAtOnceTheOneStartedLaterStaysWhicheverDeviceReportedLast() {
        fun playing(title: String, ago: Duration) = track(title).copy(position_at = wire(NOW - ago))
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("older", 2.minutes)) }),
            phone to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = playing("newer", 1.minutes)) }),
        )

        assertEquals(phone, shown(resolve(card(music), elements)).elements.getValue("media").device)
    }

    @Test
    fun oneSongReportedByTwoDevicesKeepsTheReadingWithItsCoverWhicheverDeviceReportedLast() {
        fun playing(art: String, artist: String, ago: Duration) =
            track("Song").copy(artist = artist, art_url = art, position_at = wire(NOW - ago), length = com.squareup.wire.Duration.ofSeconds(225, 0))

        fun shownWith(pcArt: String, pcAgo: Duration, phoneAgo: Duration): DeviceId {
            val elements = mapOf(
                pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing(pcArt, "Band, from a playlist", pcAgo)) }),
                phone to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = playing("https://a/cover.jpg", "Band", phoneAgo)) }),
            )
            return shown(resolve(card(music), elements)).elements.getValue("media").device
        }

        for (pcArt in listOf("", "https://b/cover.jpg")) {
            assertEquals(phone, shownWith(pcArt, pcAgo = 1.seconds, phoneAgo = 3.seconds), "the computer reported last, its cover is '$pcArt'")
            assertEquals(phone, shownWith(pcArt, pcAgo = 3.seconds, phoneAgo = 1.seconds), "the phone reported last, the computer's cover is '$pcArt'")
        }
    }

    @Test
    fun aSongOfTheSameNameButAnotherLengthIsAnotherSong() {
        fun playing(seconds: Long, ago: Duration) =
            track("Intro").copy(position_at = wire(NOW - ago), length = com.squareup.wire.Duration.ofSeconds(seconds, 0))
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing(90, 1.seconds)) }),
            phone to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing(200, 1.minutes)) }),
        )

        assertEquals(pc, shown(resolve(card(music), elements)).elements.getValue("media").device)
    }

    private val weather = Widget(weather = WeatherTile(ref = ElementRef(element = "weather")))

    private fun forecast(ago: Duration, validFor: Duration = 3.minutes, place: String = "Kazan") =
        mapOf(ElementId("weather") to element("weather", ago, validFor) { copy(weather = Weather(place = place)) })

    private fun zone(ago: Duration, offsetHours: Int = 3) =
        mapOf(ElementId("time_zone") to element("time_zone", ago, 1.days) { copy(time_zone = TimeZone(utc_offset_s = offsetHours * 3600)) })

    private fun weatherDevice(pcAgo: Duration, phoneAgo: Duration, phoneValidFor: Duration = 2.days): DeviceId {
        val elements = mapOf(pc to forecast(pcAgo, 2.days), phone to forecast(phoneAgo, phoneValidFor))
        return shown(resolve(card(weather), elements)).elements.getValue("weather").device
    }

    @Test
    fun theWeatherOfTwoDevicesDoesNotSwapWhenTheyPublishInTurn() {
        assertEquals(phone, weatherDevice(pcAgo = 0.minutes, phoneAgo = 1.minutes), "the computer published last")
        assertEquals(phone, weatherDevice(pcAgo = 1.minutes, phoneAgo = 0.minutes), "the phone published last")
        assertEquals(phone, weatherDevice(pcAgo = 0.minutes, phoneAgo = 6.hours), "two slots apart, as after a restart")
    }

    @Test
    fun anOldForecastDatedAgainByAPublishDoesNotBeatAFreshOne() {
        fun fetched(ago: Duration, datedAgo: Duration) = mapOf(
            ElementId("weather") to element("weather", datedAgo, 2.days) {
                copy(weather = Weather(place = "Kazan", hours = listOf(WeatherHour(at = wire(NOW - ago)))))
            },
        )
        val elements = mapOf(pc to fetched(ago = 1.hours, datedAgo = 1.hours), phone to fetched(ago = 1.days, datedAgo = 0.minutes))

        assertEquals(pc, shown(resolve(card(weather), elements)).elements.getValue("weather").device)
    }

    @Test
    fun aDeviceThatStoppedFetchingWeatherIsReplacedOnceAndForGood() {
        val phoneFetchedAt = NOW
        val shownOverTime = (1..6).map { slot ->
            val pcFetchedAt = phoneFetchedAt + 3.hours * slot - 1.hours
            weatherDevice(pcAgo = 0.minutes, phoneAgo = pcFetchedAt - phoneFetchedAt)
        }

        assertEquals(listOf(phone, phone, pc, pc, pc, pc), shownOverTime)
    }

    @Test
    fun anIdlePhonesWeatherDoesNotBeatTheComputersFreshOne() {
        assertEquals(pc, weatherDevice(pcAgo = 0.minutes, phoneAgo = 6.hours + 1.minutes))
        assertEquals(pc, weatherDevice(pcAgo = 0.minutes, phoneAgo = 1.days))
    }

    @Test
    fun aStaleForecastDoesNotBeatALiveOne() {
        assertEquals(pc, weatherDevice(pcAgo = 20.minutes, phoneAgo = 10.minutes, phoneValidFor = 3.minutes))
    }

    private val clock = Widget(clock = ClockTile(ref = ElementRef(element = "time_zone")))

    @Test
    fun theClocksWeatherDoesNotSwapWithTheDeviceThatReportedTheZoneLast() {
        fun shownWith(pcAgo: Duration, phoneAgo: Duration): DeviceId {
            val elements = mapOf(pc to zone(pcAgo) + forecast(pcAgo, 2.days), phone to zone(phoneAgo) + forecast(phoneAgo, 2.days))
            return shown(resolve(card(clock), elements)).elements.getValue("weather").device
        }

        assertEquals(phone, shownWith(pcAgo = 0.minutes, phoneAgo = 1.minutes))
        assertEquals(phone, shownWith(pcAgo = 1.minutes, phoneAgo = 0.minutes))
    }

    @Test
    fun theClockTakesNoWeatherFromAnotherZone() {
        val elements = mapOf(
            pc to zone(0.minutes, offsetHours = 3) + forecast(1.minutes, 2.days, "Kazan"),
            phone to zone(1.minutes, offsetHours = 5) + forecast(0.minutes, 2.days, "Perm"),
        )

        assertEquals("Kazan", shown(resolve(card(clock), elements)).elements.getValue("weather").element.weather?.place)
    }

    @Test
    fun aPausedCopyOfASongDoesNotPushItAheadOfASongStartedLater() {
        fun playing(title: String, ago: Duration, on: Boolean = true) = track(title).copy(playing = on, position_at = wire(NOW - ago))
        val list = devices + entry(tablet, "Tab", DeviceKind.DEVICE_KIND_TABLET)
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("one", 3.minutes)) }),
            phone to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("one", 1.minutes, on = false)) }),
            tablet to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("two", 2.minutes)) }),
        )

        val picked = shown(resolve(card(music, devices = list), elements, active = setOf(pc, phone, tablet))).elements.getValue("media")

        assertEquals("two", picked.element.media?.title)
    }

    @Test
    fun aDeviceWhoseWeatherWentStaleHandsItOverToAFreshOne() {
        val picked = shown(resolve(card(weather), mapOf(pc to forecast(1.minutes), phone to forecast(10.minutes)))).elements.getValue("weather")

        assertEquals(pc, picked.device)
        assertEquals(false, picked.stale)
    }

    @Test
    fun whenEveryDevicesWeatherIsStaleTheNewestOneShows() {
        val view = shown(resolve(card(weather), mapOf(pc to forecast(10.minutes), phone to forecast(20.minutes))))

        assertEquals(pc, view.elements.getValue("weather").device)
        assertEquals(true, view.offline)
    }

    @Test
    fun aSongWhoseChosenDeviceWentStaleIsTakenFromAFreshOne() {
        fun playing(art: String) = track("Song").copy(art_url = art)
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("")) }),
            phone to mapOf(ElementId("media") to element("media", 10.minutes) { copy(media = playing("https://a/cover.jpg")) }),
        )

        assertEquals(pc, shown(resolve(card(music), elements)).elements.getValue("media").device)
    }

    @Test
    fun aSongOnTwoDevicesCountsFromItsLatestStartAgainstAnotherSong() {
        fun playing(title: String, art: String, ago: Duration) = track(title).copy(art_url = art, position_at = wire(NOW - ago))
        val list = devices + entry(tablet, "Tab", DeviceKind.DEVICE_KIND_TABLET)

        fun shownWith(pcAgo: Duration, phoneAgo: Duration): DeviceId {
            val elements = mapOf(
                pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("one", "", pcAgo)) }),
                phone to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("one", "https://a/1.jpg", phoneAgo)) }),
                tablet to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = playing("two", "https://a/2.jpg", 2.minutes)) }),
            )
            return shown(resolve(card(music, devices = list), elements, active = setOf(pc, phone, tablet))).elements.getValue("media").device
        }

        assertEquals(phone, shownWith(pcAgo = 1.minutes, phoneAgo = 3.minutes))
        assertEquals(phone, shownWith(pcAgo = 3.minutes, phoneAgo = 1.minutes))
    }

    @Test
    fun theGamesOfTwoDevicesDoNotSwapAndTheOneStartedLaterStays() {
        val game = Widget(game = GameTile(ref = ElementRef(element = "game")))
        fun running(name: String, started: Duration, ago: Duration) =
            mapOf(ElementId("game") to element("game", ago) { copy(game = Game(name = name, started_at = wire(NOW - started))) })

        fun shownWith(pcAgo: Duration, phoneAgo: Duration): DeviceId {
            val elements = mapOf(pc to running("newer", 5.minutes, pcAgo), phone to running("older", 20.minutes, phoneAgo))
            return shown(resolve(card(game), elements)).elements.getValue("game").device
        }

        assertEquals(pc, shownWith(pcAgo = 0.minutes, phoneAgo = 1.minutes))
        assertEquals(pc, shownWith(pcAgo = 1.minutes, phoneAgo = 0.minutes))
    }

    @Test
    fun aTrackPlayingNowShowsOverOneStoppedOnAnotherDevice() {
        val stopped = Media(recent = listOf(RecentTrack(title = "stopped", ended_at = wire(NOW - 1.minutes))))
        val elements = mapOf(
            pc to mapOf(ElementId("media") to element("media", 0.minutes) { copy(media = stopped) }),
            phone to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = track("playing").copy(position_at = wire(NOW - 2.minutes))) }),
        )

        assertEquals(phone, shown(resolve(card(music), elements)).elements.getValue("media").device)
    }

    @Test
    fun aGameFromASourceThisClientDoesNotKnowKeepsItsName() {
        val unknownSource = Buffer().also { ProtoAdapter.INT32.encodeWithTag(ProtoWriter(it), GAME_SOURCE_FIELD, 99) }.readByteString()
        val newer = element("game", 1.minutes) { copy(game = Game(name = "Hades II", started_at = wire(NOW - 10.minutes), unknownFields = unknownSource)) }
        val received = Element.ADAPTER.decode(Element.ADAPTER.encodeByteString(newer))
        val tile = Widget(game = GameTile(ref = ElementRef(element = "game")))

        val picked = shown(resolve(card(tile), mapOf(pc to mapOf(ElementId("game") to received)))).elements.getValue("game")

        assertEquals("Hades II", picked.element.game?.name)
        assertEquals(GameSource.GAME_SOURCE_UNSPECIFIED, picked.element.game?.source)
    }

    @Test
    fun aDeviceLessWidgetIgnoresAnElementOfAnUnlistedOrRevokedDevice() {
        val elements = mapOf(
            tablet to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = track("tablet")) }),
            old to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = track("old")) }),
            pc to mapOf(ElementId("media") to element("media", 2.minutes) { copy(media = track("pc")) }),
        )
        val listed = devices + entry(old, "Old", DeviceKind.DEVICE_KIND_PHONE)

        val picked = shown(resolve(card(music, devices = listed), elements, active = setOf(pc, phone, tablet))).elements.getValue("media")

        assertEquals(pc, picked.device)
    }

    @Test
    fun aBoundWidgetReadsOnlyItsDeviceEvenWhenAnotherHasANewerElement() {
        val elements = mapOf(
            phone to mapOf(ElementId("battery") to element("battery", 5.minutes, 30.minutes) { copy(battery = Battery(level = 0.4f)) }),
            pc to mapOf(ElementId("battery") to element("battery", 1.minutes, 30.minutes) { copy(battery = Battery(level = 0.9f)) }),
        )

        val picked = resolve(card(Widget(battery = BatteryTile(devices = listOf(phone.bytes)))), elements).row.single().batteries.single().element!!

        assertEquals(0.4f, picked.element.battery?.level)
    }

    @Test
    fun aBoundWidgetOfADeviceMissingFromTheListIsHidden() {
        val view = resolve(card(Widget(battery = BatteryTile(devices = listOf(tablet.bytes)))), active = setOf(pc, phone, tablet))

        assertEquals(WidgetState.Hidden(HiddenWhy.Unlisted), view.row.single().state)
    }

    @Test
    fun aBoundWidgetOfARevokedDeviceIsHiddenEvenWithLiveElements() {
        val elements = mapOf(phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.4f)) }))

        val view = resolve(card(Widget(battery = BatteryTile(devices = listOf(phone.bytes)))), elements, active = setOf(pc))

        assertEquals(WidgetState.Hidden(HiddenWhy.Revoked), view.row.single().state)
    }

    @Test
    fun anOfflineDeviceKeepsItsWidgetInPlaceWithTheLastSeenTime() {
        val seen = NOW - 3.hours
        val elements = mapOf(phone to mapOf(ElementId("battery") to element("battery", 3.hours, 30.minutes) { copy(battery = Battery(level = 0.4f)) }))

        val state = shown(resolve(card(Widget(battery = BatteryTile(devices = listOf(phone.bytes)))), elements))

        assertTrue(state.offline)
        assertEquals(seen, state.lastSeen)
        assertTrue(state.elements.values.single().stale)
    }

    @Test
    fun headphonesAreARowAfterThePhoneAndKeepTheirChargeWhileAway() {
        val id = ElementId("accessory:1:battery")
        val tile = Widget(battery = BatteryTile(devices = listOf(phone.bytes), accessories = listOf(ElementRef(element = id.value, device = phone.bytes))))
        val charge = ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.4f)) }
        fun rows(accessory: Accessory) =
            resolve(card(tile), mapOf(phone to mapOf(charge, id to element(id.value, 1.minutes) { copy(accessory = accessory) }))).row.single().batteries

        val live = rows(Accessory(name = "WH-1000XM4", kind = "headphones", battery = Battery(level = 0.7f))).last()
        val away = rows(Accessory(name = "WH-1000XM4", kind = "headphones", battery = Battery(level = 0.7f), seen_at = wire(NOW - 3.hours))).last()

        assertEquals(listOf(null, id), rows(Accessory(kind = "toaster", battery = Battery())).map { it.accessory })
        assertEquals(DeviceName("WH-1000XM4"), live.device.name)
        assertFalse(live.offline)
        assertTrue(away.offline)
        assertEquals(NOW - 3.hours, away.lastSeen)
        assertEquals(0.7f, away.element?.element?.accessory?.battery?.level)
    }

    @Test
    fun aStaleElementStaysUntilTheHardLimitAndThenGoes() {
        val widget = Widget(computer = ComputerTile(device = phone.bytes, elements = listOf("cpu")))
        val elements = mapOf(phone to mapOf(ElementId("cpu") to element("cpu", 1.hours, 30.minutes) { copy(load = Load(fraction = 0.4f)) }))

        val soon = resolve(card(widget), elements, now = NOW + 23.hours)
        val late = resolve(card(widget), elements, now = NOW + 25.hours)

        assertTrue(shown(soon).offline)
        assertEquals(WidgetState.Absent, late.row.single().state)
    }

    @Test
    fun twoBatteryRowsKeepTheirOwnChargeInTheOwnersOrder() {
        val elements = mapOf(
            phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.72f)) }),
            pc to mapOf(ElementId("battery") to element("battery", 2.minutes) { copy(battery = Battery(level = 0.45f)) }),
        )
        val widget = Widget(battery = BatteryTile(devices = listOf(pc.bytes, phone.bytes)))
        val rows = resolve(card(widget), elements).row.single().batteries

        assertEquals(listOf(pc, phone), rows.map { it.device.device })
        assertEquals(listOf(0.45f, 0.72f), rows.map { it.element?.element?.battery?.level })
        assertEquals(listOf("Work PC", "Pixel"), rows.map { it.device.name?.value })
    }

    @Test
    fun aLookOfARevokedDeviceDoesNotHideItsTile() {
        val battery = Widget(battery = BatteryTile(devices = listOf(pc.bytes)))
        val elements = mapOf(pc to mapOf(ElementId("battery") to element("battery", 2.minutes) { copy(battery = Battery(level = 0.45f)) }))
        val look = SceneTile(ref = ElementRef(element = "tile_rows", device = phone.bytes))

        val plain = resolve(card(battery), elements, active = setOf(pc)).row.single()
        val looked = resolve(card(battery.copy(drawn = look)), elements, active = setOf(pc)).row.single()

        assertIs<WidgetState.Shown>(looked.state)
        assertEquals(plain.state, looked.state)
        assertEquals(plain.batteries, looked.batteries)
    }

    @Test
    fun aRevokedBatteryRowDropsOutWhileTheOtherRowStays() {
        val widget = Widget(battery = BatteryTile(devices = listOf(phone.bytes, pc.bytes)))
        val elements = mapOf(
            phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.72f)) }),
            pc to mapOf(ElementId("battery") to element("battery", 2.minutes) { copy(battery = Battery(level = 0.45f)) }),
        )
        val view = resolve(card(widget), elements, active = setOf(pc)).row.single()

        assertEquals(listOf(pc), view.batteries.map { it.device.device })
        assertEquals(0.45f, view.batteries.single().element?.element?.battery?.level)
        assertIs<WidgetState.Shown>(view.state)
    }

    @Test
    fun anUnlistedBatteryRowDropsOutWhileTheListedRowStays() {
        val widget = Widget(battery = BatteryTile(devices = listOf(tablet.bytes, phone.bytes)))
        val view = resolve(card(widget), active = setOf(pc, phone, tablet)).row.single()

        assertEquals(listOf(phone), view.batteries.map { it.device.device })
    }

    @Test
    fun allRevokedBatteryRowsHideTheWidget() {
        val widget = Widget(battery = BatteryTile(devices = listOf(phone.bytes, pc.bytes)))
        val view = resolve(card(widget), active = emptySet()).row.single()

        assertEquals(WidgetState.Hidden(HiddenWhy.Revoked), view.state)
        assertTrue(view.batteries.isEmpty())
    }

    @Test
    fun anOfflineBatteryRowKeepsItsChargeAndSeenTimeBesideALiveRow() {
        val elements = mapOf(
            phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.72f)) }),
            pc to mapOf(ElementId("battery") to element("battery", 3.hours) { copy(battery = Battery(level = 0.45f)) }),
        )
        val widget = Widget(battery = BatteryTile(devices = listOf(phone.bytes, pc.bytes)))
        val view = resolve(card(widget), elements).row.single()
        val rows = view.batteries

        assertEquals(false, rows[0].offline)
        assertEquals(true, rows[1].offline)
        assertEquals(NOW - 3.hours, rows[1].lastSeen)
        assertEquals(0.45f, rows[1].element?.element?.battery?.level)
        assertEquals(false, assertIs<WidgetState.Shown>(view.state).offline)
    }

    @Test
    fun aBatteryRowOfflineForTwoDaysStillShowsItsLastCharge() {
        val elements = mapOf(
            phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.72f)) }),
            pc to mapOf(ElementId("battery") to element("battery", 2.days) { copy(battery = Battery(level = 0.45f)) }),
        )
        val widget = Widget(battery = BatteryTile(devices = listOf(phone.bytes, pc.bytes)))
        val rows = resolve(card(widget), elements).row.single().batteries

        assertEquals(true, rows[1].offline)
        assertEquals(NOW - 2.days, rows[1].lastSeen)
        assertEquals(0.45f, rows[1].element?.element?.battery?.level)
    }

    @Test
    fun anUnnamedBatteryRowKeepsItsKindForTheLabel() {
        val widget = Widget(battery = BatteryTile(devices = listOf(tablet.bytes)))
        val rows = resolve(card(widget, devices = listOf(entry(tablet, "", DeviceKind.DEVICE_KIND_TABLET))), active = setOf(tablet)).row.single().batteries

        assertNull(rows.single().device.name)
        assertEquals(DeviceKind.DEVICE_KIND_TABLET, rows.single().device.kind)
    }

    @Test
    fun aComputerWidgetIsOfflineOnlyWhenAllItsElementsAre() {
        val elements = mapOf(
            pc to mapOf(
                ElementId("cpu") to element("cpu", 1.hours) { copy(load = Load(fraction = 0.3f)) },
                ElementId("memory") to element("memory", 1.minutes) { copy(storage = fresence.content.v1.Storage(used_bytes = 1, total_bytes = 2)) },
            ),
        )
        val widget = Widget(computer = ComputerTile(device = pc.bytes, elements = listOf("cpu", "memory")))

        val state = shown(resolve(card(widget), elements))

        assertEquals(setOf("cpu", "memory"), state.elements.keys)
        assertTrue(state.elements.getValue("cpu").stale)
        assertTrue(!state.offline)
    }

    @Test
    fun theLabelIsTheKindWhenItIsUniqueAndTheNameWhenThePersonHasTwoOfIt() {
        val computer = Widget(computer = ComputerTile(device = phone.bytes, elements = listOf("cpu", "memory")))
        val one = resolve(card(computer)).row.single().device
        val two = resolve(
            card(computer, devices = devices + entry(tablet, "Pad", DeviceKind.DEVICE_KIND_PHONE)),
            active = setOf(pc, phone, tablet),
        ).row.single().device

        assertEquals(DeviceLabel(phone, DeviceKind.DEVICE_KIND_PHONE, null), one)
        assertEquals(DeviceLabel(phone, DeviceKind.DEVICE_KIND_PHONE, DeviceName("Pixel")), two)
    }

    @Test
    fun aRenamedDeviceShowsItsNewNameFromTheCardsList() {
        val computer = Widget(computer = ComputerTile(device = phone.bytes, elements = listOf("cpu", "memory")))
        val renamed = listOf(entry(phone, "Daily driver", DeviceKind.DEVICE_KIND_PHONE), entry(tablet, "Pad", DeviceKind.DEVICE_KIND_PHONE))

        val label = resolve(card(computer, devices = renamed), active = setOf(phone, tablet)).row.single().device

        assertEquals("Daily driver", label?.name?.value)
    }

    @Test
    fun aRevokedDeviceDoesNotCountTowardsTheTwoOfAKind() {
        val computer = Widget(computer = ComputerTile(device = phone.bytes, elements = listOf("cpu", "memory")))
        val listed = devices + entry(old, "Old", DeviceKind.DEVICE_KIND_PHONE)

        val label = resolve(card(computer, devices = listed)).row.single().device

        assertNull(label?.name)
    }

    @Test
    fun theWholePersonIsDndWhenAnyDeviceReportsALiveDnd() {
        val phoneDnd = mapOf(phone to mapOf(ElementId("dnd") to element("dnd", 1.minutes) { copy(dnd = Dnd()) }))
        val pcOnline = mapOf(ElementId("app") to element("app", 1.minutes) { copy(app = App(name = "editor")) })

        assertTrue(resolve(card(music), phoneDnd + (pc to pcOnline)).dnd)
        assertTrue(!resolve(card(music), mapOf(pc to pcOnline)).dnd)
    }

    @Test
    fun dndLeavesWhenItsElementExpiresOrItsUntilPasses() {
        val expired = mapOf(phone to mapOf(ElementId("dnd") to element("dnd", 10.minutes) { copy(dnd = Dnd()) }))
        val ended = mapOf(phone to mapOf(ElementId("dnd") to element("dnd", 1.minutes) { copy(dnd = Dnd(until = wire(NOW - 30.minutes))) }))

        assertTrue(!resolve(card(music), expired).dnd)
        assertTrue(!resolve(card(music), ended).dnd)
    }

    @Test
    fun aSealedCardShowsNoWidgetsAndNoDndWhileTheSealHolds() {
        val seal = Incognito(note = "away", until = wire(NOW + 1.hours))
        val elements = mapOf(phone to mapOf(ElementId("dnd") to element("dnd", 1.minutes) { copy(dnd = Dnd()) }))

        val view = resolve(card(music).copy(incognito = seal), elements)

        assertEquals(SealedView("away", NOW + 1.hours), view.sealed)
        assertEquals(emptyList(), view.row)
        assertTrue(!view.dnd)
    }

    @Test
    fun theSealEndsOnTheViewerClockWithoutANewCard() {
        val seal = Incognito(until = wire(NOW + 1.hours))

        val view = resolve(card(music).copy(incognito = seal), now = NOW + 2.hours)

        assertNull(view.sealed)
        assertEquals(1, view.row.size)
    }

    @Test
    fun aWidgetOfAKindThisClientDoesNotKnowIsUnknownAndKeepsItsFallback() {
        val future = Widget(fallback = fresence.content.v1.Fallback(label = "Pulse"))

        val view = resolve(card(future)).row.single()

        assertEquals(WidgetState.Unknown, view.state)
        assertEquals("Pulse", view.widget.fallback?.label)
    }

    @Test
    fun anElementWithABodyThisClientDoesNotKnowMakesItsWidgetUnknown() {
        val bodiless = mapOf(pc to mapOf(ElementId("media") to element("media", 1.minutes)))

        assertEquals(WidgetState.Unknown, resolve(card(music), bodiless).row.single().state)
    }

    @Test
    fun anAirOrFlightTileResolvesItsElementInsteadOfBeingUnknown() {
        val air = Widget(air = AirTile(ref = ElementRef(element = "air")))
        val flight = Widget(flight = FlightTile(ref = ElementRef(element = "flight"), callsign = "AFL1234"))
        val elements = mapOf(
            pc to mapOf(
                ElementId("air") to element("air", 10.minutes, 6.hours) { copy(air = AirQuality(us_aqi = 160)) },
                ElementId("flight") to element("flight", 1.minutes, 30.minutes) { copy(flight = Flight(callsign = "AFL1234")) },
            ),
        )

        val view = resolve(card(air, flight), elements)

        assertEquals(160, assertIs<WidgetState.Shown>(view.row[0].state).elements.getValue("air").element.air?.us_aqi)
        assertEquals("AFL1234", assertIs<WidgetState.Shown>(view.row[1].state).elements.getValue("flight").element.flight?.callsign)
        assertEquals(WidgetState.Absent, resolve(card(air)).row.single().state)
    }

    private fun photoPost(id: String, postedAgo: Duration, validFor: Duration) = ElementId("photo:$id") to element("photo:$id", postedAgo, validFor) {
        copy(photo = Photo(media_id = id.encodeUtf8(), posted_at = wire(NOW - postedAgo)))
    }

    @Test
    fun aPhotosTileShowsTheLivePostsOfEveryListedDeviceNewestFirst() {
        val elements = mapOf(
            pc to mapOf(photoPost("a", 30.minutes, 2.hours), photoPost("c", 5.minutes, 2.hours)),
            phone to mapOf(photoPost("b", 10.minutes, 2.hours)),
            tablet to mapOf(photoPost("z", 1.minutes, 2.hours)),
        )

        val view = shown(resolve(card(Widget(photos = PhotosTile())), elements, active = setOf(pc, phone, tablet)))

        assertEquals(listOf("photo:c", "photo:b", "photo:a"), view.elements.keys.toList())
        assertEquals(false, view.offline)
    }

    @Test
    fun aPostPastItsExpiryIsGoneFromTheTileAtOnceWhileOtherElementsStay() {
        val elements = mapOf(
            pc to mapOf(
                photoPost("old", 3.hours, 2.hours),
                photoPost("live", 10.minutes, 2.hours),
                ElementId("clip:x") to element("clip:x", 1.minutes, 2.hours) { copy(clip = Clip(media_id = "x".encodeUtf8())) },
            ),
        )

        assertEquals(listOf("clip:x", "photo:live"), shown(resolve(card(Widget(photos = PhotosTile())), elements)).elements.keys.toList())
    }

    @Test
    fun aWithdrawnPostStampedAheadOfTheReadersClockIsGoneFromTheTile() {
        val withdrawn = element("photo:gone", (-1).minutes, Duration.ZERO) {
            copy(photo = Photo(media_id = "gone".encodeUtf8(), expires_at = wire(NOW - 5.seconds)))
        }
        val elements = mapOf(pc to mapOf(ElementId("photo:gone") to withdrawn, photoPost("live", 10.minutes, 2.hours)))

        assertEquals(listOf("photo:live"), shown(resolve(card(Widget(photos = PhotosTile())), elements)).elements.keys.toList())
    }

    @Test
    fun photosAndClipsSentInARowStandInOneTileInTheOrderTheyWerePosted() {
        val elements = mapOf(
            pc to mapOf(
                photoPost("first", 30.minutes, 2.hours),
                ElementId("clip:second") to element("clip:second", 20.minutes, 2.hours) {
                    copy(clip = Clip(media_id = "second".encodeUtf8(), posted_at = wire(NOW - 20.minutes)))
                },
                photoPost("third", 10.minutes, 2.hours),
            ),
        )

        val view = resolve(card(Widget(photos = PhotosTile()), Widget(photos = PhotosTile())), elements)

        view.row.forEach { assertEquals(listOf("photo:third", "clip:second", "photo:first"), assertIs<WidgetState.Shown>(it.state).elements.keys.toList()) }
    }

    @Test
    fun aMediaElementWithOnlyRecentTracksIsShownNotAbsent() {
        val recent = RecentTrack(title = "One", artist = "Band")
        val elements = mapOf(pc to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = Media(recent = listOf(recent))) }))

        val view = shown(resolve(card(music), elements))

        assertEquals(listOf(recent), view.elements.getValue("media").element.media?.recent)
        assertEquals("", view.elements.getValue("media").element.media?.title)
    }

    @Test
    fun anAppOrGameNobodyPublishesIsAbsentAndTheDeviceStaysListed() {
        val app = Widget(measure = MeasureTile(ref = ElementRef(element = "app")))
        val game = Widget(game = GameTile(ref = ElementRef(element = "game")))
        val idle = mapOf(phone to mapOf(ElementId("battery") to element("battery", 1.minutes) { copy(battery = Battery(level = 0.5f)) }))

        assertEquals(WidgetState.Absent, resolve(card(app), idle).row.single().state)
        assertEquals(WidgetState.Absent, resolve(card(game), idle).row.single().state)
    }

    @Test
    fun aCardListsItsLivePostsWhetherOrNotATileShowsThem() {
        val elements = mapOf(
            pc to mapOf(
                photoPost("old", 3.hours, 2.hours),
                photoPost("live", 10.minutes, 2.hours),
                ElementId("clip:x") to element("clip:x", 1.minutes, 2.hours) { copy(clip = Clip(media_id = "x".encodeUtf8())) },
            ),
            tablet to mapOf(photoPost("z", 1.minutes, 2.hours)),
        )

        val view = resolve(card(music), elements)

        assertEquals(setOf("photo:live", "clip:x"), view.posts.map { it.element.id }.toSet())
    }

    @Test
    fun aPostDeletedFromAnotherOwnDeviceLeavesTheCardWhileItsPublisherIsAway() {
        val published = photoPost("gone", 10.minutes, 2.hours)
        val withdrawn = ElementId("photo:gone") to element("photo:gone", 1.minutes, Duration.ZERO) {
            copy(photo = Photo(media_id = "gone".encodeUtf8(), expires_at = wire(Instant.fromEpochSeconds(1))), deleted = true)
        }

        val view = resolve(card(music), mapOf(phone to mapOf(published), pc to mapOf(withdrawn, photoPost("kept", 10.minutes, 2.hours))))

        assertEquals(listOf("photo:kept"), view.posts.map { it.element.id })
    }

    @Test
    fun aDeletedPostStaysGoneForAReaderWhoseClockIsBehindTheDelete() {
        val stampedAhead = NOW + 1.minutes
        val deleted = ElementId("photo:deleted") to element("photo:deleted", NOW - stampedAhead, Duration.ZERO) {
            copy(photo = Photo(media_id = "deleted".encodeUtf8(), expires_at = wire(stampedAhead)), deleted = true)
        }

        val view = resolve(card(music), mapOf(pc to mapOf(deleted, photoPost("kept", 10.minutes, 2.hours))))

        assertEquals(listOf("photo:kept"), view.posts.map { it.element.id })
    }

    @Test
    fun aSeriesTileWithNoPostsIsShownEmpty() {
        assertTrue(shown(resolve(card(Widget(photos = PhotosTile())))).elements.isEmpty())
    }

    @Test
    fun aVinylTileIsAbsentWhileAVideoPlays() {
        fun playing(kind: MediaKind, title: String) =
            mapOf(pc to mapOf(ElementId("media") to element("media", 1.minutes) { copy(media = Media(title = title, kind = kind, playing = true)) }))
        val video = playing(MediaKind.MEDIA_KIND_VIDEO, "Talk")
        val song = playing(MediaKind.MEDIA_KIND_MUSIC, "Song")

        fun tile(vararg forms: Form) = music.copy(forms = forms.toList())

        fun title(forms: List<Form>, elements: Map<DeviceId, Map<ElementId, Element>>) =
            shown(resolve(card(music.copy(forms = forms)), elements)).elements.getValue("media").element.media?.title

        assertEquals(WidgetState.Absent, resolve(card(tile(Form.FORM_VINYL)), video).row.single().state)
        assertEquals(WidgetState.Absent, resolve(card(tile(Form.FORM_SLEEVE, Form.FORM_PLAYER)), video).row.single().state)
        assertEquals("Talk", title(listOf(Form.FORM_PLAYER), video))
        assertEquals("Talk", title(listOf(Form.FORM_PLAYER, Form.FORM_VINYL), video))
        assertEquals("Talk", title(emptyList(), video))
        assertEquals("Song", title(listOf(Form.FORM_VINYL), song))
    }
}
