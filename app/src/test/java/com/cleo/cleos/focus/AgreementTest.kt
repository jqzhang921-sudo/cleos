package com.cleo.cleos.focus

import org.junit.Assert.*
import org.junit.Test

class AgreementTest {
    private val music=ChosenApp("demo.music","音乐",launch=true)
    private val video=ChosenApp("demo.video","短视频",supervise=true)

    @Test fun defaultOffAndIndependentGrants() {
        assertTrue(AgreementTools.offered(emptyList(),false).isEmpty())
        assertEquals(listOf("open_app"),AgreementTools.offered(listOf(music),false).map { it.name })
        assertEquals(listOf("start_supervision"),AgreementTools.offered(listOf(video),false).map { it.name })
        assertEquals(listOf("check_supervision","adjust_supervision","end_supervision"),
            AgreementTools.offered(listOf(video),true).map { it.name })
    }
    @Test fun onlyUniqueAuthorizedName() {
        val apps=listOf(music,video)
        assertEquals(music,AgreementTools.match(apps," 音乐 ",AgreementTools.OPEN))
        assertNull(AgreementTools.match(apps,"音乐",AgreementTools.START))
        assertNull(AgreementTools.match(apps,"短视频",AgreementTools.OPEN))
        assertNull(AgreementTools.match(apps,"demo.music",AgreementTools.OPEN))
        assertNull(AgreementTools.match(apps+music.copy(pkg="other"),"音乐",AgreementTools.OPEN))
    }
    @Test fun breakAndExpiry() {
        val session=Agreement("1","TA",video,Support.Guard,600000,breaksUntil=300000)
        assertFalse(session.watching(299999))
        assertTrue(session.watching(300000))
        assertEquals(1L,session.left(599999))
        assertEquals(0L,session.left(600000))
        assertFalse(session.watching(600000))
    }
    @Test fun supervisionDoesNotStartPhoneClock() {
        listOf("@陪我自律 监督抖音 25 分钟", "监督我半小时别玩手机", "别让我刷抖音，倒计时30分钟",
            "＠开始监督 微信 20分钟", "@start_supervision 30").forEach {
            assertTrue(it,AgreementTools.avoidClock(it,emptyList()))
        }
        assertTrue(AgreementTools.avoidClock("20分钟",AgreementTools.offered(listOf(video),false)))
        assertTrue(AgreementTools.isClock("set_timer"))
        assertTrue(AgreementTools.isClock("set_alarm"))
        assertFalse(AgreementTools.isClock("start_supervision"))
    }
    @Test fun keepOrdinaryTimerAndExplicitSecondRequest() {
        listOf("倒计时十分钟","十分钟后叫我","@陪我自律 25分钟 @开计时器 3分钟",
            "监督我半小时，另外设个闹钟").forEach {
            assertFalse(it,AgreementTools.avoidClock(it,emptyList()))
        }
    }
    @Test fun linkedGuardSharesFocusClock() {
        val focus=FocusSession("one",title="学习",plannedMs=60000,remainingMs=60000,segmentElapsed=1000,boot=1,startedAt=0)
        val guard=Agreement("1","TA",video,Support.Guard,0,focusId=focus.id)
        val running=guard.followFocus(focus,11000)!!
        assertEquals(61000L,running.finish)
        val paused=FocusTimer.pause(focus,21000)
        val stopped=running.followFocus(paused,22000)!!
        assertFalse(stopped.watching(23000))
        assertEquals(1L,stopped.left(200000))
        val resumed=stopped.followFocus(FocusTimer.resume(paused,201000),202000)!!
        assertTrue(resumed.watching(202000))
        assertEquals(241000L,resumed.finish)
        assertFalse(resumed.watching(241000))
        assertNull(running.followFocus(null,22000))
        assertNull(running.followFocus(focus.copy(id="other"),22000))
        assertNull(running.followFocus(focus.copy(phase="rest"),22000))
        assertNull(running.followFocus(FocusTimer.finish(focus,22000,22000),22000))
    }
    @Test fun onlyNaturalCompletionMayWake() {
        val a=Agreement("1","TA",video,Support.Guard,60000)
        assertFalse(CoachBoundary.expired(a,59999,null))
        assertTrue(CoachBoundary.expired(a,60000,null))
        assertFalse(CoachBoundary.expired(a.copy(pausedMs=5000),70000,null))
        val linked=a.copy(focusId="one")
        val row=FocusSession("one",title="学习",plannedMs=60000,remainingMs=0,segmentElapsed=0,boot=1,startedAt=0,status="completed")
        assertTrue(CoachBoundary.expired(linked,70000,row))
        assertFalse(CoachBoundary.expired(linked,70000,row.copy(status="ended")))
        assertFalse(CoachBoundary.expired(linked,70000,row.copy(id="other")))
        assertFalse(CoachBoundary.expired(linked,70000,null))
    }
    @Test fun personalizedReminderWins() {
        val a=Agreement("1","TA",video,Support.Guard,60000)
        assertEquals("约定",CoachBoundary.words(a.copy(reminder="约定"),"开场"))
        assertEquals("开场",CoachBoundary.words(a,"开场"))
        assertTrue(CoachBoundary.words(a,null).contains(video.name))
    }
    @Test fun boundedMinutes() {
        listOf(null,"0","181","-1","1.1","99999999999").forEach { assertNull(AgreementTools.minutes(it)) }
        assertEquals(180,AgreementTools.minutes("180"))
        assertEquals(1,AgreementTools.minutes("1"))
    }
}
