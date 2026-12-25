package app.fresence.model

import fresence.identity.v1.DeviceCode

private const val LINK_PATH = "/link#"

// The QR of a new device: a phone camera opens it in the app. Parsers take its fragment, so a bare code still works.
fun DeviceCode.toLink(): String = server.trimEnd('/') + LINK_PATH + DeviceCode.ADAPTER.encodeByteString(this).base64Url().trimEnd('=')

fun isDeviceLink(text: String): Boolean = LINK_PATH in text
