package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import app.fresence.desktop.saveMockup
import app.fresence.desktop.settle
import app.fresence.uikit.Symbol
import kotlin.test.Test

private const val G_SCALE = 2f
private const val G_W = 360
private const val G_H = 640
private const val G_DIR = "g73"

private fun gShoot(name: String, height: Int = G_H, screen: @Composable () -> Unit) {
    listOf("dark" to FsDark, "light" to FsLight).forEach { (label, scheme) ->
        ImageComposeScene((G_W * G_SCALE).toInt(), (height * G_SCALE).toInt(), Density(G_SCALE)) {
            FsLocals { FsThemed(scheme, screen) }
        }.use { saveMockup("$G_DIR/$name-$label", it.settle()) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Cookie(letter: String, size: Int, container: Color, content: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(size.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(container), contentAlignment = Alignment.Center) {
        Text(letter, color = content, fontSize = (size * 0.42f).sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TopBar(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        Symbol(trailing, size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsRow(icon: String, title: String, subtitle: String? = null) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, size = 24.dp, tint = c.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingsRest() {
    Column {
        SettingsRow("devices", "Devices", "2 devices")
        SettingsRow("meeting_room", "Rooms", "3 rooms")
        SettingsRow("palette", "Appearance")
        SettingsRow("notifications", "Notifications")
    }
}

@Composable
private fun AccountRowBase(avatarBadge: Boolean, subtitle: String, subtitleColor: Color, trailing: Boolean) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Cookie("Q", 56, c.primaryContainer, c.onPrimaryContainer)
            if (avatarBadge) {
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(22.dp).background(c.error, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Symbol("sync_problem", size = 14.dp, tint = c.onError) }
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Quiet Otter", style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = subtitleColor)
        }
        if (trailing) Symbol("chevron_right", size = 24.dp, tint = c.onSurfaceVariant)
    }
}

// Account group refused on every device: account sync is shown broken and the banner opens pairing into a new account.
@Composable
private fun BannerScreen(variant: String) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        TopBar("Settings", "close")
        when (variant) {
            "a" -> {
                Column(Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh)) {
                    AccountRowBase(false, "Account sync is off", c.onSurfaceVariant, false)
                    Row(
                        Modifier.fillMaxWidth().background(c.errorContainer).clickable {}.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol("sync_problem", size = 22.dp, tint = c.onErrorContainer)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            "This account was refused on every device. Set up a new one.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Symbol("chevron_right", size = 24.dp, tint = c.onErrorContainer)
                    }
                }
            }

            "b" -> {
                Column(Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh).clickable {}) {
                    AccountRowBase(true, "Sync stopped. Tap to set up a new account", c.error, true)
                }
            }

            else -> {
                Column(
                    Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.errorContainer).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Symbol("sync_problem", size = 24.dp, tint = c.onErrorContainer)
                        Spacer(Modifier.width(12.dp))
                        Text("Account sync stopped", style = MaterialTheme.typography.titleMedium, color = c.onErrorContainer)
                    }
                    Text(
                        "Every device was refused by the account group. Pair again to start a new account.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onErrorContainer,
                    )
                    Box(
                        Modifier.padding(top = 4.dp).height(40.dp).clip(CircleShape).background(c.error).padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Set up a new account", style = MaterialTheme.typography.labelLarge, color = c.onError) }
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh)) {
                    AccountRowBase(false, "Account sync is off", c.onSurfaceVariant, false)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        SettingsRest()
    }
}

@Composable
private fun RoomRow(letter: String, name: String, line: String, broken: Boolean, brokenStyle: String) {
    val c = MaterialTheme.colorScheme
    val dim = if (broken && brokenStyle == "b") 0.6f else 1f
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Cookie(
            letter,
            48,
            if (broken) c.surfaceContainerHighest else c.secondaryContainer,
            if (broken) c.onSurfaceVariant else c.onSecondaryContainer,
            Modifier.alpha(dim),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.alpha(dim))
                if (broken && brokenStyle == "b") {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Closed",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onErrorContainer,
                        modifier = Modifier.clip(CircleShape).background(c.errorContainer).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                line,
                style = MaterialTheme.typography.bodyMedium,
                color = if (broken && brokenStyle == "a") c.error else c.onSurfaceVariant,
            )
        }
        if (broken && brokenStyle == "a") Symbol("link_off", size = 22.dp, tint = c.error)
    }
}

@Composable
private fun BrokenList(style: String) {
    Column(Modifier.fillMaxWidth()) {
        TopBar("Rooms", "settings")
        RoomRow("F", "Friends", "Nika, Theo, 3 online", false, style)
        RoomRow("B", "Book club", "Ask for a new invite", true, style)
        RoomRow("W", "Work", "Mia, Ravi", false, style)
    }
}

@Composable
private fun BrokenRoom(style: String) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Cookie("B", 40, c.surfaceContainerHighest, c.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Book club", style = MaterialTheme.typography.titleLarge)
                    if (style == "a") {
                        Spacer(Modifier.width(8.dp))
                        Symbol("link_off", size = 20.dp, tint = c.error)
                    }
                }
                if (style == "a") Text("Ask for a new invite", style = MaterialTheme.typography.bodyMedium, color = c.error)
            }
            Symbol("settings", size = 24.dp, tint = c.onSurfaceVariant)
        }
        if (style == "b") {
            Row(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.errorContainer).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol("link_off", size = 22.dp, tint = c.onErrorContainer)
                Spacer(Modifier.width(14.dp))
                Text(
                    "This room is closed for you. Ask a member for a new invite.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onErrorContainer,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
            Text("Nothing to show here", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun NotSentBadge(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Box(modifier.size(22.dp).background(c.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
        Symbol("cloud_off", size = 15.dp, tint = c.onErrorContainer)
    }
}

@Composable
private fun Paper(text: String, container: Color, size: Int, rotation: Float, modifier: Modifier = Modifier) {
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    Box(
        modifier.size(size.dp).rotate(rotation).clip(MaterialShapes.Cookie9Sided.toShape()).background(container),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color(0xFFB3261E), fontSize = 9.sp, fontWeight = FontWeight.Medium) }
}

private val PaperPink = Color(0xFFF2C4D0)
private val PaperBlue = Color(0xFFB9D6F2)

@Composable
private fun StickerPair(modifier: Modifier = Modifier, front: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {}) {
    Box(modifier.size(88.dp, 68.dp)) {
        Paper("", PaperBlue, 62, 10f, Modifier.align(Alignment.CenterEnd))
        Paper("on my way", PaperPink, 64, -6f, Modifier.align(Alignment.CenterStart))
        front()
    }
}

@Composable
private fun CardWithSticker(footer: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cookie("T", 56, c.surfaceContainerHighest, c.onSurface)
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Theo", style = MaterialTheme.typography.headlineSmall)
                Text("Online", style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(20.dp)).background(c.surfaceContainerHighest))
        footer()
    }
}

// The badge of the unsent sticker off its text: a = outer top-start corner, b = labelled pill under the stack, c = left of the stack with the paper dimmed.
@Composable
private fun NotSentScreen(variant: String) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        TopBar("Friends", "settings")
        CardWithSticker {
            when (variant) {
                "a" -> Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
                    StickerPair(Modifier.offset(12.dp, 8.dp)) {
                        NotSentBadge(Modifier.align(Alignment.TopStart).offset((-2).dp, (-4).dp))
                    }
                }

                "b" -> Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.End) {
                    StickerPair(Modifier.offset(12.dp, 0.dp))
                    Row(
                        Modifier.padding(top = 2.dp).clip(CircleShape).background(c.errorContainer)
                            .padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol("cloud_off", size = 15.dp, tint = c.onErrorContainer)
                        Spacer(Modifier.width(4.dp))
                        Text("Not sent", style = MaterialTheme.typography.labelSmall, color = c.onErrorContainer)
                    }
                }

                else -> Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    NotSentBadge()
                    Spacer(Modifier.width(8.dp))
                    StickerPair(Modifier.offset(12.dp, 4.dp).alpha(0.55f))
                }
            }
        }
    }
}

class BrokenStateMockups {
    @Test
    fun banner() = listOf("a", "b", "c").forEach { v -> gShoot("banner-$v") { BannerScreen(v) } }

    @Test
    fun brokenRoom() = listOf("a", "b").forEach { v ->
        gShoot("brokenroom-$v-list", 300) { BrokenList(v) }
        gShoot("brokenroom-$v-room", 440) { BrokenRoom(v) }
    }

    @Test
    fun notSent() = listOf("a", "b", "c").forEach { v -> gShoot("notsent-$v", 400) { NotSentScreen(v) } }
}
