package com.cleo.cleos.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatGptUsageTest {
    @Test fun completedRequestsCountEvenIfProviderOmitsTokens() {
        val first = emptyList<ChatGptUsageDay>().withCompletedRequest(100, UsageStep(prompt = 9, completion = 5))
        val second = first.withCompletedRequest(100, null)
        val day = second.withCompletedRequest(100, UsageStep(prompt = 3, completion = 2)).single()
        assertEquals(ChatGptUsageDay(day = 100, requests = 3, countedRequests = 2, input = 12, output = 7), day)
    }

    @Test fun storageKeepsTodayAndTheSixPreviousCalendarDays() {
        val days = (90L..99).map { ChatGptUsageDay(it, requests = 1) }
        val updated = days.withCompletedRequest(100, null)
        assertEquals((94L..100).toList(), updated.map { it.day }.sorted())
    }
}
