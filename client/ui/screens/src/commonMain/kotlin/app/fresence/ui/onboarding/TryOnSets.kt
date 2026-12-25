package app.fresence.ui.onboarding

import app.fresence.model.DeviceId
import app.fresence.ui.DESKTOP_SOURCE
import app.fresence.ui.onboarding.sample.Look
import app.fresence.ui.onboarding.sample.batteryTile
import app.fresence.ui.onboarding.sample.clockTile
import app.fresence.ui.onboarding.sample.computerTile
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.weatherTile
import app.fresence.ui.withSetIds
import fresence.content.v1.Color
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.OnMissing
import fresence.content.v1.Place
import fresence.content.v1.Widget

internal suspend fun tryOnLayouts(starter: StarterSet, device: DeviceId): List<Layout> = listOf(starter.layout(device)) + otherSets { at, color ->
    if (DESKTOP_SOURCE in starter.sources) computerTile(device, listOf(DESKTOP_SOURCE, "memory"), at, Look(color)) else batteryTile(device, at, Look(color))
}

private fun otherSets(deviceTile: (Place, Color) -> Widget): List<Layout> = listOf(
    Layout(
        row = listOf(weatherTile(place(0, 0, 4, 1), Look(form = Form.FORM_SUN))),
        detail = listOf(
            clockTile(place(0, 0, 2, 2), Look(form = Form.FORM_FACE)),
            weatherTile(place(2, 0, 2, 1), Look(form = Form.FORM_TEMP)),
            deviceTile(place(2, 1, 2, 1), Color.COLOR_PRIMARY_CONTAINER),
        ),
    ),
    Layout(
        row = listOf(
            clockTile(place(0, 0, 2, 1), Look(Color.COLOR_PRIMARY_CONTAINER, form = Form.FORM_CLOCK)),
            deviceTile(place(2, 0, 2, 1), Color.COLOR_TERTIARY_CONTAINER),
        ),
        detail = listOf(weatherTile(place(0, 0, 4, 2), Look(form = Form.FORM_SKY))),
    ),
    Layout(
        row = listOf(clockTile(place(0, 0, 4, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_CLOCK))),
        detail = listOf(
            weatherTile(place(0, 0, 2, 2), Look(form = Form.FORM_MOON)),
            weatherTile(place(2, 0, 2, 1), Look(form = Form.FORM_SKY)),
            deviceTile(place(2, 1, 2, 1), Color.COLOR_SECONDARY_CONTAINER),
        ),
    ),
).map { it.copy(row = it.row.dimmedWhenMissing(), detail = it.detail.dimmedWhenMissing()).withSetIds() }

private fun List<Widget>.dimmedWhenMissing() = map { it.copy(on_missing = OnMissing.ON_MISSING_DIM) }
