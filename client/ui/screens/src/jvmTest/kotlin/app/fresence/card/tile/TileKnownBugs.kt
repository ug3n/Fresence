@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

internal class KnownTileBug(val found: String, val reason: String, val fontScales: Set<Float>, val cases: Regex, val problem: Regex)

private val AllScales = setOf(1f, 1.3f, 2f)

internal val KnownRegistryBugs = listOf(
    KnownTileBug(
        "2026-12-14",
        "season tile 1x1 (not offered by the editor) on clover and heart cuts the day count and its unit",
        AllScales,
        Regex("""^season/-/\w+ 1x1 (clover|heart) """),
        Regex("""^season/-/\w+ 1x1 (clover|heart) .*"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "sleep ring 1x1 on a cookie cuts its caption once the data is stale or maximal",
        AllScales,
        Regex("""^measure/sleep/ring 1x1 cookie """),
        Regex("""^measure/sleep/ring 1x1 cookie .*"Sleep" is cut"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "battery 1x1 on a heart cuts the percent when squeezed by 8 dp",
        AllScales,
        Regex("""^battery/-/- 1x1 heart """),
        Regex("""^battery/-/- 1x1 heart .* -8dp: .* is cut"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "long app name on dial, figure and timer 3x1 and 4x1 is cut at font 2 and a squeeze of 8 dp",
        setOf(2f),
        Regex("""^measure/app/\w+ [34]x1 rounded """),
        Regex("""^measure/app/\w+ [34]x1 rounded .* -8dp: .* is cut"""),
    ),
)

internal val KnownMatrixBugs = listOf(
    KnownTileBug(
        "2026-12-14",
        "four-digit day count on a cookie date tile is cut at font 1.3 and 2 once the floor is 8.5 sp",
        setOf(1.3f, 2f),
        Regex("""^measure/\w+/clock 1x1 cookie "date, 4 digit days""""),
        Regex("""^measure/\w+/clock 1x1 cookie "date, 4 digit days": .* is cut"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "vinyl 2x2 on a circle or cookie drops the disc at font 2",
        setOf(2f),
        Regex("""^media/-/vinyl 2x2 (circle|cookie) """),
        Regex("""^media/-/vinyl 2x2 (circle|cookie) .*slot disc never drops"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "day clock 2x1 cuts the member time at font 2",
        setOf(2f),
        Regex("""^clock/-/day 2x1 rounded """),
        Regex("""^clock/-/day 2x1 rounded .*slot time .* is cut"""),
    ),
    KnownTileBug(
        "2026-12-14",
        "flight 4x1 with a named route drops the route and the number at font 2",
        setOf(2f),
        Regex("""^flight/-/named 4x1 rounded """),
        Regex("""^flight/-/named 4x1 rounded .*slot (route|number) never drops"""),
    ),
)

internal val KnownWorstStringBugs = listOf(
    KnownTileBug(
        "2026-12-19",
        "flight headline on 2x1 and 4x1 cannot hold an expanded status text at the floor",
        setOf(1f, LARGE),
        Regex("""^flight/-/\S+ [24]x1 """),
        Regex("""^flight/-/\S+ [24]x1 .*: slot headline cannot hold"""),
    ),
    KnownTileBug(
        "2026-12-19",
        "weather temp 1x1 cannot hold an expanded missing-data caption at the floor",
        setOf(1f, LARGE),
        Regex("""^weather/-/temp 1x1 """),
        Regex("""^weather/-/temp 1x1 .*: slot missing cannot hold"""),
    ),
    KnownTileBug(
        "2026-12-19",
        "disk ring 2x1 cannot hold an expanded unit at the floor",
        setOf(1f, LARGE),
        Regex("""^measure/disk/ring 2x1 """),
        Regex("""^measure/disk/ring 2x1 .*: slot unit cannot hold"""),
    ),
    KnownTileBug(
        "2026-12-19",
        "clock 1x1 cookie cannot hold its value at the 8.5 sp floor on a large font",
        setOf(LARGE),
        Regex("""^measure/\w+/clock 1x1 """),
        Regex("""^measure/\w+/clock 1x1 .*: slot value cannot hold"""),
    ),
)

private const val LARGE = 1.3f

internal fun List<String>.withoutKnown(
    known: List<KnownTileBug>,
    fontScale: Float,
    allNames: Collection<String>,
    checkedNames: Collection<String>,
): List<String> {
    val applicable = known.filter { fontScale in it.fontScales }
    val unexplained = filter { problem -> applicable.none { it.problem.containsMatchIn(problem) } }
    val checked = checkedNames.toSet()
    fun wholeBugChecked(bug: KnownTileBug) = allNames.filter { bug.cases.containsMatchIn(it) }.let { named -> named.isNotEmpty() && checked.containsAll(named) }
    val gone = applicable.filter { bug -> none { bug.problem.containsMatchIn(it) } && wholeBugChecked(bug) }
        .map { "known tile bug no longer reproduces at font $fontScale, remove it: ${it.found} ${it.reason}" }
    return unexplained + gone
}
