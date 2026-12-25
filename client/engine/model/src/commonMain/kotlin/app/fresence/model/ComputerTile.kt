package app.fresence.model

import fresence.content.v1.ComputerTile

enum class ComputerIssue { NoDevice, Count, Unknown, Duplicate, Order }

val computerElements: List<String> = listOf("cpu", "memory", "disk")

private const val MIN_ELEMENTS = 2

// What is wrong with a computer widget, or null: a device, and two or three of cpu, memory and disk,
// each once, in that order.
fun computerIssue(tile: ComputerTile): ComputerIssue? {
    val ids = tile.elements
    return when {
        tile.device.size == 0 -> ComputerIssue.NoDevice
        ids.size < MIN_ELEMENTS || ids.size > computerElements.size -> ComputerIssue.Count
        ids.any { it !in computerElements } -> ComputerIssue.Unknown
        ids.toSet().size != ids.size -> ComputerIssue.Duplicate
        ids != ids.sortedBy(computerElements::indexOf) -> ComputerIssue.Order
        else -> null
    }
}
