package app.fresence.ui.editor

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.model.ACCESSORY_MOUSE
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.boundCard
import app.fresence.model.scene.DeviceInput
import app.fresence.model.toWire
import app.fresence.ui.editor.battery.AccessoryOption
import app.fresence.ui.editor.battery.BatteryChoices
import app.fresence.ui.editor.battery.InputDevices
import app.fresence.ui.editor.battery.accessoryOptions
import app.fresence.ui.editor.battery.batteryChoices
import app.fresence.ui.editor.battery.keepingAccessoriesOf
import app.fresence.ui.editor.battery.observedAt
import app.fresence.ui.editor.battery.ownAccessories
import app.fresence.ui.editor.battery.withAccessories
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AccessoryOffer
import app.fresence.ui.platform.AccessorySearch
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Color
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class BatteryDevicesTest {
    private val devices = List(5) { "device-$it".encodeUtf8() }

    private fun tile(count: Int = 1, cols: Int = 2, rows: Int = 1) = Widget(
        battery = BatteryTile(devices = devices.take(count)),
        place = Place(cols = cols, rows = rows),
    )

    @Test
    fun aNewBatteryListsTheDeviceItWasAddedFrom() {
        val tile = assertNotNull(newTile(WidgetKind.BATTERY, "battery", device = devices[0]))
        assertEquals(listOf(devices[0]), tile.battery?.devices)
    }

    @Test
    fun turningDevicesOnAppendsThemInTheOwnersOrder() {
        val changed = tile().togglingBattery(devices[2]).togglingBattery(devices[1])
        assertEquals(listOf(devices[0], devices[2], devices[1]), changed.battery?.devices)
    }

    @Test
    fun theLastDeviceCannotBeTurnedOffAndAFifthCannotBeTurnedOn() {
        assertEquals(tile(), tile().togglingBattery(devices[0]))
        assertEquals(tile(4, 2, 2), tile(4, 2, 2).togglingBattery(devices[4]))
    }

    @Test
    fun aThirdDeviceSnapsAWideBatteryToTwoByTwo() {
        val changed = tile(2).togglingBattery(devices[2])
        assertEquals(Place(cols = 2, rows = 2), changed.place)
    }

    @Test
    fun removingTheThirdDeviceKeepsTheWidthAndSnapsToTwoByOne() {
        val changed = tile(3, 2, 2).togglingBattery(devices[2])
        assertEquals(Place(cols = 2, rows = 1), changed.place)
        assertEquals(devices.take(2), changed.battery?.devices)
    }

    @Test
    fun aFourthDeviceKeepsATwoByTwoSizeAndARemovedFourthShrinksFourByOne() {
        assertEquals(Place(cols = 2, rows = 2), tile(3, 2, 2).togglingBattery(devices[3]).place)
        assertEquals(Place(cols = 2, rows = 2), tile(4, 4, 1).togglingBattery(devices[3]).place)
    }

    @Test
    fun aDeviceEditKeepsTheStylePlaceAndUnknownFields() {
        val unknown = "a00601".decodeHex()
        val original = tile().copy(
            color = Color.COLOR_SECONDARY_CONTAINER,
            label = "Battery",
            unknownFields = unknown,
            battery = BatteryTile(devices = devices.take(1), unknownFields = unknown),
            place = Place(col = 2, row = 1, cols = 2, rows = 1),
        )
        assertEquals(original.copy(battery = original.battery!!.copy(devices = devices.take(2))), original.togglingBattery(devices[1]))
    }

    @Test
    fun aThirdDeviceInTheTopRowIsRefusedInsteadOfMovingTheTileIntoDetail() {
        val original = Layout(row = listOf(tile(2)))
        assertNull(original.togglingBattery(GridKind.ROW, 0, devices[2]))
    }

    @Test
    fun aToggleThatCannotFitLeavesTheLayoutAlone() {
        val full = Layout(row = listOf(tile(2)), detail = listOf(Widget(place = Place(cols = 4, rows = 4))))
        assertNull(full.togglingBattery(GridKind.ROW, 0, devices[2]))
        assertEquals(devices.take(2), full.row.single().battery?.devices)
    }

    @Test
    fun aDeviceThatNeedsMoreRoomThanTheTileHasInPlaceIsRefusedInsteadOfMovingIt() {
        val obstacle = Widget(place = Place(col = 0, row = 1, cols = 2, rows = 1))
        val original = Layout(detail = listOf(tile(2), obstacle))
        assertNull(original.togglingBattery(GridKind.DETAIL, 0, devices[2]))
    }

    @Test
    fun aDeviceThatFitsInPlaceKeepsTheTilePosition() {
        val original = Layout(detail = listOf(tile(2).copy(place = Place(col = 2, row = 0, cols = 2, rows = 1))))
        val changed = assertNotNull(original.togglingBattery(GridKind.DETAIL, 0, devices[2]))
        assertEquals(Place(col = 2, cols = 2, rows = 2), changed.detail[0].place)
        assertEquals(devices.take(3), changed.detail[0].battery?.devices)
    }

    @Test
    fun theChoicesIncludeOnlyActiveListedDevicesThatReportABattery() {
        val ids = devices.map(::DeviceId)
        val readings = OwnReadings(
            listed = devices.take(4).map { Device(device_id = it) },
            active = setOf(ids[0], ids[1], ids[3], ids[4]),
            elements = mapOf(
                ids[0] to mapOf(ElementId("battery") to Element(battery = Battery(level = 0.5f))),
                ids[2] to mapOf(ElementId("battery") to Element(battery = Battery(level = 0.5f))),
                ids[4] to mapOf(ElementId("battery") to Element(battery = Battery(level = 0.5f))),
            ),
        )
        assertEquals(devices.take(1), readings.batteryDevices.map { it.device_id })
    }

    @Test
    fun aLaptopThatNoTileNamesYetIsAChoiceBeforeItReportsABattery() {
        val ids = devices.map(::DeviceId)
        val readings = OwnReadings(
            listed = listOf(
                Device(device_id = devices[0], kind = DeviceKind.DEVICE_KIND_LAPTOP),
                Device(device_id = devices[1], kind = DeviceKind.DEVICE_KIND_DESKTOP),
            ),
            active = setOf(ids[0], ids[1]),
        )
        assertEquals(listOf(devices[0]), readings.batteryDevices.map { it.device_id })
    }

    @Test
    fun aNewBatteryFromADeviceWithoutOneListsTheAccountsBatteryDevice() {
        val ids = devices.map(::DeviceId)
        val readings = OwnReadings(
            listed = devices.take(2).map { Device(device_id = it) },
            active = setOf(ids[0], ids[1]),
            currentDevice = ids[0],
            elements = mapOf(ids[1] to mapOf(ElementId("battery") to Element(battery = Battery(level = 0.5f)))),
        )
        assertEquals(devices[1], readings.newBatteryDevice)
        assertEquals(devices[0], OwnReadings(currentDevice = ids[0]).newBatteryDevice)
    }

    @Test
    fun aNewBatteryOnAComputerWithoutOneStartsEmptyAndIsValidDrawnAndSaved() {
        val computer = Device(device_id = devices[0], kind = DeviceKind.DEVICE_KIND_DESKTOP)
        val own = OwnReadings(listed = listOf(computer), active = setOf(DeviceId(devices[0])), currentDevice = DeviceId(devices[0]))
        val tile = assertNotNull(newTile(WidgetKind.BATTERY, "battery", device = own.newBatteryDevice))
        val layout = Layout(detail = listOf(tile))

        assertEquals(emptyList(), tile.battery?.devices)
        assertEquals(emptyList(), layout.problems(emptyList(), ""))
        assertEquals(WidgetState.Absent, previewCard(layout, own, SampleElements(emptyMap()), now).card.detail.single().state)
        assertEquals(layout, boundCard(Card(layout = layout)).layout)
    }

    @Test
    fun aRevokedDeviceOnTheTileStaysInTheChoicesToBeTurnedOff() {
        val ids = devices.map(::DeviceId)
        val readings = OwnReadings(
            listed = devices.take(2).map { Device(device_id = it, name = "d$it") },
            active = setOf(ids[0]),
            elements = mapOf(ids[0] to mapOf(ElementId("battery") to Element(battery = Battery(level = 0.5f)))),
        )
        assertEquals(listOf(devices[1], devices[2]), readings.batteryGone(BatteryTile(devices = devices.take(3))).map { it.device_id })
    }

    private val now = kotlin.time.Instant.parse("2026-12-04T12:00:00Z")
    private val buds = ElementRef(element = "accessory:a1:battery", device = devices[0])
    private val old = ElementRef(element = "accessory:b2:battery", device = devices[1])

    private fun headphones(ref: ElementRef, name: String, seenHoursAgo: Int? = null) = Element(
        id = ref.element,
        accessory = Accessory(
            name = name,
            kind = "headphones",
            battery = Battery(level = 0.4f),
            seen_at = seenHoursAgo?.let { (now - it.hours).toWire() },
        ),
        observed_at = now.toWire(),
        valid_for = 10.minutes.toWire(),
    )

    private val phoneAlone = OwnReadings(listed = devices.take(2).map { Device(device_id = it) }, active = setOf(DeviceId(devices[0])))

    @Test
    fun headphonesTakeARowUpToFourAndSnapTheSizeLikeADevice() {
        assertEquals(Place(cols = 2, rows = 2), tile(2).togglingAccessory(buds).place)
        assertEquals(tile(4, 2, 2), tile(4, 2, 2).togglingAccessory(buds))
        val alone = tile().togglingAccessory(buds).togglingBattery(devices[0])
        assertEquals(BatteryTile(accessories = listOf(buds)), alone.battery)
        assertEquals(alone, alone.togglingAccessory(buds))
    }

    @Test
    fun headphonesOfAnotherRoomAreAChoiceWithTheirNameAndDrawInThePreview() {
        val own = phoneAlone.withAccessories(mapOf(buds to headphones(buds, "Buds", seenHoursAgo = 3)))
        val choice = own.accessoryOptions(BatteryTile(devices = devices.take(1)), now) { false }.single()
        assertEquals(listOf("Buds", "headphones", now - 3.hours, false), listOf(choice.name, choice.kind, choice.lastSeen, choice.gone))
        val row = own.resolve(Layout(detail = listOf(Widget(battery = BatteryTile(accessories = listOf(buds))))), now).detail.single().batteries.single()
        assertEquals("Buds", row.device.name?.value)
    }

    @Test
    fun headphonesOfARevokedPhoneAreAChoiceOnlyOnTheTileThatListsThem() {
        val own = phoneAlone.withAccessories(mapOf(old to headphones(old, "Old buds")))
        assertEquals(emptyList(), own.accessoryOptions(BatteryTile(devices = devices.take(1)), now) { false })
        assertEquals(listOf(true), own.accessoryOptions(BatteryTile(accessories = listOf(old)), now) { false }.map { it.gone })
    }

    @Test
    fun headphonesTurnedOffOnTheirLastTileCanBeTurnedBackOn() {
        val before = phoneAlone.withAccessories(mapOf(buds to headphones(buds, "Buds")))
        val after = phoneAlone.withAccessories(emptyMap()).keepingAccessoriesOf(before)
        assertEquals(listOf("Buds"), after.accessoryOptions(BatteryTile(devices = devices.take(1)), now) { false }.map { it.name })
    }

    @Test
    fun aListedAccessoryWithoutAReadingKeepsTheReadingSeenBefore() {
        val before = phoneAlone.withAccessories(mapOf(buds to headphones(buds, "Buds")))
        val after = phoneAlone.withAccessories(mapOf(buds to null)).keepingAccessoriesOf(before)
        assertEquals("Buds", after.accessories[buds]?.accessory?.name)
    }

    @Test
    fun headphonesAddedOnThisDeviceDrawTheirChargeBeforeAnyRoomPublishesThem() {
        val undated = headphones(buds, "Buds").copy(observed_at = null, valid_for = null)
        val agent = SampleAgent(DemoClock())
        val model = agent.model.value
        val me = assertNotNull(model.me).device
        val ref = buds.copy(device = me.bytes)
        val added = ownAccessories(model, mapOf(ElementId(ref.element) to undated).observedAt(now))
        val own = OwnReadings(listed = listOf(Device(device_id = me.bytes)), active = setOf(me), currentDevice = me).withAccessories(added)
        val row = own.resolve(Layout(detail = listOf(Widget(battery = BatteryTile(accessories = listOf(ref))))), now).detail.single().batteries.single()
        assertEquals(0.4f, row.element?.element?.accessory?.battery?.level)
        assertEquals(false, row.offline)
    }
}

