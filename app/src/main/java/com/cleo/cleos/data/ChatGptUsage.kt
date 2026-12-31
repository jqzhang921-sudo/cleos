package com.cleo.cleos.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

@Serializable
internal data class ChatGptUsageDay(
    val day: Long,
    val requests: Long = 0,
    val countedRequests: Long = 0,
    val input: Long = 0,
    val output: Long = 0,
)

internal fun List<ChatGptUsageDay>.withCompletedRequest(day: Long, usage: UsageStep?): List<ChatGptUsageDay> {
    val old = firstOrNull { it.day == day } ?: ChatGptUsageDay(day)
    val updated = old.copy(
        requests = old.requests + 1,
        countedRequests = old.countedRequests + if (usage != null) 1 else 0,
        input = old.input + (usage?.prompt ?: 0).coerceAtLeast(0),
        output = old.output + (usage?.completion ?: 0).coerceAtLeast(0),
    )
    return filter { it.day != day && it.day >= day - 6 }
        .sortedByDescending { it.day }.take(6) + updated
}

internal class ChatGptUsage(private val secrets: SecretStore) {
    private val writes = Mutex()

    fun days(profileId: String) = secrets.secret(key(profileId)).map { raw ->
        raw?.let { runCatching { Json.decodeFromString<List<ChatGptUsageDay>>(it) }.getOrNull() }.orEmpty()
    }

    suspend fun record(profileId: String, usage: UsageStep?) = writes.withLock {
        val today = LocalDate.now().toEpochDay()
        val updated = days(profileId).first().withCompletedRequest(today, usage)
        secrets.setSecret(key(profileId), Json.encodeToString(updated))
    }

    private fun key(profileId: String) = "chatgpt_usage:$profileId"
}
