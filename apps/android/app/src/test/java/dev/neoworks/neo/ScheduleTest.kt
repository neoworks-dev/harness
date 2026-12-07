package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.ScheduledPrompt
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.schedule.inMinutes
import dev.neoworks.neo.schedule.nextClock
import dev.neoworks.neo.schedule.tomorrowAt
import dev.neoworks.neo.schedule.whenLabel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ScheduleTest {
    private val zone = TimeZone.getTimeZone("UTC")

    private fun at(day: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance(zone).apply {
        clear()
        set(2026, Calendar.DECEMBER, day, hour, minute)
    }.timeInMillis

    private fun prompt(at: Long?) = ScheduledPrompt("p", "s", "neo-android", "run the tests", at = at, afterTurn = if (at == null) true else null)

    @Test
    fun inHalfAnHourIsThirtyMinutesAhead() {
        assertEquals(at(8, 10, 30), inMinutes(30, at(8, 10)))
    }

    @Test
    fun tomorrowMorningIsTheNextDaysHourWhateverTheTimeNow() {
        assertEquals(at(9, 9), tomorrowAt(9, at(8, 0, 5), zone))
        assertEquals(at(9, 9), tomorrowAt(9, at(8, 23, 59), zone))
        // Over the end of the year.
        val newYear = Calendar.getInstance(zone).apply {
            clear()
            set(2027, Calendar.JANUARY, 1, 9, 0)
        }.timeInMillis
        assertEquals(newYear, tomorrowAt(9, at(31, 12), zone))
    }

    @Test
    fun aTimeOfDayGoesTodayWhileItIsAheadAndTomorrowWhenItHasPassed() {
        assertEquals(at(8, 18, 30), nextClock(18, 30, at(8, 10), zone))
        assertEquals(at(9, 7, 15), nextClock(7, 15, at(8, 10), zone))
        // The minute it is now has passed.
        assertEquals(at(9, 10), nextClock(10, 0, at(8, 10), zone))
    }

    @Test
    fun aWaitingPromptIsToldByWhenItGoes() {
        val now = at(8, 10)
        assertEquals("When this turn ends", whenLabel(prompt(null), now, zone))
        assertEquals("Sending now", whenLabel(prompt(now - 1), now, zone))
        assertEquals("In 1 min", whenLabel(prompt(now + 10_000), now, zone))
        assertEquals("In 30 min", whenLabel(prompt(inMinutes(30, now)), now, zone))
        assertEquals("Today 18:05", whenLabel(prompt(at(8, 18, 5)), now, zone))
        assertEquals("Tomorrow 9:00", whenLabel(prompt(at(9, 9)), now, zone))
        // 2026-12-11 is a Friday.
        assertEquals("Fri 7:30", whenLabel(prompt(at(11, 7, 30)), now, zone))
        assertEquals("Dec 20 9:00", whenLabel(prompt(at(20, 9)), now, zone))
    }

    @Test
    fun theFramesCarryTheTimeOrTheTurnsEnd() {
        val later = Outgoing.scheduleAdd("1", "s", "hi", 1234L)["payload"]!!.jsonObject
        assertEquals(1234L, later["at"]!!.jsonPrimitive.long)
        assertNull(later["afterTurn"])
        val afterTurn: JsonObject = Outgoing.scheduleAdd("2", "s", "hi", null)["payload"]!!.jsonObject
        assertNull(afterTurn["at"])
        assertEquals(true, afterTurn["afterTurn"]!!.jsonPrimitive.boolean)
        assertEquals("p1", Outgoing.scheduleCancel("3", "p1")["payload"]!!.jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun theDaemonsAnswersAndInfoAreRead() {
        val added = Incoming.parse(
            """{"topic":"schedule.added","id":"a1","payload":{"id":"p1","session":"s","app":"neo-android","text":"hi","at":99,"createdAt":5}}""",
        ) as Incoming.ScheduleAdded
        assertEquals("a1", added.replyTo)
        assertEquals(99L, added.prompt.at)
        val info = Incoming.parse(
            """{"topic":"session.changed","payload":{"id":"s","cwd":"/w","createdAt":1,"lastActivity":2,"lastSeq":3,"state":"idle",""" +
                """"scheduled":[{"id":"p2","session":"s","app":"x","text":"later","afterTurn":true,"createdAt":6}]}}""",
        ) as Incoming.SessionChanged
        assertEquals(true, info.session.scheduled?.single()?.afterTurn)
        assertNull(SessionInfo(id = "s", cwd = "/w", createdAt = 0, lastActivity = 0, lastSeq = 0, state = "idle").scheduled)
    }
}
