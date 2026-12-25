package app.fresence.platform.settings

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.fresence.BuildConfig
import app.fresence.card.tile.Access
import app.fresence.card.tile.AccessState
import app.fresence.platform.collect.MediaNotificationListenerService
import app.fresence.platform.collect.SleepPermission
import app.fresence.platform.collect.StepsPermission
import app.fresence.platform.collect.healthClient
import app.fresence.platform.collect.isHealthFailure
import kotlin.coroutines.cancellation.CancellationException

private const val HEALTH_PROVIDER = "com.google.android.apps.healthdata"
internal const val ACCESS_PREFS = "access"
private const val GRANTED_KEY = "granted"

private class HealthState(val available: Boolean, val granted: Boolean, val request: Set<String>)

private fun Permissions.grants(access: Access, health: HealthState?): Boolean = when (access) {
    Access.NOTIFICATIONS -> notificationAccess
    Access.USAGE -> usageAccess
    Access.ACTIVITY -> activityRecognition
    Access.HEALTH -> health?.granted != false
}

private suspend fun healthState(context: Context): HealthState {
    if (!BuildConfig.HEALTH_ACCESS) return HealthState(available = false, granted = false, request = emptySet())
    val client = healthClient(context) ?: return HealthState(available = false, granted = false, request = emptySet())
    val background = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
        HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    val request = setOf(StepsPermission, SleepPermission) + if (background) setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND) else emptySet()
    val granted = try {
        SleepPermission in client.permissionController.getGrantedPermissions()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!e.isHealthFailure()) throw e
        false
    }
    return HealthState(available = true, granted = granted, request = request)
}

private fun openHealthConnectInstall(context: Context) {
    context.startFirst(
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$HEALTH_PROVIDER")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$HEALTH_PROVIDER")),
    )
}

@Composable
fun rememberAccess(): AccessState {
    val context = LocalContext.current
    val prefs = remember { context.applicationContext.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE) }
    var notificationsTried by rememberSaveable { mutableStateOf(false) }
    var restrictedHint by remember { mutableStateOf(false) }
    var health by remember { mutableStateOf<HealthState?>(null) }
    var healthChecks by remember { mutableIntStateOf(0) }
    LaunchedEffect(healthChecks) { health = healthState(context) }
    val askHealth = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { healthChecks++ }
    val permissionsState = rememberPermissions { permissions ->
        if (notificationsTried && !permissions.notificationAccess && permissions.installedFromFile) restrictedHint = true
        notificationsTried = false
        healthChecks++
    }
    val permissions = permissionsState.value
    val askRuntime = rememberRuntimeRequest(permissionsState::refresh)
    val missing = Access.entries.filterNot { permissions.grants(it, health) }.toSet()
    val healthAvailable = health?.available == true
    return remember(missing, restrictedHint, healthAvailable) {
        val everGranted = prefs.rememberGranted(Access.entries.toSet() - missing)
        AccessState(
            missing,
            missing.filter { it in everGranted }.toSet(),
            restrictedHint,
            healthConnect = healthAvailable,
            openAppInfo = { openAppDetails(context) },
            dismissHint = { restrictedHint = false },
            openHealthConnect = { context.startFirst(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) },
        ) { access ->
            when (access) {
                Access.NOTIFICATIONS -> {
                    notificationsTried = true
                    openNotificationAccess(context)
                }
                Access.USAGE -> openUsageAccess(context)
                Access.ACTIVITY -> if (BuildConfig.HEALTH_ACCESS) askRuntime(Manifest.permission.ACTIVITY_RECOGNITION)
                Access.HEALTH -> if (BuildConfig.HEALTH_ACCESS) {
                    health?.let { if (it.available) askHealth.launch(it.request) else openHealthConnectInstall(context) }
                }
            }
        }
    }
}

@Stable
class PermissionsState internal constructor(private val context: Context) : State<Permissions> {
    override var value by mutableStateOf(Permissions.check(context))
        private set

    fun refresh() {
        value = Permissions.check(context)
    }
}

@Composable
fun rememberPermissions(onResume: (Permissions) -> Unit = {}): PermissionsState {
    val context = LocalContext.current
    val state = remember { PermissionsState(context) }
    val resumed by rememberUpdatedState(onResume)
    LifecycleResumeEffect(Unit) {
        state.refresh()
        resumed(state.value)
        onPauseOrDispose {}
    }
    return state
}

internal fun Activity?.rationaleShown(permission: String) = this?.shouldShowRequestPermissionRationale(permission) ?: true

// After the second denial the system answers the request at once, without a dialog: the only way left is App info.
internal fun Context.openAppDetailsIfBlocked(activity: Activity?, permission: String, rationaleBefore: Boolean) {
    if (!granted(this, permission) && !rationaleBefore && !activity.rationaleShown(permission)) openAppDetails(this)
}

@Composable
fun rememberRuntimeRequest(onResult: () -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var asked by rememberSaveable { mutableStateOf("") }
    var rationaleBefore by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        context.openAppDetailsIfBlocked(activity, asked, rationaleBefore)
        onResult()
    }
    return { permission ->
        asked = permission
        rationaleBefore = activity.rationaleShown(permission)
        launcher.launch(permission)
    }
}

private fun SharedPreferences.rememberGranted(granted: Set<Access>): Set<Access> {
    val stored = getStringSet(GRANTED_KEY, emptySet()).orEmpty()
    val all = stored + granted.map { it.name }
    if (all != stored) edit { putStringSet(GRANTED_KEY, all) }
    return Access.entries.filter { it.name in all }.toSet()
}

fun openNotificationAccess(context: Context) {
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        ComponentName(context, MediaNotificationListenerService::class.java).flattenToString(),
    )
    context.startFirst(detail, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

fun openUsageAccess(context: Context) {
    context.startFirst(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )
}

fun openAppDetails(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

// Some vendor builds lack the per-app pages and throw instead of falling back to the list.
internal fun Context.startFirst(vararg intents: Intent?) {
    val candidates = intents.filterNotNull()
    for (intent in candidates.dropLast(1)) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        }
    }
    startActivity(candidates.last())
}
