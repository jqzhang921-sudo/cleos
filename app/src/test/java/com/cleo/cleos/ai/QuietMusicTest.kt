package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.db.CompanionEntity
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class QuietMusicTest {
    @Test fun switchingOrPausingCancelsAndProgressDoesNotRepeat() = kotlinx.coroutines.runBlocking {
        val track = NowPlaying("player", "A", "artist", "", 200000, 0, 0, true)
        val played = mutableListOf<String>()
        QuietRules.listen(kotlinx.coroutines.flow.flow {
            emit(track)
            emit(track.copy(title = "B"))
            emit(track.copy(title = "B", playing = false))
            emit(null)
            emit(track.copy(title = "C"))
            kotlinx.coroutines.delay(100)
            emit(track.copy(title = "C", positionMs = 1000))
        }, 30) { played.add(it.second) }
        assertEquals(listOf(track.copy(title = "C").song), played)
    }

    @Test fun disabledByDefaultAndNoImmediateRetry() {
        assertTrue(AppSettings().quietListening.isEmpty())
        assertFalse(QuietRules.eligible(0, 1000, 0, 0, false))
        for (minutes in listOf(10, 30, 60)) {
            val ready = 1000L + minutes * 60000L
            assertTrue(QuietRules.eligible(minutes, ready, 1000, 11, false))
            assertFalse(QuietRules.eligible(minutes, ready - 1, 1000, 0, false))
            assertFalse(QuietRules.eligible(minutes, ready, 1000, 12, false))
            assertFalse(QuietRules.eligible(minutes, ready, 1000, 0, true))
        }
    }

    @Test fun respectsQuietHoursAcrossMidnight() {
        val ta = CompanionEntity(apiBaseUrl = "", apiModel = "", createdAt = 10)
        val midnight = ZonedDateTime.parse("2026-12-17T00:00:00+08:00")
        assertTrue(QuietRules.quiet(ta, midnight.minusMinutes(1)))
        assertTrue(QuietRules.quiet(ta, midnight.plusHours(7)))
        assertFalse(QuietRules.quiet(ta, midnight.plusHours(8)))
        assertFalse(QuietRules.quiet(ta.copy(freeTopicQuietOn = false), midnight))
    }

    @Test fun quietCanSaveButCannotSpeakOrControlPlayback() {
        val message = """{"action":"say","text":"这首好适合傍晚"}"""
        assertNull(QuietRules.parse(message, false))
        assertEquals("say", QuietRules.parse(message, true)?.action)
        assertEquals("留给傍晚", QuietRules.parse("""{"action":"save","text":"留给傍晚"}""", false)?.text)
        for (reply in listOf("bad", """{"action":"quiet"}""", """{"action":"say"}""",
            """{"action":"next"}""", """{"action":"save","title":"换一首"}""")) {
            assertNull(QuietRules.parse(reply, true))
        }
    }
}
