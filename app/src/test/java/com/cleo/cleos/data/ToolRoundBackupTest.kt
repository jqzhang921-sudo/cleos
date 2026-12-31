package com.cleo.cleos.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ToolRoundBackupTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val backup = BackupSettings(apiBaseUrl = "https://example.invalid", apiModel = "fixture", aiName = "TA",
        userName = "User", persona = "", historySize = 20, wallpaper = null, glassMode = "Auto",
        wallpaperDark = null, wallpaperHue = null, wallpaperChroma = null)

    @Test fun legacySettingsDefaultToTenRounds() {
        val old = JsonObject(json.parseToJsonElement(json.encodeToString(backup)).jsonObject - "toolRounds" - "toolLimitEnabled")
        val restored = json.decodeFromString<BackupSettings>(old.toString())
        assertTrue(restored.toolLimitEnabled)
        assertEquals(10, restored.toolRounds)
        assertTrue(AppSettings().toolLimitEnabled)
        assertEquals(10, AppSettings().toolRounds)
    }

    @Test fun customChoiceSurvivesBackupEvenWhenDisabled() {
        for (enabled in listOf(true, false)) {
            val original = backup.copy(toolRounds = 37, toolLimitEnabled = enabled)
            val restored = json.decodeFromString<BackupSettings>(json.encodeToString(original))
            assertEquals(enabled, restored.toolLimitEnabled)
            assertEquals(37, restored.toolRounds)
        }
    }
}
