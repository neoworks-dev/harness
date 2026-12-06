package dev.neoworks.neo

import androidx.compose.ui.geometry.Offset
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.session.Fit
import dev.neoworks.neo.session.LiveEvents
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    @Test
    fun aTouchLandsOnThePagePointUnderIt() {
        // A 1000×500 page fitted into a 500×500 box: half size, centred vertically.
        val fit = Fit.of(500f, 500f, 1000, 500)
        assertEquals(0.5f, fit.scale)
        assertEquals(125f, fit.top)
        assertEquals(Offset(200f, 100f), fit.toPage(100f, 175f, 1000, 500))
        // Above the picture, in the bars.
        assertNull(fit.toPage(100f, 50f, 1000, 500))
    }

    @Test
    fun typingSendsBackspacesForWhatWentAndTextForWhatCame() {
        val events = LiveEvents.typed("hello", "help")
        // "lo" became "p": two backspaces (down and up each), then the text.
        assertEquals(5, events.size)
        assertEquals("text", events.last().jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("p", events.last().jsonObject["text"]?.jsonPrimitive?.content)
        assertTrue(LiveEvents.typed("same", "same").isEmpty())
    }

    @Test
    fun liveFramesAndEndsAreRead() {
        val frame = Incoming.parse(
            """{"topic":"live.frame","payload":{"app":"kit","stream":"t1","session":"s","data":"AA==","width":800,"height":600,"controlled":true}}""",
        )
        assertTrue(frame is Incoming.LiveFrameIn)
        frame as Incoming.LiveFrameIn
        assertEquals("s", frame.frame.session)
        assertTrue(frame.frame.controlled)
        val end = Incoming.parse("""{"topic":"live.end","payload":{"app":"kit","stream":"t1","session":"s"}}""")
        assertEquals(Incoming.LiveEnded("kit", "t1", "s"), end)
    }
}
