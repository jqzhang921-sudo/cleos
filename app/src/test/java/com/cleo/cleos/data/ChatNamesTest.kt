package com.cleo.cleos.data

import com.cleo.cleos.data.db.CompanionEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ChatNamesTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val backup = BackupSettings(apiBaseUrl = "https://example.invalid", apiModel = "fixture", aiName = "TA",
        userName = "User", persona = "", historySize = 20, wallpaper = null, glassMode = "Auto",
        wallpaperDark = null, wallpaperHue = null, wallpaperChroma = null)


    private val ta = CompanionEntity(id = 7, createdAt = 12, name = "昵称", apiBaseUrl = "", apiModel = "")
    private val key = ChatNames.key(ta)

    @Test fun remarksAreLocalAndDoNotFollowReusedIds() {
        val current = AppSettings(chatRemarks = ChatNames.update(emptyMap(), key, "  备注  "))
        assertEquals("备注", ChatNames.display(current, ta))
        assertEquals("昵称", ta.name)
        assertEquals("昵称", ChatNames.display(current, ta.copy(createdAt = 13)))
        assertEquals("昵称", ChatNames.display(current, ta.copy(id = 8)))
        assertTrue(ChatNames.update(current.chatRemarks, key, "  ").isEmpty())
        assertEquals("x".repeat(31) + "🌙", ChatNames.clean("x".repeat(31) + "🌙x"))
    }

    @Test fun restoreOnlyLiveCompanionsAndDefaultOldBackupsToRound() {
        val old = JsonObject(json.parseToJsonElement(json.encodeToString(backup)).jsonObject - "squareChatAvatars" - "chatRemarks")
        val legacy = json.decodeFromString<BackupSettings>(old.toString())
        assertFalse(legacy.squareChatAvatars)
        assertTrue(legacy.chatRemarks.isEmpty())
        val names = ChatNames.forBackup(mapOf(key to "小颂", "7:13" to "其他"), listOf(ta))
        val restored = json.decodeFromString<BackupSettings>(json.encodeToString(backup.copy(squareChatAvatars = true, chatRemarks = names)))
        assertTrue(restored.squareChatAvatars)
        assertEquals(mapOf(key to "小颂"), restored.chatRemarks)
    }
}
