package com.cleo.cleos.ui.wallpaper

import org.junit.Assert.*
import org.junit.Test

class StudioPaperTest {
    private val spec = """{"title":"潮汐","scene":"sea","sky":"#102030","mist":"#CFDDFF",
        "hill":"#007788","light":"#ffcccc","mine":"#112233","theirs":"#eeffff"}"""

    @Test fun fencedReplyProducesMatchingBubbles() {
        val paper = StudioPaper.parse("```json\n$spec\n```")
        val preset = paper.preset()
        assertEquals("潮汐", preset.name)
        assertEquals(0xff112233.toInt(), preset.myBackground?.startColor)
        assertEquals(0xffeeffff.toInt(), preset.taBackground?.startColor)
        assertEquals("🐚", preset.decoration.faceEmoji)
        assertEquals(paper, StudioPaper.parse(spec))
    }

    @Test fun rejectsIncompleteOrUnexpectedDesigns() {
        for (bad in listOf("没有结果", "{}", spec.replace("sea","url"), spec.replace("#102030","transparent"),
            spec.replace("潮汐"," "), spec.replace("#112233","#00112233"))) {
            assertTrue(runCatching { StudioPaper.parse(bad) }.isFailure)
        }
    }
}
