package app.fresence.widget

import app.fresence.demo.withSceneTiles
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_pick_regular

internal val widgetDemos = listOf(WidgetDemo("demo", Res.string.demo_pick_regular) { now -> regularModel(now).withSceneTiles(now) })
