package app.fresence.ui.viewmodel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlin.reflect.KClass

class GraphFactory(val graph: Long, val provider: ViewModelProvider.Factory, val create: () -> UiViewModel)

class KeyedSlot : ViewModel() {
    private var key: Any? = null
    private var model: UiViewModel? = null

    fun of(key: Any, create: () -> UiViewModel): UiViewModel {
        model?.takeIf { this.key == key }?.let { return it }
        model?.close()
        this.key = key
        return create().also { model = it }
    }

    fun release() {
        model?.close()
        model = null
        key = null
    }

    override fun onCleared() {
        model?.close()
    }
}

val KeyedSlotFactory: ViewModelProvider.Factory = viewModelFactory { initializer { KeyedSlot() } }

// Not simpleName: R8 gives classes of different packages the same one.
@PublishedApi
internal fun storeKey(factory: GraphFactory, type: KClass<out ViewModel>): String =
    "${factory.graph}:${requireNotNull(type.qualifiedName) { "a view model needs a named class" }}"

@PublishedApi
@Composable
internal fun keyedSlot(factory: GraphFactory, type: KClass<out UiViewModel>): KeyedSlot =
    viewModel<KeyedSlot>(key = "${storeKey(factory, type)}:keyed", factory = KeyedSlotFactory)

@Composable
inline fun <reified T : UiViewModel> viewModelOf(factory: GraphFactory, key: Any): T = keyedSlot(factory, T::class).of(key, factory.create) as T

@Composable
inline fun <reified T : UiViewModel> viewModelOfOrNull(factory: GraphFactory, key: Any?, slot: KeyedSlot = keyedSlot(factory, T::class)): T? {
    if (key == null) {
        SideEffect(slot::release)
        return null
    }
    return slot.of(key, factory.create) as T
}

@Composable
inline fun <reified T : ViewModel> viewModelOf(
    factory: GraphFactory,
    model: T = viewModel<T>(key = storeKey(factory, T::class), factory = factory.provider),
): T = model
