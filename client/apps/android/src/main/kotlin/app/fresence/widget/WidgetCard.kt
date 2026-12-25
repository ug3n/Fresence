package app.fresence.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.fresence.FresenceActivity
import app.fresence.card.tile.OFFLINE_ALPHA
import app.fresence.ui.avatar.DndBadgeScale
import app.fresence.ui.avatar.DndMoonScale
import app.fresence.ui.avatar.initial
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.incognito_active_until
import app.fresence.ui.resources.member_sealed
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.status_dnd
import app.fresence.ui.resources.status_incognito
import app.fresence.ui.resources.status_offline
import app.fresence.ui.resources.status_online
import app.fresence.ui.resources.status_playing
import app.fresence.ui.resources.status_sealed
import app.fresence.ui.resources.status_seen
import app.fresence.ui.resources.status_updating
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.clockText
import org.jetbrains.compose.resources.stringResource

val SurfacePadding = 12.dp
val AvatarSize = 40.dp
private val WidgetRadius = 24.dp

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun WidgetSurface(
    padding: Dp = SurfacePadding,
    fill: ColorProvider = LocalPalette.current.card.fill,
    onClick: Action = actionStartActivity<FresenceActivity>(),
    content: @Composable () -> Unit,
) {
    Box(
        GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(WidgetRadius)
            .background(fill)
            .padding(padding)
            .clickable(onClick),
    ) { content() }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun Hint(text: String) {
    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(color = LocalPalette.current.card.muted, fontSize = 14.sp, textAlign = TextAlign.Center))
    }
}

internal fun activityGlyph(member: WidgetMember): String? = when (member.activity) {
    is WidgetActivity.Playing -> "sports_esports"
    is WidgetActivity.Listening -> "music_note"
    is WidgetActivity.Watching -> "smart_display"
    WidgetActivity.None -> null
}

@Composable
internal fun memberName(member: WidgetMember): String =
    member.name ?: stringResource(if (member.sealed) Res.string.member_sealed else Res.string.member_unnamed)

private const val LINE_SEPARATOR = " · "

@Composable
internal fun statusLine(member: WidgetMember): String = when (val presence = member.presence) {
    WidgetPresence.Unknown -> stringResource(Res.string.status_updating)
    is WidgetPresence.Offline -> {
        val seen = presence.seenAt?.let { stringResource(Res.string.status_seen, agoText(it)) } ?: stringResource(Res.string.status_offline)
        if (member.sealed) stringResource(Res.string.status_sealed) else seen
    }
    is WidgetPresence.Hidden -> {
        val hidden = presence.until?.let { stringResource(Res.string.incognito_active_until, clockText(it)) } ?: stringResource(Res.string.status_incognito)
        listOfNotNull(hidden, presence.note.takeIf { it.isNotBlank() }).joinToString(LINE_SEPARATOR)
    }
    WidgetPresence.Online -> {
        val activity = when (val a = member.activity) {
            is WidgetActivity.Playing -> stringResource(Res.string.status_playing, a.game)
            is WidgetActivity.Listening -> listOfNotNull(a.title, a.artist).joinToString(" - ")
            is WidgetActivity.Watching -> a.title
            WidgetActivity.None -> null
        }
        val dnd = if (member.dnd) stringResource(Res.string.status_dnd) else null
        listOfNotNull(dnd, activity).joinToString(LINE_SEPARATOR).ifEmpty { stringResource(Res.string.status_online) }
    }
}

@Composable
internal fun Avatar(member: WidgetMember, size: Dp = AvatarSize, activity: Boolean = false) {
    val palette = LocalPalette.current
    val presence = member.presence
    val offline = presence is WidgetPresence.Offline
    val glyph = if (activity && presence == WidgetPresence.Online) activityGlyph(member) else null
    val pixels = px(size)
    val bitmap = remember(member.avatar, pixels) { member.avatar?.let { widgetAvatar(it.bytes.toByteArray(), pixels) } }
    val dot = size * 0.33f
    Box(GlanceModifier.size(size), contentAlignment = Alignment.BottomEnd) {
        Box(
            GlanceModifier
                .size(size)
                .cornerRadius(size / 2)
                .background(palette.of { if (offline) it.surfaceContainer else it.secondaryContainer }),
            contentAlignment = Alignment.Center,
        ) {
            if (presence is WidgetPresence.Hidden) {
                SymbolImage("visibility_off", size * 0.5f, palette.of { it.onSecondaryContainer })
            } else if (member.sealed) {
                SymbolImage("lock", size * 0.5f, palette.of { it.onSecondaryContainer })
            } else if (bitmap != null) {
                Image(ImageProvider(bitmap), null, GlanceModifier.size(size))
                if (offline) Spacer(GlanceModifier.size(size).background(palette.of(1 - OFFLINE_ALPHA) { it.surfaceContainer }))
            } else {
                Text(
                    member.name?.initial() ?: "?",
                    style = TextStyle(
                        color = palette.of { if (offline) it.outline else it.onSecondaryContainer },
                        fontSize = (size.value * 0.4f).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }
        }
        when {
            member.dnd && presence == WidgetPresence.Online ->
                AvatarBadge(size, "bedtime", palette.of { it.tertiaryContainer }, palette.of { it.onTertiaryContainer })
            glyph != null -> AvatarBadge(size, glyph, palette.of { it.primary }, palette.of { it.onPrimary })
            !offline -> Box(GlanceModifier.size(dot).cornerRadius(dot / 2).background(palette.card.fill).padding(2.dp)) {
                val fill = if (presence is WidgetPresence.Hidden) palette.of { it.secondary } else palette.of { it.primary }
                Spacer(GlanceModifier.fillMaxSize().cornerRadius(dot / 2).background(fill))
            }
        }
    }
}

@Composable
private fun AvatarBadge(avatar: Dp, glyph: String, fill: ColorProvider, tint: ColorProvider) {
    val badge = avatar * DndBadgeScale
    Box(GlanceModifier.size(badge).cornerRadius(badge / 2).background(LocalPalette.current.card.fill).padding(2.dp)) {
        Box(GlanceModifier.fillMaxSize().cornerRadius(badge / 2).background(fill), contentAlignment = Alignment.Center) {
            SymbolImage(glyph, avatar * DndMoonScale, tint)
        }
    }
}

@Composable
internal fun Dimmed(member: WidgetMember, content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Box {
        content()
        if (member.presence is WidgetPresence.Offline) {
            Spacer(GlanceModifier.fillMaxSize().background(palette.of(1 - OFFLINE_ALPHA) { it.surfaceContainerLow }))
        }
    }
}
