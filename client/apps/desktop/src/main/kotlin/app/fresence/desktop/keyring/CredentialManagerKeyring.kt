package app.fresence.desktop.keyring

import app.fresence.desktop.windows.Win32
import app.fresence.desktop.windows.Win32.offset
import app.fresence.desktop.windows.WinApiException
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout

private const val CRED_TYPE_GENERIC = 1
private const val CRED_PERSIST_LOCAL_MACHINE = 2
private const val ERROR_NOT_FOUND = 1168

private object Advapi32Credentials {
    val read = Win32.function("advapi32", "CredReadW", Win32.BOOL, Win32.POINTER, Win32.DWORD, Win32.DWORD, Win32.POINTER, captureError = true)
    val write = Win32.function("advapi32", "CredWriteW", Win32.BOOL, Win32.POINTER, Win32.DWORD, captureError = true)
    val delete = Win32.function("advapi32", "CredDeleteW", Win32.BOOL, Win32.POINTER, Win32.DWORD, Win32.DWORD, captureError = true)
    val free = Win32.function("advapi32", "CredFree", null, Win32.POINTER)
}

// CREDENTIALW on x64 is 80 bytes: the blob pointer sits at 40 after 4 bytes of padding.
private val CREDENTIAL = MemoryLayout.structLayout(
    ValueLayout.JAVA_INT.withName("Flags"),
    ValueLayout.JAVA_INT.withName("Type"),
    ValueLayout.ADDRESS.withName("TargetName"),
    ValueLayout.ADDRESS.withName("Comment"),
    ValueLayout.JAVA_LONG.withByteAlignment(4).withName("LastWritten"),
    ValueLayout.JAVA_INT.withName("CredentialBlobSize"),
    MemoryLayout.paddingLayout(4),
    ValueLayout.ADDRESS.withName("CredentialBlob"),
    ValueLayout.JAVA_INT.withName("Persist"),
    ValueLayout.JAVA_INT.withName("AttributeCount"),
    ValueLayout.ADDRESS.withName("Attributes"),
    ValueLayout.ADDRESS.withName("TargetAlias"),
    ValueLayout.ADDRESS.withName("UserName"),
)

// Mirrors the Windows provider of github.com/zalando/go-keyring (keyring_windows.go over
// danieljoos/wincred), so the Go agent and this keyring find each other's entries.
internal class CredentialManagerKeyring(service: String, private val user: String) : StateKeyring {
    private val target = "$service:$user"
    override val kind = KeyringKind.CREDENTIAL_MANAGER
    override val locked = NEVER_LOCKED

    override fun get(): ByteArray? = Arena.ofConfined().use { arena ->
        val capture = Win32.newErrorCapture(arena)
        val found = arena.allocate(ValueLayout.ADDRESS)
        if (Advapi32Credentials.read.invoke(capture, Win32.wide(arena, target), CRED_TYPE_GENERIC, 0, found) as Int == 0) {
            val error = Win32.errorOf(capture)
            if (error == ERROR_NOT_FOUND) return null
            throw WinApiException(error)
        }
        val buffer = found.get(ValueLayout.ADDRESS, 0)
        try {
            val credential = buffer.reinterpret(CREDENTIAL.byteSize())
            val size = credential.get(ValueLayout.JAVA_INT, CREDENTIAL.offset("CredentialBlobSize"))
            val blob = credential.get(ValueLayout.ADDRESS, CREDENTIAL.offset("CredentialBlob"))
            val bytes = if (blob == MemorySegment.NULL) ByteArray(0) else blob.reinterpret(size.toLong()).toArray(ValueLayout.JAVA_BYTE)
            decodeStateKey(String(bytes, Charsets.UTF_8))
        } finally {
            Advapi32Credentials.free.invoke(buffer)
        }
    }

    override fun set(key: ByteArray) {
        val blob = encodeStateKey(key).toByteArray(Charsets.UTF_8)
        Arena.ofConfined().use { arena ->
            val capture = Win32.newErrorCapture(arena)
            val blobMemory = arena.allocate(blob.size.toLong()).copyFrom(MemorySegment.ofArray(blob))
            val credential = arena.allocate(CREDENTIAL)
            credential.set(ValueLayout.JAVA_INT, CREDENTIAL.offset("Type"), CRED_TYPE_GENERIC)
            credential.set(ValueLayout.ADDRESS, CREDENTIAL.offset("TargetName"), Win32.wide(arena, target))
            credential.set(ValueLayout.JAVA_INT, CREDENTIAL.offset("CredentialBlobSize"), blob.size)
            credential.set(ValueLayout.ADDRESS, CREDENTIAL.offset("CredentialBlob"), blobMemory)
            credential.set(ValueLayout.JAVA_INT, CREDENTIAL.offset("Persist"), CRED_PERSIST_LOCAL_MACHINE)
            credential.set(ValueLayout.ADDRESS, CREDENTIAL.offset("UserName"), Win32.wide(arena, user))
            if (Advapi32Credentials.write.invoke(capture, credential, 0) as Int == 0) throw WinApiException(Win32.errorOf(capture))
        }
    }

    override fun delete() {
        Arena.ofConfined().use { arena ->
            val capture = Win32.newErrorCapture(arena)
            if (Advapi32Credentials.delete.invoke(capture, Win32.wide(arena, target), CRED_TYPE_GENERIC, 0) as Int != 0) return
            val error = Win32.errorOf(capture)
            if (error != ERROR_NOT_FOUND) throw WinApiException(error)
        }
    }
}
