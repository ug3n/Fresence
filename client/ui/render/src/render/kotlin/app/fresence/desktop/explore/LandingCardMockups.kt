package app.fresence.desktop.explore

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.LocalShakes
import app.fresence.card.tile.RoundedTile
import app.fresence.card.tile.Shakes
import app.fresence.card.tile.cols
import app.fresence.card.tile.kind
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.rows
import app.fresence.card.tile.shownForm
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SceneClock
import app.fresence.desktop.boundsOf
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.saveLayout
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.media.ClipDecoder
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.GridPoint
import app.fresence.model.MediaId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import app.fresence.model.toWire
import app.fresence.model.withFallback
import app.fresence.ui.editor.looksOffered
import app.fresence.ui.editor.withOfferedShape
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleCovers
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.game
import app.fresence.ui.onboarding.sample.sampleMediaFile
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.onboarding.sample.weatherOf
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.App
import fresence.content.v1.Background
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.GameArt
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Paper
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.TextTile
import fresence.content.v1.TileShape
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import okio.ByteString
import org.jetbrains.compose.resources.Font
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.geometry.Rect as Bounds
import fresence.content.v1.Color as TileColor
import fresence.content.v1.MediaKind as TrackKind
import org.jetbrains.skia.Surface as SkiaSurface

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 560
private const val CAST_HEIGHT_DP = 780
private const val SCALE = 2f
private const val STILL_SCALE = 3f
private const val NOTE_PX = 480
private const val SHAKE_FRAMES = 150
private const val SHAKE_FRAME_NANOS = 40_000_000L
private const val SHAKE_START_NANOS = 20_000_000_000L
private val ShakeJerks = mapOf(0 to Offset(0.6f, -0.8f), 5 to Offset(-0.8f, -0.6f), 10 to Offset(0.6f, -0.8f))
private const val PEN_WIDTH = 30
private const val VIEWER_HEIGHT_DP = 700
private const val STICKER_OVERHANG_DP = 24f
private const val STEP_MS = 2400
private const val LOOP_SETTLE_MS = 900
private const val CARD_MIN_PX = 600
private const val HEADER_TAP_DP = 36f
private var PageSeed = Color(0xFF3A6A38)
private val PageStyle: PaletteStyle = PaletteStyle.TonalSpot
private val PastelSeed = Color(0xFF8F79D9)
private val MadeTileStates = listOf("gpu" to "Hot", "water" to null, "trip" to null, "review" to null)

private data class Moment(val title: String, val artist: String, val art: String, val app: String)

private val Day = listOf(
    Moment("Thirteen Umbrellas", "Cobalt Teaspoon", SampleCovers.secondMusic, "Figmo"),
    Moment("Last Tram Aquarium", "Glasswing Depot", SampleCovers.music, "Figmo"),
    Moment("Last Tram Aquarium", "Glasswing Depot", SampleCovers.music, "Telegrom"),
    Moment("Thirteen Umbrellas", "Cobalt Teaspoon", SampleCovers.secondMusic, "Telegrom"),
)

class LandingCardMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private class LiveAgent(clock: DemoClock, initial: AppModel, private val backing: SampleAgent = SampleAgent(clock, initial)) : Agent by backing {
        override val model = MutableStateFlow(initial)

        override fun mediaOnScreen(ids: Set<MediaId>) = Unit

        override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker {
            val made = backing.stick(room, owner, sticker)
            val entry = backing.model.value.feed.getValue(room).last()
            model.update { it.copy(feed = it.feed + (room to (it.feed.getValue(room) + entry))) }
            return made
        }

        fun edit(owner: AccountId, device: DeviceId, id: ElementId, change: (Element) -> Element) = model.update { app ->
            val room = app.cards.getValue(Sample.friends)
            val card = room.getValue(owner)
            val elements = card.elements.getValue(device)
            val next = elements + (id to change(elements.getValue(id)))
            app.copy(cards = app.cards + (Sample.friends to (room + (owner to card.copy(elements = card.elements + (device to next))))))
        }

