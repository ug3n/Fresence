package app.fresence.desktop.tileagent

import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels

private val EFFORTS = listOf("low", "medium", "high", "xhigh", "max")

/** Aliases that Claude Code keeps on the newest model of each name; it has no command that lists them. */
internal val claudeModels = TileAgentModels(
    listOf("fable" to "Fable", "opus" to "Opus", "sonnet" to "Sonnet", "haiku" to "Haiku").map { (id, name) -> TileAgentModel(id, name, EFFORTS) },
    model = "sonnet",
    effort = "high",
)