private class FakeAccessories(private val answer: AccessorySearch, override val kind: String = ACCESSORY_HEADPHONES) : Accessories {
    var asked = 0
    override val known: Flow<Map<ElementId, Element>> = flowOf(emptyMap())

    override suspend fun find(): AccessorySearch {
        asked++
        return answer
    }
}

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class WidgetPanelBatteryTest {
    @Test
    fun anInputTakesSeveralDevicesOrOneAndNeverADeviceThatCannotReadIt() = androidx.compose.ui.test.v2.runComposeUiTest {
        val phones = listOf("Pixel 8", "Old phone").map { Device(device_id = it.encodeUtf8(), name = it, kind = DeviceKind.DEVICE_KIND_PHONE) }
        val desktop = Device(device_id = "Tower".encodeUtf8(), name = "Tower", kind = DeviceKind.DEVICE_KIND_DESKTOP)
        val listed = phones + desktop
        val readings = OwnReadings(listed, listed.mapTo(HashSet()) { DeviceId(it.device_id) }, currentDevice = DeviceId(desktop.device_id))
        fun of(device: Device) = ElementRef(element = "steps", device = device.device_id)
        val chosen = androidx.compose.runtime.mutableStateOf(listOf(of(phones[0])))
        val many = androidx.compose.runtime.mutableStateOf(true)
        setContent {
            androidx.compose.material3.MaterialTheme {
                InputDevices(DeviceInput("walk", "Walks", "steps", many.value), chosen.value, readings, Instant.DISTANT_PAST, null) { chosen.value = it }
            }
        }
        onNodeWithText("Walks").assertExists()
        onNodeWithContentDescription("Tower").assertDoesNotExist()
        onNodeWithContentDescription("Pixel 8").assertIsNotEnabled()
        onNodeWithContentDescription("Old phone").performClick()
        assertEquals(phones.map(::of), chosen.value)
        onNodeWithContentDescription("Pixel 8").performClick()
        assertEquals(listOf(of(phones[1])), chosen.value)
        many.value = false
        onNodeWithContentDescription("Pixel 8").performClick()
        assertEquals(listOf(of(phones[0])), chosen.value)
    }

    @Test
    fun aListInputWithAccessoriesOffersThemByNameAndOneWithoutThemDoesNot() = androidx.compose.ui.test.v2.runComposeUiTest {
        val now = Instant.fromEpochSeconds(1_800_000_000)
        val phone = Device(device_id = "Pixel 8".encodeUtf8(), name = "Pixel 8", kind = DeviceKind.DEVICE_KIND_PHONE)
        val battery = ElementRef(element = "battery", device = phone.device_id)
        val buds = ElementRef(element = "accessory:01:battery", device = phone.device_id)
        val heard = Element(id = buds.element, accessory = Accessory(name = "Buds", kind = "headphones", battery = Battery(level = 0.4f)))
        val sent = mapOf(ElementId(buds.element) to heard.copy(observed_at = now.toWire(), valid_for = 10.minutes.toWire()))
        val model = SampleAgent(DemoClock()).model.value.copy(readingsElsewhere = mapOf(DeviceId(phone.device_id) to sent))
        val readings = OwnReadings(listOf(phone), setOf(DeviceId(phone.device_id)), currentDevice = DeviceId(phone.device_id))
            .withAccessories(ownAccessories(model).filterKeys { it == buds })
        val chosen = androidx.compose.runtime.mutableStateOf(listOf(battery))
        val takes = androidx.compose.runtime.mutableStateOf(true)
        setContent {
            androidx.compose.material3.MaterialTheme {
                val input = DeviceInput("power", "Power", "battery", many = true, accessories = takes.value)
                InputDevices(input, chosen.value, readings, now, null) { chosen.value = it }
            }
        }
        onNodeWithContentDescription("Buds").performClick()
        assertEquals(listOf(battery, buds), chosen.value)
        onNodeWithContentDescription("Pixel 8").performClick()
        assertEquals(listOf(buds), chosen.value)
        onNodeWithContentDescription("Buds").assertIsNotEnabled()
        takes.value = false
        onNodeWithContentDescription("Buds").assertDoesNotExist()
    }

    @Test
    fun togglesKeepOneDeviceAndSnapWhenAThirdIsSelected() = androidx.compose.ui.test.v2.runComposeUiTest {
        val devices = listOf("Pixel 8", "Laptop", "iPad").map { Device(device_id = it.encodeUtf8(), name = it) }
        val widget = androidx.compose.runtime.mutableStateOf(
            Widget(
                battery = BatteryTile(devices = devices.take(2).map { it.device_id }),
                place = Place(cols = 2, rows = 1),
            ),
        )
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            widget.value,
                            PanelContent(battery = BatteryChoices(devices)),
                            PanelActions(onChange = { widget.value = it }, onBatteryToggle = { widget.value = widget.value.togglingBattery(it) }),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithText("Laptop").performClick()
        assertEquals(listOf(devices[0].device_id), widget.value.battery?.devices)
        onNodeWithText("Pixel 8").assertIsNotEnabled()
        onNodeWithText("Laptop").performClick()
        onNodeWithText("iPad").performClick()
        assertEquals(devices.map { it.device_id }, widget.value.battery?.devices)
        assertEquals(Place(cols = 2, rows = 2), widget.value.place)
    }

    @Test
    fun leavingABatteryTileForAnotherKeepsItsDevicesWhileTheRowCloses() = androidx.compose.ui.test.v2.runComposeUiTest {
        val devices = listOf("Pixel 8", "Laptop").map { Device(device_id = it.encodeUtf8(), name = it) }
        val battery = Widget(battery = BatteryTile(devices = devices.take(1).map { it.device_id }), place = Place(cols = 2, rows = 1))
        val text = Widget(text = TextTile(text = "Hello"), place = Place(cols = 2, rows = 1))
        val shown = androidx.compose.runtime.mutableStateOf(battery to PanelContent(battery = BatteryChoices(devices)))
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn { widgetPanel(shown.value.first, shown.value.second, PanelActions(onChange = {}), tile = "tile") }
                }
            }
        }
        onNodeWithText("Laptop").assertExists()
        mainClock.autoAdvance = false
        shown.value = text to PanelContent()
        repeat(3) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Laptop").assertExists()
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Laptop").assertDoesNotExist()
    }

    @Test
    fun theLastLiveDeviceCannotBeTurnedOffBesideARevokedOne() = androidx.compose.ui.test.v2.runComposeUiTest {
        val devices = listOf("Pixel 8", "Old tablet").map { Device(device_id = it.encodeUtf8(), name = it) }
        val widget = androidx.compose.runtime.mutableStateOf(
            Widget(
                battery = BatteryTile(devices = devices.map { it.device_id }),
                place = Place(cols = 2, rows = 1),
            ),
        )
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            widget.value,
                            PanelContent(battery = BatteryChoices(devices, gone = setOf(devices[1].device_id))),
                            PanelActions(onChange = { widget.value = it }, onBatteryToggle = { widget.value = widget.value.togglingBattery(it) }),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithText("Pixel 8").assertIsNotEnabled()
        onNodeWithText("Old tablet").performClick()
        assertEquals(listOf(devices[0].device_id), widget.value.battery?.devices)
    }

    @Test
    fun theLastDeviceCanBeTurnedOffBesideListedHeadphones() = androidx.compose.ui.test.v2.runComposeUiTest {
        val phone = Device(device_id = "Pixel 8".encodeUtf8(), name = "Pixel 8")
        val headphones = ElementRef(element = "accessory:a1:battery", device = phone.device_id)
        val widget = androidx.compose.runtime.mutableStateOf(
            Widget(
                battery = BatteryTile(devices = listOf(phone.device_id), accessories = listOf(headphones)),
                place = Place(cols = 2, rows = 1),
            ),
        )
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            widget.value,
                            PanelContent(
                                battery = BatteryChoices(
                                    listOf(phone, Device(device_id = "Laptop".encodeUtf8(), name = "Laptop")),
                                    accessories = listOf(AccessoryOption(headphones, "Buds", "headphones")),
                                ),
                            ),
                            PanelActions(
                                onChange = { widget.value = it },
                                onBatteryToggle = { widget.value = widget.value.togglingBattery(it) },
                                onAccessoryToggle = { widget.value = widget.value.togglingAccessory(it) },
                            ),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithText("Pixel 8").performClick()
        assertEquals(BatteryTile(accessories = listOf(headphones)), widget.value.battery)
        onNodeWithText("Buds").assertIsNotEnabled()
        onNodeWithText("Laptop").performClick()
        onNodeWithText("Buds").performClick()
        assertEquals(BatteryTile(devices = listOf("Laptop".encodeUtf8())), widget.value.battery)
    }

    @Test
    fun aTileOfHeadphonesOnlyShowsTheirToggleWithoutAnyDevice() = androidx.compose.ui.test.v2.runComposeUiTest {
        val headphones = ElementRef(element = "accessory:a1:battery", device = "Pixel 8".encodeUtf8())
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            Widget(battery = BatteryTile(accessories = listOf(headphones)), place = Place(cols = 2, rows = 1)),
                            PanelContent(battery = BatteryChoices(accessories = listOf(AccessoryOption(headphones, "Buds", "headphones")))),
                            PanelActions(onChange = {}),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithContentDescription("Buds").assertIsNotEnabled()
    }

    @Test
    fun theDisabledLastDeviceSaysATileKeepsOneDevice() = androidx.compose.ui.test.v2.runComposeUiTest {
        val now = kotlin.time.Instant.parse("2026-12-04T12:00:00Z")
        val devices = listOf("Pixel 8", "Laptop").map { Device(device_id = it.encodeUtf8(), name = it, kind = DeviceKind.DEVICE_KIND_PHONE) }
        val own = OwnReadings(listed = devices, active = devices.mapTo(HashSet()) { DeviceId(it.device_id) })
        val tile = Widget(battery = BatteryTile(devices = devices.take(1).map { it.device_id }), place = Place(cols = 2, rows = 1))
        val choices = own.batteryChoices(checkNotNull(tile.battery), Layout(detail = listOf(tile)), GridKind.DETAIL, 0, now, found = null)
        setContent {
            app.fresence.ui.app.TileTime(now) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            tile,
                            PanelContent(battery = choices),
                            PanelActions(onChange = {}),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithText("A tile keeps at least one device").assertExists()
        onAllNodesWithText("A tile keeps at least one device").assertCountEquals(1)
    }

    @Test
    fun anOfflineDeviceRowInThePanelSaysWhenItWasLastSeen() = androidx.compose.ui.test.v2.runComposeUiTest {
        val now = kotlin.time.Instant.parse("2026-12-04T12:00:00Z")
        val ids = listOf("Pixel 8", "iPad").map { it.encodeUtf8() }
        fun reading(hoursAgo: Int) = mapOf(
            ElementId("battery") to Element(
                battery = Battery(level = 0.4f),
                observed_at = (now - hoursAgo.hours).toWire(),
                valid_for = 10.minutes.toWire(),
            ),
        )
        val own = OwnReadings(
            listed = ids.map { Device(device_id = it, name = it.utf8()) },
            active = ids.mapTo(HashSet(), ::DeviceId),
            elements = mapOf(DeviceId(ids[0]) to reading(0), DeviceId(ids[1]) to reading(3)),
        )
        setContent {
            app.fresence.ui.app.TileTime(now) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            Widget(battery = BatteryTile(devices = ids.take(1)), place = Place(cols = 2, rows = 1)),
                            PanelContent(battery = BatteryChoices(own.batteryDevices, lastSeen = own.batteryLastSeen(now))),
                            PanelActions(onChange = {}),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        onNodeWithText("Pixel 8").assertExists()
        onNodeWithText("iPad").assertExists()
        onNodeWithText("· 3h", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aTabletRowInThePanelDrawsTheTabletOutlineOfTheTile() = androidx.compose.ui.test.v2.runComposeUiTest {
        val tablet = Device(device_id = "iPad".encodeUtf8(), name = "iPad", kind = DeviceKind.DEVICE_KIND_TABLET)
        setContent {
            app.fresence.ui.app.TileTime(kotlin.time.Instant.parse("2026-12-04T12:00:00Z")) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn {
                        widgetPanel(
                            Widget(battery = BatteryTile(devices = listOf(tablet.device_id)), place = Place(cols = 2, rows = 1)),
                            PanelContent(battery = BatteryChoices(listOf(tablet))),
                            PanelActions(onChange = {}),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        val outline = androidx.compose.ui.test.SemanticsMatcher("tablet outline") { node -> node.config.any { it.key.name == "TabletOutline" } }
        onNode(outline, useUnmergedTree = true).assertExists()
    }

    private val phone = Device(device_id = "Pixel 8".encodeUtf8(), name = "Pixel 8", kind = DeviceKind.DEVICE_KIND_PHONE)
    private val own = OwnReadings(listed = listOf(phone), active = setOf(DeviceId(phone.device_id)), currentDevice = DeviceId(phone.device_id))
    private val now = kotlin.time.Instant.parse("2026-12-04T12:00:00Z")

    private fun androidx.compose.ui.test.ComposeUiTest.panelOf(layout: MutableState<Layout>, accessories: Accessories?) = setContent {
        val runner = rememberRunner(rememberCoroutineScope())
        app.fresence.ui.app.TileTime(now) {
            androidx.compose.runtime.CompositionLocalProvider(LocalRunner provides runner) {
                androidx.compose.material3.MaterialTheme {
                    val shown = layout.value
                    val tile = shown.detail.first()
                    LazyColumn(Modifier.width(360.dp)) {
                        widgetPanel(
                            tile,
                            PanelContent(battery = own.batteryChoices(tile.battery!!, shown, GridKind.DETAIL, 0, now, accessories)),
                            PanelActions(
                                onChange = {},
                                onAccessoryToggle = { ref -> shown.togglingAccessory(GridKind.DETAIL, 0, ref)?.let { layout.value = it } },
                            ),
                            tile = "tile",
                        )
                    }
                }
            }
        }
    }

    private fun phoneTile() = mutableStateOf(
        Layout(detail = listOf(Widget(battery = BatteryTile(devices = listOf(phone.device_id)), place = Place(cols = 2, rows = 1)))),
    )

    @Test
    fun headphonesPickedFromTheOffersAreListedOnTheTileOnce() = androidx.compose.ui.test.v2.runComposeUiTest {
        val layout = phoneTile()
        val offers = listOf("Buds", "Studio").map { name -> AccessoryOffer(name) { ElementId("accessory:$name:battery") } }
        val accessories = FakeAccessories(AccessorySearch.Found(offers))
        panelOf(layout, accessories)
        waitForIdle()
        assertEquals(0, accessories.asked)
        onNodeWithText("Add headphones").performClick()
        onNodeWithText("Buds").performClick()
        waitForIdle()
        assertEquals(listOf(ElementRef(element = "accessory:Buds:battery", device = phone.device_id)), layout.value.detail.single().battery?.accessories)
        onNodeWithText("Studio").assertExists()
        assertEquals(1, accessories.asked)
    }

    @Test
    fun aRefusedPermissionSaysWhatIsMissingAndLeavesTheButton() = androidx.compose.ui.test.v2.runComposeUiTest {
        val layout = phoneTile()
        val before = layout.value
        panelOf(layout, FakeAccessories(AccessorySearch.Denied))
        onNodeWithText("Add headphones").performClick()
        onNodeWithText("Access to nearby devices is not allowed, headphones cannot be found without it").assertExists()
        onNodeWithText("Add headphones").assertIsEnabled()
        assertEquals(before, layout.value)
    }

    @Test
    fun aPhoneWithNothingPairedSaysSo() = androidx.compose.ui.test.v2.runComposeUiTest {
        panelOf(phoneTile(), FakeAccessories(AccessorySearch.Found(emptyList())))
        onNodeWithText("Add headphones").performClick()
        onNodeWithText("No headphones to add. Check that Bluetooth is on and they are paired with this phone").assertExists()
    }

    @Test
    fun aComputerWithNoWirelessMouseSaysSo() = androidx.compose.ui.test.v2.runComposeUiTest {
        panelOf(phoneTile(), FakeAccessories(AccessorySearch.Found(emptyList()), ACCESSORY_MOUSE))
        onNodeWithText("Add headphones").assertDoesNotExist()
        onNodeWithText("Add a mouse").performClick()
        onNodeWithText("No wireless mouse found. Turn it on and check that it is connected to this computer").assertExists()
    }

    @Test
    fun aMouseWithoutANameIsOfferedAsADevice() = androidx.compose.ui.test.v2.runComposeUiTest {
        val layout = phoneTile()
        val mouse = AccessoryOffer("") { ElementId("accessory:m1:battery") }
        panelOf(layout, FakeAccessories(AccessorySearch.Found(listOf(mouse)), ACCESSORY_MOUSE))
        onNodeWithText("Add a mouse").performClick()
        onNodeWithText("Device").performClick()
        waitForIdle()
        assertEquals(listOf(ElementRef(element = "accessory:m1:battery", device = phone.device_id)), layout.value.detail.single().battery?.accessories)
    }

    @Test
    fun headphonesCannotBeAddedWhereTheTileHasNoRoom() = androidx.compose.ui.test.v2.runComposeUiTest {
        val refs = List(3) { ElementRef(element = "accessory:$it:battery", device = phone.device_id) }
        val full = Widget(battery = BatteryTile(devices = listOf(phone.device_id), accessories = refs), place = Place(cols = 2, rows = 2))
        panelOf(mutableStateOf(Layout(detail = listOf(full))), FakeAccessories(AccessorySearch.Denied))
        onNodeWithText("Add headphones").assertIsNotEnabled()
        onNodeWithText("No room for another device here").assertExists()
    }

    @Test
    fun aDeviceThatReadsNoHeadphonesHasNoButton() = androidx.compose.ui.test.v2.runComposeUiTest {
        panelOf(phoneTile(), null)
        onNodeWithContentDescription("Pixel 8").assertExists()
        onNodeWithText("Add headphones").assertDoesNotExist()
    }

    @Test
    fun aLongAccessoryNameLeavesTheTimeSeenWhole() = androidx.compose.ui.test.v2.runComposeUiTest {
        val ref = ElementRef(element = "accessory:a1:battery", device = phone.device_id)
        val long = AccessoryOption(ref, "Old studio headphones of the living room", "headphones", lastSeen = now - 3.hours)
        setContent {
            app.fresence.ui.app.TileTime(now) {
                androidx.compose.material3.MaterialTheme {
                    LazyColumn(Modifier.width(360.dp)) {
                        widgetPanel(
                            Widget(battery = BatteryTile(devices = listOf(phone.device_id), accessories = listOf(ref)), place = Place(cols = 2, rows = 1)),
                            PanelContent(battery = BatteryChoices(listOf(phone, phone.copy(device_id = "b".encodeUtf8())), accessories = listOf(long))),
                            PanelActions(onChange = {}),
                            tile = "tile",
                        )
                    }
                }
            }
        }
        val seen = onNodeWithText("· 3h", useUnmergedTree = true).fetchSemanticsNode()
        val row = onNodeWithContentDescription(long.name).fetchSemanticsNode().boundsInRoot
        assertTrue(seen.size.width > 0 && seen.boundsInRoot.width >= seen.size.width && seen.boundsInRoot.right <= row.right, "$row ${seen.boundsInRoot}")
    }
}
