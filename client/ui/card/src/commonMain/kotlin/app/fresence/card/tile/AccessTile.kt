@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.access_allow
import app.fresence.card.resources.access_missing
import app.fresence.card.resources.access_needed_activity
import app.fresence.card.resources.access_needed_health
import app.fresence.card.resources.access_needed_notifications
import app.fresence.card.resources.access_needed_usage
import app.fresence.card.resources.access_restricted_app_info
import app.fresence.card.resources.access_restricted_body
import app.fresence.card.resources.access_restricted_title
import app.fresence.card.resources.apps_tile_choose
import app.fresence.card.resources.apps_tile_choose_action
import app.fresence.card.resources.apps_tile_choose_line
import app.fresence.card.resources.health_tile_empty
import app.fresence.card.resources.health_tile_more
import app.fresence.card.resources.type_media_short
import app.fresence.card.sky.symbol
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.pressLayer
import app.fresence.uikit.rememberFocusOnShow
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

enum class Access { NOTIFICATIONS, USAGE, ACTIVITY, HEALTH }

class AccessState(
    val missing: Set<Access>,
    val revoked: Set<Access>,
    val restrictedHint: Boolean = false,
    val healthConnect: Boolean = false,
    val openAppInfo: () -> Unit = {},
    val dismissHint: () -> Unit = {},
    val openHealthConnect: () -> Unit = {},
    val explainHealth: (() -> Unit)? = null,
    val chooseApps: (() -> Unit)? = null,
    val request: (Access) -> Unit,
) {
    fun explaining(open: () -> Unit) =
        AccessState(missing, revoked, restrictedHint, healthConnect, openAppInfo, dismissHint, openHealthConnect, open, chooseApps, request)

    fun choosingApps(open: () -> Unit) =
        AccessState(missing, revoked, restrictedHint, healthConnect, openAppInfo, dismissHint, openHealthConnect, explainHealth, open, request)

    companion object {
        val None = AccessState(emptySet(), emptySet()) {}
    }
}

val LocalAccess = staticCompositionLocalOf { AccessState.None }

const val STEPS_SOURCE = "steps"
val HealthSources = setOf(STEPS_SOURCE, SLEEP_SOURCE)

private val LockBadgeSize = 16.dp
private val HelpBadgeSize = 20.dp
private const val BADGE_ICON_RATIO = 0.7f
private val AccessIconBox = 32.dp
private val AccessIconSize = 26.dp

private val Access.needed
    get() = when (this) {
        Access.NOTIFICATIONS -> Res.string.access_needed_notifications
        Access.USAGE -> Res.string.access_needed_usage
        Access.ACTIVITY -> Res.string.access_needed_activity
        Access.HEALTH -> Res.string.access_needed_health
    }

@Composable
private fun Widget.accessTitle(narrow: Boolean): String = label.takeIf { it.isNotEmpty() }
    ?: source?.takeIf { kind == WidgetKind.MEASURE }?.let { sourceName(it) }
    ?: stringResource(if (narrow && kind == WidgetKind.MEDIA) Res.string.type_media_short else kind.label)

private val Widget.accessIcon: String
    get() = icon.takeIf { it.isNotEmpty() }
        ?: source?.takeIf { kind == WidgetKind.MEASURE }?.let { sourceSymbol(it, ValueShape.TEXT) }
        ?: kind.symbol

@Composable
fun AccessTile(widget: Widget, access: Access, revoked: Boolean, onRequest: (Access) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    @Suppress("ktlint:standard:max-line-length")
    val badge = if (revoked) {
        Badge(
            "priority_high",
            colors.error,
            colors.onError,
            LockBadgeSize,
        )
    } else {
        Badge("lock", colors.primary, colors.onPrimary, LockBadgeSize)
    }
    NoticeTile(
        widget,
        badge,
        Res.string.access_missing,
        access.needed,
        Res.string.access_allow,
        onClick = { onRequest(access) },
        modifier,
    )
}

