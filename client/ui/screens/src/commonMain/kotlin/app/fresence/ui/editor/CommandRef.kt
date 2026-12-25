package app.fresence.ui.editor

private const val COMMAND_PREFIX = "cmd_"

internal fun commandRef(id: String): String = COMMAND_PREFIX + id

internal fun commandOf(ref: String): String? = ref.takeIf { it.startsWith(COMMAND_PREFIX) }?.removePrefix(COMMAND_PREFIX)
