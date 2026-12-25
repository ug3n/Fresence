package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.LocalRetainedValuesStoreProvider
import androidx.compose.runtime.retain.ManagedRetainedValuesStore
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi

@OptIn(ExperimentalTestApi::class)
internal class Recreation {
    private val store = ManagedRetainedValuesStore()
    private var registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
    private var shown by mutableStateOf(true)

    @Composable
    fun Host(content: @Composable () -> Unit) {
        if (shown) {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { LocalRetainedValuesStoreProvider(store, content) }
        }
    }

    fun recreate(test: ComposeUiTest, settle: () -> Unit = test::waitForIdle) {
        val saved = registry.performSave()
        store.enableRetainingExitedValues()
        shown = false
        settle()
        registry = SaveableStateRegistry(restoredValues = saved, canBeSaved = { true })
        shown = true
        settle()
        store.disableRetainingExitedValues()
        settle()
    }
}
