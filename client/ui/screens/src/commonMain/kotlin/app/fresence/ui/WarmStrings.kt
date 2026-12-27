package app.fresence.ui

import app.fresence.ui.resources.Res
import app.fresence.ui.resources.allPluralStringResources
import app.fresence.ui.resources.allStringArrayResources
import app.fresence.ui.resources.allStringResources
import app.fresence.uikit.resources.loadPluralString
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.resources.loadStringArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.fresence.card.resources.Res as CardRes
import app.fresence.card.resources.allPluralStringResources as cardPlurals
import app.fresence.card.resources.allStringArrayResources as cardArrays
import app.fresence.card.resources.allStringResources as cardStrings
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.allPluralStringResources as kitPlurals
import app.fresence.uikit.resources.allStringArrayResources as kitArrays
import app.fresence.uikit.resources.allStringResources as kitStrings

// Compose resources stop the UI thread for a file read on another thread at the first use of every string.
suspend fun warmStrings() {
    warmTileStrings()
    withContext(Dispatchers.Default) {
        Res.allStringResources.values.forEach { loadString(it) }
        Res.allPluralStringResources.values.forEach { loadPluralString(it, 1) }
        Res.allStringArrayResources.values.forEach { loadStringArray(it) }
    }
}

suspend fun warmTileStrings() = withContext(Dispatchers.Default) {
    (KitRes.kitStrings + CardRes.cardStrings).values.forEach { loadString(it) }
    (KitRes.kitPlurals + CardRes.cardPlurals).values.forEach { loadPluralString(it, 1) }
    (KitRes.kitArrays + CardRes.cardArrays).values.forEach { loadStringArray(it) }
}
