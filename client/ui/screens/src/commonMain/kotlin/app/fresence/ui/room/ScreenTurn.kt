package app.fresence.ui.room

import androidx.compose.runtime.Composable

enum class ScreenTurn { FREE, HELD, PORTRAIT }

@Composable
internal expect fun KeepScreenTurn(turn: ScreenTurn)
