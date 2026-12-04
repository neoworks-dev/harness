package dev.neoworks.neo

import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.UnknownBlock
import dev.neoworks.neo.protocol.UnknownComponent
import dev.neoworks.neo.protocol.UnknownViewOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun welcomeAndRepliesCarryTheirIds() {
        val welcome = Incoming.parse("""{"topic":"bus.welcome","payload":{"protocol":1,"daemonVersion":"0.3.0","pid":7,"startedAt":1}}""")
        assertTrue(welcome is Incoming.Welcomed)
        val ack = Incoming.parse("""{"topic":"bus.ack","id":"a3"}""")
        assertEquals("a3", ack?.replyTo)
        val error = Incoming.parse("""{"topic":"bus.error","id":"a4","payload":{"code":"not_found","message":"no such session"}}""")
        assertTrue(error is Incoming.Error)
        assertEquals("a4", error?.replyTo)
    }

    @Test
    fun aSnapshotDecodesComponentsBlocksAndButtons() {
        val frame = Incoming.parse(
            """
            {"topic":"view.snapshot","id":"a1","payload":{"session":"s1","seq":9,"before":3,"items":[
              {"ref":"i1","kind":"agent","component":{"type":"text","blocks":[{"type":"paragraph","spans":[{"text":"hi","bold":true}]}]}},
              {"ref":"i2","kind":"tool","label":"Run ls","state":"pending","component":{"type":"card","children":[
                {"type":"button","label":"Allow","action":"neo.permit","args":{"id":"p1","option":"allow"},"note":true}
              ]}}
            ]}}
            """,
        ) as Incoming.Snapshot
        val items = frame.snapshot.items
        assertEquals(3, frame.snapshot.before)
        val text = items[0].component as TextComponent
        assertEquals("hi", (text.blocks[0] as ParagraphBlock).spans[0].text)
        val button = (items[1].component as CardComponent).children[0] as ButtonComponent
        assertEquals("neo.permit", button.action)
        assertEquals(true, button.note)
    }

    @Test
    fun unknownTagsAndFieldsDoNotBreakDecoding() {
        val frame = Incoming.parse(
            """
            {"topic":"view.patch","payload":{"session":"s1","seq":10,"ops":[
              {"op":"set","item":{"ref":"i3","kind":"agent","future":1,"component":{"type":"hologram","x":1}},"appended":true},
              {"op":"set","item":{"ref":"i4","kind":"agent","component":{"type":"text","blocks":[{"type":"math","tex":"x"}]}},"appended":true},
              {"op":"teleport","ref":"i1"}
            ]}}
            """,
        ) as Incoming.Patch
        val ops = frame.patch.ops
        assertTrue((ops[0] as dev.neoworks.neo.protocol.SetViewOp).item.component is UnknownComponent)
        val text = (ops[1] as dev.neoworks.neo.protocol.SetViewOp).item.component as TextComponent
        assertTrue(text.blocks[0] is UnknownBlock)
        assertTrue(ops[2] is UnknownViewOp)
    }

    @Test
    fun anUnknownTopicIsOther() {
        val frame = Incoming.parse("""{"topic":"todos.changed","payload":{"x":1}}""")
        assertTrue(frame is Incoming.Other)
        assertNull(Incoming.parse("not json"))
    }

    @Test
    fun pairingNeedsAWebSocketUrlAndALongToken() {
        val token = "f".repeat(64)
        val pairing = Pairing.of("ws://100.116.82.4:7710/", token)
        assertEquals("ws://100.116.82.4:7710", pairing?.url)
        assertEquals("http://100.116.82.4:7710", pairing?.httpUrl)
        assertEquals("http://100.116.82.4:7710/assets/abc?token=$token", pairing?.assetUrl("asset://abc"))
        assertNull(Pairing.of("http://x", token))
        assertNull(Pairing.of("ws://x", "short"))
    }
}
