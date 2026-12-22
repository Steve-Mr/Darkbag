package top.maary.darkbag.rawvideo

import org.junit.Assert.assertEquals
import org.junit.Test
import top.maary.darkbag.models.ColorLook

class RawVideoLookTest {
    @Test
    fun replacingLegacyLutWithEverydayClearsBothHeaderSlots() {
        val previous = ColorLook.LogLut("F-Log2", "old.cube").toRawVideoHeader()
        assertEquals(ColorLook.LogLut("F-Log2", "old.cube"), rawVideoLook(previous.first, previous.second))
        val (log, lut) = ColorLook.Everyday.toRawVideoHeader()
        assertEquals("builtin:5", log)
        assertEquals("", lut)
        assertEquals(ColorLook.Everyday, rawVideoLook(log, lut))
        assertEquals(ColorLook.Standard(0), rawVideoLook("", ""))
    }
}
