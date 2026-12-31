package com.cleo.cleos.ai

import org.junit.Assert.*
import org.junit.Test

class ToolMentionsTest {
    private val options=listOf(ToolSpecs.getWeather,ToolSpecs.writeDiary,ToolSpecs.addTodo)
    @Test fun handlesBothKeyboardsAndAliases() {
        assertEquals(options,ToolMentions.resolve("＠天气 北京 @写日记，@add_todo 明天",options))
        assertEquals(listOf(ToolSpecs.getWeather),ToolMentions.resolve("@查天气 @GET_WEATHER",options))
    }
    @Test fun noAccidentalOrDisabledMatch() {
        assertTrue(ToolMentions.resolve("a@get_weather @天气很好 @打开应用",options).isEmpty())
        assertNull(ToolMentions.query("me@example",10))
        assertNull(ToolMentions.query("@查天气 ",5))
    }
    @Test fun partialAtCursor() {
        assertEquals("",ToolMentions.query("@",1))
        assertEquals("日",ToolMentions.query("请 ＠日 明天",4))
        assertEquals(listOf(ToolSpecs.writeDiary),ToolMentions.suggestions(options,"日记"))
    }
}
