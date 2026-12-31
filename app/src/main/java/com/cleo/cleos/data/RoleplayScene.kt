package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RoleplayScene(val location: String = "", val relationship: String = "", val progress: String = "") {
    fun normalized() = RoleplayScene(
        location.trim().take(LOCATION_MAX),
        relationship.trim().take(RELATIONSHIP_MAX),
        progress.trim().take(PROGRESS_MAX),
    )

    fun encode(): String? = normalized().takeUnless { it == EMPTY }?.let { Json.encodeToString(it) }

    fun forPrompt(): String = buildString {
        append("本会话是虚构角色扮演。回应故事里的行动和对白，给对方保留决定自己行动和感受的空间。按本会话的场景接续剧情。")
        if (location.isNotBlank()) append("\n地点：").append(location)
        if (relationship.isNotBlank()) append("\n关系：").append(relationship)
        if (progress.isNotBlank()) append("\n剧情进度：").append(progress)
    }

    companion object {
        val EMPTY = RoleplayScene()
        const val LOCATION_MAX = 100
        const val RELATIONSHIP_MAX = 240
        const val PROGRESS_MAX = 1_200

        fun decode(raw: String?): RoleplayScene = raw?.takeIf { it.length <= 12_000 }?.let {
            runCatching { Json.decodeFromString<RoleplayScene>(it).normalized() }.getOrNull()
        } ?: EMPTY
    }
}
