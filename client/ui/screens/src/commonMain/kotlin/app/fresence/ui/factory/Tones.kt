package app.fresence.ui.factory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.sceneColor
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileTone
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_tone_blue
import app.fresence.ui.resources.factory_tone_green
import app.fresence.ui.resources.factory_tone_orange
import app.fresence.ui.resources.factory_tone_own
import app.fresence.ui.resources.factory_tone_pink
import app.fresence.ui.resources.factory_tone_primary
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Scene
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

private val DRAWN_AFTER = 300.milliseconds
private const val FIRST_HUE = 285
private val TONE_GAP = 6.dp
private val LARGEST_TONE = 96.dp
private val TONE_CORNER = 18.dp
private val RING = 3.dp

/** The tile of `looks` in each tone, drawn once the user stops turning it; nothing for a program without tones. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal fun CustomTiles.toneScenes(looks: Flow<TileLook>): Flow<Map<TileTone, Scene>> = looks
    .map { it.copy(size = MadeTileSize, setup = it.setup.copy(tone = null, living = false)) }
    .distinctUntilChanged()
    .debounce(DRAWN_AFTER)
    .mapLatest { look ->
        if (!tilePreview(flowOf(look)).first { it.scene != null }.toned) return@mapLatest emptyMap()
        TileTone.Named.entries.associateWith { tone ->
            checkNotNull(tilePreview(flowOf(look.copy(setup = look.setup.copy(tone = tone)))).first { it.scene != null }.scene)
        }
    }

/** A null `selected` is the program's own tone, which the contract does not name. */
@Composable
internal fun TonePanel(selected: TileTone?, scenes: Map<TileTone, Scene>, events: FactoryEvents, modifier: Modifier = Modifier) {
    val hue = (selected as? TileTone.Hue)?.degrees
    var last by remember { mutableIntStateOf(hue ?: FIRST_HUE) }
    SideEffect { hue?.let { last = it } }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(TONE_GAP, Alignment.CenterHorizontally)) {
            val cell = Modifier.weight(1f, fill = false).widthIn(max = LARGEST_TONE)
            for (tone in TileTone.Named.entries) {
                ToneCell(stringResource(tone.label()), tone == selected, { events.onTone(tone) }, cell) { corner ->
                    FactoryTile(scenes[tone], Modifier.fillMaxSize(), corner, sceneColor("${tone.name.lowercase()}Container", MaterialTheme.colorScheme))
                }
            }
            ToneCell(stringResource(Res.string.factory_tone_own), hue != null, { if (hue == null) events.onTone(TileTone.Hue(last)) }, cell) { corner ->
                HueWheel(Modifier.fillMaxSize().clip(RoundedCornerShape(corner)))
            }
        }
        AnimatedVisibility(
            hue != null,
            enter = fadeIn(Motion.disclose()) + expandVertically(Motion.panel(IntSize.VisibilityThreshold)),
            exit =
            fadeOut(Motion.disclose()) + shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)),
        ) {
            HueSlider(hue ?: last, { events.onTone(TileTone.Hue(it)) }, Modifier.padding(top = 12.dp))
        }
    }
}

private fun TileTone.Named.label(): StringResource = when (this) {
    TileTone.Named.PRIMARY -> Res.string.factory_tone_primary
    TileTone.Named.ORANGE -> Res.string.factory_tone_orange
    TileTone.Named.GREEN -> Res.string.factory_tone_green
    TileTone.Named.BLUE -> Res.string.factory_tone_blue
    TileTone.Named.PINK -> Res.string.factory_tone_pink
}

@Composable
private fun ToneCell(words: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable (Dp) -> Unit) {
    val ring by animateDpAsState(if (on) RING else 0.dp, Motion.panel(Dp.VisibilityThreshold), label = "toneRing")
    Box(
        modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(TONE_CORNER))
            .then(if (ring > 0.dp) Modifier.border(ring, MaterialTheme.colorScheme.primary, RoundedCornerShape(TONE_CORNER)) else Modifier)
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = words }
            .padding(ring * 2),
    ) {
        content(TONE_CORNER - ring * 2)
    }
}
