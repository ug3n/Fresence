package app.fresence.model

import fresence.content.v1.DeviceKind

// What a device calls itself in the account content.
data class DeviceInfo(val name: DeviceName, val kind: DeviceKind)
