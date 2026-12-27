package app.fresence.ui.factory

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileSize
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_motion
import app.fresence.ui.resources.factory_now
import app.fresence.uikit.Haptic
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToLong

/** Knobs of the program, then the Motion switch of a program that can move by itself. */
@Composable
internal fun DetailsPanel(page: FactoryPage.Stage, events: FactoryEvents, modifier: Modifier = Modifier) {
    KnobList(page.knobs, page.preview.moves, page.living, events.onKnob, events.onMotion, modifier.verticalScroll(rememberScrollState()))
}

@Composable
internal fun KnobList(
    knobs: List<TileKnob>,
    moves: Boolean,
    living: Boolean?,
    onKnob: (String, KnobValue) -> Unit,
    onMotion: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (knob in knobs) {
            when (knob) {
                is TileKnob.Slider -> FatSlider(knob, { onKnob(knob.id, KnobValue.Amount(it)) })

                is TileKnob.Choice -> ChoiceRow(knob, { onKnob(knob.id, KnobValue.Word(it)) })

                is TileKnob.Switch -> SwitchRow(knob.label, knob.value, { onKnob(knob.id, KnobValue.Flag(it)) })
            }
        }
        if (moves) SwitchRow(stringResource(Res.string.factory_motion), living != false, onMotion)
    }
}

private fun TileKnob.Slider.snapped(raw: Float): Double {
    if (step <= 0.0) return raw.toDouble()
    return (min + ((raw - min) / step).roundToLong() * step).coerceIn(min, max)
}

private fun TileKnob.Slider.shown(): String {
    val rounded = (value * 100).roundToLong() / 100.0
    val number = if (rounded == rounded.roundToLong().toDouble()) rounded.roundToLong().toString() else rounded.toString()
    return number + unit
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FatSlider(knob: TileKnob.Slider, onValue: (Double) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val share = if (knob.max > knob.min) ((knob.value - knob.min) / (knob.max - knob.min)).toFloat().coerceIn(0f, 1f) else 0f
    val haptics = rememberHaptics()
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        Slider(
            value = knob.value.toFloat(),
            onValueChange = { raw ->
                val next = knob.snapped(raw)
                if (knob.step > 0.0 && next != knob.value) haptics.play(Haptic.SCRUB_STEP)
                onValue(next)
            },
            modifier = Modifier.fillMaxSize().semantics { contentDescription = knob.label },
            valueRange = knob.min.toFloat()..knob.max.toFloat(),
            thumb = { Box(Modifier.width(4.dp).height(56.dp).background(colors.primary, CircleShape)) },
            track = { FatTrack(share) },
        )
        SliderWords(knob, colors.onSurface, Modifier.drawWithContent { clipRect(left = size.width * share) { this@drawWithContent.drawContent() } })
        SliderWords(
            knob,
            colors.onSecondaryContainer,
            Modifier.drawWithContent { clipRect(right = size.width * share) { this@drawWithContent.drawContent() } },
        )
    }
}

@Composable
private fun FatTrack(share: Float) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(5.dp)) {
        val filled = share.coerceIn(0.02f, 0.98f)
        Box(Modifier.weight(filled).fillMaxSize().background(colors.secondaryContainer, RoundedCornerShape(18.dp, 5.dp, 5.dp, 18.dp)))
        Box(Modifier.weight(1f - filled).fillMaxSize().background(colors.surfaceContainerHighest, RoundedCornerShape(5.dp, 18.dp, 18.dp, 5.dp)))
    }
}

@Composable
private fun SliderWords(knob: TileKnob.Slider, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxSize().padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(knob.label, Modifier.weight(1f), color, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(knob.shown(), color = color, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

@Composable
private fun ChoiceRow(knob: TileKnob.Choice, onValue: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp)) {
        Text(knob.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SegmentedChoice(knob.options, knob.value, label = { it }, onSelect = onValue)
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onValue: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(colors.surfaceContainerHighest)
            .toggleable(on, role = Role.Switch) { next ->
                haptics.play(if (next) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
                onValue(next)
            }
            .padding(horizontal = 18.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Switch(on, onCheckedChange = null)
    }
}

@Composable
internal fun SizePanel(selected: TileSize, events: FactoryEvents, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (size in TILE_SIZES) {
            val on = size == selected
            val corner by animateDpAsState(if (on) 28.dp else 16.dp, Motion.panel(Dp.VisibilityThreshold), label = "sizeCorner")
            Box(
                Modifier.weight(1f).height(72.dp)
                    .graphicsLayer {
                        shape = RoundedCornerShape(corner)
                        clip = true
                    }
                    .background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh)
                    .selectable(on, role = Role.RadioButton) { events.onSize(size) }
                    .semantics { contentDescription = "${size.cols}x${size.rows}" },
                Alignment.Center,
            ) {
                Box(
                    Modifier.size(10.dp * size.cols, 10.dp * size.rows)
                        .background(if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, RoundedCornerShape(4.dp)),
                )
            }
        }
    }
}

@Composable
internal fun StatesPanel(states: List<String>, selected: String?, events: FactoryEvents, modifier: Modifier = Modifier) {
    val now = stringResource(Res.string.factory_now)
    SegmentedChoice(listOf<String?>(null) + states, selected, label = { it ?: now }, modifier = modifier.fillMaxWidth(), onSelect = events.onState)
}
