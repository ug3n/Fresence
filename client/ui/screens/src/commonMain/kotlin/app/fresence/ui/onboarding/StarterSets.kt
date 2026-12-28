package app.fresence.ui.onboarding

import app.fresence.model.DeviceId
import app.fresence.ui.BuiltinPack
import app.fresence.ui.Packs
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import fresence.content.v1.Layout

class StarterSet internal constructor(internal val pack: BuiltinPack, val sources: List<String>) {
    val id: String get() = pack.id

    suspend fun layout(device: DeviceId): Layout = pack.layoutFor(sources).layout(device.bytes)
}

suspend fun firstCardLayouts(sources: List<String>, device: DeviceId): List<Layout> =
    starterSets(Packs, sources).firstOrNull()?.let { tryOnLayouts(it, device) }.orEmpty()

internal fun starterSets(builtin: List<BuiltinPack>, sources: List<String>): List<StarterSet> = builtin.map { StarterSet(it, sources) }
