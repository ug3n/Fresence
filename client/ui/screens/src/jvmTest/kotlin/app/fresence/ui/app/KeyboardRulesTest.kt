package app.fresence.ui.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.runComposeUiTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

private val TextFieldCall = Regex("""\b(OutlinedTextField|TextField|BasicTextField)\(""")
private val DialogCall = Regex("""(?<!fun )\b(FresenceDialog|DatePickerDialog)\(""")
private val EnterHandling = Regex("""keyboardActions\s*=|onPreviewKeyEvent|onKeyEvent|ImeAction\.Next""")
private val FunctionStart = Regex("""(?m)^(?:[a-z]+\s+)*fun\s+(?:<[^>]*>\s*)?(?:\w+\.)?(\w+)\(""")

private val FieldsWithoutFocus = mapOf(
    "UrlField" to "editor panel form, focus would jump on every widget selection",
    "NoteField" to "optional field below the link and name of the place add screen, the keyboard would cover the map",
    "ChessUserField" to "editor panel form",
    "TextFields" to "editor panel form",
    "NumberFields" to "editor panel form",
    "AirportField" to "editor panel form",
    "IntervalField" to "editor panel form",
    "InlineField" to "editor panel form, shared by the boxes of the panel",
    "CardNameField" to "onboarding name step, the phone keyboard would cover the card",
    "AddRule" to "always on the hide settings screen, not opened by the user",
    "AppPicker" to "the list is the content, the keyboard would cover half of it; search is optional",
    "EffectRow" to "dev haptics lab",
    "TimeField" to "optional time under the name field of a shared item, the name takes focus",
    "SharedInlineField" to "shared field wrapper, the caller passes focusRequester on the first field",
    "TimeTextField" to "optional place and custom minutes fields of the Time form, the title takes focus",
    "PollsOptionTile" to "poll option fields, the title field above takes focus",
    "AskField" to "the tile and the ready ideas are the content of the Tile Factory, the keyboard would cover them",
    "AddEntry" to "inline add field of an opened list, focus would raise the keyboard on every open",
    "KeyField" to "the steps of the key sheet are read first, the keyboard would cover them",
)

private val SheetCall = Regex("""\bFresenceSheet\(""")
private val BareFocusRequest = Regex("""LaunchedEffect\([^)]*\)\s*\{\s*\w+\.requestFocus\(\)""")
private val RawKeyboardInsets =
    Regex("""\bsafeDrawing\b|\bsafeDrawingPadding\(|\bsafeContent|\bimePadding\(|\bWindowInsets\.ime\b|BottomSheetDefaults\.windowInsets""")
private val FollowsTheKeyboard = Regex("""\bsteadyKeyboard\(|\bsafeDrawingAboveKeyboard\b|\bkeyboardInsets\(""")

private val SheetsWithFieldElsewhere = setOf("CitySheet", "DeviceSheetLayer", "FeedbackSheet", "KeySheetHost", "ListsCreateSheet", "ListsOpenSheet", "TimeForm")

private val FilesThatFollowTheKeyboard = mapOf(
    "CatRoom.kt" to "asks only whether the keyboard is out, inside a snapshotFlow; nothing is laid out by it",
    "Common.kt" to "the sheet itself, follows the keyboard only with withKeyboard",
    "Keyboard.kt" to "the helpers that leave the keyboard out, steady it and fit a sheet above it",
    "Notice.kt" to "notices ride above the keyboard",
    "Hide.kt" to "settings screen with its own field",
    "LinkScanScreens.kt" to "the page for a pasted code keeps its field above the keyboard",
    "EditorScreen.kt" to "the editor area fits above the keyboard on purpose",
    "FactoryScreen.kt" to "the ask field sits at the foot of the page above the keyboard, the tile over it takes what is left",
    "HoldMenuFrame.kt" to "the menu lifts by the keyboard overlap, the layout behind keeps its size",
    "StickerEditor.kt" to "the editor sheet lifts above the keyboard with its text field",
    "StickerPhoneEditor.kt" to "the paper takes the room left above the keyboard, the buttons ride on it",
)

@OptIn(ExperimentalTestApi::class)
class KeyboardRulesTest {
    private val ui = inUiModules("src/commonMain/kotlin/app/fresence")

    private class Call(val file: File, val line: Int, val function: String, val text: String) {
        override fun toString() = "${file.path}:$line in $function"
    }

