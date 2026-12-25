package app.fresence.desktop.windows

import app.fresence.client.runtime.Logger
import app.fresence.desktop.LAUNCHER_PROPERTY
import app.fresence.desktop.LaunchRequest
import app.fresence.desktop.windows.Win32.offset
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.incognito_show
import app.fresence.ui.resources.jumplist_hide
import app.fresence.ui.resources.jumplist_hide_hour
import app.fresence.uikit.resources.loadString
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.file.Path
import kotlin.io.path.pathString

// Keep in agreement with AppUserModelID in packaging/windows/fresence.iss.
private const val APP_USER_MODEL_ID = "Fresence.Desktop"

private val CLSID_DESTINATION_LIST = Win32.guid(Arena.global(), "{77f10cf0-3db5-4966-b520-b7c54fd35ed6}")
private val IID_CUSTOM_DESTINATION_LIST = Win32.guid(Arena.global(), "{6332debf-87b5-4670-90c0-5e57b408a49e}")
private val IID_OBJECT_ARRAY = Win32.guid(Arena.global(), "{92ca9dcd-5622-4bba-a805-5e9f541bd8c9}")
private val CLSID_ENUMERABLE_OBJECT_COLLECTION = Win32.guid(Arena.global(), "{2d3468c1-36a7-43b6-ac24-d3f02fd9607a}")
private val IID_OBJECT_COLLECTION = Win32.guid(Arena.global(), "{5632b1a4-e38a-400a-928a-d4cd63230295}")
private val CLSID_SHELL_LINK = Win32.guid(Arena.global(), "{00021401-0000-0000-c000-000000000046}")
private val IID_SHELL_LINK_W = Win32.guid(Arena.global(), "{000214f9-0000-0000-c000-000000000046}")
private val IID_PROPERTY_STORE = Win32.guid(Arena.global(), "{886d8eeb-8cf2-4446-8d02-cdba1dbdcf99}")
private const val PKEY_TITLE_FMTID = "{f29f85e0-4ff9-1068-ab91-08002b27b3d9}"
private const val PKEY_TITLE_PID = 2

private const val SET_APP_ID = 3
private const val BEGIN_LIST = 4
private const val ADD_USER_TASKS = 7
private const val COMMIT_LIST = 8
private const val ADD_OBJECT = 5
private const val SET_ARGUMENTS = 11
private const val SET_ICON_LOCATION = 17
private const val SET_PATH = 20
private const val SET_VALUE = 6
private const val COMMIT_STORE = 7

private object Shell32JumpList {
    val setAppUserModelId = Win32.function("shell32", "SetCurrentProcessExplicitAppUserModelID", Win32.DWORD, Win32.POINTER)
}

private data class JumpTask(val title: String, val request: LaunchRequest)

internal fun claimAppUserModelId() {
    Arena.ofConfined().use { Shell32JumpList.setAppUserModelId.invoke(Win32.wide(it, APP_USER_MODEL_ID)) }
}

internal suspend fun publishJumpList(log: Logger) {
    val launcher = System.getProperty(LAUNCHER_PROPERTY)?.takeIf { it.isNotBlank() }?.let(Path::of) ?: return
    val tasks = listOf(
        JumpTask(loadString(Res.string.jumplist_hide_hour), LaunchRequest.INCOGNITO_HOUR),
        JumpTask(loadString(Res.string.jumplist_hide), LaunchRequest.INCOGNITO),
        JumpTask(loadString(Res.string.incognito_show), LaunchRequest.INCOGNITO_OFF),
    )
    runCatching { commit(tasks, launcher) }.onFailure { log.warn("desktop_jump_list_write_failed", cause = it) }
}

private fun commit(tasks: List<JumpTask>, launcher: Path) {
    Win32.succeed(Ole32.initialize(Ole32.COINIT_APARTMENTTHREADED))
    try {
        Arena.ofConfined().use { arena ->
            create(arena, CLSID_DESTINATION_LIST, IID_CUSTOM_DESTINATION_LIST).use { list ->
                create(arena, CLSID_ENUMERABLE_OBJECT_COLLECTION, IID_OBJECT_COLLECTION).use { collection ->
                    list.call(SET_APP_ID, Win32.wide(arena, APP_USER_MODEL_ID))
                    val removed = arena.allocate(Win32.POINTER)
                    list.call(BEGIN_LIST, arena.allocate(ValueLayout.JAVA_INT), IID_OBJECT_ARRAY, removed)
                    ComObject(removed.get(Win32.POINTER, 0)).close()
                    for (task in tasks) {
                        shellLink(arena, task, launcher).use { collection.call(ADD_OBJECT, it.self) }
                    }
                    list.call(ADD_USER_TASKS, collection.self)
                    list.call(COMMIT_LIST)
                }
            }
        }
    } finally {
        Ole32.coUninitialize.invoke()
    }
}

private fun shellLink(arena: Arena, task: JumpTask, launcher: Path): ComObject {
    val link = create(arena, CLSID_SHELL_LINK, IID_SHELL_LINK_W)
    runCatching {
        link.call(SET_PATH, Win32.wide(arena, launcher.pathString))
        link.call(SET_ARGUMENTS, Win32.wide(arena, task.request.flag.orEmpty()))
        link.call(SET_ICON_LOCATION, Win32.wide(arena, launcher.pathString), 0)
        link.query(arena, IID_PROPERTY_STORE).use { store ->
            store.call(SET_VALUE, Win32.propertyKey(arena, PKEY_TITLE_FMTID, PKEY_TITLE_PID), wideStringVariant(arena, task.title))
            store.call(COMMIT_STORE)
        }
    }.onFailure { link.close() }.getOrThrow()
    return link
}

private fun wideStringVariant(arena: Arena, text: String): MemorySegment {
    val variant = arena.allocate(Win32.PROPVARIANT)
    variant.set(ValueLayout.JAVA_SHORT, Win32.PROPVARIANT.offset("vt"), Win32.VT_LPWSTR)
    variant.set(Win32.POINTER, Win32.PROPVARIANT.offset("value"), Win32.wide(arena, text))
    return variant
}

private fun create(arena: Arena, clsid: MemorySegment, iid: MemorySegment): ComObject {
    val out = arena.allocate(Win32.POINTER)
    Win32.succeed(Ole32.coCreateInstance.invoke(clsid, MemorySegment.NULL, Ole32.CLSCTX_INPROC_SERVER, iid, out) as Int)
    return ComObject(out.get(Win32.POINTER, 0))
}
