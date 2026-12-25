package app.fresence.desktop.windows

import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val HKEY_CURRENT_USER = 0x80000001.toInt().toLong()
private const val HKEY_LOCAL_MACHINE = 0x80000002.toInt().toLong()
private const val KEY_READ = 0x20019
private const val REG_SZ = 1
private const val REG_EXPAND_SZ = 2
private const val REG_DWORD = 4

private object Advapi32Registry {
    val openKey = Win32.function("advapi32", "RegOpenKeyExW", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.DWORD, Win32.DWORD, Win32.POINTER)

    @Suppress("ktlint:standard:max-line-length")
    val queryValue = Win32.function("advapi32", "RegQueryValueExW", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER)
    val closeKey = Win32.function("advapi32", "RegCloseKey", Win32.DWORD, Win32.HANDLE)
}

private class RegistryValue(val type: Int, val data: ByteArray)

private fun registryValue(hive: Long, key: String, name: String): RegistryValue? = Arena.ofConfined().use { arena ->
    val opened = arena.allocate(ValueLayout.JAVA_LONG)
    if (Advapi32Registry.openKey.invoke(hive, Win32.wide(arena, key), 0, KEY_READ, opened) as Int != 0) return null
    val handle = opened.get(ValueLayout.JAVA_LONG, 0)
    try {
        val valueName = Win32.wide(arena, name)
        val type = arena.allocate(ValueLayout.JAVA_INT)
        val size = arena.allocate(ValueLayout.JAVA_INT)
        if (Advapi32Registry.queryValue.invoke(handle, valueName, MemorySegment.NULL, type, MemorySegment.NULL, size) as Int != 0) return null
        val data = arena.allocate(size.get(ValueLayout.JAVA_INT, 0).toLong())
        if (Advapi32Registry.queryValue.invoke(handle, valueName, MemorySegment.NULL, type, data, size) as Int != 0) return null
        RegistryValue(type.get(ValueLayout.JAVA_INT, 0), data.asSlice(0, size.get(ValueLayout.JAVA_INT, 0).toLong()).toArray(ValueLayout.JAVA_BYTE))
    } finally {
        Advapi32Registry.closeKey.invoke(handle)
    }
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
