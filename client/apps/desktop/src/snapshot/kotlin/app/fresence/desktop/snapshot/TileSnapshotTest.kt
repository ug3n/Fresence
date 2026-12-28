package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.AccessState
import app.fresence.card.tile.batterySizes
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.editor.PanelActions
import app.fresence.ui.editor.PanelContent
import app.fresence.ui.editor.battery.AccessoryOption
import app.fresence.ui.editor.battery.BatteryChoices
import app.fresence.ui.editor.widgetPanel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Chess
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Sleep
import fresence.content.v1.Steps
import fresence.content.v1.Storage
import fresence.content.v1.TileShape
import fresence.content.v1.TimeZone
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import org.junit.Rule
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

@OptIn(ExperimentalTestApi::class)
class TileSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun loadTilesDark() = loadTiles(dark = true)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun loadTilesLight() = loadTiles(dark = false)

    @Test
    @Snapshot("card-content#a-viewer-bounds-a-card/thousand-widgets-from-a-modified-client")
    fun boundedCard() = rule.scene(360, 420, 3f) {
        val cpu = Element(id = "cpu", load = Load(fraction = 0.64f), observed_at = rule.now.toWire(), valid_for = 1.minutes.toWire())
        val flood = (0 until 1000).map { i ->
            Widget(
                measure = MeasureTile(ref = ElementRef(element = "cpu")),
                forms = listOf(Form.FORM_RING),
                place = Place(col = i % 4, row = (i / 4) % 4, cols = 1, rows = 1),
                label = "CPU ".repeat(2500).takeIf { i == 0 }.orEmpty(),
                background = fresence.content.v1.Background(url = "https://example.com/" + "x".repeat(5000)).takeIf { i == 1 },
            )
        }
        val card = Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)), layout = Layout(detail = flood))
        val view = resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to mapOf(ElementId("cpu") to cpu)), rule.now).detail
        val scheme = fallbackColorScheme(dark = false)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp)) { CardGrid(view, GridKind.DETAIL, null, null) }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("friends-see#empty-app-tile-asks-for-apps/first-open")
    fun chooseAppsTiles() = rule.scene(360, 300, 3f) {
        fun app(place: Place) = Widget(measure = MeasureTile(ref = ElementRef(element = "app")), forms = listOf(Form.FORM_TEXT), place = place)
        val tiles = listOf(
            app(Place(col = 0, row = 0, cols = 1, rows = 1)),
            app(Place(col = 1, row = 0, cols = 3, rows = 1)),
            app(Place(col = 0, row = 1, cols = 2, rows = 2)),
            app(Place(col = 2, row = 1, cols = 2, rows = 1)),
        )
        val view = resolveCard(Card(layout = Layout(detail = tiles)), emptySet(), emptyMap(), rule.now).detail
        val scheme = fallbackColorScheme(dark = false)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp)) {
                    CardGrid(view, GridKind.DETAIL, null, null, access = AccessState.None.choosingApps {})
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("client-card-look#the-owner-s-color-is-the-only-fill/uncolored-computer-tile")
    @Suppress("ktlint:standard:max-line-length")
    fun computerTilesColoredAndNot() = rule.scene(360, 220, 3f) {
        val elements = listOf(
            Element(id = "cpu", load = Load(fraction = 0.64f)),
            Element(id = "memory", storage = Storage(used_bytes = 24_051_816_857, total_bytes = 33_393_000_000)),
            Element(id = "disk", storage = Storage(used_bytes = 1_310_000_000_000, total_bytes = 2_000_000_000_000)),
        ).map { it.copy(observed_at = rule.now.toWire(), valid_for = 1.minutes.toWire()) }.associateBy { ElementId(it.id) }
        fun computer(color: ColorRole) = Widget(
            place = Place(col = 0, row = 0, cols = 3, rows = 1),
            color = color,
            computer = ComputerTile(device = Sample.desktop.bytes, elements = listOf("cpu", "memory", "disk")),
        )
        val views = listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_PRIMARY_CONTAINER).map { color ->
            val card =
                Card(
                    devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)),
                    layout = Layout(detail = listOf(computer(color))),
                )
            resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to elements), rule.now).detail
        }
        grids(views)
    }

    @Test
    @Snapshot("device-widgets#computer-widget/computer-off")
    @Suppress("ktlint:standard:max-line-length")
    fun computerLoadStates() = rule.scene(360, 760, 3f) {
        fun elements(cpu: Float, memory: Float, observed: Instant) = listOf(
            Element(id = "cpu", load = Load(fraction = cpu)),
            Element(id = "memory", storage = Storage(used_bytes = (memory * 32_000_000_000).toLong(), total_bytes = 32_000_000_000)),
            Element(id = "disk", storage = Storage(used_bytes = 1_220_000_000_000, total_bytes = 2_000_000_000_000)),
        ).map { it.copy(observed_at = observed.toWire(), valid_for = 1.minutes.toWire()) }.associateBy { ElementId(it.id) }
        val states = listOf(
            elements(0.06f, 0.22f, rule.now),
            elements(0.62f, 0.58f, rule.now),
            elements(0.97f, 0.96f, rule.now),
            elements(0.4f, 0.5f, rule.now - 2.hours),
        )
        val views = states.flatMap { state ->
            listOf(listOf("cpu", "memory"), listOf("cpu", "memory", "disk")).map { parts ->
                val widget =
                    Widget(
                        place = Place(col = 0, row = 0, cols = parts.size, rows = 1),
                        computer = ComputerTile(device = Sample.desktop.bytes, elements = parts),
                    )
                val card =
                    Card(
                        devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)),
                        layout = Layout(detail = listOf(widget)),
                    )
                resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to state), rule.now).detail
            }
        }
        grids(views)
    }

    @Test
    @Snapshot("client-card-look#battery-on-its-plate/colored-battery")
    @Suppress("ktlint:standard:max-line-length")
    fun batteryOnItsPlate() = rule.scene(360, 560, 3f) {
        val cases = listOf(
            Triple(DeviceKind.DEVICE_KIND_PHONE, 0.8f, false),
            Triple(DeviceKind.DEVICE_KIND_PHONE, 0.12f, false),
            Triple(DeviceKind.DEVICE_KIND_PHONE, 0.5f, true),
            Triple(DeviceKind.DEVICE_KIND_TABLET, 0.6f, false),
            Triple(DeviceKind.DEVICE_KIND_LAPTOP, 0.6f, false),
        )
        val views = cases.map { (kind, level, charging) ->
            val battery =
                Element(id = "battery", battery = Battery(level = level, charging = charging), observed_at = rule.now.toWire(), valid_for = 10.minutes.toWire())
            val tiles = listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_SECONDARY_CONTAINER).mapIndexed { col, color ->
                Widget(battery = BatteryTile(devices = listOf(Sample.desktop.bytes)), place = Place(col = col, row = 0, cols = 1, rows = 1), color = color)
            }
            val card = Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = kind)), layout = Layout(detail = tiles))
            resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to mapOf(ElementId("battery") to battery)), rule.now).detail
        }
        grids(views)
    }

    @Test
    @Snapshot("device-widgets#battery-widget/tablet-and-phone-side-by-side")
    fun batteryListsLight() = batteryLists(dark = false)

    @Test
    @Snapshot("device-widgets#battery-widget/tablet-and-phone-side-by-side")
    fun batteryListsDark() = batteryLists(dark = true)

    private fun batteryLists(dark: Boolean) = rule.scene(360, 1700, 3f) {
        val ids = List(4) { DeviceId("battery-$it".encodeUtf8()) }
        val kinds = listOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_LAPTOP, DeviceKind.DEVICE_KIND_TABLET, DeviceKind.DEVICE_KIND_PHONE)
        val devices = ids.mapIndexed { i, id -> Device(device_id = id.bytes, kind = kinds[i], name = listOf("Pixel 8", "Laptop", "iPad", "Galaxy A54")[i]) }
        val elements = ids.mapIndexed { i, id ->
            id to mapOf(
                ElementId("battery") to Element(
                    id = "battery",
                    battery = Battery(level = listOf(0.72f, 0.12f, 0.45f, 0.58f)[i], charging = i == 0),
                    observed_at = (if (i == 2) rule.now - 3.hours else rule.now).toWire(),
                    valid_for = 10.minutes.toWire(),
                ),
            )
        }.toMap()
        val views = (1..4).flatMap { count ->
            batterySizes(count).flatMap { size ->
                listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_SECONDARY_CONTAINER).map { color ->
                    val widget = Widget(
                        battery = BatteryTile(devices = ids.take(count).map { it.bytes }),
                        color = color,
                        place = Place(cols = size.cols, rows = size.rows),
                    )
                    resolveCard(Card(devices = devices, layout = Layout(detail = listOf(widget))), ids.toSet(), elements, rule.now).detail
                }
            }
        }
        grids(views, dark)
    }

    @Test
    @Snapshot("device-widgets#offline-device/laptop-closed-3-hours-ago")
    fun offlineBatteryLight() = offlineBattery(dark = false)

    @Test
    @Snapshot("device-widgets#offline-device/laptop-closed-3-hours-ago")
    fun offlineBatteryDark() = offlineBattery(dark = true)

    private fun offlineBattery(dark: Boolean) = rule.scene(360, 240, 3f) {
        val device = Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_LAPTOP, name = "Laptop")
        val element = Element(id = "battery", battery = Battery(level = 0.45f), observed_at = (rule.now - 3.hours).toWire(), valid_for = 10.minutes.toWire())
        val views = listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_SECONDARY_CONTAINER).map { color ->
            val widget = Widget(battery = BatteryTile(devices = listOf(device.device_id)), color = color, place = Place(cols = 2, rows = 1))
            resolveCard(
                Card(devices = listOf(device), layout = Layout(detail = listOf(widget))),
                setOf(Sample.desktop),
                mapOf(Sample.desktop to mapOf(ElementId("battery") to element)),
                rule.now,
            ).detail
        }
        grids(views, dark)
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun batteryWithHeadphonesAndItsPanel() = rule.scene(360, 560, 3f) {
        val phone = Device(device_id = "phone".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE, name = "Pixel 8")
        val names = listOf("Buds", "Old studio headphones with a long name")
        val refs = names.indices.map { ElementRef(element = "accessory:$it:battery", device = phone.device_id) }
        val seen = rule.now - 3.hours
        fun reading(id: String) = Element(id = id, observed_at = rule.now.toWire(), valid_for = 10.minutes.toWire())
        val elements = names.mapIndexed { i, name ->
            val away = seen.toWire().takeIf { i == 1 }
            val accessory = Accessory(name = name, kind = "headphones", battery = Battery(level = listOf(0.8f, 0.35f)[i]), seen_at = away)
            reading(refs[i].element).copy(accessory = accessory)
        } + reading("battery").copy(battery = Battery(level = 0.62f))
        val tiles = listOf(
            Widget(battery = BatteryTile(devices = listOf(phone.device_id), accessories = refs), place = Place(cols = 2, rows = 2)),
            Widget(battery = BatteryTile(accessories = refs), place = Place(col = 2, cols = 2, rows = 1)),
        )
        val card = Card(devices = listOf(phone), layout = Layout(detail = tiles))
        val id = DeviceId(phone.device_id)
        val views = resolveCard(card, setOf(id), mapOf(id to elements.associateBy { ElementId(it.id) }), rule.now).detail
        val options = names.indices.map { AccessoryOption(refs[it], names[it], "headphones", seen.takeIf { _ -> it == 1 }) }
        val content = PanelContent(battery = BatteryChoices(listOf(phone), accessories = options))
        val scheme = fallbackColorScheme(dark = true)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surfaceContainerLow).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CardGrid(views, GridKind.DETAIL, null, null)
                    LazyColumn { widgetPanel(tiles[0], content, PanelActions(onChange = {}), tile = "tile") }
                }
            }
        }
        waitForIdle()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun batteryPanelFiveDevices() = rule.scene(360, 300, 3f) {
        val devices = listOf(
            Device(device_id = "phone".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE, name = "Pixel 8"),
            Device(device_id = "laptop".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_LAPTOP, name = "Laptop"),
            Device(device_id = "tablet".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_TABLET, name = "iPad"),
            Device(device_id = "desktop".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_DESKTOP, name = "Work PC"),
            Device(device_id = "old".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE, name = "Galaxy S9"),
        )
        val widget = Widget(battery = BatteryTile(devices = devices.take(2).map { it.device_id }), place = Place(cols = 2, rows = 1))
        val content = PanelContent(battery = BatteryChoices(devices))
        val scheme = fallbackColorScheme(dark = true)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surfaceContainerLow).padding(16.dp)) {
                    LazyColumn { widgetPanel(widget, content, PanelActions(onChange = {}), tile = "tile") }
                }
            }
        }
        waitForIdle()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun batteryPanelTwoOfThree() = rule.scene(360, 800, 3f) {
        val devices = listOf(
            Device(device_id = "phone".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_PHONE, name = "Pixel 8"),
            Device(device_id = "laptop".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_LAPTOP, name = "Laptop"),
            Device(device_id = "tablet".encodeUtf8(), kind = DeviceKind.DEVICE_KIND_TABLET, name = "iPad"),
        )
        val widget = Widget(battery = BatteryTile(devices = devices.take(2).map { it.device_id }), place = Place(cols = 2, rows = 1))
        val content = PanelContent(battery = BatteryChoices(devices))
        val scheme = fallbackColorScheme(dark = false)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp)) {
                    LazyColumn { widgetPanel(widget, content, PanelActions(onChange = {}), tile = "tile") }
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("client-card-look#one-quiet-form/wide-sleep-tile")
    @Suppress("ktlint:standard:max-line-length")
    fun wideSleepTileColoredAndNot() = rule.scene(360, 220, 3f) {
        val sleep = Element(id = "sleep", sleep = Sleep(duration = 503.minutes.toWire()), observed_at = rule.now.toWire(), valid_for = 1.minutes.toWire())
        val views = listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_SECONDARY_CONTAINER).map { color ->
            val widget =
                Widget(
                    measure = MeasureTile(ref = ElementRef(element = "sleep")),
                    forms = listOf(Form.FORM_RING),
                    place = Place(col = 0, row = 0, cols = 2, rows = 1),
                    color = color,
                )
            val card =
                Card(
                    devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)),
                    layout = Layout(detail = listOf(widget)),
                )
            resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to mapOf(ElementId("sleep") to sleep)), rule.now).detail
        }
        grids(views)
    }

    @Test
    @Snapshot("client-card-look#one-numeral-family/card-of-numbers")
    @Suppress("ktlint:standard:max-line-length")
    fun cardOfNumbers() = rule.scene(360, 260, 3f) {
        val weather =
            Weather(
                place = "Lisbon",
                hours = (0..5).map {
                    WeatherHour(at = (rule.now + it.hours).toWire(), temp_c = 12f - it / 2f, condition = WeatherCondition.WEATHER_CONDITION_CLEAR)
                },
            )
        val elements = listOf(
            Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 3600)),
            Element(id = "chess", chess = Chess(user = "pawnstorm", mode = ChessMode.CHESS_MODE_RAPID, rating = 1225)),
            Element(id = "weather", weather = weather),
            Element(id = "battery", battery = Battery(level = 0.34f)),
        ).map { it.copy(observed_at = rule.now.toWire(), valid_for = 10.minutes.toWire()) }.associateBy { ElementId(it.id) }
        val tiles = listOf(
            Widget(
                clock = ClockTile(ref = ElementRef(element = "time_zone")),
                forms = listOf(Form.FORM_CLOCK),
                place = Place(col = 0, row = 0, cols = 2, rows = 1),
            ),
            Widget(
                chess = ChessTile(ref = ElementRef(element = "chess")),
                forms = listOf(Form.FORM_RATING),
                place = Place(col = 2, row = 0, cols = 2, rows = 1),
            ),
            Widget(
                weather = WeatherTile(ref = ElementRef(element = "weather")),
                forms = listOf(Form.FORM_TEMP),
                place = Place(col = 0, row = 1, cols = 2, rows = 1),
            ),
            Widget(battery = BatteryTile(devices = listOf(Sample.desktop.bytes)), place = Place(col = 2, row = 1, cols = 1, rows = 1)),
        )
        val card = Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_LAPTOP)), layout = Layout(detail = tiles))
        grids(listOf(resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to elements), rule.now).detail))
    }

    @Test
    @Snapshot("client-card-look#one-quiet-form/wide-sleep-tile")
    fun stepsRimAndPawnTilesDark() = stepsRimAndPawnTiles(dark = true)

    @Test
    @Snapshot("client-card-look#one-quiet-form/wide-sleep-tile")
    fun stepsRimAndPawnTilesLight() = stepsRimAndPawnTiles(dark = false)

    @Suppress("ktlint:standard:max-line-length")
    private fun stepsRimAndPawnTiles(dark: Boolean) = rule.scene(360, 800, 3f) {
        val days = listOf(
            0 to listOf(1160, 1181, 1202, 1190, 1202, 1225),
            7_200 to listOf(1100, 1120, 1140, 1160, 1180, 1200),
            10_000 to listOf(1300, 1280, 1260, 1240, 1220, 1200),
            16_000 to listOf(1200, 1210, 1198),
        )
        val views = days.map { (count, history) ->
            val elements = listOf(
                Element(id = "steps", steps = Steps(count = count, goal = 10_000)),
                Element(id = "chess", chess = Chess(user = "pawnstorm", mode = ChessMode.CHESS_MODE_RAPID, rating = history.last(), history = history)),
            ).map { it.copy(observed_at = rule.now.toWire(), valid_for = 10.minutes.toWire()) }.associateBy { ElementId(it.id) }
            val widgets = listOf(
                Widget(
                    chess = ChessTile(ref = ElementRef(element = "chess")),
                    forms = listOf(Form.FORM_RATING),
                    place = Place(col = 0, row = 0, cols = 2, rows = 2),
                ),
                Widget(
                    measure = MeasureTile(ref = ElementRef(element = "steps")),
                    forms = listOf(Form.FORM_RING),
                    place = Place(col = 2, row = 0, cols = 1, rows = 1),
                ),
            )
            val card =
                Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)), layout = Layout(detail = widgets))
            resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to elements), rule.now).detail
        }
        val scheme = fallbackColorScheme(dark)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    views.forEach { CardGrid(it, GridKind.DETAIL, null, null) }
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    @Test
    @Snapshot("client-card-look#one-quiet-form/wide-sleep-tile")
    @Suppress("ktlint:standard:max-line-length")
    fun stepsRimOverGoalInEveryShape() = rule.scene(360, 480, 3f) {
        fun row(count: Int, vararg shapes: TileShape): List<WidgetView> {
            val steps = Element(id = "steps", steps = Steps(count = count, goal = 10_000), observed_at = rule.now.toWire(), valid_for = 10.minutes.toWire())
            val widgets = shapes.mapIndexed { i, shape ->
                Widget(
                    measure = MeasureTile(ref = ElementRef(element = "steps")),
                    forms = listOf(Form.FORM_RING),
                    shape = shape,
                    place = Place(col = i, row = 0, cols = 1, rows = 1),
                )
            }
            val card =
                Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)), layout = Layout(detail = widgets))
            return resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to mapOf(ElementId("steps") to steps)), rule.now).detail
        }
        val shapes = arrayOf(TileShape.TILE_SHAPE_ROUNDED, TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_CIRCLE)
        grids(listOf(row(14_000, *shapes), row(6_000, *shapes), row(20_000, *shapes), row(999_999, *shapes)))
    }

    private fun DesktopComposeUiTest.grids(views: List<List<WidgetView>>, dark: Boolean = false, check: DesktopComposeUiTest.() -> Unit = TextsLaidOut) {
        val scheme = fallbackColorScheme(dark)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    views.forEach { CardGrid(it, GridKind.DETAIL, null, null) }
                }
            }
        }
        waitForIdle()
        check()
        with(rule) { snapshot() }
    }

    private fun loadTiles(dark: Boolean) = rule.scene(360, 740, 3f) {
        val elements = listOf(
            Element(id = "cpu", load = Load(fraction = 0.64f, per_core = listOf(0.9f, 0.2f, 0.75f, 1.0f, 0.4f, 0.05f, 0.6f, 0.95f, 0.3f, 0.8f, 0.1f, 0.7f))),
            Element(id = "memory", storage = Storage(used_bytes = 24_051_816_857, total_bytes = 33_393_000_000)),
            Element(id = "disk", storage = Storage(used_bytes = 1_310_000_000_000, total_bytes = 2_000_000_000_000)),
            Element(id = "battery", battery = Battery(level = 0.8f)),
        ).map { it.copy(observed_at = rule.now.toWire(), valid_for = 1.minutes.toWire()) }.associateBy { ElementId(it.id) }
        fun v(
            src: String,
            form: Form,
            col: Int,
            row: Int,
            cols: Int,
            label: String = "",
            color: ColorRole = ColorRole.COLOR_UNSPECIFIED,
            shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
        ) = Widget(
            measure = MeasureTile(ref = ElementRef(element = src)),
            forms = listOf(form),
            place = Place(col = col, row = row, cols = cols, rows = 1),
            label = label,
            color = color,
            shape = shape,
        )
        val grids = listOf(
            listOf(
                v("cpu", Form.FORM_RING, 0, 0, 1),
                v("memory", Form.FORM_RING, 1, 0, 1, color = ColorRole.COLOR_PRIMARY_CONTAINER, shape = TileShape.TILE_SHAPE_COOKIE),
                v("cpu", Form.FORM_RING, 2, 0, 2, "CPU"),
            ),
            listOf(v("memory", Form.FORM_RING, 0, 0, 2, "Memory"), v("disk", Form.FORM_RING, 2, 0, 2, "Disk")),
            listOf(
                v("cpu", Form.FORM_FIGURE, 0, 0, 1),
                v("memory", Form.FORM_FIGURE, 1, 0, 1),
                v("disk", Form.FORM_FIGURE, 2, 0, 1),
                v("battery", Form.FORM_FIGURE, 3, 0, 1, color = ColorRole.COLOR_TERTIARY_CONTAINER),
            ),
            listOf(v("cpu", Form.FORM_RING, 0, 0, 1, "CPU"), v("memory", Form.FORM_RING, 1, 0, 1, "RAM"), v("cpu", Form.FORM_RING, 2, 0, 2, "CPU")),
        )
        val views = grids.map { widgets ->
            val card = Card(
                devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)),
                layout = Layout(detail = widgets),
            )
            resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to elements), rule.now).detail
        }
        val scheme = fallbackColorScheme(dark)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    views.forEach { CardGrid(it, GridKind.DETAIL, null, null) }
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }
}