        fun show(moment: Moment) = model.update { app ->
            val room = app.cards.getValue(Sample.friends)
            val card = room.getValue(Sample.maya)
            val laptop = card.elements.getValue(Sample.mayaLaptop)
            val media = laptop.getValue(ElementId("media"))
            val next = laptop +
                (ElementId("media") to media.copy(media = media.media!!.copy(title = moment.title, artist = moment.artist, art_url = moment.art))) +
                (ElementId("app") to laptop.getValue(ElementId("app")).copy(app = App(name = moment.app)))
            app.copy(cards = app.cards + (Sample.friends to (room + (Sample.maya to card.copy(elements = card.elements + (Sample.mayaLaptop to next))))))
        }
    }

    private fun onlyMaya(model: AppModel) =
        model.copy(cards = model.cards + (Sample.friends to mapOf(Sample.maya to model.cards.getValue(Sample.friends).getValue(Sample.maya))))

    private fun scene(dark: Boolean, agent: LiveAgent, clock: DemoClock) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val scheme = dynamicColorScheme(seedColor = PageSeed, isDark = dark, style = PageStyle)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        Surface(Modifier.fillMaxSize(), color = scheme.surfaceContainer) {
                            val rooms = remember { RoomsState(agent, clock, awaitedJoin = AwaitedJoin()).also { it.select(Sample.friends) } }
                            val status = remember { StatusState(agent, clock, TimeZone.UTC) }
                            RoomsScreen(rooms, platform, {}, {}, status, {}, {})
                        }
                    }
                }
            }
        }

    private fun record(dark: Boolean) {
        val clock = DemoClock()
        val agent = LiveAgent(clock, onlyMaya(sampleModel(clock.now())))
        val name = if (dark) "dark" else "light"
        scene(dark, agent, clock).use { scene ->
            scene.settle(waitMs = 1500).close()
            saveMockup("landing-card/still-$name", scene.settle())
            var at = 0
            saveVideo("landing-card/live-$name", scene, STEP_MS * Day.size + LOOP_SETTLE_MS) { ms ->
                if (ms / STEP_MS != at) {
                    at = ms / STEP_MS
                    agent.show(Day[at % Day.size])
                }
            }
        }
    }

    @Test
    fun live() {
        record(dark = false)
        record(dark = true)
    }

    @Test
    fun cast() {
        recordCast(dark = false)
        recordCast(dark = true)
    }

    @Test
    fun room() {
        recordRoom(dark = false)
        recordRoom(dark = true)
    }

    @Test
    fun roomDesk() {
        recordRoom(dark = true, widthDp = 1280, heightDp = 800, folder = "landing-room-desk", open = true)
    }

    @Test
    fun openCard() {
        val demo = DemoClock()
        val base = sampleModel(demo.now())
        val friends = base.cards.getValue(Sample.friends)
        val files = runBlocking {
            base.media.items.values.flatten().distinctBy { it.ref.id }.associate { it.ref.id to checkNotNull(sampleMediaFile(it.ref.id, it.ref.kind)) }
        }
        val initial = personas(base).copy(
            cards = base.cards + (Sample.friends to mapOf(Sample.me to friends.getValue(Sample.me), Sample.ilya to friends.getValue(Sample.ilya))),
            media = base.media.copy(files = files, uploads = emptyList()),
        )
        val stage = CastStage(LiveAgent(demo, initial), initial)
        val clock = SceneClock()
        val clip = base.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP }
        castScene(true, stage, demo, clock, ClipFrameDecoder(files.getValue(clip.ref.id)), heightDp = 640).use { scene ->
            scene.settle(waitMs = 1500).close()
            val steps = tap(200, "Details") + openCardSteps()
            var lastMs = -1
            saveVideo("landing-open/live-dark", scene, 12000, startNanos = 2_000_000_000L, clock = clock) { ms ->
                steps.forEach { step -> if (lastMs < step.from && ms >= step.from) step.act(stage, scene, ms) }
                lastMs = ms
            }
            saveLayout("landing-open/dark", scene, Density(SCALE))
        }
    }

    @Test
    fun landingPersonasShowNoParkedOrRemovedLook() {
        val layouts = listOf(::personas, ::storyPersonas, ::dressedPersonas).flatMap { stage ->
            val staged = stage(sampleModel(DEMO_START))
            val own = staged.me?.content
            listOfNotNull(own?.main_card?.layout) + own?.room_cards?.values?.mapNotNull { it.layout }.orEmpty() +
                staged.cards.values.flatMap { members -> members.values.mapNotNull { it.card.layout } }
        }
        val hidden = layouts.flatMap { it.row + it.detail }.filterNot { it.looksOffered() }
            .map { "${it.kind} form ${it.shownForm} ${it.cols}x${it.rows} shape ${it.shape}" }.distinct()
        assertEquals(emptyList(), hidden, "tiles the catalog does not offer")
    }

    @Test
    fun stories() {
        listOf(true, false).forEach { dark ->
            story("theo", Sample.theo, dark)
            story("nika", Sample.me, dark, stickers = true)
            story("ilya", Sample.ilya, dark)
            story("maya", Sample.maya, dark, newPhoto = true, shots = false)
            story("jonas", Sample.jonas, dark)
            val mode = if (dark) "dark" else "light"
            still("story-stickers-card-$mode", Sample.theo, dark = dark, staging = ::storyPersonas)
            still("story-stickers-$mode", Sample.theo, dark = dark, staging = ::storyPersonas, pile = true)
            listOf("theo" to Sample.theo, "jonas" to Sample.jonas).forEach { (who, account) ->
                still("look-$who-$mode", account, collapse = true, stickers = false, dark = dark, staging = ::dressedPersonas)
            }
        }
    }

    @Test
    fun pastel() {
        PageSeed = PastelSeed
        mapOf(
            "theo" to Sample.theo,
            "maya" to Sample.maya,
            "ilya" to Sample.ilya,
            "jonas" to Sample.jonas,
            "nora" to Sample.nora,
            "nika" to Sample.me,
        ).forEach { (who, account) ->
            still(
                "pastel/$who",
                account,
                collapse = account != Sample.me,
                stickers = false,
                staging = ::pastelPersonas,
                shots = false,
                swappedFiles = ::pastelPhotoFiles,
                shake = account == Sample.nora,
            )
        }
        val scheme = dynamicColorScheme(seedColor = PageSeed, isDark = true, style = PageStyle)
        val roles = scheme.javaClass.methods.filter { it.name.startsWith("get") && it.returnType == Long::class.javaPrimitiveType }
            .associate { it.name.removePrefix("get").substringBefore('-').replaceFirstChar(Char::lowercase) to Color((it.invoke(scheme) as Long).toULong()) }
        val json = roles.entries.joinToString(",", "{", "}") { (name, value) -> "\"$name\":\"#%06x\"".format(value.toArgb() and 0xFFFFFF) }
        File(System.getProperty("render.dir"), "landing-stills/pastel/scheme.json").writeText(json)
        Notes.forEach { (name, note) ->
            ImageComposeScene(NOTE_PX, NOTE_PX, Density(STILL_SCALE)) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    app.fresence.card.sticker.StickerView(note, Modifier.fillMaxSize())
                }
            }.use { scene -> saveMockup("landing-stills/pastel/note-$name", scene.settle(waitMs = 600)) }
        }
        MadeTileStates.forEach { (name, state) -> madeTile(name, state, scheme) }
    }

    private fun madeTile(name: String, state: String?, scheme: ColorScheme) {
        val runner = TileRunner(name, checkNotNull(TileGuide.example(name)))
        val now = DEMO_START.toEpochMilliseconds()
        val wire = runBlocking {
            val data = state?.let { (runner.states(now) as TileResult.Ok).value.getValue(it) }
            (runner.render(TileInput(cols = 2, rows = 2, now = now, data = data)) as TileResult.Ok).value
        }
        val drawn = checkNotNull(sceneOf(wire))
        val sidePx = (sceneSpan(2) * STILL_SCALE).toInt()
        ImageComposeScene(sidePx, sidePx, Density(STILL_SCALE)) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalAnimationLimit provides null) {
                    SceneTile(drawn, Modifier.fillMaxSize().clip(RoundedTile), pause = Duration.ZERO, wallMs = { now })
                }
            }
        }.use { scene -> saveMockup("landing-stills/pastel/tile-$name", scene.settle(waitMs = 600, frames = 150)) }
    }

    private fun MemberCard.painted(vararg colors: TileColor): MemberCard {
        val layout = checkNotNull(card.layout)
        val paints = colors.iterator()
        fun Widget.paint() = if (paints.hasNext()) copy(color = paints.next()) else this
        return relaid(layout.row.map { it.paint() }, layout.detail.map { it.paint() })
    }

    private fun pastelPersonas(model: AppModel): AppModel = storyPersonas(model)
        .persona(Sample.theo) {
            it.painted(
                TileColor.COLOR_UNSPECIFIED,
                TileColor.COLOR_PRIMARY,
                TileColor.COLOR_PRIMARY_CONTAINER,
                TileColor.COLOR_TERTIARY,
                TileColor.COLOR_SECONDARY_CONTAINER,
            )
        }
        .persona(Sample.theo) { card ->
            val layout = checkNotNull(card.card.layout)
            val helldiners = game(DEMO_START, 146.minutes, "Helldiners II", "helldiners", helldinersArt())
            card.with(Sample.theoPc, reading("game", Element(game = helldiners.copy(today = helldiners.today.takeLast(1))))).relaid(
                row = layout.row,
                detail = layout.detail.map { widget ->
                    if (widget.text == null) widget else widget.copy(text = TextTile(text = "Need one more", subtext = "Squad tonight at 9"))
                },
            )
        }
        .withOwnCovers()
        .persona(Sample.maya) { card ->
            val sunsetWeather = weatherOf(DEMO_START, "Lisbonne", 21f, WeatherCondition.WEATHER_CONDITION_PARTLY)
                .copy(days = listOf(WeatherDay(sunrise = (DEMO_START - 10.hours).toWire(), sunset = (DEMO_START + 10.minutes).toWire())))
            card.with(Sample.mayaLaptop, reading("weather", Element(weather = sunsetWeather))).relaid(
                row = listOf(
                    Widget(battery = BatteryTile(devices = listOf(Sample.mayaPhone.bytes))).at(0, 0, 1, 1, color = TileColor.COLOR_TERTIARY),
                    Widget(media = MediaTile(ref = ref("media"))).at(1, 0, 3, 1, Form.FORM_PLAYER),
                ),
                detail = card.card.layout!!.detail,
            )
        }
        .persona(Sample.ilya) { card ->
            val flight = card.card.layout!!.detail.first {
                it.flight != null
            }.let { it.copy(flight = it.flight!!.copy(flight_number = "TP201", origin = "LIS", destination = "JFK")) }
            card.with(Sample.ilyaPhone, playing("Paper Satellites", "Night Ferry", SampleImages.cat.uri, 64.seconds)).relaid(
                row = listOf(flight.moved(0, 0, 4, 1).copy(color = TileColor.COLOR_PRIMARY)),
                detail = listOf(
                    Widget(battery = BatteryTile(devices = listOf(Sample.ilyaPhone.bytes))).at(0, 0, 1, 1, color = TileColor.COLOR_SECONDARY_CONTAINER),
                    Widget(media = MediaTile(ref = ref("media"))).at(1, 0, 3, 1, Form.FORM_VINYL, TileColor.COLOR_TERTIARY_CONTAINER),
                ),
            )
        }
        .persona(Sample.jonas) { card ->
            card.with(Sample.jonasPhone, playing("Thirteen Umbrellas", "Cobalt Teaspoon", SampleCovers.secondMusic, 95.seconds)).relaid(
                row = listOf(
                    Widget(media = MediaTile(ref = ref("media"))).at(0, 0, 3, 1, Form.FORM_PLAYER),
                    Widget(battery = BatteryTile(devices = listOf(Sample.jonasPhone.bytes))).at(3, 0, 1, 1, Form.FORM_RING, TileColor.COLOR_PRIMARY),
                ),
                detail = listOf(
                    Widget(text = TextTile(text = "4 days", subtext = "Same song on repeat")).at(0, 0, 4, 1, Form.FORM_TEXT, TileColor.COLOR_TERTIARY),
                ),
            )
        }
        .persona(Sample.nora) { card ->
            val air = AirQuality(us_aqi = 42, main_pollutant = "p2", lat_e1 = 411, lon_e1 = -86, city = "Porto")
            card.with(Sample.noraPhone, reading("air", Element(air = air))).relaid(
                row = listOf(
                    Widget(
                        measure = MeasureTile(ref = ref("steps", Sample.noraPhone)),
                    ).at(0, 0, 2, 1, Form.FORM_TEXT, TileColor.COLOR_PRIMARY).copy(label = "Steps today"),
                    Widget(
                        battery = BatteryTile(devices = listOf(Sample.noraPhone.bytes, Sample.noraTablet.bytes)),
                    ).at(2, 0, 2, 1, color = TileColor.COLOR_SECONDARY_CONTAINER),
                ),
                detail = listOf(
                    Widget(season = SeasonTile(kind = SeasonKind.SEASON_KIND_NEW_YEAR, year = 2027)).at(0, 0, 2, 2, Form.FORM_GLOBE),
                    Widget(air = AirTile(ref = ref("air"))).at(2, 0, 2, 2),
                ),
            )
        }
        .persona(Sample.me) {
            it.painted(
                TileColor.COLOR_TERTIARY,
                TileColor.COLOR_PRIMARY_CONTAINER,
                TileColor.COLOR_UNSPECIFIED,
                TileColor.COLOR_PRIMARY,
                TileColor.COLOR_SECONDARY_CONTAINER,
            )
        }
        .withOwnCovers()

    private val landingArt = File(System.getProperty("render.dir")).parentFile.parentFile.resolve("design/landing/art")

    private fun landingArtUri(name: String) = File(landingArt, name).toURI().toString()

    private val ownCovers = mapOf(
        "Last Tram Aquarium" to "tram.jpg",
        "Thirteen Umbrellas" to "umbrellas.jpg",
        "Paper Satellites" to "satellites.jpg",
    )

    private fun AppModel.withOwnCovers(): AppModel = copy(
        cards = cards + (
            Sample.friends to cards.getValue(Sample.friends).mapValues { (_, card) ->
                card.copy(
                    elements = card.elements.mapValues { (_, elements) ->
                        elements.mapValues { (_, element) ->
                            val media = element.media
                            val cover = media?.let { ownCovers[it.title] }
                            if (media == null || cover == null) element else element.copy(media = media.copy(art_url = landingArtUri(cover)))
                        }
                    },
                )
            }
            ),
    )

    private fun helldinersArt() = GameArt(
        header_ = landingArtUri("helldiners_header.jpg"),
        hero = landingArtUri("helldiners_hero.jpg"),
        logo = landingArtUri("helldiners_logo.png"),
        cover = landingArtUri("helldiners_cover.jpg"),
    )

    private fun pastelPhotoFiles(model: AppModel): Map<MediaId, String> = model.cards.getValue(Sample.friends).getValue(Sample.maya).elements.values
        .flatMap { it.values }
        .mapNotNull { it.photo }
        .associate { MediaId(it.media_id) to File(landingArt, "maya.jpg").path }

    private fun words(text: String, x: Int, y: Int, size: Int, tilt: Int, ink: Ink = Ink.INK_BLACK) =
        StickerItem(ink = ink, text = StickerText(text, x = x, y = y, size = size, tilt = tilt))

    private fun drawn(ink: Ink, vararg lines: List<Int>) = StickerItem(
        ink = ink,
        strokes = packStrokes(lines.map { line -> Stroke(PEN_WIDTH, line.chunked(2).map { (x, y) -> GridPoint(x, y) }) }),
    )

    private fun arc(x: Int, y: Int, rx: Int, ry: Int, from: Int, to: Int) = (from..to step 10).flatMap {
        val angle = Math.toRadians(it.toDouble())
        listOf(x + (rx * kotlin.math.cos(angle)).toInt(), y + (ry * kotlin.math.sin(angle)).toInt())
    }

    private val heart = (0..360 step 10).flatMap {
        val t = Math.toRadians(it.toDouble())
        val x = 16 * kotlin.math.sin(t).let { sine -> sine * sine * sine }
        val y = 13 * kotlin.math.cos(t) - 5 * kotlin.math.cos(2 * t) - 2 * kotlin.math.cos(3 * t) - kotlin.math.cos(4 * t)
        listOf(500 + (x * 15).toInt(), 490 - (y * 15).toInt())
    }

    private val Notes = listOf(
        "sleep" to (Paper.PAPER_YELLOW to listOf(words("sleep!", x = 130, y = 370, size = 260, tilt = -6))),
        "cat" to (
            Paper.PAPER_PINK to listOf(
                drawn(
                    Ink.INK_BLACK,
                    listOf(300, 430, 285, 260, 410, 340) + arc(500, 520, 230, 205, -112, -68) + listOf(590, 340, 715, 260, 700, 430) +
                        arc(500, 520, 230, 205, -20, 200),
                    arc(415, 490, 14, 24, 0, 360),
                    arc(585, 490, 14, 24, 0, 360),
                    arc(462, 575, 38, 34, 0, 180),
                    arc(538, 575, 38, 34, 0, 180),
                    listOf(230, 545, 120, 520),
                    listOf(235, 600, 130, 620),
                    listOf(770, 545, 880, 520),
                    listOf(765, 600, 870, 620),
                ),
            )
            ),
        "gg" to (Paper.PAPER_PINK to listOf(words("gg", x = 300, y = 290, size = 380, tilt = 5, ink = Ink.INK_BLUE))),
        "heart" to (Paper.PAPER_YELLOW to listOf(drawn(Ink.INK_RED, heart))),
    ).mapIndexed { i, (name, body) ->
        name to Sticker(id = sampleStickerId(400 + i), made_at = DEMO_START.toWire(), paper = body.first, items = body.second)
    }

    private fun story(who: String, account: AccountId, dark: Boolean, stickers: Boolean = false, newPhoto: Boolean = false, shots: Boolean = true) = still(
        "story-$who-${if (dark) "dark" else "light"}",
        account,
        newPhoto = newPhoto,
        collapse = account != Sample.me,
        stickers = stickers,
        dark = dark,
        staging = ::storyPersonas,
        shots = shots,
    )

    @Test
    fun stills() {
        still("maya-card", Sample.maya, newPhoto = true)
        still("viewer", Sample.maya, newPhoto = true, open = true, heightDp = VIEWER_HEIGHT_DP)
        openRoom("hero-desk", listOf(Sample.theo, Sample.ilya), widthDp = 1120, heightDp = 720, single = "Ilya" to "ilya-open")
        openRoom("hero-phone", listOf(Sample.ilya), widthDp = 390, heightDp = 1000)
    }

    private fun openRoom(name: String, who: List<AccountId>, widthDp: Int, heightDp: Int, single: Pair<String, String>? = null) {
        val demo = DemoClock()
        val base = sampleModel(demo.now())
        val staged = personas(base)
        val files = runBlocking {
            base.media.items.values.flatten().distinctBy { it.ref.id }.associate { it.ref.id to checkNotNull(sampleMediaFile(it.ref.id, it.ref.kind)) }
        } + mayaPhotoFiles(staged)
        val friends = staged.cards.getValue(Sample.friends)
        val initial = staged.copy(
            cards = staged.cards + (Sample.friends to who.associateWith { friends.getValue(it) }),
            media = base.media.copy(files = files, uploads = emptyList()),
            feed = staged.feed.mapValues { (_, entries) -> entries.filter { it.content.note?.sticker == null } },
        )
        val stage = CastStage(LiveAgent(demo, initial), initial)
        val clip = base.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP }
        val decoder = ClipFrameDecoder(files.getValue(clip.ref.id))
        castScene(true, stage, demo, SceneClock(), decoder, widthDp, heightDp, background = Color.Transparent).use { scene ->
            scene.settle(waitMs = 1500).close()
            openEveryCard(scene)
            scene.settle(waitMs = 3000).close()
            val image = scene.settle()
            val cards = scene.boundsOfAll { it.config.getOrNull(SemanticsActions.OnClick)?.label?.contains("Details") == true && it.size.width > CARD_MIN_PX }
            val all = cards.reduce { a, b -> Bounds(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }
            val frame = Bounds(0f, 0f, image.width.toFloat(), image.height.toFloat())
            saveMockup("landing-stills/$name", image.cropped(all.intersect(frame)))
            single?.let { (owner, file) -> saveMockup("landing-stills/$file", image.cropped(scene.cardOf(owner).intersect(frame))) }
        }
    }

    private fun ImageComposeScene.cardOf(name: String): Bounds {
        val label = boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == name } == true } ?: error("Missing $name")
        return boundsOfAll { it.config.getOrNull(SemanticsActions.OnClick)?.label?.contains("Details") == true && it.size.width > CARD_MIN_PX }
            .first { label.center in it }
    }

    private fun Image.cropped(bounds: Bounds): Image {
        val area = Rect.makeLTRB(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val surface = SkiaSurface.makeRasterN32Premul(area.width.toInt(), area.height.toInt())
        surface.canvas.drawImageRect(this, area, Rect.makeWH(area.width, area.height))
        return surface.makeImageSnapshot().also { surface.close() }
    }

    private fun still(
        name: String,
        account: AccountId,
        newPhoto: Boolean = false,
        open: Boolean = false,
        collapse: Boolean = false,
        stickers: Boolean = true,
        heightDp: Int = CAST_HEIGHT_DP,
        dark: Boolean = true,
        staging: (AppModel) -> AppModel = ::personas,
        shots: Boolean = true,
        swappedFiles: (AppModel) -> Map<MediaId, String> = { emptyMap() },
        pile: Boolean = false,
        shake: Boolean = false,
    ) {
        val demo = DemoClock()
        val base = sampleModel(demo.now())
        val staged = staging(base)
        val files = runBlocking {
            base.media.items.values.flatten().distinctBy { it.ref.id }.associate { it.ref.id to checkNotNull(sampleMediaFile(it.ref.id, it.ref.kind)) }
        } + (if (shots) mayaPhotoFiles(staged) else emptyMap()) + swappedFiles(staged)
        val initial = staged.copy(
            cards = staged.cards + (Sample.friends to mapOf(account to staged.cards.getValue(Sample.friends).getValue(account))),
            media = base.media.copy(files = files, uploads = emptyList()),
            feed = if (stickers) staged.feed else staged.feed.mapValues { (_, entries) -> entries.filter { it.content.note?.sticker == null } },
        )
        val stage = CastStage(LiveAgent(demo, initial), initial)
        if (newPhoto) {
            val photo = initial.media.items.getValue(Sample.friends).first { it.owner == account && it.ref.kind == Kind.KIND_PHOTO }
            runBlocking { stage.seen.update { entries -> entries - photo.ref.id.bytes.hex() } }
        }
        val clip = base.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP }
        val decoder = ClipFrameDecoder(files.getValue(clip.ref.id))
        val jerks = MutableSharedFlow<Offset>(extraBufferCapacity = 1)
        val shakes = Shakes(jerks, byTouch = false)
        castScene(
            dark,
            stage,
            demo,
            SceneClock(),
            decoder,
            heightDp = heightDp,
            scale = STILL_SCALE,
            background = Color.Transparent,
            shakes = shakes,
        ).use { scene ->
            scene.settle(waitMs = 1500).close()
            if (open) {
                stage.press(scene, "New photo", 0)
                scene.touch(PointerEventType.Release, checkNotNull(stage.pressed), 60)
                scene.settle(waitMs = 1500).close()
                saveMockup("landing-stills/$name", scene.settle())
                return
            }
            if (pile) {
                val front = scene.boundsOfAll { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open the sticker" }.last().center
                scene.touch(PointerEventType.Press, front, 100)
                scene.touch(PointerEventType.Release, front, 160)
                scene.settle(waitMs = 1500).close()
                saveMockup("landing-stills/$name", scene.settle(waitMs = 1500))
                return
            }
            val owner = initial.cards.getValue(Sample.friends).getValue(account).card.name
            if (collapse) {
                val header = scene.cardOf(owner).let { Offset(it.left + it.width * 0.72f, it.top + HEADER_TAP_DP * STILL_SCALE) }
                scene.touch(PointerEventType.Press, header, 100)
                scene.touch(PointerEventType.Release, header, 160)
                scene.settle(waitMs = 300).close()
            }
            val card = scene.cardOf(owner)
            val image = scene.settle()
            val overhang = if (stickers) STICKER_OVERHANG_DP * STILL_SCALE else 0f
            val withStickers = card.copy(left = card.left - overhang, right = card.right + overhang, bottom = card.bottom + overhang)
            val frame = withStickers.intersect(Bounds(0f, 0f, image.width.toFloat(), image.height.toFloat()))
            saveMockup("landing-stills/$name", image.cropped(frame))
            if (shake) {
                repeat(SHAKE_FRAMES) { i ->
                    ShakeJerks[i]?.let(jerks::tryEmit)
                    val at = SHAKE_START_NANOS + i * SHAKE_FRAME_NANOS
                    scene.render(at).use { saveMockup("landing-stills/$name-shake-%03d".format(i), it.cropped(frame)) }
                }
            }
        }
    }

    private val personaDir = File(System.getProperty("render.dir")).parentFile.parentFile.resolve("design/landing-v2/personas")

    private fun personaUrl(name: String) = File(personaDir, name).toURI().toString()

    private fun ref(id: String, device: DeviceId? = null) = ElementRef(element = id, device = device?.bytes ?: ByteString.EMPTY)

    private fun Widget.at(
        col: Int,
        row: Int,
        cols: Int,
        rows: Int,
        form: Form? = null,
        color: TileColor = TileColor.COLOR_UNSPECIFIED,
        shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
        icon: String = "",
        background: String? = null,
    ) = copy(
        place = Place(col = col, row = row, cols = cols, rows = rows),
        forms = listOfNotNull(form),
        color = color,
        shape = shape,
        icon = icon,
        background = background?.let { Background(url = it) },
    )

    private fun Widget.moved(col: Int, row: Int, cols: Int, rows: Int) = copy(place = Place(col = col, row = row, cols = cols, rows = rows))

    private fun reading(id: String, body: Element) = body.copy(id = id, observed_at = (DEMO_START - 20.seconds).toWire(), valid_for = 1.hours.toWire())

    private fun appOf(name: String) = reading("app", Element(app = App(name = name)))

    private fun MemberCard.relaid(row: List<Widget>, detail: List<Widget>) = copy(card = card.copy(layout = Layout(row = row, detail = detail)).withFallback())

    private fun MemberCard.with(device: DeviceId, element: Element) =
        copy(elements = elements + (device to (elements.getValue(device) + (ElementId(element.id) to element))))

    private fun AppModel.persona(account: AccountId, change: (MemberCard) -> MemberCard): AppModel {
        val room = cards.getValue(Sample.friends)
        return copy(cards = cards + (Sample.friends to (room + (account to change(room.getValue(account))))))
    }

    private val programmerLayout = Layout(
        row = listOf(
            Widget(measure = MeasureTile(ref = ref("app", Sample.desktop))).at(0, 0, 2, 1, Form.FORM_TEXT, TileColor.COLOR_TERTIARY_CONTAINER, icon = "code"),
            Widget(computer = ComputerTile(device = Sample.desktop.bytes, elements = listOf("cpu", "memory"))).at(2, 0, 2, 1),
        ),
        detail = listOf(
            Widget(media = MediaTile(ref = ref("media"))).at(0, 0, 2, 1, Form.FORM_PLAYER),
            Widget(measure = MeasureTile(ref = ref("uptime", Sample.desktop))).at(2, 0, 2, 1, Form.FORM_TEXT, TileColor.COLOR_PRIMARY_CONTAINER),
            Widget(text = TextTile(text = "git push origin main", subtext = "3 commits today")).at(0, 1, 4, 1, Form.FORM_TEXT),
        ),
    )

    private fun AppModel.programmer(): AppModel {
        val own = me!!
        val content = own.content
        val relaid = content.copy(
            main_card = content.main_card?.copy(layout = programmerLayout),
            room_cards = content.room_cards.mapValues { (_, card) -> card.copy(layout = programmerLayout) },
        )
        return copy(me = own.copy(content = relaid)).persona(Sample.me) { card ->
            card.with(Sample.desktop, appOf("VC Code"))
                .with(Sample.desktop, reading("cpu", Element(load = Load(fraction = 0.71f))))
                .copy(card = card.card.copy(layout = programmerLayout).withFallback())
        }
    }

    private fun chessPlayer(card: MemberCard) = card
        .with(Sample.theoPc, appOf("Lychess"))
        .relaid(
            row = listOf(
                Widget(measure = MeasureTile(ref = ref("app", Sample.theoPc))).at(0, 0, 4, 1, Form.FORM_TEXT, background = personaUrl("gen-chess.jpg")),
            ),
            detail = listOf(
                Widget(chess = ChessTile(ref = ref("chess"))).at(0, 0, 2, 2, Form.FORM_RATING),
                Widget(text = TextTile(text = "Sicilian Nightdorf", subtext = "Opening of the week")).at(2, 0, 2, 1, Form.FORM_TEXT),
                Widget(text = TextTile(text = "17 days", subtext = "Puzzle streak")).at(2, 1, 2, 1, Form.FORM_TEXT),
            ),
        )

    private val mayaShots = listOf("photo-1011.jpg", "photo-1050.jpg")

    private fun photographer(card: MemberCard): MemberCard {
        val retaken = card.elements.mapValues { (_, elements) ->
            elements.mapValues { (_, element) -> element.photo?.let { element.copy(photo = it.copy(width = 1080, height = 1350)) } ?: element }
        }
        return card.copy(elements = retaken).with(Sample.mayaLaptop, appOf("Lightloom")).relaid(
            row = listOf(
                Widget(measure = MeasureTile(ref = ref("app", Sample.mayaLaptop))).at(
                    0,
                    0,
                    2,
                    1,
                    Form.FORM_TEXT,
                    TileColor.COLOR_TERTIARY_CONTAINER,
                    icon = "photo_camera",
                    background = personaUrl("gen-maya-desk.jpg"),
                ),
                Widget(image = ImageTile(url = personaUrl("photo-1069.jpg"))).at(2, 0, 2, 1),
            ),
            detail = listOf(
                Widget(photos = PhotosTile()).at(0, 0, 2, 2),
                Widget(image = ImageTile(url = personaUrl("photo-1074.jpg"))).at(2, 0, 2, 2),
            ),
        )
    }

    private fun listener(card: MemberCard) = card
        .with(
            Sample.jonasPhone,
            reading(
                "media",
                Element(
                    media = Media(
                        kind = TrackKind.MEDIA_KIND_MUSIC,
                        playing = true,
                        title = "Let It Unfold",
                        artist = "Calm Impala",
                        art_url = SampleCovers.music,
                        length = 243.seconds.toWire(),
                        position = 81.seconds.toWire(),
                        position_at = DEMO_START.toWire(),
                    ),
                ),
            ),
        )
        .let { it.copy(card = it.card.copy(incognito = null)) }
        .relaid(
            row = listOf(
                Widget(media = MediaTile(ref = ref("media"))).at(0, 0, 2, 1, Form.FORM_VINYL),
                Widget(battery = BatteryTile(devices = listOf(Sample.jonasPhone.bytes))).at(2, 0, 1, 1, Form.FORM_RING),
            ),
            detail = emptyList(),
        )

    private fun traveler(card: MemberCard): MemberCard {
        val layout = card.card.layout!!
        val fresh = card.elements.mapValues { (_, elements) ->
            elements.mapValues { (_, element) -> if (element.photo == null && element.clip == null) reading(element.id, element) else element }
        }
        return card.copy(elements = fresh).relaid(
            row = layout.row,
            detail = listOf(
                layout.detail.first { it.weather != null }.moved(0, 0, 2, 2),
                Widget(photos = PhotosTile()).at(2, 0, 2, 2),
                layout.detail.first { it.flight != null }.moved(0, 2, 4, 1),
            ),
        )
    }

    private fun mayaPhotoFiles(model: AppModel): Map<MediaId, String> = model.cards.getValue(Sample.friends).getValue(Sample.maya).elements.values
        .flatMap { it.values }
        .mapNotNull { it.photo }
        .withIndex()
        .associate { (i, photo) -> MediaId(photo.media_id) to File(personaDir, mayaShots[i % mayaShots.size]).path }

    private fun personas(model: AppModel): AppModel = model
        .programmer()
        .persona(Sample.theo, ::chessPlayer)
        .persona(Sample.maya, ::photographer)
        .persona(Sample.jonas, ::listener)
        .persona(Sample.ilya, ::traveler)
        .let { staged ->
            staged.copy(
                feed = staged.feed.mapValues { (_, entries) -> entries.filter { it.content.avatar == null } },
                people = staged.people.mapValues { (_, person) -> person.copy(online = true) },
            )
        }

    private fun playing(title: String, artist: String, art: String, position: Duration) = reading(
        "media",
        Element(
            media = Media(
                kind = TrackKind.MEDIA_KIND_MUSIC,
                playing = true,
                title = title,
                artist = artist,
                art_url = art,
                length = 243.seconds.toWire(),
                position = position.toWire(),
                position_at = DEMO_START.toWire(),
            ),
        ),
    )

    private fun storyTheo(card: MemberCard) = card
        .with(Sample.theoPc, reading("game", Element(game = game(DEMO_START, 146.minutes).let { it.copy(today = it.today.takeLast(1)) })))
        .with(Sample.theoPc, appOf("Discard"))
        .relaid(
            row = listOf(
                Widget(game = GameTile(ref = ref("game"))).at(0, 0, 3, 1, Form.FORM_BANNER),
                Widget(battery = BatteryTile(devices = listOf(Sample.theoPhone.bytes))).at(3, 0, 1, 1, color = TileColor.COLOR_SECONDARY_CONTAINER),
            ),
            detail = listOf(
                Widget(computer = ComputerTile(device = Sample.theoPc.bytes, elements = listOf("cpu", "memory"))).at(0, 0, 2, 1),
                Widget(measure = MeasureTile(ref = ref("app", Sample.theoPc)))
                    .at(2, 0, 2, 1, Form.FORM_TEXT, TileColor.COLOR_PRIMARY_CONTAINER, icon = "headset_mic"),
                Widget(text = TextTile(text = "One more round", subtext = "Squad night")).at(0, 1, 4, 1, Form.FORM_TEXT),
            ),
        )

    private val localOffset = java.util.TimeZone.getDefault().getOffset(DEMO_START.toEpochMilliseconds()).milliseconds

    private val inAir = FlightView(FlightPhase.InAir, eta = 7.hours + 20.minutes, lastSeen = DEMO_START - localOffset, progress = 0.3f)

    private fun storyIlya(card: MemberCard): MemberCard {
        val flight = card.card.layout!!.detail.first { it.flight != null }.let { it.copy(flight = it.flight!!.copy(destination = "QIN")) }
        return card
            .with(Sample.ilyaPhone, playing("Thirteen Umbrellas", "Cobalt Teaspoon", SampleCovers.secondMusic, 95.seconds))
            .with(Sample.ilyaPhone, reading("battery", Element(battery = Battery(level = 0.23f))))
            .copy(flights = mapOf(ElementId("flight") to inAir))
            .relaid(
                row = listOf(
                    Widget(battery = BatteryTile(devices = listOf(Sample.ilyaPhone.bytes))).at(0, 0, 1, 1, color = TileColor.COLOR_SECONDARY_CONTAINER),
                    Widget(media = MediaTile(ref = ref("media"))).at(1, 0, 3, 1, Form.FORM_PLAYER),
                ),
                detail = listOf(flight.moved(0, 0, 4, 1)),
            )
    }

    private fun storyMaya(card: MemberCard) = card
        .with(Sample.mayaLaptop, reading("weather", Element(weather = weatherOf(DEMO_START, "Lisbonne", 21f, WeatherCondition.WEATHER_CONDITION_CLEAR))))
        .with(Sample.mayaLaptop, playing("Last Tram Aquarium", "Glasswing Depot", SampleCovers.music, 81.seconds))
        .relaid(
            row = listOf(
                Widget(media = MediaTile(ref = ref("media"))).at(0, 0, 3, 1, Form.FORM_VINYL),
                Widget(battery = BatteryTile(devices = listOf(Sample.mayaPhone.bytes))).at(3, 0, 1, 1, color = TileColor.COLOR_SECONDARY_CONTAINER),
            ),
            detail = listOf(
                Widget(weather = WeatherTile(ref = ref("weather"))).at(0, 0, 2, 2, Form.FORM_SKY),
                Widget(photos = PhotosTile()).at(2, 0, 2, 2),
            ),
        )

    private fun storyJonas(card: MemberCard) = card
        .with(Sample.jonasPhone, reading("battery", Element(battery = Battery(level = 0.38f))))
        .relaid(
            row = listOf(
                Widget(media = MediaTile(ref = ref("media"))).at(0, 0, 3, 1, Form.FORM_VINYL),
                Widget(battery = BatteryTile(devices = listOf(Sample.jonasPhone.bytes))).at(3, 0, 1, 1, Form.FORM_RING),
            ),
            detail = listOf(
                Widget(text = TextTile(text = "4 days", subtext = "Same song on repeat")).at(0, 0, 4, 1, Form.FORM_TEXT),
            ),
        )

    private fun storyPersonas(model: AppModel): AppModel = personas(model)
        .persona(Sample.theo, ::storyTheo)
        .persona(Sample.ilya, ::storyIlya)
        .persona(Sample.maya, ::storyMaya)
        .persona(Sample.jonas, ::storyJonas)

    private fun dressedPersonas(model: AppModel): AppModel = storyPersonas(model)
        .persona(Sample.theo) { it.dressed(TileShape.TILE_SHAPE_COOKIE, TileColor.COLOR_TERTIARY_CONTAINER) }
        .persona(Sample.jonas) { it.dressed(TileShape.TILE_SHAPE_HEART, TileColor.COLOR_SECONDARY_CONTAINER) }

    private fun MemberCard.dressed(shape: TileShape, color: TileColor): MemberCard {
        val layout = checkNotNull(card.layout)
        fun Widget.dress() = copy(shape = shape, color = color).withOfferedShape()
        return relaid(layout.row.map { it.dress() }, layout.detail.map { it.dress() })
    }

    private fun openEveryCard(scene: ImageComposeScene) {
        val cards = scene.boundsOfAll { it.config.getOrNull(SemanticsActions.OnClick)?.label?.contains("Details") == true && it.size.width > CARD_MIN_PX }
        cards.asReversed().forEachIndexed { i, card ->
            val at = Offset(card.left + card.width * 0.72f, card.top + HEADER_TAP_DP * SCALE)
            scene.touch(PointerEventType.Press, at, 100 + i * 200)
            scene.touch(PointerEventType.Release, at, 160 + i * 200)
            scene.settle(waitMs = 300).close()
        }
    }

    private fun desk(id: String, change: (Element) -> Element) = Step(0) { _, _ -> agent.edit(Sample.me, Sample.desktop, ElementId(id), change) }

    private fun phone(id: String, change: (Element) -> Element) = Step(0) { _, _ -> agent.edit(Sample.me, Sample.phone, ElementId(id), change) }

    private fun at(ms: Int, vararg edits: Step) = Step(ms) { scene, now -> edits.forEach { it.act(this, scene, now) } }

    private fun openCardSteps() = listOf(
        at(
            2000,
            desk("media") { it.copy(media = it.media!!.copy(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleCovers.secondMusic)) },
            desk("cpu") { it.copy(load = it.load!!.copy(fraction = 0.71f)) },
        ),
        at(4000, phone("steps") { it.copy(steps = it.steps!!.copy(count = 8120)) }, phone("battery") { it.copy(battery = it.battery!!.copy(level = 0.64f)) }),
        at(
            6000,
            phone("weather") { e ->
                val snow = e.weather!!.hours.map { it.copy(temp_c = it.temp_c - 9f, condition = WeatherCondition.WEATHER_CONDITION_SNOW) }
                e.copy(weather = e.weather!!.copy(hours = snow))
            },
            desk("cpu") { it.copy(load = it.load!!.copy(fraction = 0.38f)) },
        ),
        at(
            8000,
            desk("media") { it.copy(media = it.media!!.copy(title = "Let It Unfold", artist = "Calm Impala", art_url = SampleCovers.music)) },
            phone("steps") { it.copy(steps = it.steps!!.copy(count = 9960)) },
            phone("battery") { it.copy(battery = it.battery!!.copy(level = 0.41f)) },
        ),
        Step(10600) { _, _ -> agent.model.update { it.copy(cards = initial.cards) } },
    )

    private fun roomSteps() = listOf(
        Step(900) { _, _ ->
            agent.edit(Sample.me, Sample.desktop, ElementId("media")) {
                it.copy(media = it.media!!.copy(title = "Last Tram Aquarium", artist = "Glasswing Depot", art_url = SampleCovers.music))
            }
            agent.edit(Sample.me, Sample.desktop, ElementId("cpu")) { it.copy(load = it.load!!.copy(fraction = 0.88f)) }
        },
        Step(2100) { _, _ ->
            agent.edit(Sample.theo, Sample.theoPc, ElementId("chess")) {
                it.copy(chess = it.chess!!.copy(rating = 1248, history = it.chess!!.history + 1248))
            }
        },
        Step(3300) { _, _ -> agent.edit(Sample.maya, Sample.mayaLaptop, ElementId("app")) { it.copy(app = App(name = "Photoshed")) } },
        Step(4500) { _, _ ->
            agent.edit(Sample.me, Sample.desktop, ElementId("cpu")) { it.copy(load = it.load!!.copy(fraction = 0.34f)) }
            agent.edit(Sample.me, Sample.desktop, ElementId("media")) {
                it.copy(media = it.media!!.copy(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleCovers.secondMusic))
            }
        },
        Step(5700) { _, _ ->
            val photo = initial.media.items.getValue(Sample.friends).first { it.owner == Sample.maya && it.ref.kind == Kind.KIND_PHOTO }
            runBlocking { seen.update { entries -> entries - photo.ref.id.bytes.hex() } }
        },
        Step(8200) { _, _ ->
            agent.model.update { it.copy(cards = initial.cards) }
            runBlocking { seen.update { initial.media.items.values.flatten().associate { item -> item.ref.id.bytes.hex() to item.expiresAt } } }
        },
    )

    private fun recordRoom(dark: Boolean, widthDp: Int = WIDTH_DP, heightDp: Int = CAST_HEIGHT_DP, folder: String = "landing-room", open: Boolean = false) {
        val demo = DemoClock()
        val base = sampleModel(demo.now())
        val staged = personas(base)
        val files = runBlocking {
            base.media.items.values.flatten().distinctBy { it.ref.id }.associate { it.ref.id to checkNotNull(sampleMediaFile(it.ref.id, it.ref.kind)) }
        } + mayaPhotoFiles(staged)
        val initial = staged.copy(media = base.media.copy(files = files, uploads = emptyList()))
        val stage = CastStage(LiveAgent(demo, initial), initial)
        val clock = SceneClock()
        val clip = base.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP }
        val name = if (dark) "dark" else "light"
        castScene(dark, stage, demo, clock, ClipFrameDecoder(files.getValue(clip.ref.id)), widthDp, heightDp).use { scene ->
            scene.settle(waitMs = 1500).close()
            if (open) openEveryCard(scene)
            saveMockup("$folder/still-$name", scene.settle())
            saveLayout("$folder/$name", scene, Density(SCALE))
            val steps = roomSteps()
            var lastMs = -1
            saveVideo("$folder/live-$name", scene, 9600, startNanos = 2_000_000_000L, clock = clock) { ms ->
                steps.forEach { step -> if (lastMs < step.from && ms >= step.from) step.act(stage, scene, ms) }
                lastMs = ms
            }
        }
    }

    private class CastStage(val agent: LiveAgent, val initial: AppModel) {
        lateinit var rooms: RoomsState
        val seen = MemorySeenMedia(initial.media.items.values.flatten().associate { it.ref.id.bytes.hex() to it.expiresAt })
        var pressed: Offset? = null
        var canvas = Offset.Zero
        var canvasSide = 0f
        val notes = mutableListOf<String>()
        val oldNote by lazy { initial.feed.getValue(Sample.friends).last { it.content.note?.target == Sample.theo.bytes && it.author == Sample.me } }
    }

    private class Step(val from: Int, val to: Int = from, val act: CastStage.(ImageComposeScene, Int) -> Unit)

    private class ClipFrameDecoder(file: String) : ClipDecoder {
        private val frame = checkNotNull(FfmpegClipDecoder.firstFrame(file))

        override fun firstFrame(file: String) = frame

        override suspend fun play(
            file: String,
            sound: Boolean,
            limit: Duration?,
            pausedAt: StateFlow<Duration?>,
            show: (ImageBitmap, Duration, Duration) -> Unit,
        ) {
            show(frame, Duration.ZERO, 6.seconds)
            awaitCancellation()
        }
    }

    private fun castScene(
        dark: Boolean,
        stage: CastStage,
        demo: DemoClock,
        clock: SceneClock,
        decoder: ClipDecoder,
        widthDp: Int = WIDTH_DP,
        heightDp: Int = CAST_HEIGHT_DP,
        scale: Float = SCALE,
        background: Color? = null,
        shakes: Shakes = Shakes(emptyFlow(), byTouch = false),
    ) = ImageComposeScene((widthDp * scale).toInt(), (heightDp * scale).toInt(), Density(scale), coroutineContext = clock) {
        val scheme = dynamicColorScheme(seedColor = PageSeed, isDark = dark, style = PageStyle)
        val font = Font(Res.font.material_symbols_rounded)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalSymbolFamily provides remember(font) { FontFamily(font) },
            LocalSeenMedia provides stage.seen,
            LocalShakes provides shakes,
            *LocalCardAmbient providesWithMedia remember { CardAmbient(decoder) },
            app.fresence.uikit.theme.LocalDarkColorScheme provides dynamicColorScheme(seedColor = PageSeed, isDark = true, style = PageStyle),
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    MediaScreenLayout {
                        Surface(Modifier.fillMaxSize(), color = background ?: scheme.surfaceContainer) {
                            val rooms = remember { RoomsState(stage.agent, demo, awaitedJoin = AwaitedJoin()).also { it.select(Sample.friends) } }
                            stage.rooms = rooms
                            val status = remember { StatusState(stage.agent, demo, TimeZone.UTC) }
                            RoomsScreen(rooms, platform, {}, {}, status, {}, {})
                        }
                    }
                }
            }
        }
    }

    private fun CastStage.press(scene: ImageComposeScene, label: String, ms: Int) {
        val bounds = scene.boundsOf {
            it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true ||
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                it.config.getOrNull(SemanticsProperties.TestTag) == label
        } ?: error("Missing $label at ${ms}ms")
        pressed = bounds.center
        scene.touch(PointerEventType.Press, bounds.center, ms)
        notes += "$ms press $label"
    }

    private fun tap(at: Int, label: String, holdMs: Int = 60) = listOf(
        Step(at) { scene, ms -> press(scene, label, ms) },
        Step(at + holdMs) { scene, ms ->
            scene.touch(PointerEventType.Release, checkNotNull(pressed), ms)
            pressed = null
        },
    )

    private fun drag(at: Int, from: Offset, to: Offset, duration: Int) = listOf(
        Step(at) { scene, ms -> scene.touch(PointerEventType.Press, from * SCALE, ms) },
        Step(at + 1, at + duration) { scene, ms ->
            scene.touch(PointerEventType.Move, (from + (to - from) * ((ms - at).toFloat() / duration)) * SCALE, ms)
        },
        Step(at + duration + 1) { scene, ms -> scene.touch(PointerEventType.Release, to * SCALE, ms) },
    )

    private fun castSteps() = listOf(
        Step(650) { _, _ ->
            agent.edit(Sample.me, Sample.desktop, ElementId("media")) {
                it.copy(media = it.media!!.copy(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleCovers.secondMusic))
            }
        },
        Step(1350) { _, _ ->
            agent.edit(Sample.theo, Sample.theoPc, ElementId("game")) { it.copy(game = it.game!!.copy(started_at = (DEMO_START - 68.minutes).toWire())) }
        },
        Step(2050) { _, _ ->
            agent.edit(Sample.theo, Sample.theoPhone, ElementId("battery")) { it.copy(battery = it.battery!!.copy(level = 0.35f)) }
        },
        Step(2700) { _, _ -> agent.show(Day[1].copy(app = "Telegrom")) },
        Step(3350) { _, _ ->
            val photo = initial.media.items.getValue(Sample.friends).first { it.owner == Sample.maya && it.ref.kind == Kind.KIND_PHOTO }
            runBlocking { seen.update { entries -> entries - photo.ref.id.bytes.hex() } }
        },
    ) + tap(4100, "New photo") + listOf(
        Step(5200) { scene, ms ->
            checkViewer(scene, clip = false)
            notes += "$ms Maya's photo visible in the viewer"
        },
    ) +
        drag(5650, Offset(325f, 340f), Offset(65f, 340f), 300) +
        listOf(
            Step(6800) { scene, ms ->
                checkViewer(scene, clip = true)
                notes += "$ms demo clip frame visible in the viewer"
            },
        ) +
        tap(7350, "Close") + tap(7950, "Theo", holdMs = 650) + tap(8850, "Sticker") + tap(9350, "sticker_pad_sheet_0") + listOf(
            Step(9900) { scene, ms ->
                check(scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "viewer_close" } == null) { "Viewer did not close" }
                val draft = checkNotNull(rooms.draft)
                check(draft.handoff.stage == StickerStage.EDITOR) { "Sticker pad did not open the editor" }
                draft.items += checkNotNull(oldNote.content.note?.sticker).items.filter { it.text != null }
                draft.width = 10
                agent.model.update { app ->
                    val kept = app.feed.getValue(Sample.friends).filterNot { it.slot == oldNote.slot }
                    app.copy(feed = app.feed + (Sample.friends to kept))
                }
                val bounds = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "sticker-canvas" } ?: error("Missing sticker canvas")
                canvas = bounds.topLeft
                canvasSide = bounds.width
                notes += "$ms picked yellow paper and opened the editor"
            },
            Step(10300) { scene, ms -> scene.touch(PointerEventType.Press, underline(0f), ms) },
            Step(10301, 11100) { scene, ms -> scene.touch(PointerEventType.Move, underline((ms - 10300) / 800f), ms) },
            Step(11101) { scene, ms -> scene.touch(PointerEventType.Release, underline(1f), ms) },
            Step(11400) { _, ms ->
                check(checkNotNull(rooms.draft).items.any { it.strokes != null }) { "Drawing did not produce a stroke" }
                notes += "$ms underline drawn through touch input"
            },
        ) + tap(11700, "Stick") + listOf(
            Step(13200) { _, ms ->
                check(rooms.draft == null) { "Sticker did not land" }
                check(
                    agent.model.value.feed.getValue(Sample.friends).any {
                        it.slot != oldNote.slot && it.content.note?.target == Sample.theo.bytes && it.author == Sample.me
                    },
                )
                notes += "$ms sticker landed and was saved"
            },
            Step(13800) { _, _ ->
                agent.model.update { it.copy(cards = initial.cards) }
                runBlocking { seen.update { initial.media.items.values.flatten().associate { item -> item.ref.id.bytes.hex() to item.expiresAt } } }
            },
        )

    private fun checkViewer(scene: ImageComposeScene, clip: Boolean) {
        val close = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "viewer_close" }
        check(close != null && close.left >= 0f && close.top >= 0f && close.right <= WIDTH_DP * SCALE && close.bottom <= CAST_HEIGHT_DP * SCALE) {
            "Viewer controls are missing or clipped"
        }
        val player = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "clip_player" }
        check((player != null) == clip) { "Viewer showed the wrong media kind" }
        if (player != null) {
            check(player.left >= 0f && player.top >= 0f && player.right <= WIDTH_DP * SCALE && player.bottom <= CAST_HEIGHT_DP * SCALE) {
                "Clip is clipped by the scene"
            }
        }
    }

    private fun CastStage.underline(progress: Float): Offset {
        val t = progress.coerceIn(0f, 1f)
        val x = 120f + 500f * t
        val y = if (t <= 0.52f) 640f + 20f * t / 0.52f else 660f - 30f * (t - 0.52f) / 0.48f
        val inset = app.fresence.card.sticker.STICKER_INSET
        return canvas + Offset(inset + x / 1000f * (1f - 2f * inset), inset + y / 1000f * (1f - 2f * inset)) * canvasSide
    }

    private fun recordCast(dark: Boolean) {
        val demo = DemoClock()
        val base = sampleModel(demo.now())
        val files = runBlocking {
            base.media.items.values.flatten().distinctBy { it.ref.id }.associate { it.ref.id to checkNotNull(sampleMediaFile(it.ref.id, it.ref.kind)) }
        }
        val initial = base.copy(media = base.media.copy(files = files, uploads = emptyList()))
        val stage = CastStage(LiveAgent(demo, initial), initial)
        val clock = SceneClock()
        val clip = base.media.items.getValue(Sample.friends).first { it.ref.kind == Kind.KIND_CLIP }
        val decoder = ClipFrameDecoder(files.getValue(clip.ref.id))
        val name = if (dark) "dark-cast" else "light-cast"
        castScene(dark, stage, demo, clock, decoder).use { scene ->
            scene.settle(waitMs = 1500).close()
            saveMockup("landing-card/still-$name", scene.settle())
            val steps = castSteps()
            var lastMs = -1
            saveVideo("landing-card/live-$name", scene, 15000, startNanos = 2_000_000_000L, clock = clock) { ms ->
                steps.forEach { step ->
                    val fires = if (step.from == step.to) lastMs < step.from && ms >= step.from else ms in step.from..step.to
                    if (fires) {
                        if (lastMs < step.from) saveLayout("landing-card/$name-before-${step.from}", scene, Density(SCALE))
                        step.act(stage, scene, ms)
                    }
                }
                lastMs = ms
            }
            File(System.getProperty("render.dir"), "landing-card/$name-beats.txt").writeText(stage.notes.joinToString("\n", postfix = "\n"))
        }
    }
}
