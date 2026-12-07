package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Spend
import dev.neoworks.neo.protocol.SpendDay
import dev.neoworks.neo.spend.chartNode
import dev.neoworks.neo.spend.dayLabel
import dev.neoworks.neo.spend.money
import dev.neoworks.neo.spend.overview
import dev.neoworks.neo.spend.share
import dev.neoworks.neo.spend.utcOffsetMinutes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class SpendTest {
    @Test
    fun moneyIsWrittenInDollarsAndNeverRoundsToNothing() {
        assertEquals("$0", money(0.0))
        assertEquals("<$0.01", money(0.001))
        assertEquals("$0.42", money(0.419))
        assertEquals("$12.30", money(12.3))
        assertEquals("$1,235", money(1234.56))
    }

    @Test
    fun daysAreNamedByMonthAndDate() {
        assertEquals("Dec 8", dayLabel("2026-12-08"))
        assertEquals("Jan 21", dayLabel("2027-01-21"))
        assertEquals("soon", dayLabel("soon"))
    }

    @Test
    fun theFiguresOverTheChartCountFromTheLastDays() {
        val days = (1..30).map { SpendDay("2026-11-%02d".format(it), if (it == 30) 6.0 else 1.0) }
        val numbers = overview(Spend(total = 35.0, days = days))
        assertEquals(6.0, numbers.today, 1e-9)
        // Six days at 1.0 and today's 6.0.
        assertEquals(12.0, numbers.week, 1e-9)
        assertEquals(35.0 / 30, numbers.perDay, 1e-9)
        assertEquals(0.0, overview(Spend()).perDay, 1e-9)
    }

    @Test
    fun theChartGetsOneLabelAndOneValuePerDay() {
        val node = chartNode(listOf(SpendDay("2026-12-08", 1.5), SpendDay("2026-12-09", 0.0)))
        assertEquals(listOf("Dec 8", "Dec 9"), (node.props["labels"] as JsonArray).map { it.jsonPrimitive.content })
        val series = (node.props["series"] as JsonArray).single() as JsonObject
        assertEquals(listOf(1.5, 0.0), (series["values"] as JsonArray).map { it.jsonPrimitive.doubleOrNull })
        assertEquals(JsonPrimitive("Series"), series["component"])
    }

    @Test
    fun aBarIsItsShareOfTheBiggest() {
        assertEquals(0.5f, share(2.0, 4.0), 1e-6f)
        assertEquals(0f, share(1.0, 0.0), 0f)
        assertEquals(1f, share(5.0, 4.0), 0f)
    }

    @Test
    fun theOffsetIsTheZonesInMinutesEastPositive() {
        assertEquals(120, utcOffsetMinutes(0, TimeZone.getTimeZone("GMT+02:00")))
        assertEquals(-330, utcOffsetMinutes(0, TimeZone.getTimeZone("GMT-05:30")))
    }

    @Test
    fun theDaemonsAnswerIsRead() {
        val reply = Incoming.parse(
            """{"topic":"spend.result","id":"a9","payload":{"total":3.5,"days":[{"day":"2026-12-09","cost":3.5}],""" +
                """"projects":[{"cwd":"/w/app","cost":3.5,"sessions":2}],"harnesses":[{"harness":"neo","cost":3.5}]}}""",
        ) as Incoming.SpendResult
        assertEquals("a9", reply.replyTo)
        assertEquals(3.5, reply.spend.total, 1e-9)
        assertEquals("/w/app", reply.spend.projects.single().cwd)
        assertEquals(2, reply.spend.projects.single().sessions)
        assertEquals("neo", reply.spend.harnesses.single().harness)
    }
}
