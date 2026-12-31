package com.cleo.cleos.ui.call

import com.cleo.cleos.ai.*
import org.junit.Assert.*
import org.junit.Test

class MiniCallStatusTest {
    @Test fun manualResumeIsVisibleEvenWhenInterruptedMidSpeech() {
        val solo = CallState(1, phase = CallPhase.Speaking, held = true, needsResume = true)
        val group = GroupCallState(1, 2, phase = CallPhase.Thinking, held = true, needsResume = true)
        assertEquals("通话声音已暂停", callStatus(solo, 83000))
        assertEquals("通话声音已暂停", groupCallStatus(group))
        assertEquals("等待声音恢复", callStatus(solo.copy(needsResume = false), 83000))
        assertFalse(groupCallStatus(group.copy(needsResume = false)).contains("已暂停"))
        assertFalse(callStatus(solo.copy(phase = CallPhase.Ended), null).contains("已暂停"))
        assertEquals("通话已结束", groupCallStatus(group.copy(phase = CallPhase.Ended)))
    }
}
