package app.fresence.ui.splash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.modifier.ModifierLocalModifierNode
import androidx.compose.ui.modifier.modifierLocalMapOf
import androidx.compose.ui.modifier.modifierLocalOf
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import app.fresence.ui.platform.AppIcon
import app.fresence.uikit.awaitUntil
import kotlin.time.Duration.Companion.seconds

private val SplashWait = 5.seconds

@Immutable
class SplashFrame(val iconInWindow: Rect, val background: Color, val ink: Color)

fun landsTheSplash(launchShown: Boolean, icon: AppIcon?, animates: Boolean): Boolean = !launchShown && icon == AppIcon.RINGS && animates

internal sealed interface LandingPhase {
    data object UnderSplash : LandingPhase
    data class Held(val frame: SplashFrame) : LandingPhase
    data class Flying(val frame: SplashFrame) : LandingPhase
    data class Fading(val frame: SplashFrame) : LandingPhase
    data class Waving(val frame: SplashFrame) : LandingPhase
    data object Gone : LandingPhase
}

internal sealed interface LandingEvent {
    data class Splash(val frame: SplashFrame) : LandingEvent
    data class TakeOff(val placed: Boolean) : LandingEvent
    data object Expired : LandingEvent
    data object Touch : LandingEvent
    data object Finished : LandingEvent
}

internal fun LandingPhase.on(event: LandingEvent): LandingPhase = when (this) {
    LandingPhase.UnderSplash -> underSplash(event)
    is LandingPhase.Held -> held(event)
    is LandingPhase.Flying -> flying(event)
    is LandingPhase.Fading, is LandingPhase.Waving -> leaving(event)
    LandingPhase.Gone -> this
}

private fun LandingPhase.underSplash(event: LandingEvent): LandingPhase = when (event) {
    is LandingEvent.Splash -> LandingPhase.Held(event.frame)
    LandingEvent.Expired -> LandingPhase.Gone
    is LandingEvent.TakeOff, LandingEvent.Touch, LandingEvent.Finished -> this
}

private fun LandingPhase.Held.held(event: LandingEvent): LandingPhase = when (event) {
    is LandingEvent.TakeOff -> if (event.placed) LandingPhase.Flying(frame) else LandingPhase.Fading(frame)
    LandingEvent.Expired -> LandingPhase.Fading(frame)
    LandingEvent.Touch -> LandingPhase.Gone
    is LandingEvent.Splash, LandingEvent.Finished -> this
}

private fun LandingPhase.Flying.flying(event: LandingEvent): LandingPhase = when (event) {
    LandingEvent.Finished -> LandingPhase.Waving(frame)
    LandingEvent.Touch -> LandingPhase.Gone
    is LandingEvent.Splash, is LandingEvent.TakeOff, LandingEvent.Expired -> this
}

private fun LandingPhase.leaving(event: LandingEvent): LandingPhase = when (event) {
    LandingEvent.Finished, LandingEvent.Touch -> LandingPhase.Gone
    is LandingEvent.Splash, is LandingEvent.TakeOff, LandingEvent.Expired -> this
}

@Stable
class SplashLanding(internal val expected: SplashFrame? = null) {
    internal var phase: LandingPhase by mutableStateOf(LandingPhase.UnderSplash)
        private set

    internal val covering by derivedStateOf {
        phase.let { it == LandingPhase.UnderSplash || it is LandingPhase.Held || it is LandingPhase.Flying }
    }

    internal var avatar: LayoutCoordinates? = null
    internal var letter: @Composable () -> Unit = {}
    private var onDrawn: (() -> Unit)? = null

    fun hold(frame: SplashFrame, onDrawn: () -> Unit): Boolean {
        on(LandingEvent.Splash(frame))
        if (phase !is LandingPhase.Held) return false
        this.onDrawn = onDrawn
        return true
    }

    internal fun on(event: LandingEvent) {
        phase = phase.on(event)
    }

    internal fun drawn() {
        onDrawn?.invoke()
        onDrawn = null
    }

    internal suspend fun awaitCover() {
        awaitUntil(SplashWait) { phase != LandingPhase.UnderSplash }
    }

    internal fun takeOff() = on(LandingEvent.TakeOff(avatar?.isAttached == true))
}

private val ModifierLocalSplashLanding = modifierLocalOf<SplashLanding?> { null }

internal fun Modifier.splashLanding(landing: SplashLanding?): Modifier = this then ProvideSplashLanding(landing)

private data class ProvideSplashLanding(val landing: SplashLanding?) : ModifierNodeElement<ProvideSplashLandingNode>() {
    override fun create() = ProvideSplashLandingNode(landing)

    override fun update(node: ProvideSplashLandingNode) = node.provide(ModifierLocalSplashLanding, landing)

    override fun InspectorInfo.inspectableProperties() {
        name = "splashLanding"
    }
}

private class ProvideSplashLandingNode(landing: SplashLanding?) :
    Modifier.Node(),
    ModifierLocalModifierNode {
    override val providedValues = modifierLocalMapOf(ModifierLocalSplashLanding to landing)
}

// A modifierLocalConsumer reports null and then the value again on every new lambda, which loops a caller that keeps it in state.
internal fun Modifier.findSplashLanding(found: (SplashLanding?) -> Unit): Modifier = this then FindSplashLanding(found)

private data class FindSplashLanding(val found: (SplashLanding?) -> Unit) : ModifierNodeElement<FindSplashLandingNode>() {
    override fun create() = FindSplashLandingNode(found)

    override fun update(node: FindSplashLandingNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "findSplashLanding"
    }
}

private class FindSplashLandingNode(private val found: (SplashLanding?) -> Unit) :
    Modifier.Node(),
    ModifierLocalModifierNode {
    override fun onAttach() = found(ModifierLocalSplashLanding.current)
}

// The avatar the letter flies to. It stays undrawn until the landing: one letter on screen.
internal fun Modifier.landingPlace(landing: SplashLanding?, letter: @Composable () -> Unit): Modifier = if (landing == null) {
    this
} else {
    onGloballyPositioned {
        landing.avatar = it
        landing.letter = letter
    }.graphicsLayer { alpha = if (landing.covering) 0f else 1f }
}
