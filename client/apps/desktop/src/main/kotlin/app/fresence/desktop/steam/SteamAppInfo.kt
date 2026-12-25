package app.fresence.desktop.steam

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val APP_INFO_MAGIC = 0x07564400
private const val APP_INFO_MAGIC_MASK = 0xffffff00.toInt()
private const val APP_INFO_STRING_TABLE_VERSION = 0x29
private const val APP_INFO_HEADER = 16
private const val ASSET_BASE = "https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/"
private const val ASSET_TOKEN_MAX = 72
private const val ASSET_HASH_LENGTH = 40

internal data class SteamAssets(val header: String = "", val capsule: String = "", val hero: String = "", val logo: String = "")

// appinfo.vdf is a flat table - appid, size, then that many bytes, ended by a zero appid -
// so a payload is reachable without decoding the binary KeyValues inside it. Version 0x29
// moved the keys into a string table after the records and left the table itself alone.
internal fun appInfoRecord(data: ByteArray, appId: Int): ByteArray? {
    if (data.size < APP_INFO_HEADER) return null
    val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val magic = buf.getInt(0)
    if (magic and APP_INFO_MAGIC_MASK != APP_INFO_MAGIC) return null

    var off = 8L
    var end = data.size.toLong()
    if (magic and 0xff >= APP_INFO_STRING_TABLE_VERSION) {
        val table = buf.getLong(8)
        if (table <= APP_INFO_HEADER || table > data.size) return null
        off = APP_INFO_HEADER.toLong()
        end = table
    }
    while (off + 4 <= end) {
        val id = Integer.toUnsignedLong(buf.getInt(off.toInt()))
        if (id == 0L || off + 8 > end) return null
        val size = Integer.toUnsignedLong(buf.getInt(off.toInt() + 4))
        if (size == 0L || off + 8 + size > end) return null
        if (id == appId.toLong()) return data.copyOfRange(off.toInt() + 8, (off + 8 + size).toInt())
        off += 8 + size
    }
    return null
}

// In 0x29 the keys are string table indices, but the values name themselves.
// A language or size variant does not match and is skipped.
internal fun scanAssets(blob: ByteArray): SteamAssets {
    var out = SteamAssets()
    for (token in splitOnZero(blob)) {
        if (token.size !in "logo.png".length..ASSET_TOKEN_MAX || token.any { it !in 32..126 }) continue
        val path = String(token, Charsets.US_ASCII)
        val slash = path.lastIndexOf('/')
        if (slash >= 0 && !isAssetHash(path.substring(0, slash))) continue
        out = when (path.substring(slash + 1)) {
            "header.jpg" -> if (out.header.isEmpty()) out.copy(header = path) else out
            "library_600x900.jpg", "library_capsule.jpg" -> if (out.capsule.isEmpty()) out.copy(capsule = path) else out
            "library_hero.jpg" -> if (out.hero.isEmpty()) out.copy(hero = path) else out
            "logo.png" -> if (out.logo.isEmpty()) out.copy(logo = path) else out
            else -> out
        }
    }
    return out
}

private fun splitOnZero(blob: ByteArray): List<ByteArray> {
    val out = mutableListOf<ByteArray>()
    var start = 0
    for (i in 0..blob.size) {
        if (i == blob.size || blob[i] == 0.toByte()) {
            out += blob.copyOfRange(start, i)
            start = i + 1
        }
    }
    return out
}

private fun isAssetHash(dir: String) = dir.length == ASSET_HASH_LENGTH && dir.all { it in '0'..'9' || it in 'a'..'f' }

private fun assetUrl(appId: Int, path: String) = if (path.isEmpty()) "" else "$ASSET_BASE$appId/$path"

internal fun appInfoArt(data: ByteArray, appId: Int): SteamAssets? {
    val assets = scanAssets(appInfoRecord(data, appId) ?: return null).takeUnless { it == SteamAssets() } ?: return null
    return SteamAssets(assetUrl(appId, assets.header), assetUrl(appId, assets.capsule), assetUrl(appId, assets.hero), assetUrl(appId, assets.logo))
}
