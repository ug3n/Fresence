package app.fresence.ui.onboarding.sample

import app.fresence.demo.DEMO_START
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.Elements
import app.fresence.model.HiddenWhy
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.UploadStatus
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.avatarIn
import app.fresence.model.resolveCard
import app.fresence.protocol.GridKind
import app.fresence.thumbhash.thumbHashAspect
import app.fresence.thumbhash.thumbHashImage
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val GRID_COLUMNS = 4

private val widgetKinds: Map<String, (Widget) -> Boolean> = mapOf(
    "measure" to { w -> w.measure != null },
    "battery" to { w -> w.battery != null },
    "computer" to { w -> w.computer != null },
    "media" to { w -> w.media != null },
    "game" to { w -> w.game != null },
    "weather" to { w -> w.weather != null },
    "chess" to { w -> w.chess != null },
    "clock" to { w -> w.clock != null },
    "photos" to { w -> w.photos != null },
    "image" to { w -> w.image != null },
    "text" to { w -> w.text != null },
)

private fun AppModel.views(now: Instant): Map<Pair<RoomId, AccountId>, PersonCardView> = buildMap {
    for ((room, members) in cards) {
        for ((account, card) in members) {
            val active = if (account == me?.account) me?.devices.orEmpty() else people.getValue(account).devices
            put(room to account, resolveCard(card.card, active.map { it.id }.toSet(), card.elements, now, avatar = avatarIn(room, account)))
        }
    }
}

private fun PersonCardView.widgets(): List<WidgetView> = row + detail

class SampleModelTest {
    private val now = DEMO_START
    private val model = sampleModel(now)
    private val views = model.views(now)
    private val widgets = views.values.flatMap { it.widgets() }

    @Test
    fun everyWidgetKindIsShownInSomeFixtureCard() {
        for ((name, isKind) in widgetKinds) {
            val shown = widgets.filter { isKind(it.widget) && it.state is WidgetState.Shown }
            assertTrue(shown.isNotEmpty(), "no shown $name widget")
        }
    }

    @Test
    fun noDemoTileIsLeftWithoutAnIdToPinItBy() {
        for (card in model.cards.values.flatMap { it.values }) {
            val ids = card.card.layout?.let { it.row + it.detail }.orEmpty().map { it.id }
            assertTrue(ids.none { it.isEmpty() } && ids.size == ids.toSet().size, "tile ids of ${card.card.name}: $ids")
        }
        assertEquals(model.cards, sampleModel(now).cards)
    }

    @Test
    fun everyWidgetOfEveryFixtureCardSitsInsideItsGrid() {
        val content = sampleContent(now)
        val layouts = listOfNotNull(content.main_card?.layout) + content.room_cards.values.mapNotNull { it.layout } + content.packs.mapNotNull { it.layout } +
            model.cards.values.flatMap { it.values }.mapNotNull { it.card.layout }
        assertTrue(layouts.size > 3)
        for (layout in layouts) {
            for ((kind, widgets) in listOf(GridKind.ROW to layout.row, GridKind.DETAIL to layout.detail)) {
                for (w in widgets) {
                    val at = assertNotNull(w.place)
                    assertTrue(at.col >= 0 && at.cols >= 1 && at.col + at.cols <= GRID_COLUMNS, "$kind widget at $at is outside the columns")
                    assertTrue(at.row >= 0 && at.rows >= 1 && at.row + at.rows <= kind.rows, "$kind widget at $at is outside the ${kind.rows} rows")
                }
            }
        }
    }

    @Test
    fun everyElementOfTheRegistryIsShownByAWidgetOrTheDndBadge() {
        val batteries = widgets.filter { w -> w.batteries.any { it.element != null } }.map { "battery" }
        val shown = widgets.map { it.state }.filterIsInstance<WidgetState.Shown>().flatMap { it.elements.keys }.toSet() + batteries
        for (spec in Elements.all.filter { it.id != "dnd" }) assertTrue(spec.id in shown, "no widget shows ${spec.id}")
        assertTrue(views.values.any { it.dnd }, "nobody is in do not disturb")
    }

    @Test
    fun anElementPastItsValidityIsShownStaleAndOneLongGoneIsAbsent() {
        val ilya = views.getValue(Sample.friends to Sample.ilya)

        val battery = assertIs<WidgetState.Shown>(ilya.row.first().state)
        assertTrue(battery.offline)
        assertTrue(battery.elements.values.all { it.stale })
        assertEquals(WidgetState.Absent, ilya.detail[0].state)
        assertEquals(WidgetState.Absent, ilya.detail[3].state)
        assertIs<WidgetState.Shown>(ilya.detail[1].state)
    }

