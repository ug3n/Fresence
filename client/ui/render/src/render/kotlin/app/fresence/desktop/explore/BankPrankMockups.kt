package app.fresence.desktop.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.exact
import app.fresence.desktop.roomsHome
import app.fresence.desktop.saveMockup
import app.fresence.desktop.settle
import app.fresence.desktop.swipe
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.AppModel
import app.fresence.model.withFallback
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Color
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlin.test.Test
import androidx.compose.ui.graphics.Color as UiColor

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val FRAME_NANOS = 50_000_000L
private val THEO_CHEVRON = Offset(390f, 1497f)
private const val FRIEND = "Theo"

private val Emerald = UiColor(0xFF00A676)
private val Violet = UiColor(0xFF6F4BFF)

private fun tile(
    text: String,
    sub: String,
    col: Int,
    row: Int,
    cols: Int,
    rows: Int,
    icon: String,
    label: String,
    color: Color = Color.COLOR_UNSPECIFIED,
    shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
) = Widget(
    place = Place(col = col, row = row, cols = cols, rows = rows),
    color = color,
    shape = shape,
    label = label,
    icon = icon,
    forms = listOf(Form.FORM_TEXT),
    text = TextTile(text = text, subtext = sub),
)

private fun bankModel(model: AppModel): AppModel {
    val room = model.cards.getValue(Sample.friends)
    val member = room.getValue(Sample.theo)
    val battery = member.card.layout?.row.orEmpty().filter { it.battery != null }
    val card = member.card.copy(
        name = FRIEND,
        layout = Layout(
            row = listOf(tile("3.20", "Fresence Bank", 0, 0, 3, 1, "account_balance", "Balance", Color.COLOR_PRIMARY_CONTAINER)) + battery,
            detail = listOf(
                tile("94%", "Budget used", 0, 0, 2, 2, "account_balance", "Budget", Color.COLOR_PRIMARY_CONTAINER, TileShape.TILE_SHAPE_COOKIE),
                tile("Taxi, 4 min", "Surge x2.4", 2, 0, 2, 1, "local_taxi", "Ride", Color.COLOR_TERTIARY_CONTAINER),
                tile("Pizza, 3 stops", "Courier Marat", 2, 1, 2, 1, "local_pizza", "Delivery", Color.COLOR_SECONDARY_CONTAINER),
                tile("4417", "Debit", 0, 2, 1, 1, "credit_card", "Card", Color.COLOR_TERTIARY, TileShape.TILE_SHAPE_CLOVER),
                tile("Paid", "Rent", 1, 2, 1, 1, "check_circle", "Rent", Color.COLOR_SECONDARY, TileShape.TILE_SHAPE_CIRCLE),
                tile("In 4 days", "Cashback: 12 coins", 2, 2, 2, 1, "savings", "Payday", Color.COLOR_PRIMARY),
            ),
        ),
    ).withFallback()
    return model.copy(cards = model.cards + (Sample.friends to room + (Sample.theo to member.copy(card = card))))
}

