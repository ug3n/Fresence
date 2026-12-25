package app.fresence.ui.onboarding.sample

import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.ui.resources.Res

suspend fun sampleMediaFile(id: MediaId, kind: MediaKind): String? {
    val name = sampleImageOf(id, kind).file
    return writeSampleFile(name, Res.readBytes("files/$name"))
}
