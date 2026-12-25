package app.fresence.desktop.windows

import java.lang.foreign.Arena
import java.lang.foreign.ValueLayout
import kotlin.test.Test
import kotlin.test.assertEquals

class Win32Test {
    @Test
    fun `a guid is stored with its first three groups little-endian`() = Arena.ofConfined().use { arena ->
        val guid = Win32.guid(arena, "{886d8eeb-8cf2-4446-8d02-cdba1dbdcf99}")
        val expected = "eb8e6d88f28c46448d02cdba1dbdcf99"
        assertEquals(expected, guid.toArray(ValueLayout.JAVA_BYTE).joinToString("") { "%02x".format(it) })
    }

    @Test
    fun `a property key is the guid followed by the pid`() = Arena.ofConfined().use { arena ->
        val key = Win32.propertyKey(arena, "{f29f85e0-4ff9-1068-ab91-08002b27b3d9}", 2)
        assertEquals(20L, key.byteSize())
        assertEquals(2, key.get(ValueLayout.JAVA_INT, 16))
        assertEquals(0xe0.toByte(), key.get(ValueLayout.JAVA_BYTE, 0))
        assertEquals(0xd9.toByte(), key.get(ValueLayout.JAVA_BYTE, 15))
    }

    @Test
    fun `struct layouts match the x64 Win32 sizes`() {
        assertEquals(48L, Win32.MSG.byteSize())
        assertEquals(24L, Win32.PROPVARIANT.byteSize())
        assertEquals(20L, Win32.PROPERTY_KEY.byteSize())
    }
}
