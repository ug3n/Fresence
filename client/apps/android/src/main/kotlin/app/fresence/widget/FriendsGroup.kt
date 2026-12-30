package app.fresence.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.fresence.R
import app.fresence.card.tile.OFFLINE_ALPHA
import app.fresence.card.tile.kindIcon
import app.fresence.ui.avatar.initial
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.status_dnd
import app.fresence.ui.resources.status_incognito
import app.fresence.ui.resources.status_offline
import app.fresence.ui.resources.status_online
import app.fresence.uikit.now
import app.fresence.uikit.time.localTimeText
import fresence.content.v1.TileShape
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

internal val FeaturedKey = stringPreferencesKey("featured")
internal val LookKey = stringPreferencesKey("look")
private val FeaturedParameter = ActionParameters.Key<String>("friend")

private const val SLOT_ALPHA = 0.1f
private const val PLATE_ALPHA = 0.22f
private const val LARGEST_TWO_LINE_FONT_SCALE = 1.3f
private val HeadGap = 14.dp
private val SlotFace = 38.dp
private val SlotBadge = 19.dp
private val SlotPadding = 6.dp
private val SlotTextGap = 9.dp
private val HeadBadge = 30.dp
private val HeadDot = 18.dp
private val BadgeRim = 2.dp
private val CoverInset = 5.dp
private val BlockOuterRadius = 16.dp
private val BlockInnerRadius = 6.dp
private val RingSize = 60.dp
private val RingStroke = 4.dp
private val ChargeWidth = 88.dp
private val ChargeHeight = 40.dp

private class GroupTone(palette: Palette, look: FriendsLook) {
    private val color = look == FriendsLook.COLOR
    val ink: ColorProvider = palette.of { if (color) it.onPrimaryContainer else it.onSurface }
    val soft: ColorProvider = palette.of { if (color) it.onPrimaryContainer else it.onSurfaceVariant }
    val surface: ColorProvider = palette.groupSurface(look)
    val slot: ColorProvider = palette.of {
        if (color) it.onPrimaryContainer.copy(alpha = SLOT_ALPHA).compositeOver(it.primaryContainer) else it.surfaceContainerHighest
    }
    val plate: ColorProvider = palette.of {
        if (color) it.onPrimaryContainer.copy(alpha = PLATE_ALPHA).compositeOver(it.primaryContainer) else it.primaryContainer
    }
}

internal fun Palette.groupSurface(look: FriendsLook): ColorProvider = of { if (look == FriendsLook.COLOR) it.primaryContainer else it.surfaceContainer }

@Composable
internal fun FriendsGroup(others: List<WidgetMember>, featuredKey: String?, look: FriendsLook, connectionLost: Boolean) {
    val large = featured(others, featuredKey) ?: return
    val rest = others - large
    val plan = groupPlan(look, LocalSize.current, rest.size, large.live)
    val tone = GroupTone(LocalPalette.current, look)
    Column(GlanceModifier.fillMaxSize()) {
        when (look) {
            FriendsLook.COLOR -> ColorHead(large, plan, tone, connectionLost)
            FriendsLook.PLAIN -> PlainHead(large, plan, tone, connectionLost)
        }
        if (plan.rows > 0) Spacer(GlanceModifier.height(plan.gap))
        repeat(plan.rows) { row ->
            if (row > 0) Spacer(GlanceModifier.height(look.slotGap))
            SlotRow(rest, plan, row, tone, look)
        }
    }
}

@Composable
private fun ColorHead(member: WidgetMember, plan: GroupPlan, tone: GroupTone, connectionLost: Boolean) {
    val ring = minOf(RingSize, if (plan.strip) plan.face - GroupStripHeight else plan.face)
    Row(GlanceModifier.fillMaxWidth().height(plan.head), verticalAlignment = Alignment.CenterVertically) {
        Face(member, plan.face, TileShape.TILE_SHAPE_COOKIE, tone, tone.surface)
        Spacer(GlanceModifier.width(HeadGap))
        Column(GlanceModifier.defaultWeight().height(plan.face)) {
            Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                NameAndStatus(member, plan, plan.nameSize(FriendsLook.COLOR, fontScale()), nameWidth(member, plan, ring), tone, connectionLost)
                member.charge?.let { ChargeRing(it, ring, tone) }
            }
            if (plan.strip) LiveStrip(member, FriendsLook.COLOR, plan)
        }
    }
}

