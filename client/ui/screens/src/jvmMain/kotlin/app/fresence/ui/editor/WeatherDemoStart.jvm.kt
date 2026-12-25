package app.fresence.ui.editor

private const val ROW_PROPERTY = "fresence.weather-demo-row"
private const val HOLD_PROPERTY = "fresence.weather-demo-hold"

internal actual fun weatherDemoStart() = WeatherDemoStart(
    row = System.getProperty(ROW_PROPERTY)?.toIntOrNull(),
    hold = System.getProperty(HOLD_PROPERTY).toBoolean(),
)
