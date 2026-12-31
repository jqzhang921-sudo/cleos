package com.cleo.cleos.ai

import org.junit.Assert.*
import org.junit.Test

class CreationTest {
    private val prefix = "玩玩看\n【灵感·造物】便利店\n"
    private val page = "<!DOCTYPE html><html lang=\"zh\"><body><button>购买</button></body></html>"

    @Test fun longAndFenced() {
        val html = page.replace("购买", "🍓".repeat(3000))
        val reply = Inspiration.parse(prefix + "```html\n$html\n```")!!
        assertEquals("玩玩看", reply.intro)
        assertEquals("便利店", reply.title)
        assertEquals(html, (reply.card as Creation).html)
    }

    @Test fun untaggedCatHouseSurvivesLongPreviewAndStreaming() {
        val intro = "咪咪的屋子搭好了。\n\n"
        val html = page.replace("<html", "\n<html").replace("<body>",
            "<head><title>咪咪的小屋</title><style>" + " ".repeat(5000) + "</style></head><body>")
        val reply = Inspiration.parse(intro + html)!!
        assertEquals("咪咪的屋子搭好了。", reply.intro)
        assertEquals("咪咪的小屋", reply.title)
        assertEquals(html, (reply.card as Creation).html)
        assertEquals(intro.length, Creation.startIndex(intro + html.take(50)))
        assertEquals("", Creation.parse(html)!!.intro)
        listOf(html.dropLast(1), html + html, html + "尾注", "示例\n```html\n$html\n```",
            "文字 $html", html.replace("</body>", ""), "x".repeat(32000) + "\n$html").forEach {
            assertNull(Inspiration.parse(it))
        }
    }

    @Test fun neverAutoDetectCode() {
        listOf(page, prefix + page.dropLast(1), prefix + page + "尾注", prefix + prefix + page,
            prefix + "x".repeat(32000) + page, prefix + "<script>alert(1)</script>").forEach {
            assertNull(Inspiration.parse(it))
        }
    }

    @Test fun savesAreBoundToTheOriginalMessageAndHtml() {
        val key = CreationPage.slot(41, page)
        assertEquals(key, CreationPage.slot(41, page))
        assertNotEquals(key, CreationPage.slot(42, page))
        assertNotEquals(key, CreationPage.slot(41, page + " "))
        val hostile = """{"test":"</script><script>untrustedSavedCode()</script>"}"""
        val wrapped = CreationPage.wrap(page, hostile)
        assertFalse(wrapped.contains("untrustedSavedCode"))
        assertTrue(wrapped.contains(java.util.Base64.getEncoder().encodeToString(hostile.toByteArray())))
        assertEquals(CreationPage.wrap(page), CreationPage.wrap(page, "x".repeat(CreationPage.limit + 1)))
    }

    @Test fun keepMarkupInOneSandbox() {
        val outer = CreationPage.wrap(page.replace("购买", "\"></iframe><script>bad()</script>&lt;"))
        assertFalse(outer.contains("<script>bad()"))
        assertTrue(outer.contains("&amp;lt;"))
        assertTrue(outer.contains("sandbox=\"allow-scripts\""))
        assertFalse(outer.contains("allow-same-origin"))
        assertTrue(outer.contains("connect-src 'none'"))
    }
}