@Composable
private fun PlainHead(member: WidgetMember, plan: GroupPlan, tone: GroupTone, connectionLost: Boolean) {
    Column(GlanceModifier.fillMaxWidth().height(plan.head)) {
        Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            Face(member, plan.face, TileShape.TILE_SHAPE_CIRCLE, tone, tone.surface)
            Spacer(GlanceModifier.width(HeadGap))
            NameAndStatus(member, plan, plan.nameSize(FriendsLook.PLAIN, fontScale()), nameWidth(member, plan, ChargeWidth), tone, connectionLost)
            member.charge?.let { ChargePill(it, tone) }
        }
        if (plan.strip) {
            Spacer(GlanceModifier.height(GroupHeadGap))
            LiveStrip(member, FriendsLook.PLAIN, plan)
        }
    }
}

@Composable
private fun nameWidth(member: WidgetMember, plan: GroupPlan, charge: Dp): Dp =
    LocalSize.current.width - SurfacePadding * 2 - plan.face - HeadGap - if (member.charge == null) 0.dp else charge + BadgeRim * 2

@Composable
private fun RowScope.NameAndStatus(member: WidgetMember, plan: GroupPlan, nameSize: Dp, width: Dp, tone: GroupTone, connectionLost: Boolean) {
    val status = when {
        connectionLost -> LocalContext.current.getString(R.string.widget_connection_lost)
        plan.strip && member.presence == WidgetPresence.Online -> stringResource(if (member.dnd) Res.string.status_dnd else Res.string.status_online)
        else -> statusLine(member)
    }
    Column(GlanceModifier.defaultWeight()) {
        HeadName(memberName(member), nameSize, width, tone.ink)
        Text(status, style = TextStyle(color = tone.soft, fontSize = 14.sp), maxLines = 1)
    }
}

@Composable
private fun HeadName(name: String, size: Dp, width: Dp, ink: ColorProvider) {
    if (name.any { it.isSurrogate() }) {
        Text(name, style = TextStyle(color = ink, fontSize = (size.value * 0.8f).sp, fontWeight = FontWeight.Bold), maxLines = 1)
        return
    }
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val textPx = px(size)
    val widthPx = px(width)
    val bitmap = remember(name, textPx, widthPx) { Glyphs.name(context, name, textPx, widthPx) }
    MaskImage(bitmap, DpSize((bitmap.width / density).dp, (bitmap.height / density).dp), ink, name)
}

@Composable
private fun Face(member: WidgetMember, size: Dp, shape: TileShape, tone: GroupTone, around: ColorProvider) {
    val presence = member.presence
    val away = presence is WidgetPresence.Offline
    val pixels = px(size)
    val picture = remember(member.avatar, pixels, shape, away) {
        member.avatar?.let { widgetAvatar(it.bytes.toByteArray(), pixels, shape, if (away) OFFLINE_ALPHA else 1f) }
    }
    val glyph = when {
        presence is WidgetPresence.Hidden -> "visibility_off"
        member.sealed -> "lock"
        else -> null
    }
    Box(GlanceModifier.size(size), contentAlignment = Alignment.BottomEnd) {
        if (glyph == null && picture != null) {
            Image(ImageProvider(picture), null, GlanceModifier.size(size))
        } else {
            Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
                val plate = remember(shape, pixels) { Glyphs.plate(shape, pixels) }
                MaskImage(plate, DpSize(size, size), tone.plate)
                if (glyph != null) SymbolImage(glyph, size * 0.5f, tone.ink) else Initial(member, size, tone)
            }
        }
        FaceBadge(member, size, around)
    }
}

@Composable
private fun Initial(member: WidgetMember, size: Dp, tone: GroupTone) = Text(
    member.name?.initial() ?: "?",
    style = TextStyle(color = tone.ink, fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Medium),
)

