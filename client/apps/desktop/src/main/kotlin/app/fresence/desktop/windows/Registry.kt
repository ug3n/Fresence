package app.fresence.desktop.windows

import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HKEY_CURRENT_USER = 0x80000001.toInt().toLong()
private const val HKEY_LOCAL_MACHINE = 0x80000002.toInt().toLong()
private const val KEY_READ = 0x20019
private const val KEY_SET_VALUE = 0x0002
private const val KEY_NAME_CHARS = 256
private const val REG_SZ = 1
private const val REG_EXPAND_SZ = 2
private const val REG_DWORD = 4

private object Advapi32Registry {
    val openKey = Win32.function("advapi32", "RegOpenKeyExW", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.DWORD, Win32.DWORD, Win32.POINTER)

    @Suppress("ktlint:standard:max-line-length")
    val queryValue = Win32.function("advapi32", "RegQueryValueExW", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER)
    val closeKey = Win32.function("advapi32", "RegCloseKey", Win32.DWORD, Win32.HANDLE)

    @Suppress("ktlint:standard:max-line-length")
    val enumKey by lazy {
        Win32.function("advapi32", "RegEnumKeyExW", Win32.DWORD, Win32.HANDLE, Win32.DWORD, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER)
    }

    @Suppress("ktlint:standard:max-line-length")
    val setValue by lazy {
        Win32.function("advapi32", "RegSetValueExW", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.DWORD, Win32.DWORD, Win32.POINTER, Win32.DWORD)
    }
}

private fun <T> withKey(hive: Long, key: String, access: Int, use: (Arena, Long) -> T): T? = Arena.ofConfined().use { arena ->
    val opened = arena.allocate(ValueLayout.JAVA_LONG)
    if (Advapi32Registry.openKey.invoke(hive, Win32.wide(arena, key), 0, access, opened) as Int != 0) return null
    val handle = opened.get(ValueLayout.JAVA_LONG, 0)
    try {
        use(arena, handle)
    } finally {
        Advapi32Registry.closeKey.invoke(handle)
    }
}

internal fun currentUserSubkeys(key: String): List<String> = withKey(HKEY_CURRENT_USER, key, KEY_READ) { arena, handle ->
    val name = arena.allocate(KEY_NAME_CHARS * Short.SIZE_BYTES.toLong())
    val length = arena.allocate(ValueLayout.JAVA_INT)
    val none = MemorySegment.NULL
    generateSequence(0) { it + 1 }.map { index ->
        length.set(ValueLayout.JAVA_INT, 0, KEY_NAME_CHARS)
        val result = Advapi32Registry.enumKey.invoke(handle, index, name, length, none, none, none, none) as Int
        if (result == 0) name.getString(0, Charsets.UTF_16LE) else null
    }.takeWhile { it != null }.filterNotNull().toList()
}.orEmpty()

internal fun setCurrentUserDword(key: String, name: String, value: Int): Boolean = withKey(HKEY_CURRENT_USER, key, KEY_SET_VALUE) { arena, handle ->
    val data = arena.allocateFrom(ValueLayout.JAVA_INT, value)
    Advapi32Registry.setValue.invoke(handle, Win32.wide(arena, name), 0, REG_DWORD, data, Int.SIZE_BYTES) as Int == 0
} ?: false

private class RegistryValue(val type: Int, val data: ByteArray)

private fun registryValue(hive: Long, key: String, name: String): RegistryValue? = withKey(hive, key, KEY_READ) { arena, handle ->
    val valueName = Win32.wide(arena, name)
    val type = arena.allocate(ValueLayout.JAVA_INT)
    val size = arena.allocate(ValueLayout.JAVA_INT)
    if (Advapi32Registry.queryValue.invoke(handle, valueName, MemorySegment.NULL, type, MemorySegment.NULL, size) as Int != 0) return@withKey null
    val data = arena.allocate(size.get(ValueLayout.JAVA_INT, 0).toLong())
    if (Advapi32Registry.queryValue.invoke(handle, valueName, MemorySegment.NULL, type, data, size) as Int != 0) return@withKey null
    RegistryValue(type.get(ValueLayout.JAVA_INT, 0), data.asSlice(0, size.get(ValueLayout.JAVA_INT, 0).toLong()).toArray(ValueLayout.JAVA_BYTE))
}

@Suppress("ktlint:standard:max-line-length")
internal fun currentUserDword(key: String, name: String): Int? = registryValue(HKEY_CURRENT_USER, key, name)?.takeIf {
    it.type == REG_DWORD && it.data.size >= Int.SIZE_BYTES
}?.let { ByteBuffer.wrap(it.data).order(ByteOrder.LITTLE_ENDIAN).getInt() }

internal fun currentUserString(key: String, name: String): String? = registryString(HKEY_CURRENT_USER, key, name)

internal fun localMachineString(key: String, name: String): String? = registryString(HKEY_LOCAL_MACHINE, key, name)

private fun registryString(hive: Long, key: String, name: String): String? = registryValue(hive, key, name)
    ?.takeIf { it.type == REG_SZ || it.type == REG_EXPAND_SZ }
    ?.let { String(it.data, Charsets.UTF_16LE).substringBefore('\u0000') }
