package com.cleo.cleos.ui.chat

import org.junit.Assert.*
import org.junit.Test

class DoodleInkTest {
    @Test fun lineAndCircleAreDrawable() {
        val strokes = DoodleInk.parse("L 2 1 2 3 4\nC 4 50 50 20")
        assertEquals(listOf(1f,2f,3f,4f),strokes.first().points)
        assertEquals(4,strokes.last().color)
        assertEquals(70f,strokes.last().points.first())
        assertEquals(98,strokes.last().points.size)
    }

    @Test fun badGeometryIsSkippedAndOutputIsBounded() {
        assertTrue(DoodleInk.parse("C 7 1 2 3\nL 0 1 2 3\nL 0 1 2 NaN 5\nC 2 -1 1 2\nC 1 0 1 99").isEmpty())
        assertEquals(64,DoodleInk.parse("L 0 1 2 3 4\n".repeat(5000)).size)
    }

    @Test fun guessesMatchAliasesOnly() {
        assertTrue(DoodleInk.matches("小猫|猫咪"," 猫咪 "))
        assertFalse(DoodleInk.matches("熊猫|大熊猫","猫"))
    }
}