@Composable
private fun FaceBadge(member: WidgetMember, face: Dp, around: ColorProvider) {
    val palette = LocalPalette.current
    val large = face > SlotFace
    val glyph = when (member.presence) {
        is WidgetPresence.Offline -> "schedule"
        WidgetPresence.Online -> if (member.dnd) "bedtime" else activityGlyph(member)
        is WidgetPresence.Hidden, WidgetPresence.Unknown -> return
    }
    val spot = if (large) HeadBadge else SlotBadge
    val badge = when {
        glyph != null -> spot
        large -> HeadDot
        else -> SlotBadge - BadgeRim * 2
    }
    val inner = badge - BadgeRim * 2
    Box(GlanceModifier.size(spot), contentAlignment = Alignment.Center) {
        Box(GlanceModifier.size(badge).cornerRadius(badge / 2).background(around), contentAlignment = Alignment.Center) {
            Box(GlanceModifier.size(inner).cornerRadius(inner / 2).background(palette.of { it.primary }), contentAlignment = Alignment.Center) {
                if (glyph != null) SymbolImage(glyph, inner * 0.7f, palette.of { it.onPrimary })
            }
        }
    }
}

@Composable
private fun blockPlate(look: FriendsLook, width: Dp, height: Dp, corners: BlockCorners, fill: ColorProvider): GlanceModifier {
    if (look == FriendsLook.COLOR) return GlanceModifier.cornerRadius(height / 2).background(fill)
    val block = Glyphs.block(px(width), px(height), corners, px(BlockOuterRadius).toFloat(), px(BlockInnerRadius).toFloat())
    return GlanceModifier.background(ImageProvider(block), ContentScale.FillBounds, ColorFilter.tint(fill))
}

