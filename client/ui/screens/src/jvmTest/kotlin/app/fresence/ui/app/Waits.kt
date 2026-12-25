package app.fresence.ui.app

// Compose waits 1 s of real time by default, too short when test forks and other builds share the CPU.
const val UI_WAIT_MS = 10_000L
