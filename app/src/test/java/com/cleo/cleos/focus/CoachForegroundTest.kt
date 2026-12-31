package com.cleo.cleos.focus

import org.junit.Assert.*
import org.junit.Test

class CoachForegroundTest {
    private val track=CoachForeground("video", setOf("home"))

    @Test fun cancelledSwipeWithoutSecondResume() {
        track.resume("video")
        repeat(4) {
            track.resume("home")
            assertFalse(track.visible)
            assertTrue(track.inGesture)
            track.leave("home")
            track.leave("home")
            assertTrue(track.visible)
        }
    }

    @Test fun completedSwipeDoesNotRestoreOnLauncherExit() {
        track.resume("video")
        track.resume("home")
        track.leave("video")
        track.leave("home")
        assertFalse(track.visible)
        assertFalse(track.inGesture)
    }

    @Test fun anotherAppOrLockClearsPendingRestore() {
        track.resume("video")
        track.resume("home")
        track.resume("other")
        track.leave("home")
        assertFalse(track.visible)
        track.resume("video")
        track.resume("home")
        track.reset()
        track.leave("home")
        assertFalse(track.visible)
    }

    @Test fun oldActivityStoppingDoesNotClearNewActivity() {
        track.resume("video","feed")
        track.leave("video","feed")
        track.resume("video","details")
        track.leave("video","feed")
        assertTrue(track.visible)
        track.leave("video","details")
        assertFalse(track.visible)
    }

    @Test fun delayedResumeIsRecoveredWithoutRepeatedVisits() {
        val window = CoachWindow(1000)
        var visits = 0
        var reminded = false
        fun poll(end: Long, published: Long) {
            val begin = requireNotNull(window.begin(end, true))
            if (1600L in begin until end && published >= 1600) track.resume("video")
            if (4300L in begin until end && published >= 4300) track.leave("video")
            if (track.visible && !reminded) visits++
            reminded = track.visible
        }
        poll(1850, 1400)
        assertFalse(track.visible)
        poll(2700, 2000)
        assertTrue(track.visible)
        poll(3550, 3000)
        assertEquals(1, visits)
        poll(4400, 4400)
        poll(5250, 5200)
        assertFalse(track.visible)
        assertEquals(1, visits)
    }

    @Test fun replayNeverCrossesStartLockOrClockReset() {
        val window = CoachWindow(2000)
        assertEquals(2000L, window.begin(2500, true))
        assertNull(window.begin(3800, false))
        assertEquals(3800L, window.begin(4400, true))
        assertEquals(12000L, window.begin(22000, true))
        assertNull(window.begin(100, true))
        assertEquals(100L, window.begin(200, true))
    }
}
