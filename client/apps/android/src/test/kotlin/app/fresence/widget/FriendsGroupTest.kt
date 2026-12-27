package app.fresence.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import app.fresence.model.AccountId
import app.fresence.model.Avatar
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.minuteOf
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.robolectric.annotation.Config as RobolectricConfig

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RobolectricConfig(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class FriendsGroupTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val size = DpSize(374.dp, 198.dp)
    private val palette = Palette(lightColorScheme(), darkColorScheme())
    private val clock = minuteOf(now)
    private val ticker = mutableStateOf(clock)
    private val cover = File(context.cacheDir, "cover.png").apply { writeBytes(picture(Color.CYAN).toByteArray()) }

    private fun picture(color: Int): ByteString {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().toByteString()
    }

    private val room = model.widgetRooms(now).first { it.id == Cast.friends }.others.associateBy { it.account }
    private val base = room.getValue(Cast.theo).copy(activity = WidgetActivity.None, art = null, gameStart = null, post = null)

    private fun friend(seed: Int, name: String) = base.copy(account = AccountId(bytes(seed)), name = name, avatar = Avatar(picture(Color.rgb(200, seed, 90))))

    private fun bytes(seed: Int): ByteString = Cast.bytes(seed)

    private val maya = friend(30, "Maya").copy(
        dnd = true,
        activity = WidgetActivity.Listening("Self Aware", "Temper City"),
        art = cover.toURI().toString(),
        charge = WidgetCharge(43, false, DeviceKind.DEVICE_KIND_PHONE),
    )
    private val others = listOf(
        maya,
        friend(10, "Theo").copy(activity = WidgetActivity.Playing("Mothwick"), gameStart = clock - 80.minutes),
        friend(20, "Jonas"),
        friend(50, "Nora").copy(presence = WidgetPresence.Offline(clock - 15.minutes)),
    )

    private fun draw(look: FriendsLook, featured: String? = null, members: List<WidgetMember> = others, at: DpSize = size): View {
        val views = runBlocking {
            withTimeout(20.seconds) {
                GlanceRemoteViews().compose(context, at) {
                    CompositionLocalProvider(
                        LocalConfiguration provides context.resources.configuration,
                        LocalDensity provides Density(context),
                        LocalNow provides ticker,
                        LocalMinute provides ticker,
                        LocalPalette provides palette,
                        LocalWidgetPreview provides true,
                    ) {
                        WidgetSurface(fill = palette.groupSurface(look)) { FriendsGroup(members, featured, look, connectionLost = false) }
                    }
                }.remoteViews
            }
        }
        val density = context.resources.displayMetrics.density
        val width = (at.width.value * density).toInt()
        val height = (at.height.value * density).toInt()
        return views.apply(context, FrameLayout(context)).apply {
            measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            layout(0, 0, width, height)
        }
    }

    private fun View.pixels(): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        return bitmap
    }

    private fun View.all(): List<View> = listOf(this) + (this as? ViewGroup)?.children?.toList().orEmpty().flatMap { it.all() }

    private fun View.words(): List<String> = all().mapNotNull { view ->
        ((view as? TextView)?.text ?: (view as? ImageView)?.contentDescription)?.toString()
    }

    @Test
    fun bothLooksNameTheLargeFriendAndEveryoneElse() {
        FriendsLook.entries.forEach { look ->
            val view = draw(look)
            val words = view.words()
            val bitmap = view.pixels()
            listOf("Maya", "Self Aware", "Temper City", "43%", "Theo", "Jonas", "Nora", "15 min").forEach { assertContains(words, it, "$look") }
            assertTrue((0 until bitmap.width step 7).map { bitmap.getPixel(it, bitmap.height / 2) }.distinct().size > 3, "$look is blank")
        }
    }

    private fun View.texts(): List<TextView> = all().filterIsInstance<TextView>()

    private fun TextView.isSqueezed(): Boolean = height < layout.height || generateSequence(this as View) { it.parent as? View }
        .zipWithNext().any { (child, parent) -> child.top < 0 || child.bottom > parent.height }

    @Test
    fun noTextIsCutAtTheApprovedSize() {
        FriendsLook.entries.forEach { look ->
            draw(look).texts().forEach { text -> assertEquals(0, text.layout.getEllipsisCount(0), "$look cuts ${text.text}") }
        }
    }

    @Test
    fun noTextLeavesItsLineAtAnySize() {
        FriendsLook.entries.forEach { look ->
            listOf(138, 150, 165, 180, 198, 240).forEach { height ->
                val squeezed = draw(look, at = DpSize(280.dp, height.dp)).texts().filter { it.isSqueezed() }.map { it.text }
                assertEquals(emptyList(), squeezed, "$look at $height")
            }
        }
    }

    @Test
    fun theTappedFriendBecomesTheLargeOne() {
        FriendsLook.entries.forEach { look ->
            val words = draw(look, featured = others[1].account.key()).words()
            assertContains(words, "Mothwick")
            assertFalse("Self Aware" in words, "$look")
        }
    }

    @Test
    fun crowdedAndNarrowWidgetsStillDraw() {
        val crowd = others + (60..67).map { friend(it, "Александра Константиновна") }
        val featured = crowd.last().account.key()
        listOf(DpSize(280.dp, 138.dp), DpSize(320.dp, 180.dp), DpSize(374.dp, 320.dp)).forEach { at ->
            FriendsLook.entries.forEach { look ->
                val words = draw(look, featured, crowd, at).words()
                assertTrue(words.any { it.startsWith("+") }, "$look at $at does not say how many are hidden: $words")
            }
        }
    }
}
