package app.fresence.ui.report

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.uikit.InspectedScreen
import app.fresence.uikit.InspectedTile

class FeedbackRequest(val screenshot: ImageBitmap? = null, val afterCrash: Boolean = false, val tiles: List<InspectedTile> = emptyList())

class FeedbackReport(
    val kind: FeedbackKind,
    val message: String,
    val attachLog: Boolean,
    val screenshot: ImageBitmap?,
    val afterCrash: Boolean,
    val accountId: String?,
    val screen: InspectedScreen? = null,
)
