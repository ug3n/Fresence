package app.fresence.demo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.fresence.card.cat.CatAct
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.FresenceTheme

private val FromCorner = TransformOrigin(0f, 1f)
private val ItemHeight = 48.dp
private val ItemGap = 8.dp
private val ItemElevation = 3.dp

class DebugAction(val icon: String, val label: String, val run: () -> Unit)

@Composable
fun DebugPanelHost(
    dynamicColors: DynamicColors?,
    actions: List<DebugAction>,
    modifier: Modifier = Modifier,
    shown: Boolean = true,
    content: @Composable () -> Unit,
) {
    val cat = remember { RoomCat() }
    var open by remember { mutableStateOf(false) }
    var catLetIn by remember { mutableStateOf(false) }
    var catRefused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalRoomCat provides cat.takeIf { catLetIn }) {
        Box(modifier, propagateMinConstraints = true) {
            content()
            if (shown) {
                FresenceTheme(dynamicColors) {
                    Corner(
                        !open,
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(start = 12.dp, bottom = 6.dp),
                    ) {
                        CircleButton("bug_report", "Open the debug panel", size = 32.dp, iconSize = 16.dp) {
                            catLetIn = true
                            open = true
                        }
                    }
                    Corner(open, Modifier.safeDrawingPadding().padding(12.dp)) {
                        DebugMenu(
                            actions,
                            "no free tile in sight".takeIf { catRefused },
                            onPlay = { act ->
                                cat.sendAway()
                                catRefused = !cat.play(act)
                            },
                            onClose = { open = false },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Corner(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
        AnimatedVisibility(
            visible,
            enter = scaleIn(spatial, 0.6f, FromCorner) + fadeIn(effects),
            exit = scaleOut(spatial, 0.6f, FromCorner) + fadeOut(effects),
        ) { content() }
    }
}

@Composable
private fun CircleButton(
    icon: String,
    label: String,
    size: Dp,
    iconSize: Dp,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    onClick: () -> Unit,
) {
    Surface(shape = CircleShape, color = color, shadowElevation = ItemElevation) {
        Pressable(onClick = onClick, modifier = Modifier.size(size).clip(CircleShape), onClickLabel = label) {
            Symbol(icon, Modifier.align(Alignment.Center), size = iconSize, contentDescription = label)
        }
    }
}

// The first action sits next to the close button, where the thumb already is.
@Composable
private fun DebugMenu(actions: List<DebugAction>, note: String?, onPlay: (CatAct) -> Unit, onClose: () -> Unit) {
    var dragged by remember { mutableStateOf(Offset.Zero) }
    val movable = Modifier.offset { dragged.round() }.pointerInput(Unit) {
        detectDragGestures { change, by ->
            change.consume()
            dragged += by
        }
    }
    Column(movable, verticalArrangement = Arrangement.spacedBy(ItemGap)) {
        note?.let { Note(it) }
        CatRow(onPlay)
        actions.asReversed().forEach { action ->
            ActionPill(action) {
                action.run()
                onClose()
            }
        }
        CircleButton("close", "Close the debug panel", ItemHeight, iconSize = 22.dp, MaterialTheme.colorScheme.primary, onClose)
    }
}

@Composable
private fun Note(text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer, shadowElevation = ItemElevation) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CatRow(onPlay: (CatAct) -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = ItemElevation) {
        Row(Modifier.height(ItemHeight).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol("pets", size = 20.dp, contentDescription = "Room cat")
            CatAct.entries.forEach { act ->
                TextButton(
                    onClick = { onPlay(act) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
                    contentPadding = PaddingValues(horizontal = 9.dp),
                ) { Text(act.id.replaceFirstChar(Char::uppercase)) }
            }
        }
    }
}

@Composable
private fun ActionPill(action: DebugAction, onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.height(ItemHeight),
        colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer),
        elevation = ButtonDefaults.buttonElevation(ItemElevation),
    ) {
        Symbol(action.icon, size = 20.dp)
        Text(action.label, Modifier.padding(start = 8.dp))
    }
}
