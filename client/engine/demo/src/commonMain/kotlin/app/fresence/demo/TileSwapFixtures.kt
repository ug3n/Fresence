package app.fresence.demo

import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.onboarding.sample.game
import app.fresence.ui.onboarding.sample.measure
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.ref
import app.fresence.ui.onboarding.sample.track
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** One state of a tile as the grid receives it: the resolved view of the widget over the elements of that moment. */
class SwapState(val name: String, val view: WidgetView)

/** The states one tile kind moves between; the swap guards walk timelines over them. */
class SwapKind(val name: String, val states: List<SwapState>) {
    fun state(name: String): SwapState = states.first { it.name == name }
}

/**
 * State pairs per tile kind for the swap guards: each kind with an inner slot or a face of its own, with the states a live tile
 * reaches (empty, filled, another value, another form, another size, one device against two). Art is a path the caller made;
 * an empty one leaves the art out.
 */
object TileSwapFixtures {
    private val pc = DeviceId("swap-pc".encodeUtf8())
    private val laptop = DeviceId("swap-laptop".encodeUtf8())
    private val phone = DeviceId("swap-phone".encodeUtf8())

    fun kinds(now: Instant = DEMO_START, art: String = ""): List<SwapKind> = listOf(
        SwapKind("player", mediaStates(now, art, Form.FORM_UNSPECIFIED, 4, 1)),
        SwapKind("vinyl", mediaStates(now, art, Form.FORM_VINYL, 2, 2)),
        game(now, art),
        battery(now),
        measure(now),
        cell(now, art),
        image(now, art),
    )

    private fun element(id: String, now: Instant, fill: (Element) -> Element) = fill(
        Element(id = id, observed_at = now.toWire(), valid_for = 60.minutes.toWire()),
    )

    private fun view(
        widget: Widget,
        elements: List<Element>,
        now: Instant,
        devices: List<DeviceId> = listOf(pc),
        others: List<Element> = emptyList(),
    ): WidgetView {
        val card = Card(
            devices = devices.map { Device(device_id = it.bytes, name = "Device ${it.bytes.utf8()}", kind = DeviceKind.DEVICE_KIND_DESKTOP) },
            layout = Layout(detail = listOf(widget)),
        )
        val byDevice = devices.associateWith { id -> (if (id == pc) elements else others).associateBy { ElementId(it.id) } }
        return resolveCard(card, devices.toSet(), byDevice, now).detail.single()
    }

    private fun place(cols: Int, rows: Int) = Place(col = 0, row = 0, cols = cols, rows = rows)

    private fun track(now: Instant, title: String, playing: Boolean = true, art: String = "") = element("media", now) {
        it.copy(
            media = Media(
                kind = MediaKind.MEDIA_KIND_MUSIC,
                playing = playing,
                title = title,
                artist = "Artist of $title",
                art_url = art,
                length = 200.seconds.toWire(),
                position = 40.seconds.toWire(),
                position_at = now.toWire(),
            ),
        )
    }

    private fun mediaStates(now: Instant, art: String, form: Form, cols: Int, rows: Int): List<SwapState> {
        val widget = Widget(place = place(cols, rows), forms = listOf(form), media = MediaTile(ref = ElementRef(element = "media")))
        fun state(name: String, vararg elements: Element) = SwapState(name, view(widget, elements.toList(), now))
        return listOf(
            state("absent"),
            state("first", track(now, "First song")),
            state("second", track(now, "Second song with a rather long title that does not fit one line")),
            state("first-with-art", track(now, "First song", art = art)),
            state("paused", track(now, "First song", playing = false)),
        )
    }

    private fun game(now: Instant, art: String): SwapKind {
        val widget = Widget(place = place(2, 2), forms = listOf(Form.FORM_COVER), game = GameTile(ref = ElementRef(element = "game")))
        fun played(name: String, id: String = name.lowercase()) = element("game", now) {
            it.copy(
                game = Game(
                    name = name,
                    id = id,
                    started_at = (now - 65.minutes).toWire(),
                    art = art.takeIf { path -> path.isNotEmpty() }?.let { path -> GameArt(cover = path, header_ = path, hero = path) },
                ),
            )
        }
        fun state(name: String, vararg elements: Element) = SwapState(name, view(widget, elements.toList(), now))
        return SwapKind(
            "game",
            listOf(
                state("idle"),
                state("mothwick", played("Mothwick")),
                state("mossmail", played("Mossmail")),
                state("kite-marshals", played("Kite Marshals")),
                state("mothwick-unnamed", played("", id = "mothwick")),
            ),
        )
    }

    private fun battery(now: Instant): SwapKind {
        fun charge(level: Float, charging: Boolean) = element("battery", now) { it.copy(battery = Battery(level = level, charging = charging)) }

        fun widget(cols: Int, devices: List<DeviceId>, rows: Int = 1) =
            Widget(place = place(cols, rows), battery = BatteryTile(devices = devices.map { it.bytes }))

        fun state(name: String, widget: Widget, level: Float, charging: Boolean, devices: List<DeviceId> = listOf(pc)) =
            SwapState(name, view(widget, listOf(charge(level, charging)), now, devices, others = listOf(charge(0.5f, false))))
        val one = widget(1, listOf(pc))
        val two = widget(2, listOf(pc, laptop))
        val twoTall = widget(2, listOf(pc, laptop), rows = 2)
        val threeTall = widget(2, listOf(pc, laptop, phone), rows = 2)
        return SwapKind(
            "battery",
            listOf(
                state("discharging", one, 0.60f, false),
                state("charging", one, 0.60f, true),
                state("full", one, 1.00f, false),
                state("low", one, 0.09f, false),
                state("two-devices", two, 0.60f, true, listOf(pc, laptop)),
                state("two-tall", twoTall, 0.60f, false, listOf(pc, laptop)),
                state("three-tall", threeTall, 0.60f, false, listOf(pc, laptop, phone)),
            ),
        )
    }

    private fun reading(now: Instant, text: String, fill: Float) = element("a", now) {
        it.copy(value_ = Value(fraction = Fraction(label = TextValue(text = text), fill = fill)))
    }

    private fun measureWidget(cols: Int) =
        Widget(place = place(cols, 1), forms = listOf(Form.FORM_TEXT), measure = MeasureTile(ref = ElementRef(element = "a")))

    private fun measure(now: Instant): SwapKind {
        fun state(name: String, text: String, fill: Float, cols: Int = 1) = SwapState(name, view(measureWidget(cols), listOf(reading(now, text, fill)), now))
        return SwapKind(
            "measure",
            listOf(
                SwapState("absent", view(measureWidget(1), emptyList(), now)),
                state("99", "99%", 0.99f),
                state("100", "100%", 1f),
                state("5", "5%", 0.05f),
                state("long", "1 234 567 bytes", 0.5f),
                state("99-wide", "99%", 0.99f, cols = 2),
            ),
        )
    }

    private fun image(now: Instant, art: String): SwapKind {
        fun state(name: String, url: String) = SwapState(name, view(Widget(place = place(2, 2), image = ImageTile(url = url)), emptyList(), now))
        return SwapKind("image", listOf(state("absent", ""), state("art", art)))
    }

    /** One cell whose content turns into another kind: a whole-face swap. */
    private fun cell(now: Instant, art: String): SwapKind {
        val media = mediaStates(now, art, Form.FORM_UNSPECIFIED, 4, 1)
        return SwapKind(
            "cell",
            listOf(
                media.first { it.name == "first" },
                SwapState("reading", view(measureWidget(4), listOf(reading(now, "42%", 0.42f)), now)),
                media.first { it.name == "absent" },
            ),
        )
    }
}
