package app.fresence.desktop.shell

import java.nio.file.Path

private fun lookOf(match: Boolean) = "The look is \"${if (match) "shell" else "fresence"}\"."

private fun guides(ready: ReadyShell, module: Path) = "Follow $module/guide.md and ${ready.directory}/ready.md: the ready files are for this shell. " +
    "The user has changed it a little, so look at the places before you join the lines."

/** For the agent the app starts: it answers nobody and cannot start the shell. */
internal fun runPrompt(folder: Path, module: Path, ready: ReadyShell?, match: Boolean): String = listOf(
    "Connect the Fresence widgets to this desktop shell. The shell is $folder, the module is $module.",
    ready?.let { guides(it, module) } ?: "Follow $module/guide.md. No ready files are for this shell: read it first and write the widgets.",
    "${lookOf(match)} The user has agreed, do not wait for an answer, nobody reads questions.",
    "The user's own changes stay as they are. Leave a removal note as the guide says.",
    "You cannot start the shell here, so the checks that need it are done later. Stop when the files are in place.",
).joinToString("\n", postfix = "\n")

/** For an agent the user starts in a terminal, where it can ask. */
internal fun handedPrompt(found: FoundShell, module: Path, match: Boolean): String = listOf(
    "Connect the Fresence widgets to my desktop shell. The module is $module." + found.folder?.let { " The shell is $it." }.orEmpty(),
    found.ready?.let { guides(it, module) } ?: "Read $module/guide.md first and follow it.",
    "${lookOf(match)} My own changes stay as they are.",
    "Look at my shell, name the files you will touch and wait for my answer. Leave a removal note as the guide says.",
    "Work on the samples in $module/samples: do not run `fresence get` or `fresence watch` and do not screenshot live cards.",
).joinToString("\n")

internal fun removalPrompt(found: FoundShell, module: Path, files: List<String>): String = listOfNotNull(
    "Take the Fresence widgets out of my desktop shell. The module they use is $module." + found.folder?.let { " The shell is $it." }.orEmpty(),
    found.ready?.let { "${it.directory}/ready.md says what was added and how it is removed." } ?: "The removal note beside the widgets says what was added.",
    files.takeIf { it.isNotEmpty() }?.let { "I have edited the same lines since in ${it.joinToString()}." },
    "My own changes stay as they are. Name the files you will touch and wait for my answer.",
).joinToString("\n")
