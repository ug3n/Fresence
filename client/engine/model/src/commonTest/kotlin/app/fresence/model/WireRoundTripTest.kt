package app.fresence.model

import com.squareup.wire.Instant
import com.squareup.wire.Message
import com.squareup.wire.ProtoAdapter
import fresence.catalog.v1.GetPackResponse
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Card
import fresence.content.v1.Date
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Refreshed
import fresence.content.v1.Widget
import fresence.health.v1.CheckResponse
import fresence.identity.v1.AuthProof
import fresence.local.v1.Command
import fresence.local.v1.Config
import fresence.media.v1.DeleteMediaRequest
import fresence.options.v1.Access
import fresence.rooms.v1.GetLogRequest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WireRoundTripTest {
    private fun <M : Message<M, *>> roundTrip(adapter: ProtoAdapter<M>, message: M) {
        assertEquals(message, adapter.decode(adapter.encode(message)))
    }

    @Test
    fun identity() = roundTrip(
        AuthProof.ADAPTER,
        AuthProof(
            device_id = "dev".encodeUtf8(),
            nonce = ByteArray(32) { it.toByte() }.toByteString(),
            server_origin = "https://example.test",
            account_id = "acc".encodeUtf8(),
        ),
    )

    @Test
    fun rooms() = roundTrip(GetLogRequest.ADAPTER, GetLogRequest(group_id = "group".encodeUtf8(), after_seq = 7))

    @Test
    fun roomsKeepsZeroApartFromDefault() {
        val decoded = GetLogRequest.ADAPTER.decode(GetLogRequest.ADAPTER.encode(GetLogRequest(after_seq = 0)))
        assertEquals(0L, decoded.after_seq)
    }

    @Test
    fun media() = roundTrip(DeleteMediaRequest.ADAPTER, DeleteMediaRequest(media_id = "m".encodeUtf8()))

    @Test
    fun catalog() = roundTrip(GetPackResponse.ADAPTER, GetPackResponse(ciphertext = "c".encodeUtf8()))

    @Test
    fun content() = roundTrip(
        Card.ADAPTER,
        Card(name = "Ann", devices = listOf(Device(device_id = "d".encodeUtf8(), name = "Pixel", kind = DeviceKind.DEVICE_KIND_PHONE))),
    )

    private val fetchedAt = Instant.ofEpochSecond(1_800_000_000, 0)

    private val air = AirQuality(us_aqi = 160, main_pollutant = "p2", lat_e1 = 558, lon_e1 = -376, city = "Moscow")

    private val flight = Flight(
        callsign = "AFL1234",
        lat_deg = 55.9f,
        lon_deg = 37.4f,
        altitude_m = 11_000f,
        ground_speed_kmh = 800f,
        track_deg = 312f,
        on_ground = false,
    )

    @Test
    fun airAndFlightTiles() {
        val ref = ElementRef(element = "air")
        roundTrip(Widget.ADAPTER, Widget(air = AirTile(ref = ref)))
        roundTrip(
            Widget.ADAPTER,
            Widget(
                flight = FlightTile(
                    ref = ElementRef(element = "flight"),
                    flight_number = "SU1234",
                    callsign = "AFL1234",
                    date = Date(2026, 11, 10),
                    origin = "SVO",
                    destination = "LED",
                ),
            ),
        )
    }

    @Test
    fun airAndFlightElements() {
        roundTrip(Element.ADAPTER, Element(id = "air", air = air))
        roundTrip(Element.ADAPTER, Element(id = "flight", flight = flight))
    }

    @Test
    fun refreshedKeepsTheOwnerElementAndEitherValue() {
        val owner = "bob".encodeUtf8()
        val viaAir = Element(id = "refreshed:626f62:air", refreshed = Refreshed(owner_account = owner, element = "air", fetched_at = fetchedAt, air = air))
        val viaFlight = Element(
            id = "refreshed:626f62:flight",
            refreshed = Refreshed(owner_account = owner, element = "flight", fetched_at = fetchedAt, flight = flight),
        )
        roundTrip(Element.ADAPTER, viaAir)
        roundTrip(Element.ADAPTER, viaFlight)
        assertEquals(air, Element.ADAPTER.decode(Element.ADAPTER.encode(viaAir)).refreshed?.air)
        assertNull(Element.ADAPTER.decode(Element.ADAPTER.encode(viaAir)).refreshed?.flight)
    }

    @Test
    fun airCellHoldsTenthsOfADegreeEitherSide() {
        val cell = AirQuality(lat_e1 = -900, lon_e1 = -1800)
        val decoded = AirQuality.ADAPTER.decode(AirQuality.ADAPTER.encode(cell))
        assertEquals(-900, decoded.lat_e1)
        assertEquals(-1800, decoded.lon_e1)
    }

    @Test
    fun local() = roundTrip(
        Config.ADAPTER,
        Config(
            players = listOf("spotify"),
            detect_dnd = true,
            collect_interval_s = 30,
            commands = listOf(Command(id = "a", command = "uptime", interval_s = 60)),
        ),
    )

    @Test
    fun localKeepsAnExplicitOffApartFromAbsent() {
        val off = Config(detect_dnd = false)
        val decoded = Config.ADAPTER.decode(Config.ADAPTER.encode(off))
        assertEquals(off, decoded)
        assertEquals(false, decoded.detect_dnd)

        val fresh = Config.ADAPTER.decode(Config.ADAPTER.encode(Config()))
        assertEquals(Config(), fresh)
        assertNull(fresh.detect_dnd)
    }

    @Test
    fun health() = roundTrip(CheckResponse.ADAPTER, CheckResponse(status = CheckResponse.Status.STATUS_SERVING))

    @Test
    fun options() {
        val adapter = Access.ADAPTER
        assertEquals(Access.ACCESS_AUTHENTICATED, assertNotNull(Access.fromValue(Access.ACCESS_AUTHENTICATED.value)))
        assertEquals(Access.ACCESS_PUBLIC, adapter.decode(adapter.encode(Access.ACCESS_PUBLIC)))
    }
}
