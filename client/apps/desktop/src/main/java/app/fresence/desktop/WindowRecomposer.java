package app.fresence.desktop;

import androidx.compose.runtime.Composition;
import androidx.compose.runtime.CompositionImpl;
import androidx.compose.runtime.Recomposer;

// Compose Desktop hides a window's recomposer behind Kotlin internals. Java reads it with a compile-time check.
final class WindowRecomposer {
    private WindowRecomposer() {
    }

    static Recomposer of(Composition root) {
        return (Recomposer) ((CompositionImpl) root).getParent();
    }
}
