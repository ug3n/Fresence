package app.fresence.ui.security

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.resources.type_game
import app.fresence.card.resources.type_media
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsItem
import app.fresence.ui.SettingsRowGap
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_account_name
import app.fresence.ui.resources.editor_device_name
import app.fresence.ui.resources.security_card_friend_hint
import app.fresence.ui.resources.security_card_server_hint
import app.fresence.ui.resources.security_card_title
import app.fresence.ui.resources.security_field_device_id
import app.fresence.ui.resources.security_field_presence
import app.fresence.ui.resources.security_limit_friends
import app.fresence.ui.resources.security_limit_friends_hint
import app.fresence.ui.resources.security_limit_photos
import app.fresence.ui.resources.security_limit_photos_hint
import app.fresence.ui.resources.security_limit_recovery
import app.fresence.ui.resources.security_limit_recovery_hint
import app.fresence.ui.resources.security_limit_stolen
import app.fresence.ui.resources.security_limit_stolen_hint
import app.fresence.ui.resources.security_limit_verify
import app.fresence.ui.resources.security_limit_verify_hint
import app.fresence.ui.resources.security_limits_title
import app.fresence.ui.resources.security_status_body
import app.fresence.ui.resources.security_status_title
import app.fresence.ui.resources.security_title
import app.fresence.ui.resources.security_view_friend
import app.fresence.ui.resources.security_view_server
import app.fresence.ui.resources.status_online
import app.fresence.ui.resources.status_seen
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.SectionTitle
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import app.fresence.card.resources.Res as CardRes

private val HeroSceneHeight = 176.dp
private const val SEAL_MS = 700
private const val KEY_HEAD = 6
private const val KEY_TAIL = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityScreen(state: SecurityState, onBack: () -> Unit, onEditCard: () -> Unit, onDevices: () -> Unit, modifier: Modifier = Modifier) {
    val ownDevice by state.card.collectAsStateWithLifecycle()
    SecurityContent(ownDevice, onBack, onEditCard, onDevices, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityContent(ownDevice: SecurityCard?, onBack: () -> Unit, onEditCard: () -> Unit, onDevices: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier,
        topBar = {
            FresenceTopBar(onBack) { Text(stringResource(Res.string.security_title)) }
        },
    ) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            Status()
            ownDevice?.let { CardView(it) }
            Limits(onEditCard, onDevices)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(SettingsRowGap)) {
        SectionTitle(title, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp))
        content()
    }
}

@Composable
private fun Status() {
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(HeroSceneHeight).padding(12.dp)) { TransitScene() }
            Text(
                stringResource(Res.string.security_status_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                stringResource(Res.string.security_status_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
    }
}

private class CardField(val label: String, val value: String, val sealed: Boolean)

@Composable
private fun fieldsOf(device: SecurityCard): List<CardField> {
    val presence = when {
        device.online -> stringResource(Res.string.status_online)
        else -> device.seenAt?.let { stringResource(Res.string.status_seen, agoText(it)) } ?: "-"
    }
    return buildList {
        add(CardField(stringResource(Res.string.security_field_device_id), shortKey(device.deviceId), sealed = false))
        device.accountName?.let { add(CardField(stringResource(Res.string.editor_account_name), it, sealed = true)) }
        device.deviceName?.let { add(CardField(stringResource(Res.string.editor_device_name), it, sealed = true)) }
        device.game?.let { add(CardField(stringResource(CardRes.string.type_game), it, sealed = true)) }
        device.media?.let { add(CardField(stringResource(CardRes.string.type_media), it, sealed = true)) }
        device.values.forEach { (key, value) -> add(CardField(key, value, sealed = true)) }
        add(CardField(stringResource(Res.string.security_field_presence), presence, sealed = false))
    }
}

private fun shortKey(key: String): String = "${key.take(KEY_HEAD)}…${key.takeLast(KEY_TAIL)}"

private enum class Viewer(val label: StringResource, val hint: StringResource) {
    FRIEND(Res.string.security_view_friend, Res.string.security_card_friend_hint),
    SERVER(Res.string.security_view_server, Res.string.security_card_server_hint),
}

@Composable
private fun CardView(device: SecurityCard) {
    var viewer by rememberSaveable { mutableStateOf(Viewer.FRIEND) }
    val sealing by animateFloatAsState(if (viewer == Viewer.SERVER) 1f else 0f, tween(SEAL_MS))
    val c = MaterialTheme.colorScheme
    val container = lerp(c.surfaceContainer, TerminalBackground, sealing)
    val ink = lerp(c.onSurface, TerminalInk, sealing)
    val dim = lerp(c.onSurfaceVariant, TerminalInk.copy(alpha = TERMINAL_DIM), sealing)
    val accent = lerp(c.primary, terminalAccent(), sealing)
    val fields = fieldsOf(device)
    Section(stringResource(Res.string.security_card_title)) {
        SegmentedChoice(Viewer.entries, viewer, { stringResource(it.label) }, Modifier.fillMaxWidth().padding(bottom = 8.dp)) { viewer = it }
        Surface(shape = MaterialTheme.shapes.extraLarge, color = container, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                fields.forEachIndexed { i, field ->
                    key(field.label) { FieldRow(field, i, sealing, ink, dim, accent) }
                }
                AnimatedContent(
                    viewer,
                    Modifier.padding(top = 4.dp),
                    transitionSpec = { (fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)).using(null) },
                    label = "security_viewer_hint",
                ) {
                    Text(stringResource(it.hint), style = MaterialTheme.typography.bodySmall, color = dim)
                }
            }
        }
    }
}

@Composable
private fun FieldRow(field: CardField, index: Int, sealing: Float, ink: Color, dim: Color, accent: Color) {
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            field.label,
            style = MaterialTheme.typography.bodyMedium,
            color = dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.4f),
        )
        Text(
            if (field.sealed) scramble(field.value, (field.value.length * sealing).roundToInt(), index) else field.value,
            style = mono,
            color = if (field.sealed) ink else lerp(ink, accent, sealing),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.6f),
        )
        Box(Modifier.graphicsLayer { alpha = sealing }) {
            Symbol(if (field.sealed) "lock" else "visibility", size = 16.dp, tint = if (field.sealed) dim else accent)
        }
    }
}

private enum class LimitAction { CARD, DEVICES }

private class Limit(val icon: String, val title: StringResource, val hint: StringResource, val action: LimitAction? = null)

private val LimitItems = listOf(
    Limit("group", Res.string.security_limit_friends, Res.string.security_limit_friends_hint, LimitAction.CARD),
    Limit("phonelink_lock", Res.string.security_limit_stolen, Res.string.security_limit_stolen_hint, LimitAction.DEVICES),
    Limit("restore", Res.string.security_limit_recovery, Res.string.security_limit_recovery_hint),
    Limit("hide_image", Res.string.security_limit_photos, Res.string.security_limit_photos_hint),
    Limit("how_to_reg", Res.string.security_limit_verify, Res.string.security_limit_verify_hint),
)

@Composable
private fun Limits(onEditCard: () -> Unit, onDevices: () -> Unit) {
    Section(stringResource(Res.string.security_limits_title)) {
        LimitItems.forEachIndexed { i, limit ->
            val onAction = when (limit.action) {
                LimitAction.CARD -> onEditCard
                LimitAction.DEVICES -> onDevices
                null -> null
            }
            SettingsItem(
                groupPosition(i, LimitItems.size),
                limit.icon,
                IconTone.NEUTRAL,
                stringResource(limit.title),
                stringResource(limit.hint),
                onClick = onAction,
                navigates = onAction != null,
            )
        }
    }
}
