package app.fresence.desktop.shell

private const val MAX_EDITS = 3000

/** Lines `oldStart` until `oldEnd` became lines `newStart` until `newEnd`. */
internal data class Hunk(val oldStart: Int, val oldEnd: Int, val newStart: Int, val newEnd: Int)

internal class Merged(val text: String, val complete: Boolean)

/** Takes the step from `before` to `after` out of `current`. Lines of that step that were edited since stay, and the merge is not complete. */
internal fun takenOut(before: String, after: String, current: String): Merged {
    val base = after.split('\n')
    val old = before.split('\n')
    val now = current.split('\n')
    val undo = hunks(base, old) ?: return Merged(current, complete = false)
    val edits = hunks(base, now) ?: return Merged(current, complete = false)
    val open = undo.filterNot { step -> edits.any { it.makes(step, now, old) } }
    val clean = open.filter { step -> edits.none { it.meets(step) } }
    val steps = (clean.map { it to old } + edits.map { it to now })
        .sortedWith(compareBy({ (hunk, _) -> hunk.oldStart }, { (hunk, _) -> hunk.oldEnd }))
    val lines = buildList {
        var at = 0
        for ((hunk, source) in steps) {
            addAll(base.subList(at, hunk.oldStart))
            addAll(source.subList(hunk.newStart, hunk.newEnd))
            at = hunk.oldEnd
        }
        addAll(base.subList(at, base.size))
    }
    return Merged(lines.joinToString("\n"), complete = clean.size == open.size)
}

/** The user took this step out by hand. */
private fun Hunk.makes(step: Hunk, now: List<String>, old: List<String>): Boolean =
    oldStart == step.oldStart && oldEnd == step.oldEnd && now.subList(newStart, newEnd) == old.subList(step.newStart, step.newEnd)

private val Hunk.insertsOnly get() = oldStart == oldEnd

private fun Hunk.meets(step: Hunk): Boolean = when {
    step.insertsOnly -> step.oldStart in oldStart..oldEnd
    insertsOnly -> oldStart > step.oldStart && oldStart < step.oldEnd
    else -> oldStart < step.oldEnd && step.oldStart < oldEnd
}

/** The shortest edit by Myers; null when the texts are too far apart to compare. */
internal fun hunks(old: List<String>, new: List<String>): List<Hunk>? {
    val head = old.zip(new).takeWhile { (a, b) -> a == b }.size
    val tail = old.drop(head).asReversed().zip(new.drop(head).asReversed()).takeWhile { (a, b) -> a == b }.size
    val a = old.subList(head, old.size - tail)
    val b = new.subList(head, new.size - tail)
    val rounds = reaches(a, b) ?: return null
    return joined(steps(rounds, a.size, b.size)).map { Hunk(it.oldStart + head, it.oldEnd + head, it.newStart + head, it.newEnd + head) }
}

/** Per number of edits, the furthest line of `a` reached on each diagonal; the last round reaches the end. */
private fun reaches(a: List<String>, b: List<String>): List<IntArray>? {
    val rounds = mutableListOf<IntArray>()
    var last = intArrayOf(0, 0, 0)
    for (edits in 0..minOf(a.size + b.size, MAX_EDITS)) {
        val reach = IntArray(2 * edits + 3)
        for (diagonal in -edits..edits step 2) {
            val x = afterEqualLines(a, b, afterEdit(last, edits, diagonal), diagonal)
            reach[diagonal + edits + 1] = x
            if (x >= a.size && x - diagonal >= b.size) return rounds + reach
        }
        rounds += reach
        last = reach
    }
    return null
}

private fun afterEdit(last: IntArray, edits: Int, diagonal: Int): Int {
    if (edits == 0) return 0
    val from = comesFrom(last, edits, diagonal)
    return if (from > diagonal) last[from + edits] else last[from + edits] + 1
}

private fun afterEqualLines(a: List<String>, b: List<String>, from: Int, diagonal: Int): Int {
    var x = from
    while (x < a.size && x - diagonal < b.size && a[x] == b[x - diagonal]) x++
    return x
}

/** The diagonal of the round before: the one above is an added line, the one below a dropped line. */
private fun comesFrom(last: IntArray, edits: Int, diagonal: Int): Int {
    val down = diagonal == -edits || (diagonal != edits && last[diagonal - 1 + edits] < last[diagonal + 1 + edits])
    return if (down) diagonal + 1 else diagonal - 1
}

private fun steps(rounds: List<IntArray>, oldSize: Int, newSize: Int): List<Hunk> = buildList {
    var x = oldSize
    var y = newSize
    for (edits in rounds.lastIndex downTo 1) {
        val last = rounds[edits - 1]
        val from = comesFrom(last, edits, x - y)
        val fromX = last[from + edits]
        val fromY = fromX - from
        add(if (from > x - y) Hunk(fromX, fromX, fromY, fromY + 1) else Hunk(fromX, fromX + 1, fromY, fromY))
        x = fromX
        y = fromY
    }
}.asReversed()

private fun joined(steps: List<Hunk>): List<Hunk> = steps.fold(emptyList()) { done, step ->
    val last = done.lastOrNull()
    if (last != null && last.oldEnd == step.oldStart && last.newEnd == step.newStart) {
        done.dropLast(1) + last.copy(oldEnd = step.oldEnd, newEnd = step.newEnd)
    } else {
        done + step
    }
}