    private fun calls(pattern: Regex): List<Call> = ui.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" } }.flatMap { file ->
        val source = file.readText()
        pattern.findAll(source).map { match ->
            val open = match.range.last
            var depth = 0
            var end = open
            while (end < source.length) {
                when (source[end]) {
                    '(' -> depth++
                    ')' -> if (--depth == 0) break
                }
                end++
            }
            val function = FunctionStart.findAll(source.substring(0, match.range.first)).lastOrNull()?.groupValues?.get(1).orEmpty()
            Call(file, source.substring(0, match.range.first).count { it == '\n' } + 1, function, source.substring(open, end + 1))
        }
    }.toList()

    @Test
    fun enterInEveryTextFieldDoesSomething() {
        assertEquals(
            emptyList(),
            calls(TextFieldCall).filterNot { EnterHandling.containsMatchIn(it.text) }.map { it.toString() },
            "give the field keyboardActions with ImeAction.Done: submit the form, or leaveOnDone() for a live field",
        )
    }

    @Test
    fun anOpenedInputTakesFocus() {
        val unfocused = calls(TextFieldCall).groupBy { it.file to it.function }
            .filterKeys { (_, function) -> function !in FieldsWithoutFocus }
            .filterValues { fields -> fields.none { "focusRequester" in it.text } }
            .values.map { it.first().toString() }
        assertEquals(emptyList(), unfocused, "Modifier.focusRequester(rememberFocusOnShow()) on the first field, or a reason in FieldsWithoutFocus")
    }

    private fun sources(): List<File> = ui.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" } }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aSheetWithAFieldFollowsTheKeyboardAndOthersStayPut() {
        val fieldHolders = calls(TextFieldCall).map { it.file to it.function }.toSet()
        val missing = calls(SheetCall)
            .filter { (it.file to it.function) in fieldHolders || it.function in SheetsWithFieldElsewhere }
            .filterNot { "withKeyboard = true" in it.text }
        assertEquals(emptyList(), missing.map { it.toString() }, "a sheet with its own field passes withKeyboard = true, else the keyboard hides the field")
        val unneeded = calls(SheetCall).filter { "withKeyboard = true" in it.text }
            .filterNot { (it.file to it.function) in fieldHolders || it.function in SheetsWithFieldElsewhere }
        assertEquals(
            emptyList(),
            unneeded.map {
                it.toString()
            },
            "a sheet without a field must not follow the keyboard: it rides up under the dialog that opens one",
        )
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun layersReadKeyboardInsetsOnPurposeOnly() {
        val raw = sources().filter { !it.name.startsWith("Keyboard.") && RawKeyboardInsets.containsMatchIn(it.readText()) }.map { it.path }
        assertEquals(
            emptyList(),
            raw,
            "the system reports the keyboard open for a frame before it slides in: use steadyKeyboard() or WindowInsets.safeDrawingAboveKeyboard to follow it, WindowInsets.safeDrawingWithoutKeyboard to stay put",
        )
        val unlisted = sources().filter { FollowsTheKeyboard.containsMatchIn(it.readText()) }.map { it.name }.distinct()
            .filterNot { it in FilesThatFollowTheKeyboard }
        assertEquals(
            emptyList(),
            unlisted,
            "a layer that follows the keyboard is measured on every frame of its slide: use WindowInsets.safeDrawingWithoutKeyboard, or list the file in FilesThatFollowTheKeyboard with a reason",
        )
        val stale = FilesThatFollowTheKeyboard.keys.filter { name -> sources().none { it.name == name && FollowsTheKeyboard.containsMatchIn(it.readText()) } }
        assertEquals(emptyList(), stale, "no longer reads keyboard insets: remove it from FilesThatFollowTheKeyboard")
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aFieldTakesFocusAfterTheFirstFrame() {
        val bare = sources().filter { TextFieldCall.containsMatchIn(it.readText()) && BareFocusRequest.containsMatchIn(it.readText()) }
        assertEquals(
            emptyList(),
            bare.map {
                it.path
            },
            "requestFocus in a bare LaunchedEffect opens the keyboard in the frame the layer appears: use rememberFocusOnShow()",
        )
    }

    @Test
    fun enterInEveryDialogRunsItsMainAction() {
        assertEquals(
            emptyList(),
            calls(DialogCall).filterNot { "rememberFocusOnShow" in it.text }.map { it.toString() },
            "focus the text field or the confirm button with rememberFocusOnShow()",
        )
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun enterConfirmsAConfirmDialog() = runComposeUiTest {
        var confirmed = false
        setContent {
            MaterialTheme {
                WithRunner { ConfirmDialog("Remove the pack?", "It goes for everyone", "Remove", onConfirm = { confirmed = true }, onDismiss = {}) }
            }
        }
        waitForIdle()
        onNodeWithText("Remove").assertIsFocused()
        onNodeWithText("Remove").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(true, confirmed)
    }
}
