package app.fresence.card.scene

/** The pack folders are resources of another module, found on the class path. */
internal fun CanvasFace.packBytes(): ByteArray {
    val path = "/app/fresence/client/tiles/styles/${file.substringBefore('/')}/fonts/${file.substringAfter('/')}.ttf"
    return checkNotNull(CanvasFace::class.java.getResourceAsStream(path)) { "no font $file" }.use { it.readBytes() }
}
