package app.fresence.desktop.linux

import app.fresence.desktop.runCommand
import java.awt.GraphicsEnvironment

private const val BASE_DPI = 96f
private val ScaleOverrides = listOf("GDK_SCALE", "J2D_UISCALE")
private const val SCALE_PROPERTY = "sun.java2d.uiScale"

// AWT on X11 only knows whole scales from GDK_SCALE, so a fractional desktop scale
// (Xft.dpi, or a monitor scale the compositor leaves to XWayland clients) reaches the window unscaled.
internal fun xwaylandDisplayScale(): Float = xwaylandScale(
    awtScale = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX,
    overridden = ScaleOverrides.any { System.getenv(it) != null } || System.getProperty(SCALE_PROPERTY) != null,
    xftDpi = { xftDpi(command("xrdb", "-query")) },
    compositorScale = { compositor.unscaledXwaylandScale?.invoke() },
)

internal fun xwaylandScale(awtScale: Double, overridden: Boolean, xftDpi: () -> Float?, compositorScale: () -> Float?): Float {
    if (awtScale != 1.0 || overridden) return 1f
    val fromDpi = xftDpi()?.let { it / BASE_DPI }?.takeIf { it > 1f }
    return fromDpi ?: compositorScale()?.takeIf { it > 1f } ?: 1f
}

internal fun xftDpi(resources: String?): Float? =
    resources?.lineSequence()?.firstOrNull { it.startsWith("Xft.dpi:") }?.substringAfter(':')?.trim()?.toFloatOrNull()

private fun command(vararg args: String): String? = runCommand(*args)?.takeIf { it.succeeded }?.output
