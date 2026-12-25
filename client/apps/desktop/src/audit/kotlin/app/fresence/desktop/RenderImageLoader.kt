package app.fresence.desktop

import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import coil3.ComponentRegistry
import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlin.time.Instant

// Coil serves a smaller tile from whichever larger decode of the same picture reached its memory cache first.
private object OriginalDecodes : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult = chain.withSize(Size.ORIGINAL).proceed()
}

fun renderImageLoader(
    context: PlatformContext,
    events: EventListener = EventListener.NONE,
    components: ComponentRegistry.Builder.() -> Unit = {},
): ImageLoader = ImageLoader.Builder(context)
    .diskCache(null)
    .coroutineContext(Dispatchers.Unconfined)
    .components {
        add(OriginalDecodes)
        components()
    }
    .eventListener(events)
    .build()

val InlineCloudSprites = LocalCloudSprites provides CloudSprites(inline = true)

@OptIn(DelicateCoilApi::class)
fun useRenderImageLoader() {
    SingletonImageLoader.setUnsafe { renderImageLoader(it) }
}

fun requireRenderImageLoader() = check(OriginalDecodes in SingletonImageLoader.get(PlatformContext.INSTANCE).components.interceptors) {
    "render_image_loader_missing: a scene loaded images through a loader not built by renderImageLoader"
}

val RenderNow: Instant = Instant.parse("2026-09-30T14:00:00Z")
