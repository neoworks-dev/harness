// What the agents cost, as the page shows it. The daemon sums the usage events (spend.get); this
// is the reading of its answer: the money as text, the days as a bar chart's data, and the few
// numbers over the chart.
package dev.neoworks.neo.spend

import dev.neoworks.neo.protocol.Spend
import dev.neoworks.neo.protocol.SpendDay
import dev.neoworks.neo.protocol.SpendHarness
import dev.neoworks.neo.protocol.SpendProject
import dev.neoworks.neo.protocol.UiNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.util.TimeZone

/** How many days the page asks for. */
const val SPEND_DAYS = 30

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** US dollars as the page writes them: $12.40, and <$0.01 for what is too small to show. */
fun money(cost: Double): String = when {
    cost <= 0.0 -> "$0"
    cost < 0.005 -> "<$0.01"
    cost >= 1000 -> String.format(Locale.US, "$%,.0f", cost)
    else -> String.format(Locale.US, "$%.2f", cost)
}

/** "2026-12-08" as "Dec 8"; what isn't a day is returned as it is. */
fun dayLabel(day: String): String {
    val parts = day.split('-')
    val month = parts.getOrNull(1)?.toIntOrNull()?.let { MONTHS.getOrNull(it - 1) }
    val date = parts.getOrNull(2)?.toIntOrNull()
    return if (month == null || date == null) day else "$month $date"
}

/** Where the phone's days begin: its offset from UTC in minutes, east positive. */
fun utcOffsetMinutes(now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Int =
    zone.getOffset(now) / 60_000

/**
 * Several computers' answers as one: the days added up (every day of any, oldest first), the
 * projects and harnesses summed by name, biggest first. Two computers' same folder is one project.
 */
fun mergeSpend(answers: List<Spend>): Spend {
    if (answers.size == 1) return answers[0]
    val days = answers.flatMap { it.days }.groupBy { it.day }
        .map { (day, list) -> SpendDay(day, list.sumOf { it.cost }) }
        .sortedBy { it.day }
    val projects = answers.flatMap { it.projects }.groupBy { it.cwd }
        .map { (cwd, list) -> SpendProject(cwd, list.sumOf { it.cost }, list.sumOf { it.sessions }) }
        .sortedByDescending { it.cost }
    val harnesses = answers.flatMap { it.harnesses }.groupBy { it.harness }
        .map { (harness, list) -> SpendHarness(harness, list.sumOf { it.cost }) }
        .sortedByDescending { it.cost }
    return Spend(answers.sumOf { it.total }, days, projects, harnesses)
}

/** The numbers over the chart. */
data class Overview(val total: Double, val today: Double, val week: Double, val perDay: Double)

fun overview(spend: Spend): Overview {
    val days = spend.days
    return Overview(
        total = spend.total,
        today = days.lastOrNull()?.cost ?: 0.0,
        week = days.takeLast(7).sumOf { it.cost },
        perDay = if (days.isEmpty()) 0.0 else spend.total / days.size,
    )
}

/** The days as the data of the bar chart the neoui renderer draws: one series, a label per day. */
fun chartNode(days: List<SpendDay>): UiNode = UiNode(
    component = "BarChart",
    props = JsonObject(
        mapOf(
            "labels" to JsonArray(days.map { JsonPrimitive(dayLabel(it.day)) }),
            "series" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "component" to JsonPrimitive("Series"),
                            "name" to JsonPrimitive("Spent"),
                            "values" to JsonArray(days.map { JsonPrimitive(it.cost) }),
                        ),
                    ),
                ),
            ),
        ),
    ),
)

/** How much of the biggest [cost] is, from 0 to 1, for a bar under a list's row. */
fun share(cost: Double, biggest: Double): Float =
    if (biggest <= 0.0) 0f else (cost / biggest).toFloat().coerceIn(0f, 1f)
