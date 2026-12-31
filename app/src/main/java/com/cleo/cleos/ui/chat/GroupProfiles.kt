package com.cleo.cleos.ui.chat

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ChatNames
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.GroupMemberEntity
import com.cleo.cleos.data.db.GroupMessageEntity

/** UI only. Keep the group's archived files and original names intact for history and prompts. */
internal class GroupProfiles(tas: List<CompanionEntity>, settings: AppSettings?) {
    private val userName = settings?.userName.orEmpty().ifBlank { "我" }
    val choices = tas.map { it.copy(name = ChatNames.display(settings, it).ifBlank { "TA" }) }
    private val byId = choices.associateBy { it.id }

    fun member(saved: GroupMemberEntity): GroupMemberEntity {
        val ta = byId[saved.companionId] ?: return saved
        return saved.copy(name = ta.name, avatar = ta.avatar, emoji = ta.avatarEmoji)
    }

    fun message(saved: GroupMessageEntity): GroupMessageEntity {
        if (saved.role == "user") return saved.copy(speakerName = userName)
        val ta = byId[saved.speakerId] ?: return saved
        if (ta.createdAt > saved.createdAt) return saved
        return saved.copy(speakerName = ta.name, speakerAvatar = ta.avatar, speakerEmoji = ta.avatarEmoji)
    }
}

internal fun showGroupFace(row: GroupMessageEntity, newer: GroupMessageEntity?, each: Boolean): Boolean =
    each || newer == null || row.role != newer.role || row.speakerId != newer.speakerId ||
        (row.role != "user" && row.speakerId == null) || newer.createdAt - row.createdAt > 10 * 60 * 1000L
