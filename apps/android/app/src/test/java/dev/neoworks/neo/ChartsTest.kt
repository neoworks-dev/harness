package dev.neoworks.neo

import dev.neoworks.neo.protocol.UiNode
import dev.neoworks.neo.ui.render.groupMetrics
import dev.neoworks.neo.ui.render.niceCeil
import dev.neoworks.neo.ui.render.shortNumber
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartsTest {
    @Test
    fun axisTopIsARoundNumberAtOrAbove() {
        assertEquals(1.0, niceCeil(0.7), 1e-9)
        assertEquals(2.0, niceCeil(1.3), 1e-9)
        assertEquals(250.0, niceCeil(212.0), 1e-9)
        assertEquals(500.0, niceCeil(500.0), 1e-9)
        assertEquals(1000.0, niceCeil(612.0), 1e-9)
        assertEquals(0.0, niceCeil(0.0), 1e-9)
    }

    @Test
    fun axisNumbersStayShort() {
        assertEquals("12", shortNumber(12.0))
        assertEquals("2.5", shortNumber(2.5))
        assertEquals("9999", shortNumber(9999.0))
        assertEquals("12.5k", shortNumber(12_500.0))
        assertEquals("3M", shortNumber(3_000_000.0))
        assertEquals("-40k", shortNumber(-40_000.0))
    }

    @Test
    fun shapesNextToEachOtherShareOneBox() {
        val nodes = listOf("Shape", "Shape", "Text", "Shape", "Metric", "Metric").map { UiNode(it) }
        assertEquals(listOf(2, 1, 1, 2), groupMetrics(nodes).map { it.size })
    }
}
