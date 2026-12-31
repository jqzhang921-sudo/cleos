package com.cleo.cleos.ai

import org.junit.Assert.*
import org.junit.Test

class InspirationTest {
    @Test fun quickReplies() {
        val reply = Inspiration.parse("【灵感·一起选】做个小游戏\n猜数字\n二十问\n绕口令")!!
        assertEquals("二十问", (reply.card as Inspiration.Choice).options[1].first)
        assertNull(Inspiration.parse("【灵感·一起选】测试\nA\nB\u202eC"))
    }

    @Test fun localChoice() {
        val reply = Inspiration.parse("挑一个吧\n\n【灵感·一起选】今晚\n音乐|我挑第一首\n画画｜让我猜")!!
        assertEquals("挑一个吧", reply.intro)
        assertEquals("让我猜", (reply.card as Inspiration.Choice).options[1].second)
    }

    @Test fun planOverrun() {
        val plan = Inspiration.parse("【灵感·排计划】复习\n23:00-23:55\n循环｜25\n休息｜5\n数组｜20")!!.card as Inspiration.Plan
        assertEquals(5, plan.end - plan.finish(plan.blocks.map { it.second }))
        assertEquals(1450, plan.finish(listOf(40, 5, 25)))
    }

    @Test fun savingRemainder() {
        val s = Inspiration.parse("【灵感·算存钱】旅行\n目标｜1200\n已存｜360\n每周｜120")!!.card as Inspiration.Saving
        assertEquals(7, s.weeks(120))
        assertEquals(120, s.last(120))
        assertEquals(9, s.weeks(100))
        assertEquals(40, s.last(100))
        assertEquals(840, s.last(1000))
    }

    @Test fun fallback() {
        val choice = "【灵感·一起选】今晚\nA｜a\nB｜b"
        listOf("普通消息", "演示$choice", "$choice\n$choice", "$choice\n后记",
            "【灵感·排计划】坏时间\n22:30-21:00\nA｜1\nB｜3",
            "【灵感·算存钱】旅行\n目标｜1200\n已存｜360\n每周｜0",
            "【灵感·算存钱】旅行\n目标｜1200\n已存｜999999999999999\n每周｜100",
            "【灵感·一起选】今晚\nA｜a\nA｜b").forEach { assertNull(it, Inspiration.parse(it)) }
    }
}
