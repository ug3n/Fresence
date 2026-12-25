package app.fresence.model

import app.fresence.client.crypto.SEAL_OVERHEAD
import app.fresence.protocol.MAX_BLOB_BYTES

const val MEDIA_MAX_BYTES = MAX_BLOB_BYTES
const val MAX_CLIP_BYTES = MEDIA_MAX_BYTES - SEAL_OVERHEAD
