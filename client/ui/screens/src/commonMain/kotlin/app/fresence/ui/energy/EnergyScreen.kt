package app.fresence.ui.energy

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.card.tile.amount
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.Traffic
import app.fresence.ui.platform.perDay
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.energy_autostart_body
import app.fresence.ui.resources.energy_autostart_title
import app.fresence.ui.resources.energy_battery
import app.fresence.ui.resources.energy_battery_hint
import app.fresence.ui.resources.energy_kb
import app.fresence.ui.resources.energy_late_body
import app.fresence.ui.resources.energy_late_fix
import app.fresence.ui.resources.energy_late_title
import app.fresence.ui.resources.energy_mb
import app.fresence.ui.resources.energy_ok_body
import app.fresence.ui.resources.energy_ok_title
import app.fresence.ui.resources.energy_title
import app.fresence.ui.resources.energy_traffic
import app.fresence.ui.resources.energy_traffic_split
import app.fresence.ui.resources.energy_usage
import app.fresence.uikit.Button
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Symbol
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.stringResource

private val SectionGap = 24.dp
private const val KIB = 1L shl 10
private const val MIB = 1L shl 20

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun EnergyScreen(platform: Platform, onBack: () -> Unit) {
    var usage by remember { mutableStateOf(platform.energy?.usage()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { usage = platform.energy?.usage() }
    Scaffold(
        topBar = {
            FresenceTopBar(onBack) { Text(stringResource(Res.string.energy_title)) }
        },
    ) { padding ->
        SettingsColumn(Modifier.padding(padding), gap = SectionGap) {
            usage?.let {
                Verdict(it.batteryUnrestricted, { platform.energy?.requestUnrestrictedBattery() })
                if (it.vendorAutostart) VendorAutostart { platform.energy?.openVendorAutostart() }
                Usage(it.traffic) { platform.energy?.openBatteryUsage() }
            }
        }
    }
}

@Composable
private fun Verdict(onTime: Boolean, onFix: () -> Unit) {
    AnimatedContent(
        onTime,
        transitionSpec = { swapInPlace() },
        label = "energy_verdict",
    ) { VerdictCard(it, onFix) }
}

@Composable
private fun VerdictCard(onTime: Boolean, onFix: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = if (onTime) c.primaryContainer else c.errorContainer,
        contentColor = if (onTime) c.onPrimaryContainer else c.onErrorContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Symbol(if (onTime) "check_circle" else "schedule", size = 32.dp)
            Text(stringResource(if (onTime) Res.string.energy_ok_title else Res.string.energy_late_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(if (onTime) Res.string.energy_ok_body else Res.string.energy_late_body),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalContentColor.current.copy(alpha = MUTED_ALPHA),
            )
            if (!onTime) {
                Button(
                    onFix,
                    modifier = Modifier.padding(top = 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = c.onError),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.energy_late_fix)) }
            }
        }
    }
}

@Composable
private fun VendorAutostart(onOpen: () -> Unit) {
    val c = MaterialTheme.colorScheme
    SettingsGroup {
        SettingsItem(
            GroupPosition.SINGLE,
            "rocket_launch",
            IconTone.TERTIARY,
            stringResource(Res.string.energy_autostart_title),
            stringResource(Res.string.energy_autostart_body),
            onClick = onOpen,
            trailing = { Symbol("open_in_new", size = 20.dp, tint = c.onSurfaceVariant) },
        )
    }
}

@Composable
private fun Usage(traffic: Traffic?, onBattery: () -> Unit) {
    val c = MaterialTheme.colorScheme
    SettingsGroup(stringResource(Res.string.energy_usage)) {
        SettingsItem(
            if (traffic == null) GroupPosition.SINGLE else GroupPosition.FIRST,
            "battery_full",
            IconTone.NEUTRAL,
            stringResource(Res.string.energy_battery),
            stringResource(Res.string.energy_battery_hint),
            onClick = onBattery,
            trailing = { Symbol("open_in_new", size = 20.dp, tint = c.onSurfaceVariant) },
        )
        if (traffic != null) Internet(traffic)
    }
}

@Composable
private fun Internet(traffic: Traffic) {
    val received = perDay(traffic.receivedBytes, traffic.sinceBoot)
    val sent = perDay(traffic.sentBytes, traffic.sinceBoot)
    val total = received + sent
    val scale = if (total < MIB) KIB else MIB
    val unit = if (scale == KIB) Res.string.energy_kb else Res.string.energy_mb
    SettingsItem(
        GroupPosition.LAST,
        "swap_vert",
        IconTone.NEUTRAL,
        stringResource(Res.string.energy_traffic),
        stringResource(Res.string.energy_traffic_split, stringResource(unit, amount(total, scale)), amount(received, scale), amount(sent, scale)),
    )
}
