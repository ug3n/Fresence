package app.fresence.desktop

import app.fresence.desktop.os.osCapabilities

internal val displayScale: Float by lazy { osCapabilities.scaleCorrection?.invoke() ?: 1f }
