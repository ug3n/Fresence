package app.fresence.platform.collect

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import app.fresence.client.collect.HideRules
import app.fresence.model.sharesApp
import app.fresence.platform.settings.hasUsageAccess
import fresence.content.v1.Game
import fresence.content.v1.GameSource
import fresence.local.v1.Config
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val INITIAL_LOOKBACK = TimeUnit.MINUTES.toMillis(10)

data class Foreground(val app: String?, val packageName: String?, val game: Game?)

fun Foreground.visible(hidden: HideRules, config: Config): Foreground = copy(
    app = app.takeIf { packageName != null && config.sharesApp(packageName) && !hidden.hidesPackage(app, packageName) },
    game = game?.takeUnless { hidden.hidesGame(it.name, it.id) },
)

private data class AppInfo(val label: String?, val game: Boolean, val home: Boolean)

class ForegroundTracker(private val context: Context) {
    private var queriedFrom = System.currentTimeMillis() - INITIAL_LOOKBACK
    private var foreground: String? = null
    private val apps = mutableMapOf<String, AppInfo?>()
    private val games = GameSessions(isGame = { info(it)?.game == true })

    @Synchronized
    fun read(): Foreground {
        consumeEvents()
        val game = games.current(Clock.System.now())?.let {
            Game(
                name = info(it.packageName)?.label ?: it.packageName,
                source = GameSource.GAME_SOURCE_ANDROID,
                id = it.packageName,
                started_at = it.startedAt.toJavaInstant(),
            )
        }
        val app = foreground?.takeUnless { info(it)?.home == true }
        return Foreground(app = app?.let { info(it)?.label }, packageName = app, game = game)
    }

    private fun consumeEvents() {
        if (!hasUsageAccess(context)) return forgetForeground()
        val end = System.currentTimeMillis()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(queriedFrom, end)
        queriedFrom = end
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val at = Instant.fromEpochMilliseconds(event.timeStamp)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    foreground = event.packageName
                    games.resumed(event.packageName, at)
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> games.paused(event.packageName, at)
            }
        }
    }

    private fun forgetForeground() {
        foreground = null
        games.clear()
        queriedFrom = System.currentTimeMillis() - INITIAL_LOOKBACK
    }

    private fun info(packageName: String): AppInfo? = apps.getOrPut(packageName) {
        try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            AppInfo(label = context.packageManager.getApplicationLabel(info).toString(), game = info.isGame(), home = packageName == defaultHome())
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun defaultHome(): String? = context.packageManager
        .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName
}

@Suppress("DEPRECATION")
internal fun ApplicationInfo.isGame(): Boolean = category == ApplicationInfo.CATEGORY_GAME || flags and ApplicationInfo.FLAG_IS_GAME != 0
