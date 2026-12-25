package app.fresence

import android.content.Context
import app.fresence.client.selfupdate.GITHUB
import app.fresence.client.selfupdate.ReleaseUpdater
import app.fresence.model.Updater
import app.fresence.platform.update.AndroidApkInstaller
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient
import java.io.File

private const val UPDATES_DIR = "updates"

internal fun Context.releaseUpdater(mirror: String, io: CoroutineDispatcher): Updater? =
    ReleaseUpdater(OkHttpClient(), File(cacheDir, UPDATES_DIR), AndroidApkInstaller(this), BuildConfig.VERSION_NAME, io, listOf(mirror, GITHUB))
