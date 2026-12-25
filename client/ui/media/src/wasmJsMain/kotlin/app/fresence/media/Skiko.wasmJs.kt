@file:JsModule("./skiko.mjs")

package app.fresence.media

// skiko's own module; `loadedWasm._.memory` is the heap that holds Bitmap pixels.
internal external val loadedWasm: JsAny
