package app.fresence.ui.layer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.toSize
import app.fresence.ui.LocalPageContext
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.uikit.BackHandler
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.keyboardIsOpen
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.stringResource

// Compose keeps a field focused under a touch elsewhere on the page, so the page ends the edit itself. A tap that
// ends it does not reach the card under it; a right click or a long press opens the hold menu there.
@Stable
internal class NameField {
    internal var page: LayoutCoordinates? = null
    internal var field: LayoutCoordinates? = null
    internal var leave: () -> Unit = {}
    var focused by mutableStateOf(false)
        internal set
    var saving by mutableStateOf<String?>(null)
        internal set

    fun finish() {
        if (focused) leave()
    }

    /** The typed name from the moment it is saved until the model or a [failure] answers. */
    @Composable
    fun shown(name: String, failure: Any? = null): String {
        LaunchedEffect(name) { saving = null }
        LaunchedEffect(failure) { if (failure != null) saving = null }
        return saving ?: name
    }

    fun outside(touch: Offset): Boolean {
        val page = page?.takeIf { it.isAttached } ?: return false
        val field = field?.takeIf { focused && it.isAttached } ?: return false
        return !Rect(page.localPositionOf(field, Offset.Zero), field.size.toSize()).contains(touch)
    }
}

internal fun Modifier.endsRenameOnTouchOutside(name: NameField, focus: FocusManager): Modifier = onGloballyPositioned { name.page = it }
    .pointerInput(name, focus) {
        awaitEachGesture {
            val down = awaitAnyButtonPress()
            if (name.outside(down.position)) {
                down.consume()
                focus.clearFocus()
            }
        }
    }

// awaitFirstDown does not see a secondary-button press on desktop.
private suspend fun AwaitPointerEventScope.awaitAnyButtonPress(): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.type == PointerEventType.Press) return event.changes.first()
    }
}

private val EnterKeys = setOf(Key.Enter, Key.NumPadEnter)

private fun Modifier.nameKeys(onEnter: () -> Unit, onEscape: () -> Unit): Modifier = onPreviewKeyEvent {
    if (it.key in EnterKeys && it.type == KeyEventType.KeyDown) onEnter()
    it.key in EnterKeys
}.onKeyEvent {
    if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) onEscape()
    it.key == Key.Escape || it.key == Key.Spacebar
}

@Composable
internal fun OnKeyboardClose(onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val keyboard = keyboardIsOpen()
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(keyboard) {
        if (keyboard) {
            seen = true
        } else if (seen) {
            close()
        }
    }
}

/** A name edited where it stands. Every way out but Escape and back takes the focus away, and losing it saves. */
@Composable
internal fun NameInput(
    place: NameField,
    name: String,
    style: TextStyle,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    limit: Int = Int.MAX_VALUE,
    lines: Int = 1,
) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = LocalFocusManager.current
    val save by rememberUpdatedState(onSave)
    val leave = {
        place.focused = false
        val typed = text.text.trim()
        if (typed.isNotEmpty() && typed != name) place.saving = typed
        save(typed)
    }
    val cancel = {
        place.focused = false
        onCancel()
    }
    DisposableEffect(place) {
        place.leave = leave
        onDispose {
            place.leave = {}
            place.focused = false
        }
    }
    BackHandler(onBack = cancel)
    OnKeyboardClose { focus.clearFocus() }
    val requester = rememberFocusOnShow()
    val relayouts = LocalPageContext.current.relayouts
    var focusedIn by remember { mutableIntStateOf(0) }
    var moves by remember { mutableIntStateOf(0) }
    LaunchedEffect(moves) { if (moves > 0) requester.requestFocus() }
    var holdsFocus by remember { mutableStateOf(false) }
    // A field that kept its focus was not moved, so its next loss is the user leaving it.
    LaunchedEffect(relayouts()) { if (holdsFocus) focusedIn = relayouts() }
    BasicTextField(
        text,
        onValueChange = { text = it.copy(text = it.text.replace('\n', ' ').take(limit)) },
        modifier = modifier
            .focusRequester(requester)
            .onGloballyPositioned { place.field = it }
            .nameKeys(onEnter = { focus.clearFocus() }, onEscape = cancel)
            .onFocusChanged {
                holdsFocus = it.isFocused
                when {
                    it.isFocused -> {
                        place.focused = true
                        focusedIn = relayouts()
                    }
                    place.focused && focusedIn != relayouts() -> moves++
                    else -> place.finish()
                }
            },
        textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
        singleLine = lines == 1,
        maxLines = lines,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

@Composable
internal fun SaveNameButton(modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    val label = stringResource(Res.string.action_done)
    Tooltip(label, modifier) {
        IconButton(onClick = { focus.clearFocus() }, shapes = IconButtonDefaults.shapes()) {
            Symbol("check", contentDescription = label, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
