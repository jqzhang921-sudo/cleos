package com.cleo.cleos.data

import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.ui.letters.pageEnds
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.Json

class StationeryTest {
    @Test fun historicalSnapshotsKeepOldPaperAndFlap() {
        for(version in 1..2) {
            val old=InstantLetterData.theme("""{"version":$version,"paperPattern":"dots","flap":"rounded"}""")!!
            assertEquals("dots",old.paperPattern)
            assertEquals("rounded",old.flap)
            assertEquals(Finish(),old.finish)
            assertEquals(Sheet(),old.sheet)
        }
    }
    @Test fun everyPairSurvivesRemovalAndCatalogueRoundTrip() {
        val a="letter-"+"a".repeat(64)+".jpg"
        val b=a.replace("aaaa","bbbb")
        Stationery.shapes.forEach { shape -> Stationery.presets.forEach { paper ->
            val t=Stationery.pair(EnvelopeThemes.builtIn[4].copy(id="custom-x",finish=Finish(shape=shape,image=a,imprint="C")),
                paper.copy(sheet=paper.sheet.copy(image=b,sign="Cleo",size=22)))
            assertTrue(EnvelopeThemes.valid(t))
            val encoded=InstantLetterData.encode(t)
            val row=LetterEntity(companionId=1,author="ai",content="信",createdAt=1,envelope=encoded)
            assertEquals(setOf(a,b),Stationery.assets(emptyList(),listOf(row)))
            assertEquals(t,InstantLetterData.theme(encoded))
            assertEquals(listOf(t),EnvelopeThemes.custom(Json.decodeFromString<List<EnvelopeSnapshot>>("[$encoded]")))
            assertFalse(EnvelopeThemes.prompt(AppSettings(customEnvelopeThemes=listOf(t),aiEnvelopeChoice=true)).contains(a))
        }}
    }
    @Test fun invalidImagesAndSizesFailClosed() {
        val base=EnvelopeSnapshot()
        for(path in listOf("../x","https://test","letter-a.jpg","avatar.jpg")) {
            assertNull(InstantLetterData.theme(InstantLetterData.encode(base.copy(sheet=Sheet(image=path)))))
        }
        assertFalse(EnvelopeThemes.valid(base.copy(sheet=Sheet(size=999))))
        assertFalse(EnvelopeThemes.valid(base.copy(finish=Finish(scale=-1))))
    }
    @Test fun pagesPreserveEmojiNewlinesAndTail() {
        val body=("a".repeat(1599)+"🌷"+"\n".repeat(70)).repeat(40)
        val pages=pageEnds(body).zipWithNext { a,b -> body.substring(a,b) }
        assertTrue(pages.all { it.length<=1601 && !it.last().isHighSurrogate() })
        assertEquals(body,pages.joinToString(""))
    }
}