@Composable
private fun ShapeBox(shape: Shape, size: Dp, color: UiColor, content: @Composable () -> Unit = {}) {
    Box(Modifier.size(size).clip(shape).background(color), contentAlignment = Alignment.Center) { content() }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun Sparkline(color: UiColor, points: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        val max = points.max()
        val step = size.width / (points.size - 1)
        val at = points.mapIndexed { i, v -> Offset(i * step, size.height * (1f - v / max) * 0.92f + size.height * 0.04f) }
        val path = Path().apply {
            moveTo(at.first().x, at.first().y)
            for (i in 1 until at.size) {
                val prev = at[i - 1]
                val now = at[i]
                val mid = (prev.x + now.x) / 2f
                cubicTo(mid, prev.y, mid, now.y, now.x, now.y)
            }
        }
        drawPath(path, color, style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(color.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = at.last())
        drawCircle(color, radius = 7.dp.toPx(), center = at.last())
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BankHome(c: ColorScheme) {
    Box(Modifier.fillMaxSize().background(c.surface)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ShapeBox(MaterialShapes.Cookie9Sided.toShape(), 48.dp, c.tertiaryContainer) {
                    Text(FRIEND.take(1), style = MaterialTheme.typography.titleLarge, color = c.onTertiaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Good evening", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    Text(FRIEND, style = MaterialTheme.typography.titleLarge)
                }
                ShapeBox(CircleShape, 48.dp, c.surfaceContainerHigh) { Symbol("notifications", tint = c.onSurface) }
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(44.dp)).background(c.primaryContainer)) {
                Box(
                    Modifier.offset(
                        x = 190.dp,
                        y = (-70).dp,
                    ).size(260.dp).clip(MaterialShapes.Cookie12Sided.toShape()).background(c.primary.copy(alpha = 0.14f)),
                )
                Column(Modifier.padding(horizontal = 26.dp, vertical = 26.dp)) {
                    Text("Available balance", style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer.copy(alpha = 0.75f))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$", fontSize = 34.sp, color = c.onPrimaryContainer, modifier = Modifier.padding(bottom = 16.dp, end = 4.dp))
                        Text("3", fontSize = 96.sp, fontWeight = FontWeight.Medium, color = c.onPrimaryContainer, lineHeight = 104.sp)
                        Text(".20", fontSize = 40.sp, color = c.onPrimaryContainer.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 16.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.clip(CircleShape).background(c.tertiaryContainer).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol("shield", size = 18.dp, tint = c.onTertiaryContainer)
                        Spacer(Modifier.width(8.dp))
                        Text("Safe to spend today: $0.40", style = MaterialTheme.typography.labelLarge, color = c.onTertiaryContainer)
                    }
                    Spacer(Modifier.height(20.dp))
                    Sparkline(c.onPrimaryContainer, listOf(48f, 41f, 36f, 30f, 22f, 9f, 3.2f), Modifier.fillMaxWidth().height(64.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = c.onPrimaryContainer.copy(alpha = 0.7f))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(
                    Triple("arrow_outward", "Send", Triple(MaterialShapes.Flower.toShape(), c.secondaryContainer, c.onSecondaryContainer)),
                    Triple("call_received", "Request", Triple(MaterialShapes.Clover4Leaf.toShape(), c.tertiaryContainer, c.onTertiaryContainer)),
                    Triple("call_split", "Split", Triple(MaterialShapes.Cookie9Sided.toShape(), c.primaryContainer, c.onPrimaryContainer)),
                    Triple("add", "Top up", Triple(MaterialShapes.Sunny.toShape(), c.surfaceContainerHighest, c.onSurface)),
                ).forEach { (icon, name, look) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(80.dp)) {
                        ShapeBox(look.first, 68.dp, look.second) { Symbol(icon, size = 28.dp, tint = look.third) }
                        Spacer(Modifier.height(6.dp))
                        Text(name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text("This week", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text("Coffee, 14 days in a row", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth().height(30.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.weight(41f).height(30.dp).clip(RoundedCornerShape(15.dp, 4.dp, 4.dp, 15.dp)).background(c.primary))
                    Box(Modifier.weight(33f).height(30.dp).clip(RoundedCornerShape(4.dp)).background(c.tertiary))
                    Box(Modifier.weight(26f).height(30.dp).clip(RoundedCornerShape(4.dp, 15.dp, 15.dp, 4.dp)).background(c.secondary))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf("Coffee 41%" to c.primary, "Taxi 33%" to c.tertiary, "Pizza 26%" to c.secondary).forEach { (label, color) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(6.dp))
                            Text(label, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(
                    Triple("Coffee", "Today, 11:48", "-$3.40") to "local_cafe",
                    Triple("Taxi, 200 m", "Yesterday, 23:50", "-$14.90") to "local_taxi",
                ).forEachIndexed { i, (txn, icon) ->
                    val top = if (i == 0) 28.dp else 6.dp
                    Row(
                        Modifier.fillMaxWidth().clip(
                            RoundedCornerShape(topStart = top, topEnd = top, bottomStart = 6.dp, bottomEnd = 6.dp),
                        ).background(c.surfaceContainer).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShapeBox(CircleShape, 44.dp, c.secondaryContainer) { Symbol(icon, size = 22.dp, tint = c.onSecondaryContainer) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(txn.first, style = MaterialTheme.typography.bodyLarge)
                            Text(txn.second, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                        Text(txn.third, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).clip(CircleShape).background(c.surfaceContainerHighest).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.clip(CircleShape).background(c.secondaryContainer).padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol("home", tint = c.onSecondaryContainer)
                Spacer(Modifier.width(8.dp))
                Text("Home", style = MaterialTheme.typography.labelLarge, color = c.onSecondaryContainer)
            }
            listOf("credit_card", "bar_chart", "group").forEach {
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { Symbol(it, tint = c.onSurfaceVariant) }
            }
        }
    }
}

private data class Mate(val name: String, val note: String, val icon: String, val picked: Boolean, val online: Boolean)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BankSplit(c: ColorScheme) {
    val mates = listOf(
        Mate("Maya", "Paid in 8 s", "check_circle", true, true),
        Mate("Nora", "Pending", "hourglass_top", true, true),
        Mate("Jonas", "In class", "do_not_disturb_on", false, false),
        Mate("Ilya", "Boarding", "flight", false, false),
    )
    Box(Modifier.fillMaxSize().background(c.surface)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeBox(CircleShape, 48.dp, c.surfaceContainerHigh) { Symbol("arrow_back", tint = c.onSurface) }
                Spacer(Modifier.width(14.dp))
                Text("Split the bill", style = MaterialTheme.typography.titleLarge)
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(44.dp)).background(c.tertiaryContainer)) {
                Box(
                    Modifier.offset(
                        x = 210.dp,
                        y = (-60).dp,
                    ).size(240.dp).clip(MaterialShapes.Clover4Leaf.toShape()).background(c.tertiary.copy(alpha = 0.16f)),
                )
                Column(Modifier.padding(26.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShapeBox(MaterialShapes.Cookie9Sided.toShape(), 44.dp, c.onTertiaryContainer.copy(alpha = 0.14f)) {
                            Symbol("local_pizza", size = 24.dp, tint = c.onTertiaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Pizza, extra cheese", style = MaterialTheme.typography.titleMedium, color = c.onTertiaryContainer)
                            Text("Yesterday, 19:41", style = MaterialTheme.typography.bodySmall, color = c.onTertiaryContainer.copy(alpha = 0.75f))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$", fontSize = 30.sp, color = c.onTertiaryContainer, modifier = Modifier.padding(bottom = 14.dp, end = 4.dp))
                        Text("18", fontSize = 84.sp, fontWeight = FontWeight.Medium, color = c.onTertiaryContainer, lineHeight = 92.sp)
                        Text(".00", fontSize = 34.sp, color = c.onTertiaryContainer.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 14.dp))
                    }
                    Text("3 people, $6.00 each", style = MaterialTheme.typography.titleMedium, color = c.onTertiaryContainer)
                }
            }
            Text("With", style = MaterialTheme.typography.titleSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                mates.forEach { mate ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(80.dp)) {
                        Box {
                            ShapeBox(
                                if (mate.picked) MaterialShapes.Cookie9Sided.toShape() else CircleShape,
                                68.dp,
                                if (mate.picked) c.primaryContainer else c.surfaceContainerHigh,
                            ) {
                                Text(
                                    mate.name.take(1),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (mate.picked) c.onPrimaryContainer else c.onSurfaceVariant,
                                )
                            }
                            if (mate.picked) {
                                Box(Modifier.align(Alignment.TopEnd).size(24.dp).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
                                    Symbol("check", size = 16.dp, tint = c.onPrimary)
                                }
                            }
                            if (mate.online) {
                                Box(
                                    Modifier.align(
                                        Alignment.BottomEnd,
                                    ).size(18.dp).clip(CircleShape).background(c.surface).padding(3.dp).clip(CircleShape).background(c.tertiary),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(mate.name, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                mates.take(2).forEachIndexed { i, mate ->
                    val shape = RoundedCornerShape(
                        topStart = if (i == 0) 28.dp else 6.dp,
                        topEnd = if (i == 0) 28.dp else 6.dp,
                        bottomStart = if (i == 1) 28.dp else 6.dp,
                        bottomEnd = if (i == 1) 28.dp else 6.dp,
                    )
                    Row(Modifier.fillMaxWidth().clip(shape).background(c.surfaceContainer).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        ShapeBox(CircleShape, 40.dp, if (i == 0) c.primaryContainer else c.surfaceContainerHighest) {
                            Symbol(mate.icon, size = 22.dp, tint = if (i == 0) c.onPrimaryContainer else c.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(mate.name, style = MaterialTheme.typography.bodyLarge)
                            Text(mate.note, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                        Text("$6.00", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.secondaryContainer).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol("info", tint = c.onSecondaryContainer)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Jonas and Ilya are away. They get the request when they are back.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSecondaryContainer,
                )
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(16.dp).padding(bottom = 8.dp).fillMaxWidth().height(72.dp).clip(CircleShape).background(c.primary),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol("send", tint = c.onPrimary)
            Spacer(Modifier.width(10.dp))
            Text("Request $12.00 from 2 friends", style = MaterialTheme.typography.titleMedium, color = c.onPrimary)
        }
    }
}

class BankPrankMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private fun scene(seed: UiColor, dark: Boolean, content: @Composable (ColorScheme) -> Unit) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val scheme = dynamicColorScheme(seedColor = seed, isDark = dark)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        Surface(Modifier.fillMaxSize(), color = scheme.surface) { content(scheme) }
                    }
                }
            }
        }.exact()

    private fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun card(seed: UiColor, dark: Boolean, name: String, expand: Boolean) = scene(seed, dark) {
        val scope = rememberCoroutineScope()
        val home = remember { roomsHome(Sample.friends, edit = ::bankModel)(scope) }
        RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
    }.use { scene ->
        var nanos = 0L
        fun frames(count: Int) = repeat(count) {
            scene.render(nanos).close()
            nanos += FRAME_NANOS
        }
        frames(30)
        Thread.sleep(1500)
        frames(10)
        if (expand) {
            scene.tap(THEO_CHEVRON)
            frames(40)
            scene.swipe(Offset(390f, 1400f), Offset(390f, 1110f), release = false) { frames(2) }
            frames(10)
            scene.sendPointerEvent(PointerEventType.Release, Offset(390f, 1110f), type = PointerType.Touch)
            frames(60)
        }
        saveMockup("bank-prank/$name", scene.render(nanos))
    }

    private fun screen(seed: UiColor, dark: Boolean, name: String, content: @Composable (ColorScheme) -> Unit) =
        scene(seed, dark, content).use { saveMockup("bank-prank/$name", it.settle(waitMs = 800)) }

    @Test
    fun cardRow() = card(Emerald, true, "card-row-emerald-dark", false)

    @Test
    fun cardDetail() = card(Emerald, true, "card-detail-emerald-dark", true)

    @Test
    fun cardDetailLight() = card(Emerald, false, "card-detail-emerald-light", true)

    @Test
    fun cardDetailViolet() = card(Violet, true, "card-detail-violet-dark", true)

    @Test
    fun cardDetailVioletLight() = card(Violet, false, "card-detail-violet-light", true)

    @Test
    fun cardRowViolet() = card(Violet, true, "card-row-violet-dark", false)

    @Test
    fun homeVioletLight() = screen(Violet, false, "home-violet-light") { BankHome(it) }

    @Test
    fun splitVioletLight() = screen(Violet, false, "split-violet-light") { BankSplit(it) }

    @Test
    fun homeEmeraldDark() = screen(Emerald, true, "home-emerald-dark") { BankHome(it) }

    @Test
    fun homeEmeraldLight() = screen(Emerald, false, "home-emerald-light") { BankHome(it) }

    @Test
    fun homeVioletDark() = screen(Violet, true, "home-violet-dark") { BankHome(it) }

    @Test
    fun splitEmeraldDark() = screen(Emerald, true, "split-emerald-dark") { BankSplit(it) }

    @Test
    fun splitVioletDark() = screen(Violet, true, "split-violet-dark") { BankSplit(it) }
}
