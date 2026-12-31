package app.fresence.card.scene

import android.os.Build
import coil3.PlatformContext

internal actual fun canvasPlatform(context: PlatformContext): Pair<CanvasReplayer, String>? {
    val app = context.applicationContext
    val updated = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    return AndroidCanvasReplayer(app.assets) to "$updated ${Build.FINGERPRINT}"
}
