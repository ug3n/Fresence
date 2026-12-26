package app.fresence

import android.app.ActivityManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.fresence.client.runtime.Logger
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PREVIEW_PX = 192

private val AppIcon.alias: String
    get() = when (this) {
        AppIcon.RINGS -> "app.fresence.MainActivity"
        AppIcon.GHOST -> "app.fresence.GhostIcon"
        AppIcon.WREATH -> "app.fresence.WreathIcon"
    }

private val AppIcon.enabledInManifest: Boolean get() = this == AppIcon.RINGS

private val AppIcon.splashTheme: Int
    get() = when (this) {
        AppIcon.RINGS -> R.style.Splash_Fresence
        AppIcon.GHOST -> R.style.Splash_Fresence_Ghost
        AppIcon.WREATH -> R.style.Splash_Fresence_Wreath
    }

internal class PendingIcon : ViewModel() {
    var icon: AppIcon? = null
}

internal class AndroidAppIcons(private val activity: ComponentActivity, private val log: Logger) : AppIcons {
    private val packages = activity.packageManager
    private val pending = ViewModelProvider(activity)[PendingIcon::class.java]

    init {
        // Disabling the alias the task was started from closes the task, so the switch waits until the app is hidden.
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (activity.isChangingConfigurations) return
                applySplash()
                applyPending()
            }
        })
    }

    override val current = mutableStateOf(pending.icon ?: applied())

    override suspend fun preview(icon: AppIcon): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            packages.getActivityInfo(component(icon), PackageManager.MATCH_DISABLED_COMPONENTS).loadIcon(packages)
                .toBitmap(PREVIEW_PX, PREVIEW_PX).asImageBitmap()
        }.onFailure { log.warn("app_icon_preview_failed", "icon" to icon, cause = it) }.getOrNull()
    }

    override fun select(icon: AppIcon) {
        pending.icon = icon.takeIf { it != applied() }
        current.value = icon
        log.info("app_icon_selected", "icon" to icon)
    }

    private fun applySplash() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.splashScreen.setSplashScreenTheme(current.value.splashTheme)
    }

    private fun applyPending() {
        val icon = pending.icon ?: return
        if (coveredInItsTask()) return
        pending.icon = null
        setEnabled(icon, true)
        AppIcon.entries.filter { it != icon }.forEach { setEnabled(it, false) }
    }

    private fun coveredInItsTask(): Boolean {
        val tasks = activity.getSystemService(ActivityManager::class.java).appTasks.mapNotNull { it.taskInfo }
        val top = tasks.firstOrNull { it.taskId == activity.taskId }?.topActivity ?: return false
        return top.className != activity.javaClass.name
    }

    private fun applied(): AppIcon = AppIcon.entries.firstOrNull { it != AppIcon.RINGS && enabled(it) } ?: AppIcon.RINGS

    private fun component(icon: AppIcon) = ComponentName(activity, icon.alias)

    private fun enabled(icon: AppIcon): Boolean = when (packages.getComponentEnabledSetting(component(icon))) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon.enabledInManifest
        else -> false
    }

    private fun setEnabled(icon: AppIcon, on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packages.setComponentEnabledSetting(component(icon), state, PackageManager.DONT_KILL_APP)
    }
}
