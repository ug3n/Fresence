package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_more
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.factory_open
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource

internal val HandleSize = 32.dp
internal val HandleOverhang = HandleSize * 0.25f
internal val CaptionGap = 6.dp
private val MenuRoom = 16.dp
private val MenuTouch = 40.dp

internal class OfferActions(val onRemove: () -> Unit, val onOpen: (() -> Unit)? = null)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun CornerButton(
    symbol: String,
    background: Color,
    tint: Color,
    label: String?,
    modifier: Modifier = Modifier,
    ring: Color = MaterialTheme.colorScheme.surface,
) {
    Box(
        modifier
            .zIndex(3f)
            .size(HandleSize)
            .background(ring, CircleShape)
            .padding(2.dp)
            .background(background, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Symbol(symbol, size = 18.dp, tint = tint, contentDescription = label) }
}

@Composable
internal fun OfferCaption(title: String, width: Dp, actions: OfferActions? = null) =
    Row(Modifier.width(width).padding(start = 4.dp, top = CaptionGap), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions?.let { OfferMenu(it) }
    }

@Composable
private fun OfferMenu(actions: OfferActions) = Box(Modifier.size(MenuRoom)) {
    var open by remember { mutableStateOf(false) }
    fun picking(act: () -> Unit) = {
        open = false
        act()
    }
    Box(Modifier.requiredSize(MenuTouch).clip(CircleShape).clickable(role = Role.Button) { open = true }, Alignment.Center) {
        Symbol("more_vert", size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = stringResource(Res.string.action_more))
    }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large, containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
        actions.onOpen?.let {
            DropdownMenuItem({ Text(stringResource(Res.string.factory_open)) }, picking(it), leadingIcon = { Symbol("edit") })
        }
        val danger = MaterialTheme.colorScheme.error
        DropdownMenuItem(
            { Text(stringResource(Res.string.action_remove)) },
            picking(actions.onRemove),
            leadingIcon = { Symbol("delete", tint = danger) },
            colors = MenuDefaults.itemColors(textColor = danger),
        )
    }
}
