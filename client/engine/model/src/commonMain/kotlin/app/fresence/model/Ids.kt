package app.fresence.model

import okio.ByteString
import kotlin.jvm.JvmInline

@JvmInline
value class AccountId(val bytes: ByteString)

// The Ed25519 sign_key of the device.
@JvmInline
value class DeviceId(val bytes: ByteString)

@JvmInline
value class RoomId(val bytes: ByteString)

@JvmInline
value class MediaId(val bytes: ByteString)

@JvmInline
value class StickerId(val bytes: ByteString)

@JvmInline
value class InviteSeq(val value: Long)

@JvmInline
value class NoticeId(val bytes: ByteString)

// Local, before the server id exists.
@JvmInline
value class UploadId(val value: String)

@JvmInline
value class ElementId(val value: String)
