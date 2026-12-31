package app.fresence.card.scene

import coil3.PlatformContext
import java.io.File

internal actual fun canvasPlatform(context: PlatformContext): Pair<CanvasReplayer, String>? {
    val code = SkiaCanvasReplayer::class.java.protectionDomain?.codeSource?.location?.let { File(it.toURI()) }
    val app = listOf(System.getProperty("jpackage.app-version"), code?.lastModified(), code?.length())
    val system = listOf(System.getProperty("os.name"), System.getProperty("os.version"))
    return SkiaCanvasReplayer to (app + system).joinToString(" ")
}
