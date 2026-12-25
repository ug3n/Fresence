package app.fresence.ui

import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.pack_developer
import app.fresence.ui.resources.pack_developer_about
import app.fresence.ui.resources.pack_example_developer_status
import app.fresence.ui.resources.pack_friends
import app.fresence.ui.resources.pack_friends_about
import app.fresence.ui.resources.pack_label_developer_status
import app.fresence.ui.resources.pack_label_phone
import fresence.content.v1.Background
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.ImageTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration.Companion.seconds

private const val GIPHY = "https://media.giphy.com/media"

private const val UNSPLASH = "https://images.unsplash.com"

private const val ART_GLITCH_EYE = "$GIPHY/3o7TKs35oA1k40CcZW/giphy.gif"
private const val ART_DITHER_SPIRAL = "$GIPHY/3O4r4NZkFIbSLINbX2/giphy.gif"
private const val ART_GLITCH_FIGURE = "$GIPHY/ijimesKbVx6ouhJU8d/giphy.gif"
private const val ART_GLITCH_PLANET = "$GIPHY/Qk2YAbkprE7v202aG5/giphy.gif"
private const val ART_GLITCH_HAND = "$GIPHY/l0MYx8j5oPgjqwiZO/giphy.gif"
private const val ART_DITHER_MOON = "$UNSPLASH/photo-1785920268655-4ae875a544df?w=1080&q=80&fm=jpg"
private const val ART_DITHER_RECORD = "$UNSPLASH/photo-1739056352870-17df21abfab8?w=1080&q=80&fm=jpg"

private const val STATUS = "status"
private const val BATTERY = "battery"
private const val APP = "app"
private const val COMMAND_SYMBOL = "terminal"

private fun tile(
    col: Int,
    row: Int,
    cols: Int,
    rows: Int,
    form: Form? = null,
    label: StringResource? = null,
    icon: String = "",
    color: Color = Color.COLOR_UNSPECIFIED,
    background: Background? = null,
    kind: Widget.() -> Widget,
) = PackTile(
    Widget(
        place = Place(col = col, row = row, cols = cols, rows = rows),
        color = color,
        icon = icon,
        on_missing = OnMissing.ON_MISSING_DIM,
        background = background,
        forms = listOfNotNull(form),
    ).kind(),
    label,
)

private fun ref(element: String) = ElementRef(element = element)

private fun value(
    col: Int,
    row: Int,
    cols: Int,
    rows: Int,
    form: Form?,
    source: String,
    label: StringResource? = null,
    icon: String = "",
    color: Color = Color.COLOR_UNSPECIFIED,
    art: String? = null,
) = tile(col, row, cols, rows, form, label, icon, color, art?.let(::over)) { copy(measure = MeasureTile(ref = ref(source))) }

private fun media(col: Int, row: Int, cols: Int, rows: Int, form: Form, art: String? = null) =
    tile(col, row, cols, rows, form, background = art?.let(::over) ?: Background(element = ref(MEDIA_ELEMENT))) {
        copy(media = MediaTile(ref = ref(MEDIA_ELEMENT)))
    }

private fun weather(col: Int, row: Int, cols: Int, rows: Int, art: String? = null, form: Form = Form.FORM_TEMP) =
    tile(col, row, cols, rows, form, background = art?.let(::over)) { copy(weather = WeatherTile(ref = ref(WEATHER_ELEMENT))) }

private fun clock(col: Int, row: Int, cols: Int, rows: Int, form: Form = Form.FORM_CLOCK) =
    tile(col, row, cols, rows, form) { copy(clock = ClockTile(ref = ref(TIME_ZONE_ELEMENT))) }

private fun image(col: Int, row: Int, cols: Int, rows: Int, url: String) = tile(col, row, cols, rows) { copy(image = ImageTile(url = url)) }

private fun posts(col: Int, row: Int) = listOf(tile(col, row, 2, 1) { copy(photos = PhotosTile()) })

private fun over(url: String) = Background(url = url)

private val Friends = run {
    val row = listOf(media(0, 0, 4, 1, Form.FORM_PLAYER))
    val weather = weather(0, 0, 2, 2, form = Form.FORM_SKY)
    BuiltinPack(
        id = "friends",
        name = Res.string.pack_friends,
        about = Res.string.pack_friends_about,
        phone = PackLayout(
            row = listOf(weather(0, 0, 4, 1, form = Form.FORM_SKY)),
            detail = listOf(
                clock(0, 0, 2, 2, Form.FORM_CLOCK),
                value(2, 0, 2, 1, null, BATTERY, Res.string.pack_label_phone, color = Color.COLOR_SECONDARY_CONTAINER),
            ),
        ),
        desktop = PackLayout(row, listOf(weather, clock(2, 0, 2, 2))),
        track = PreviewTrack("Borrowed Campfire", "Marrow & Pine", Res.getUri("drawable/pack_preview_friends.jpg"), 246.seconds),
    )
}

private val Developer = run {
    val row = listOf(
        value(0, 0, 2, 1, Form.FORM_TEXT, STATUS, Res.string.pack_label_developer_status, art = ART_GLITCH_EYE),
        image(2, 0, 2, 1, ART_DITHER_SPIRAL),
    )
    fun detail(center: PackTile) = listOf(
        image(0, 0, 1, 2, ART_GLITCH_FIGURE),
        image(1, 0, 3, 1, ART_GLITCH_PLANET),
        center,
        weather(3, 1, 1, 2, ART_DITHER_MOON, Form.FORM_MOON),
        media(0, 2, 1, 1, Form.FORM_VINYL, ART_DITHER_RECORD),
    ) + posts(0, 3)
    val texts = mapOf(STATUS to Res.string.pack_example_developer_status)
    BuiltinPack(
        id = "developer",
        name = Res.string.pack_developer,
        about = Res.string.pack_developer_about,
        phone = PackLayout(row, detail(value(1, 1, 2, 1, null, BATTERY)), texts),
        desktop = PackLayout(row, detail(value(1, 1, 2, 1, Form.FORM_TEXT, APP, icon = COMMAND_SYMBOL, art = ART_GLITCH_HAND)), texts),
    )
}

val Packs: List<BuiltinPack> = listOf(Friends, Developer)
