package com.cleo.cleos.ui.savings

import org.junit.Assert.assertTrue
import org.junit.Test

class SavingsDeckTest {
    @Test fun layersRiseTowardTheFocusedCardOnBothSides() {
        for (count in listOf(1, 2, 6, 20)) {
            for (focus in 0 until count) {
                val depths = List(count) { deckLayer(it, focus, count) }
                assertTrue(depths.all { it > 0f })
                for (i in 1 until count) {
                    if (i <= focus) assertTrue(depths[i] > depths[i - 1])
                    else assertTrue(depths[i] < depths[i - 1])
                }
            }
        }
    }
}
