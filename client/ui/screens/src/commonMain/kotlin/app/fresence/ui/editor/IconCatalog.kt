package app.fresence.ui.editor

import app.fresence.ui.resources.Res
import app.fresence.uikit.isSymbolName

class CatalogIcon(val name: String, val tags: String) {
    val title = name.replace('_', ' ')
}

suspend fun loadIconCatalog(): List<CatalogIcon> = parseIconCatalog(Res.readBytes("files/icons.tsv").decodeToString())

fun parseIconCatalog(text: String): List<CatalogIcon> = text.lineSequence().mapNotNull { line ->
    val name = line.substringBefore('\t')
    if (isSymbolName(name)) CatalogIcon(name, line.substringAfter('\t', "")) else null
}.toList()

fun searchIcons(catalog: List<CatalogIcon>, query: String): List<CatalogIcon> {
    val terms = query.lowercase().split(' ').filter { it.isNotEmpty() }
    if (terms.isEmpty()) return catalog
    val (byName, byTag) = catalog
        .filter { icon -> terms.all { it in icon.title || it in icon.tags } }
        .partition { icon -> terms.all { it in icon.title } }
    return byName + byTag
}
