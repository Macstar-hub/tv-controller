package com.example.gplusmobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardStrokesTest {
    @Test fun printableAsciiIsRepresentable() {
        val strokes = KeyboardStrokes.forText((32..126).map(Int::toChar).joinToString(""))
        assertNotNull(strokes)
        assertEquals(95, strokes!!.size)
        assertEquals(0x04.toByte(), KeyboardStrokes.forText("a")!!.single().down[2])
        assertArrayEquals(byteArrayOf(0x02, 0, 0x04, 0, 0, 0, 0, 0),
            KeyboardStrokes.forText("A")!!.single().down)
    }

    @Test fun deletionAndSubmitUseKeyboardReport() {
        assertEquals(3, KeyboardStrokes.backspaces(3).size)
        assertEquals(0x2a.toByte(), KeyboardStrokes.backspaces(1).single().down[2])
        assertEquals(0x28.toByte(), KeyboardStrokes.enter().down[2])
        assertEquals(0x01.toByte(), KeyboardStrokes.selectAll().down[0])
        assertNull(KeyboardStrokes.forText("سلام"))
    }
}
