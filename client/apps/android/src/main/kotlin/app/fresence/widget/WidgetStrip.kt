package app.fresence.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import app.fresence.R

private val StripAvatar = 44.dp
private val ConnectionMarkSize = 16.dp
private val StripSlot = 46.dp
private val MinStripSlot = 38.dp
private val StripAvatarGap = 2.dp
private val MinStripAvatar = 28.dp
private val StripLabelLine = 16.dp
private val StripLabelGap = 2.dp
private val ListAvatar = 36.dp
private val ListRowPitch = 44.dp
private val FooterHeight = 16.dp
private val ListMinHeight = 116.dp
private const val MaxChildren = 9
private const val MIN_STRIP_SLOTS = 3

class StripPlan(val shown: Int, val hidden: Int) {
    val slots: Int get() = shown + if (hidden > 0) 1 else 0
}

class ListPlan(val rows: Int, val footer: Boolean)

fun isListHeight(height: Dp): Boolean = height >= ListMinHeight

fun stripAvatar(height: Dp, slot: Dp): Dp = minOf(height - StripLabelLine - StripLabelGap, slot - StripAvatarGap).coerceIn(MinStripAvatar, StripAvatar)

fun stripPlan(width: Dp, total: Int): StripPlan {
    val shrunk = minOf(MIN_STRIP_SLOTS, (width / MinStripSlot).toInt())
    val capacity = maxOf((width / StripSlot).toInt(), shrunk).coerceIn(1, MaxChildren)
    if (total <= capacity) return StripPlan(total, 0)
    return StripPlan(capacity - 1, total - (capacity - 1))
}

fun listPlan(height: Dp, listed: Int, offline: Int): ListPlan {
    val rows = minOf(listed, (height / ListRowPitch).toInt(), MaxChildren - 1)
    val footerFits = height - ListRowPitch * rows >= FooterHeight
    return ListPlan(rows, footer = offline > 0 && rows == listed && footerFits)
}

private val WidgetMember.isOnline: Boolean get() = presence !is WidgetPresence.Offline

@Composable
internal fun WhoIsOnline(members: List<WidgetMember>, width: Dp, height: Dp, connectionLost: Boolean = false) {
    val (online, offline) = members.partition { it.isOnline }
    Box(GlanceModifier.fillMaxSize()) {
        if (isListHeight(height)) MemberList(online, offline, height) else MemberStrip(online + offline, width, height - SurfacePadding * 2)
        if (connectionLost) ConnectionLostMark(GlanceModifier.fillMaxSize())
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun ConnectionLostMark(modifier: GlanceModifier) {
    Box(modifier, contentAlignment = Alignment.TopEnd) {
        SymbolImage(
            "wifi_off",
            ConnectionMarkSize,
            LocalPalette.current.card.muted,
            description = LocalContext.current.getString(R.string.widget_connection_lost),
        )
    }
}

@Composable
private fun MemberStrip(members: List<WidgetMember>, width: Dp, height: Dp) {
    val plan = stripPlan(width, members.size)
    val avatar = stripAvatar(height, width / plan.slots.coerceAtLeast(1))
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        members.take(plan.shown).forEach { member ->
            StripSlot {
                Avatar(member, avatar, activity = true)
                Spacer(GlanceModifier.height(StripLabelGap))
                StripLabel(memberName(member), member.isOnline)
            }
        }
        if (plan.hidden > 0) {
            StripSlot {
                MoreCircle(plan.hidden, avatar)
                Spacer(GlanceModifier.height(StripLabelGap))
                StripLabel(LocalContext.current.getString(R.string.widget_more), online = false)
            }
        }
    }
}

@Composable
private fun androidx.glance.layout.RowScope.StripSlot(content: @Composable () -> Unit) {
    Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

@Composable
private fun StripLabel(text: String, online: Boolean) {
    val tone = LocalPalette.current.card
    Text(
        text,
        style = TextStyle(color = if (online) tone.content else tone.muted, fontSize = 12.sp, textAlign = TextAlign.Center),
        maxLines = 1,
    )
}

@Composable
private fun MoreCircle(count: Int, size: Dp) {
    val palette = LocalPalette.current
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(palette.of { it.surfaceContainer }),
        contentAlignment = Alignment.Center,
    ) {
        Text("+$count", style = TextStyle(color = palette.of { it.onSurfaceVariant }, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

@Composable
private fun MemberList(online: List<WidgetMember>, offline: List<WidgetMember>, height: Dp) {
    val listed = online.ifEmpty { offline }
    val plan = listPlan(height - SurfacePadding * 2, listed.size, if (online.isEmpty()) 0 else offline.size)
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        listed.take(plan.rows).forEach { ListRow(it) }
        if (plan.footer) OfflineFooter(offline)
    }
}

@Composable
private fun ListRow(member: WidgetMember) {
    val tone = LocalPalette.current.card
    val nameColor = if (member.isOnline) tone.content else tone.muted
    Row(GlanceModifier.fillMaxWidth().padding(vertical = (ListRowPitch - ListAvatar) / 2), verticalAlignment = Alignment.CenterVertically) {
        Avatar(member, ListAvatar, activity = true)
        Spacer(GlanceModifier.width(14.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(memberName(member), style = TextStyle(color = nameColor, fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(statusLine(member), style = TextStyle(color = tone.muted, fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun OfflineFooter(offline: List<WidgetMember>) {
    val context = LocalContext.current
    val text = offline.singleOrNull()
        ?.let { context.getString(R.string.widget_offline_one, memberName(it), statusLine(it).replaceFirstChar(Char::lowercase)) }
        ?: context.getString(R.string.widget_offline_many, offline.size)
    Text(text, GlanceModifier.fillMaxWidth(), style = TextStyle(color = LocalPalette.current.card.muted, fontSize = 12.sp), maxLines = 1)
}