@Composable
private fun LiveStrip(member: WidgetMember, look: FriendsLook, plan: GroupPlan) {
    val palette = LocalPalette.current
    val ink = palette.of { it.onPrimary }
    val live = liveLine(member) ?: return
    val plate = blockPlate(look, LocalSize.current.width - SurfacePadding * 2, GroupStripHeight, plan.stripCorners(), palette.of { it.primary })
    Row(
        plate.fillMaxWidth().height(GroupStripHeight).padding(start = CoverInset, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(member, live.glyph, if (look == FriendsLook.COLOR) (GroupStripHeight - CoverInset * 2) / 2 else BlockOuterRadius - CoverInset)
        Spacer(GlanceModifier.width(11.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(live.title, style = TextStyle(color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            if (live.detail != null && fitsTwoLines()) Text(live.detail, style = TextStyle(color = ink, fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun fontScale(): Float = LocalContext.current.resources.configuration.fontScale

@Composable
private fun fitsTwoLines(): Boolean = fontScale() <= LARGEST_TWO_LINE_FONT_SCALE

@Composable
private fun Cover(member: WidgetMember, glyph: String, radius: Dp) {
    val palette = LocalPalette.current
    val side = GroupStripHeight - CoverInset * 2
    val pixels = px(side)
    val post = member.post?.takeIf { member.activity == WidgetActivity.None }
    val clip = post?.takeIf { it.item.ref.kind == Kind.KIND_CLIP }
    val file = rememberMediaFile(post?.item?.ref, post?.file)
    val still = rememberClipStill(clip?.item?.ref?.id?.key(), clip?.thumbhash, file.takeIf { clip != null }, pixels, pixels, shape = null)
    val art = rememberBitmaps(listOfNotNull(if (post == null) member.art else file.takeIf { clip == null }), pixels, pixels)
    val blur = rememberClipBlur(post?.thumbhash, pixels, pixels)
    val picture = if (clip == null) art ?: blur else still
    Box(GlanceModifier.size(side).cornerRadius(radius).background(palette.of { it.primaryContainer }), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(ImageProvider(picture), null, GlanceModifier.size(side), contentScale = ContentScale.Crop)
        } else {
            SymbolImage(glyph, side * 0.6f, palette.of { it.onPrimaryContainer })
        }
    }
}

private class LiveLine(val title: String, val detail: String?, val glyph: String)

@Composable
private fun liveLine(member: WidgetMember): LiveLine? {
    val context = LocalContext.current
    val glyph = activityGlyph(member).orEmpty()
    return when (val activity = member.activity) {
        is WidgetActivity.Playing -> LiveLine(activity.game, member.gameStart?.let { context.getString(R.string.widget_since, localTimeText(it)) }, glyph)
        is WidgetActivity.Listening -> LiveLine(activity.title, activity.artist, glyph)
        is WidgetActivity.Watching -> LiveLine(activity.title, null, glyph)
        WidgetActivity.None -> member.post?.item?.let { item ->
            val clip = item.ref.kind == Kind.KIND_CLIP
            LiveLine(
                context.getString(if (clip) R.string.widget_post_clip else R.string.widget_post_photo),
                item.postedAt?.let { localTimeText(it) },
                if (clip) "videocam" else "photo_camera",
            )
        }
    }
}

private fun chargeIcon(charge: WidgetCharge): String = if (charge.charging) "bolt" else kindIcon(charge.kind)

@Composable
private fun ChargeRing(charge: WidgetCharge, size: Dp, tone: GroupTone) {
    val pixels = px(size)
    val stroke = px(RingStroke).toFloat()
    val ring = remember(pixels, charge.percent) { Glyphs.wave(pixels, stroke, charge.percent / 100f) }
    Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
        MaskImage(ring, DpSize(size, size), LocalPalette.current.of { it.primary })
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SymbolImage(chargeIcon(charge), 16.dp, tone.ink)
            Text("${charge.percent}%", style = TextStyle(color = tone.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable
private fun ChargePill(charge: WidgetCharge, tone: GroupTone) {
    val palette = LocalPalette.current
    Box(
        GlanceModifier.size(ChargeWidth, ChargeHeight).cornerRadius(ChargeHeight / 2).background(tone.slot),
        contentAlignment = Alignment.CenterStart,
    ) {
        Spacer(GlanceModifier.fillMaxHeight().width(ChargeWidth * (charge.percent / 100f)).background(palette.of { it.primaryContainer }))
        Row(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
            SymbolImage(chargeIcon(charge), 18.dp, tone.ink)
            Spacer(GlanceModifier.width(4.dp))
            Text("${charge.percent}%", style = TextStyle(color = tone.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable
private fun SlotRow(rest: List<WidgetMember>, plan: GroupPlan, row: Int, tone: GroupTone, look: FriendsLook) {
    Row(GlanceModifier.fillMaxWidth().height(GroupSlotHeight)) {
        repeat(plan.columns) { column ->
            if (column > 0) Spacer(GlanceModifier.width(look.slotGap))
            val at = row * plan.columns + column
            val plate = blockPlate(look, plan.slotWidth, GroupSlotHeight, plan.slotCorners(row, column), tone.slot).defaultWeight().fillMaxHeight()
            when {
                at < plan.shown -> Slot(rest[at], tone, plate)
                at == plan.shown && plan.hidden > 0 -> MoreSlot(plan.hidden, tone, plate)
                else -> Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun Slot(member: WidgetMember, tone: GroupTone, modifier: GlanceModifier = GlanceModifier) {
    val feature = actionRunCallback<FeatureFriendAction>(actionParametersOf(FeaturedParameter to member.account.key()))
    Row(modifier.padding(horizontal = SlotPadding).clickable(feature), verticalAlignment = Alignment.CenterVertically) {
        Face(member, SlotFace, TileShape.TILE_SHAPE_CIRCLE, tone, tone.slot)
        Spacer(GlanceModifier.width(SlotTextGap))
        Column(GlanceModifier.defaultWeight()) {
            Text(memberName(member), style = TextStyle(color = tone.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            if (fitsTwoLines()) Text(slotStatus(member), style = TextStyle(color = tone.soft, fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun MoreSlot(count: Int, tone: GroupTone, modifier: GlanceModifier = GlanceModifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val text = "+$count ${LocalContext.current.getString(R.string.widget_more)}"
        Text(text, style = TextStyle(color = tone.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

@Composable
private fun slotStatus(member: WidgetMember): String = when (val presence = member.presence) {
    WidgetPresence.Online -> stringResource(Res.string.status_online)
    is WidgetPresence.Hidden -> stringResource(Res.string.status_incognito)
    is WidgetPresence.Offline -> presence.seenAt?.let { shortAway(now() - it) } ?: stringResource(Res.string.status_offline)
    WidgetPresence.Unknown -> ""
}

@Composable
private fun shortAway(away: Duration): String {
    val context = LocalContext.current
    return when {
        away >= 1.days -> context.getString(R.string.widget_away_days, away.inWholeDays.toInt())
        away >= 1.hours -> context.getString(R.string.widget_expiry_hours, away.inWholeHours.toInt())
        else -> context.getString(R.string.widget_away_minutes, away.inWholeMinutes.toInt().coerceAtLeast(1))
    }
}

class FeatureFriendAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val friend = parameters[FeaturedParameter] ?: return
        updateAppWidgetState(context, glanceId) { it[FeaturedKey] = friend }
        FriendsWidget().update(context, glanceId)
    }
}
