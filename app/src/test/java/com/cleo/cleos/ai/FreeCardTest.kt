package com.cleo.cleos.ai

import org.junit.Assert.*
import org.junit.Test

class FreeCardTest {
    private fun read(body: String) = Inspiration.parse("试试看\n【灵感·自由】实验\n$body")?.card as? FreeCard

    @Test fun plotAndCondition() {
        val card = read("滑杆|a|平移|-5|5|0\n选择|b|开口|向上|向下\n曲线|-10|10|-10|10|(1-2*b)*(x-a)*(x-a)\n当|b==1|朝下")!!
        val plot = card.items[2] as FreeCard.Plot
        assertEquals(9.0, plot.calc(card.initial, 3.0), 0.0)
        val changed = intArrayOf(1, 1)
        assertEquals(-4.0, plot.calc(changed, 3.0), 0.0)
        val show = (card.items[3] as FreeCard.Note).condition!!
        assertEquals(0.0, show(card.initial, 0.0), 0.0)
        assertEquals(1.0, show(changed, 0.0), 0.0)
    }

    @Test fun independentInputs() {
        val card = read("勾选｜a｜带伞\n抽签|b|出发|北|南\n进度|准备度|a+b+1|3\n数值|余量|ceil(4/3)+sqrt(4)*2|份")!!
        assertArrayEquals(intArrayOf(0,-1), card.initial)
        assertEquals(3.0, (card.items[2] as FreeCard.Value).calc(intArrayOf(1,1), 0.0), 0.0)
        assertTrue("准备度 · 3 / 3\n余量 · 6份" in card.result(intArrayOf(1,1)))
        assertEquals(6.0, (card.items[3] as FreeCard.Value).calc(card.initial, 0.0), 0.0)
    }

    @Test fun badInputFallsBack() {
        val start = "勾选|a|打开\n"
        listOf("文字|未交互", "滑杆|b|范围|9|1|2", "勾选|x|保留", "勾选|a|冲突",
            "数值|结果|unknown", "数值|结果|a+", "数值|结果|1;foo()", "数值|结果|"+"-".repeat(80)+"1",
            "曲线|0|1|0|0|x", "曲线|0|NaN|0|1|x", "抽签|b|一个|A", "数值|结果|x").forEachIndexed { i, s ->
            assertNull(s, read(if (i == 0) s else start + s))
        }
        assertNull(read(start+"文字|行\n".repeat(20)))
    }

    @Test fun designedGame() {
        val card = read("设计|#7355B8|双列\n翻牌|a|秘密|想你啦\n计数|b|走路|5\n舞台|🐈|10+16*b|50\n舞台|🐟|90|50\n选择|c|方向|东|西\n提交|给你看")!!
        assertEquals(2, card.columns)
        assertEquals(0x7355b8, card.accent)
        assertEquals("给你看", card.submit)
        val stage = card.items[2] as FreeCard.Stage
        assertEquals(2, stage.sprites.size)
        assertEquals(90.0, stage.sprites[0].horizontal(intArrayOf(1,5,1), 0.0), 0.0)
        assertFalse("想你啦" in card.result(card.initial))
        assertEquals("秘密 · 想你啦\n走路 · 5\n方向 · 西", card.result(intArrayOf(1,5,1)))
    }

    @Test fun rejectInvalidDesign() {
        for (line in listOf("设计|#ffffff|三列", "设计|#red|双列", "计数|a|点击|0",
            "舞台|猫|b|0", "提交|发\n提交|重复", "翻牌|a|缺少背面")) {
            assertNull(read("勾选|c|开始\n$line"))
        }
    }

    @Test fun zeroDoesNotProduceAResult() {
        val card = read("勾选|a|启用\n数值|平均|10/a")!!
        assertTrue((card.items[1] as FreeCard.Value).calc(card.initial, 0.0).isNaN())
    }
}