@Composable
fun HealthHelpTile(widget: Widget, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val badgeSize = if (widget.cols == 1 && widget.rows == 1) HelpBadgeSize else LockBadgeSize
    NoticeTile(
        widget,
        Badge("question_mark", colors.tertiary, colors.onTertiary, badgeSize),
        Res.string.health_tile_empty,
        Res.string.health_tile_empty,
        Res.string.health_tile_more,
        onClick,
        modifier,
    )
}

@Composable
fun ChooseAppsTile(widget: Widget, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    NoticeTile(
        widget,
        Badge("add", colors.primary, colors.onPrimary, LockBadgeSize),
        Res.string.apps_tile_choose,
        Res.string.apps_tile_choose_line,
        Res.string.apps_tile_choose_action,
        onClick,
        modifier,
    )
}

private class Badge(val icon: String, val fill: Color, val tint: Color, val size: Dp)

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun NoticeTile(
    widget: Widget,
    badge: Badge,
    short: StringResource,
    line: StringResource,
    action: StringResource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (fill, content) = tileColors(widget.color)
    val shape = widget.shownShape
    val title = widget.accessTitle(narrow = widget.cols == 2)
    val state = stringResource(short)
    val press = remember { MutableInteractionSource() }
    val tap = Modifier.pressLayer(press, shape.outline(), tint = content).clickable(press, indication = null, onClick = onClick)
    BoxWithConstraints(modifier.clip(shape.outline()).background(fill).then(tap).semantics { contentDescription = "$title, $state" }) {
        CompositionLocalProvider(LocalContentColor provides content, LocalTileShape provides shape) {
            val inset = inset()
            when {
                widget.cols == 1 -> Box(Modifier.fillMaxSize().padding(inset), Alignment.Center) { BadgedIcon(widget.accessIcon, badge) }
                widget.rows == 1 -> Row(Modifier.fillMaxSize().padding(inset), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    BadgedIcon(widget.accessIcon, badge)
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        FitText(state, style = MaterialTheme.typography.bodySmall, color = muted())
                    }
                    if (widget.cols > 2) ActionPill(action)
                }
                else -> Column(Modifier.fillMaxSize().padding(inset), Arrangement.SpaceBetween) {
                    BadgedIcon(widget.accessIcon, badge)
                    Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(widget.accessTitle(narrow = false), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        FitText(
                            listOf(stringResource(line)),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted(),
                            maxLines = 2,
                            dropWhenNoneFits = true,
                        )
                    }
                    if (shape != TileShape.TILE_SHAPE_CIRCLE) ActionPill(action)
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun RestrictedAccessHint(state: AccessState) {
    if (!state.restrictedHint) return
    FresenceDialog(
        onDismissRequest = state.dismissHint,
        title = { Text(stringResource(Res.string.access_restricted_title)) },
        text = { Text(stringResource(Res.string.access_restricted_body)) },
        dismissButton = { CancelButton(state.dismissHint) },
        confirmButton = {
            TextButton(onClick = {
                state.dismissHint()
                state.openAppInfo()
            }, modifier = Modifier.focusRequester(rememberFocusOnShow()), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.access_restricted_app_info))
            }
        },
    )
}

@Composable
private fun BadgedIcon(icon: String, badge: Badge) {
    Box(Modifier.size(AccessIconBox)) {
        Symbol(icon, Modifier.align(Alignment.Center), size = AccessIconSize, tint = muted())
        Box(Modifier.size(badge.size).align(Alignment.BottomEnd).clip(CircleShape).background(badge.fill), Alignment.Center) {
            Symbol(badge.icon, size = badge.size * BADGE_ICON_RATIO, tint = badge.tint)
        }
    }
}

@Composable
private fun ActionPill(text: StringResource) {
    Box(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 12.dp, vertical = 6.dp)) {
        FitText(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
    }
}
