package app.fresence.desktop.linux

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.ui.input.backOnSideButton
import app.fresence.ui.input.onSideButtons
import java.awt.Component
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SCENE = 100
private const val ON_PAGER = 25
private const val BESIDE_PAGER = 75

private const val XTOOLKIT_BACK = 6
private const val XTOOLKIT_FORWARD = 7

class XToolkitSideButtonsTest {
    @Test
    fun mouseSideButtonsGoBackAndForwardUnderXToolkit() {
        var backs = 0
        val steps = mutableListOf<Int>()
        val owner = object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val image = ImageComposeScene(SCENE, SCENE) {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = { backs++ })
                Box(Modifier.fillMaxSize().backOnSideButton()) {
                    Box(Modifier.size((SCENE / 2).dp).onSideButtons { steps += it })
                }
            }
        }
        try {
            image.render()
            image.clickFromXToolkit(XTOOLKIT_BACK, ON_PAGER)
            image.clickFromXToolkit(XTOOLKIT_FORWARD, ON_PAGER)
            image.clickFromXToolkit(XTOOLKIT_BACK, BESIDE_PAGER)
            image.clickFromXToolkit(XTOOLKIT_FORWARD, BESIDE_PAGER)
            image.render()
        } finally {
            image.close()
        }

        assertEquals(listOf(-1, 1), steps)
        assertEquals(1, backs)
    }

    @Test
    fun aHeldSideButtonMovesItsMaskWithoutTouchingTheOtherButtons() {
        val held = InputEvent.BUTTON1_DOWN_MASK or InputEvent.getMaskForButton(XTOOLKIT_BACK)

        assertEquals(
            AwtButtons(MouseEvent.BUTTON1, InputEvent.BUTTON1_DOWN_MASK or InputEvent.getMaskForButton(4)),
            composeButtons(MouseEvent.BUTTON1, held),
        )
    }

    // Compose converts AWT events only inside its window, which needs a display: the same converter, on an offscreen scene.
    private fun ImageComposeScene.clickFromXToolkit(button: Int, at: Int) {
        val scene = ImageComposeScene::class.java.getDeclaredField("scene").apply { isAccessible = true }.get(this)
        val convert = Class.forName("androidx.compose.ui.scene.ComposeSceneMediator_desktopKt")
            .declaredMethods.single { it.name.startsWith("access\$onMouseEvent") }
        val position = Offset(at.toFloat(), at.toFloat()).packedValue
        val pressed = InputEvent.getMaskForButton(button)
        listOf(MouseEvent.MOUSE_PRESSED to pressed, MouseEvent.MOUSE_RELEASED to 0).forEach { (id, modifiers) ->
            convert.invoke(null, scene, position, awtEvent(id, composeButtons(button, modifiers), at))
        }
    }

    // A headless toolkit refuses to construct a button above 3, so the event only reports it.
    private fun awtEvent(id: Int, buttons: AwtButtons, at: Int): MouseEvent =
        object : MouseEvent(object : Component() {}, id, 0L, buttons.modifiers, at, at, at, at, 1, false, NOBUTTON) {
            override fun getButton() = buttons.button
        }
}
