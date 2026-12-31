package com.cleo.cleos.ui.savings

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class TicketColorsTest {
    @Test fun followsThemeUnlessAPaperWasPicked() {
        assertEquals(TicketColors.Cream, TicketColors.resolve("auto", false))
        assertEquals(TicketColors.Pine, TicketColors.resolve("auto", true))
        assertEquals(TicketColors.Pine, TicketColors.resolve("unknown", true))
        for (color in TicketColors.entries) {
            assertEquals(color, TicketColors.resolve(color.key, false))
            assertEquals(color, TicketColors.resolve(color.key, true))
        }
    }

    @Test fun printStaysLegibleOnEveryPaper() {
        for (color in TicketColors.entries) {
            val paper = color.paper.luminance()
            for (ink in listOf(color.ink, color.muted, color.seal)) {
                val print = ink.luminance()
                assertTrue(color.name, (maxOf(print, paper) + .05f) / (minOf(print, paper) + .05f) >= 4.5f)
            }
        }
    }
}
