package app.fresence.ui.room

import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.photo_source_camera
import app.fresence.ui.resources.photo_source_file
import app.fresence.ui.resources.photo_source_gallery
import org.jetbrains.compose.resources.StringResource

val PhotoSource.icon: String
    get() = when (this) {
        PhotoSource.CAMERA -> "photo_camera"
        PhotoSource.GALLERY -> "photo_library"
        PhotoSource.FILE -> "folder_open"
    }

val PhotoSource.label: StringResource
    get() = when (this) {
        PhotoSource.CAMERA -> Res.string.photo_source_camera
        PhotoSource.GALLERY -> Res.string.photo_source_gallery
        PhotoSource.FILE -> Res.string.photo_source_file
    }
