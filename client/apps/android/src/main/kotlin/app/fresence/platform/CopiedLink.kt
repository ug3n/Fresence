package app.fresence.platform

import android.app.Activity
import android.content.ClipDescription
import android.content.ClipboardManager
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.view.textclassifier.TextClassifier
import app.fresence.uikit.OWN_CLIP_LABEL
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

private const val LINK_CONFIDENCE = 0.5f

// The system hides the clipboard from a window without focus, so the description is asked again when the focus comes. Its
// text classifier answers after the copy and calls the clip listener once more.
internal fun copiedLinks(activity: Activity): Flow<Boolean> = callbackFlow {
    val clipboard = activity.getSystemService(ClipboardManager::class.java)
    val window = activity.window.decorView
    fun tell() {
        if (window.hasWindowFocus()) trySend(clipboard.primaryClipDescription?.isForeignLink() == true)
    }
    val copied = ClipboardManager.OnPrimaryClipChangedListener { tell() }
    val focused = OnWindowFocusChangeListener { tell() }
    clipboard.addPrimaryClipChangedListener(copied)
    window.viewTreeObserver.addOnWindowFocusChangeListener(focused)
    tell()
    awaitClose {
        clipboard.removePrimaryClipChangedListener(copied)
        window.viewTreeObserver.removeOnWindowFocusChangeListener(focused)
    }
}.conflate().distinctUntilChanged()

private fun ClipDescription.isForeignLink(): Boolean = label?.toString() != OWN_CLIP_LABEL &&
    classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
    getConfidenceScore(TextClassifier.TYPE_URL) >= LINK_CONFIDENCE
