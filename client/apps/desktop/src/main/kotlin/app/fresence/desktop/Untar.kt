package app.fresence.desktop

import java.io.IOException
import java.io.InputStream
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

private const val BLOCK = 512
private const val MAX_HEADER_TEXT = 64 * 1024
private const val BASE_256_FLAG = 0x80
private const val BASE_256_MASK = 0x7f
private val POSIX = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

internal fun untarGz(archive: Path, dest: Path) {
    val root = dest.toAbsolutePath().normalize()
    Files.createDirectories(root)
    GZIPInputStream(Files.newInputStream(archive).buffered()).use { TarReader(it, root).extract() }
}

private class TarReader(private val input: InputStream, private val root: Path) {
    private val header = ByteArray(BLOCK)
    private var longName: String? = null
    private var longLink: String? = null

    fun extract() {
        while (readHeader()) {
            val size = octal(124, 12)
            when (val type = header[156].toInt().toChar()) {
                'L' -> longName = text(size)
                'K' -> longLink = text(size)
                'x' -> pax(text(size))
                'g' -> skip(size)
                else -> entry(type, size)
            }
        }
    }

    private fun readHeader(): Boolean {
        if (input.readNBytes(header, 0, BLOCK) != BLOCK) throw IOException("archive is truncated")
        return header.any { it != 0.toByte() }
    }

    private fun entry(type: Char, size: Long) {
        val name = longName ?: ustarName()
        val link = longLink ?: field(157, 100)
        longName = null
        longLink = null
        val target = within(name)
        when (type) {
            '0', '\u0000', '7' -> file(target, size, octal(100, 8).toInt(), octal(136, 12))
            '5' -> {
                Files.createDirectories(target)
                skip(size)
            }
            '2' -> {
                symlink(name, link, target)
                skip(size)
            }
            else -> throw IOException("unsupported entry $name")
        }
    }

    private fun within(name: String): Path {
        val target = root.resolve(name).normalize()
        if (!target.startsWith(root)) throw IOException("entry $name escapes the archive")
        return target
    }

    private fun symlink(name: String, link: String, target: Path) {
        val linkPath = Path.of(link)
        if (linkPath.isAbsolute) throw IOException("entry $name links to an absolute path")
        within((Path.of(name).parent?.resolve(linkPath) ?: linkPath).toString())
        Files.createDirectories(target.parent)
        Files.createSymbolicLink(target, linkPath)
    }

    private fun file(target: Path, size: Long, mode: Int, mtime: Long) {
        Files.createDirectories(target.parent)
        Files.newOutputStream(target, CREATE_NEW, WRITE).use { out ->
            val buf = ByteArray(64 * 1024)
            var left = size
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) throw IOException("archive is truncated")
                out.write(buf, 0, n)
                left -= n
            }
        }
        skipPadding(size)
        if (POSIX) Files.setPosixFilePermissions(target, permissions(mode))
        // The JDK AOT cache (fresence.aot) is refused when a jar's modification time differs from the one it was trained on.
        Files.setLastModifiedTime(target, FileTime.from(mtime, TimeUnit.SECONDS))
    }

    private fun text(size: Long): String {
        if (size > MAX_HEADER_TEXT) throw IOException("extended header of $size bytes")
        val body = input.readNBytes(size.toInt())
        if (body.size.toLong() != size) throw IOException("archive is truncated")
        skipPadding(size)
        return body.decodeToString().trimEnd('\u0000')
    }

    private fun pax(records: String) {
        val bytes = records.encodeToByteArray()
        var at = 0
        while (at < bytes.size) {
            val space = (at until bytes.size).firstOrNull { bytes[it] == ' '.code.toByte() } ?: break
            val length = bytes.decodeToString(at, space).toIntOrNull() ?: throw IOException("malformed pax record")
            if (length <= space - at || at + length > bytes.size) throw IOException("malformed pax record")
            val record = bytes.decodeToString(space + 1, at + length - 1)
            when (record.substringBefore('=')) {
                "path" -> longName = record.substringAfter('=')
                "linkpath" -> longLink = record.substringAfter('=')
            }
            at += length
        }
    }

    private fun skip(size: Long) {
        input.skipNBytes(size)
        skipPadding(size)
    }

    private fun skipPadding(size: Long) = input.skipNBytes((BLOCK - size % BLOCK) % BLOCK)

    private fun ustarName(): String {
        val name = field(0, 100)
        val prefix = if (field(257, 5) == "ustar") field(345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun field(offset: Int, length: Int): String {
        val end = (offset until offset + length).firstOrNull { header[it] == 0.toByte() } ?: (offset + length)
        return header.decodeToString(offset, end)
    }

    private fun base256(offset: Int, length: Int): Long {
        val digits = (offset until offset + length).map { header[it].toInt() and (if (it == offset) BASE_256_MASK else 0xff) }
        val value = digits.takeLast(Long.SIZE_BYTES).fold(0L) { acc, digit -> acc shl 8 or digit.toLong() }
        if (digits.dropLast(Long.SIZE_BYTES).any { it != 0 } || value < 0) throw IOException("binary number field out of range")
        return value
    }

    private fun octal(offset: Int, length: Int): Long {
        if (header[offset].toInt() and BASE_256_FLAG != 0) return base256(offset, length)
        val digits = field(offset, length).trim()
        return if (digits.isEmpty()) 0 else digits.toLongOrNull(8) ?: throw IOException("malformed number $digits")
    }
}

private fun permissions(mode: Int): Set<PosixFilePermission> = PosixFilePermission.entries.filterIndexed { i, _ -> mode and (0b100000000 shr i) != 0 }.toSet()
