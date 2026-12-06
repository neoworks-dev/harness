package dev.neoworks.neo

import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.session.noticeLine
import dev.neoworks.neo.session.offlineText
import dev.neoworks.neo.ui.render.sliderLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChromeTest {
    @Test
    fun noticeLineKeepsAppNamesAndDropsToolLists() {
        val text = "kit connected (v1): bidi, helper · terminal connected (v2) · pad updated (v3): + save · now in pad"
        assertEquals("kit connected · terminal connected · pad updated · now in pad", noticeLine(text))
        assertEquals("terminal-2 disconnected · kit is back", noticeLine("terminal-2 disconnected · kit is back"))
    }

    @Test
    fun offlineTextFollowsTheConnection() {
        assertNull(offlineText(BusState.Connected(dev.neoworks.neo.protocol.Welcome(1, "0", 1, 0), 1), null, 0))
        val waiting = offlineText(BusState.Connecting, Reconnect("timeout", 2, at = 12_000), now = 1_000)!!
        assertTrue(waiting.second!!.contains("11s"))
        assertTrue(offlineText(BusState.Connecting, Reconnect("timeout", 2, at = 1_000), now = 5_000)!!.second!!.contains("…"))
        assertEquals("pair again", offlineText(BusState.Failed("pair again"), null, 0)!!.second)
    }

    @Test
    fun sliderLabelFollowsTheStep() {
        assertEquals("3", sliderLabel(3.2, null))
        assertEquals("5", sliderLabel(5.0, 1.0))
        assertEquals("0.25", sliderLabel(0.25, 0.05))
        assertEquals("0.5", sliderLabel(0.5, 0.1))
    }
}