    @Test
    fun batteryRowsUseTheirDeviceNames() {
        val theo = views.getValue(Sample.friends to Sample.theo)
        val me = views.getValue(Sample.friends to Sample.me)

        assertEquals(listOf("Pixel 8", "Galaxy S"), listOf(theo.row[1], theo.detail[1]).map { it.batteries.single().device.name?.value })
        assertEquals("Pixel", me.detail[0].batteries.single().device.name?.value)
        assertNull(me.row[1].device?.name)
    }

    @Test
    fun hiddenUnknownAndSealedCardsAreInTheFixture() {
        val lena = views.getValue(Sample.office to Sample.lena)
        val jonas = views.getValue(Sample.friends to Sample.jonas)

        assertEquals(WidgetState.Hidden(HiddenWhy.Revoked), lena.detail[0].state)
        assertEquals(WidgetState.Hidden(HiddenWhy.Unlisted), lena.detail[1].state)
        assertEquals(WidgetState.Unknown, lena.detail[2].state)
        assertNotNull(jonas.sealed)
        assertTrue(jonas.widgets().isEmpty())
    }

    @Test
    fun theRoomsCoverTheShapesTheScreensNeed() {
        fun room(id: RoomId) = model.rooms.first { it.id == id }

        assertTrue(room(Sample.friends).members.size > 4)
        assertEquals(2, room(Sample.weekend).members.size)
        assertTrue(room(Sample.bookClub).joining)
        assertTrue(room(Sample.oldCrew).updateNeeded)
        assertTrue(room(Sample.friends).members.any { it.gone })
        assertTrue(room(Sample.friends).invites.any { it.expiresAt < now })
        assertNull(model.cards[Sample.friends]?.get(Sample.mira))
    }

    @Test
    fun uploadsAreInEveryState() {
        val states = model.media.uploads.map { it.status }

        assertTrue(states.any { it is UploadStatus.Queued })
        assertTrue(states.any { it is UploadStatus.Uploading })
        assertTrue(states.any { it is UploadStatus.Failed })
    }

    @Test
    fun aSeriesTileListsTheLivePostsNewestFirstAndMatchesTheRoomItems() {
        val maya = views.getValue(Sample.friends to Sample.maya)
        val series = maya.detail.single { it.widget.photos != null }

        val shown = assertIs<WidgetState.Shown>(series.state).elements.values
        assertEquals(listOf(2, 1), listOf(shown.count { it.element.photo != null }, shown.count { it.element.clip != null }))
        assertEquals(shown.sortedByDescending { it.observedAt }.map { it.element.id }, shown.map { it.element.id })

        val inRoom = model.media.items.getValue(Sample.friends).filter { it.owner == Sample.maya }.map { it.ref.id }.toSet()
        val inTiles = shown.map { it.element.photo?.media_id ?: it.element.clip?.media_id }
        assertEquals(inRoom.map { it.bytes }.toSet(), inTiles.toSet())
    }

    @Test
    fun liveMediaItemsComeFromThePhotoAndClipElementsOfTheRoom() {
        val items = model.media.items.getValue(Sample.friends)

        assertEquals(items.sortedByDescending { it.postedAt }.map { it.ref.id }, items.map { it.ref.id })
        assertTrue(items.size >= 6)
        assertTrue(items.all { it.expiresAt > now })
        assertTrue(items.any { it.owner == Sample.me })
        assertNull(model.media.items[Sample.office])
    }

    @Test
    fun aSampleClipHasABlurShapedLikeItsSquareVideo() {
        val clip = assertNotNull(clipElement(Stamp(now), now, seed = 1, postedAgo = 1.minutes, left = 1.hours).clip)

        assertEquals(1f, assertNotNull(thumbHashAspect(clip.thumbhash)))
        assertNotNull(thumbHashImage(clip.thumbhash))
    }

    @Test
    fun theRegularScenarioHasNoBrokenRoomsUploadsOrDeadInvites() {
        val regular = regularModel(now)

        assertEquals(listOf(Sample.friends, Sample.weekend, Sample.office), regular.rooms.map { it.id })
        assertTrue(regular.rooms.none { it.joining || it.updateNeeded })
        assertTrue(regular.rooms.flatMap { it.members }.none { it.gone })
        assertTrue(regular.rooms.flatMap { it.invites }.all { it.expiresAt > now })
        assertTrue(regular.media.uploads.isEmpty())
        assertEquals(regular.rooms.flatMap { r -> r.members.map { it.account } }.toSet() - Sample.me, regular.people.keys)
    }
}
