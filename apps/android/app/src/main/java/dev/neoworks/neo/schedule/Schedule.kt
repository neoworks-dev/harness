// Prompts sent later (schedule.add): the times the sheet offers, and how a waiting one is told.
// The daemon keeps the prompt and sends it; the phone only picks the time and shows what waits.
package dev.neoworks.neo.schedule

import dev.neoworks.neo.protocol.ScheduledPrompt
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToLong

/** "In 30 min". */
const val SOON_MINUTES = 30

/** "Tomorrow 9:00". */
const val MORNING_HOUR = 9

private const val MINUTE_MS = 60_000L
private const val DAY_MS = 86_400_000L

private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** [minutes] from [now]. */
fun inMinutes(minutes: Int, now: Long): Long = now + minutes * MINUTE_MS

private fun calendar(time: Long, zone: TimeZone): Calendar =
    Calendar.getInstance(zone).apply { timeInMillis = time }

/** Tomorrow at [hour]:00 on the clock of [zone]. */
fun tomorrowAt(hour: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Long =
    calendar(now, zone).apply {
        add(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

/** The next time the clock shows [hour]:[minute]: today's if it is still ahead, else tomorrow's. */
fun nextClock(hour: Int, minute: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
    val at = calendar(now, zone).apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    if (at.timeInMillis <= now) at.add(Calendar.DAY_OF_MONTH, 1)
    return at.timeInMillis
}

private fun startOfDay(time: Long, zone: TimeZone): Long =
    calendar(time, zone).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

private fun clock(time: Long, zone: TimeZone): String {
    val c = calendar(time, zone)
    return "%d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
}

/**
 * When a waiting prompt goes, in a few words: the turn's end, minutes while it is close, else the
 * day (Today, Tomorrow, the weekday within the week, the date) and the time.
 */
fun whenLabel(prompt: ScheduledPrompt, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val at = prompt.at ?: return "When this turn ends"
    val ahead = at - now
    if (ahead <= 0) return "Sending now"
    if (ahead < 60 * MINUTE_MS) return "In ${ceil(ahead / MINUTE_MS.toDouble()).toInt()} min"
    // Whole days between the two dates; rounded, so a day that is 23 or 25 hours long counts once.
    val days = ((startOfDay(at, zone) - startOfDay(now, zone)) / DAY_MS.toDouble()).roundToLong()
    val time = clock(at, zone)
    val c = calendar(at, zone)
    return when {
        days <= 0L -> "Today $time"
        days == 1L -> "Tomorrow $time"
        days < 7L -> "${WEEKDAYS[c.get(Calendar.DAY_OF_WEEK) - 1]} $time"
        else -> "${MONTHS[c.get(Calendar.MONTH)]} ${c.get(Calendar.DAY_OF_MONTH)} $time"
    }
}
