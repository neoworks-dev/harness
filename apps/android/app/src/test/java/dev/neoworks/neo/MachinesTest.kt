package dev.neoworks.neo

import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.machines.connectionLine
import dev.neoworks.neo.machines.mergedSessions
import dev.neoworks.neo.machines.overall
import dev.neoworks.neo.pairing.Paired
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.pairing.defaultName
import dev.neoworks.neo.pairing.withPairing
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.Spend
import dev.neoworks.neo.protocol.SpendDay
import dev.neoworks.neo.protocol.SpendHarness
import dev.neoworks.neo.protocol.SpendProject
import dev.neoworks.neo.protocol.Welcome
import dev.neoworks.neo.sessions.interleave
import dev.neoworks.neo.spend.mergeSpend
import org.junit.Assert.assertEquals
import org.junit.Test

class MachinesTest {
    private val token = "t".repeat(40)

    @Test
    fun theComputersTogetherAreConnectedWhenAnyIs() {
        val failed = BusState.Failed("refused")
        assertEquals(BusState.Disconnected, overall(emptyList()))
        assertEquals(BusState.Connecting, overall(listOf(failed, BusState.Connecting)))
        assertEquals(failed, overall(listOf(BusState.Disconnected, failed)))
        assertEquals(true, overall(listOf(failed, BusState.Connecting, BusState.Connected(Welcome(1, "v", 1, 0)))) is BusState.Connected)
    }

    @Test
    fun everyComputersChatsAreOneListNewestFirst() {
        fun s(id: String, at: Long) = SessionInfo(id = id, cwd = "/", createdAt = 0, lastActivity = at, lastSeq = 0, state = "idle")
        val merged = mergedSessions(listOf(listOf(s("a", 5), s("b", 1)), listOf(s("c", 3))))
        assertEquals(listOf("a", "c", "b"), merged.map { it.id })
    }

    @Test
    fun pairingAgainKeepsTheNameAndTakesTheNewToken() {
        val first = withPairing(emptyList(), Pairing("ws://100.1.2.3:7710", token))
        assertEquals(listOf(Paired("ws://100.1.2.3:7710", token, "100.1.2.3")), first)
        val renamed = first.map { it.copy(name = "Desktop") }
        val again = withPairing(renamed, Pairing("ws://100.1.2.3:7710", "n".repeat(40)))
        assertEquals(listOf(Paired("ws://100.1.2.3:7710", "n".repeat(40), "Desktop")), again)
        val second = withPairing(again, Pairing("ws://laptop:7710", token))
        assertEquals(listOf("Desktop", "laptop"), second.map { it.name })
        assertEquals("laptop", defaultName("ws://laptop:7710"))
    }

    @Test
    fun searchHitsOfEveryComputerTakeTurns() {
        assertEquals(listOf(1, 10, 2, 20, 3), interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
    }

    @Test
    fun spendOfEveryComputerIsAddedUp() {
        val a = Spend(3.0, listOf(SpendDay("2026-12-01", 1.0), SpendDay("2026-12-02", 2.0)), listOf(SpendProject("/w", 3.0, 2)), listOf(SpendHarness("claude", 3.0)))
        val b = Spend(5.0, listOf(SpendDay("2026-12-02", 5.0)), listOf(SpendProject("/w", 1.0, 1), SpendProject("/x", 4.0, 1)), listOf(SpendHarness("codex", 5.0)))
        val merged = mergeSpend(listOf(a, b))
        assertEquals(8.0, merged.total, 0.0)
        assertEquals(listOf(SpendDay("2026-12-01", 1.0), SpendDay("2026-12-02", 7.0)), merged.days)
        assertEquals(listOf(SpendProject("/w", 4.0, 3), SpendProject("/x", 4.0, 1)), merged.projects)
        assertEquals(listOf("codex", "claude"), merged.harnesses.map { it.harness })
    }

    @Test
    fun aComputersRowSaysWhereItStands() {
        assertEquals("Connected · 1 chat", connectionLine(BusState.Connected(Welcome(1, "v", 1, 0)), 1))
        assertEquals("Can't connect: refused", connectionLine(BusState.Failed("refused"), 0))
    }
}
