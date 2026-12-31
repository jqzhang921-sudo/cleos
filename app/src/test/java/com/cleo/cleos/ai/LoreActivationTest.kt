package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.LoreCondition
import com.cleo.cleos.data.LoreKeys
import com.cleo.cleos.data.LoreTrigger
import com.cleo.cleos.data.RoleplayScene
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.LoreEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class LoreActivationTest {
    private fun entry(id: Long, trigger: LoreTrigger = LoreTrigger.DEFAULT, keys: List<String> = listOf("旧港")) =
        LoreEntity(id = id, companionId = 1, title = "条目$id", keys = LoreKeys.encode(keys),
            content = "只在航道水浅时靠岸。", createdAt = 0, updatedAt = 0, activation = trigger.encode())

    private fun message(text: String, role: String = "user") =
        MessageEntity(conversationId = 1, role = role, content = text, createdAt = 0)

    @Test fun chinesePrimaryAndSecondaryAreMatchedInTheRecentConversation() {
        val rule = LoreTrigger(secondary = listOf("雾潮", "夜班"), condition = LoreCondition.ALL)
        val route = entry(1, rule)
        assertTrue(LoreActivation.select(listOf(route), listOf(message("已经到了旧港。"))).included.isEmpty())
        val matches = LoreActivation.select(listOf(route), listOf(message("雾潮开始了，夜班正在交接。")), "我们到了旧港")
        val hit = matches.included.single().match
        assertEquals("旧港", hit.keyword)
        assertEquals(listOf("雾潮", "夜班"), hit.secondary)
        assertTrue(matches.forPrompt().orEmpty().contains(route.content))
    }

    @Test fun disallowedOrOldInputsDoNotActivateLore() {
        val avoid = entry(1, LoreTrigger(secondary = listOf("下雪"), condition = LoreCondition.NONE))
        val rows = listOf(message("旧港")) + List(LoreActivation.DEPTH) { message("无关的话") } +
            message("旧港", "tool") + message("旧港").copy(error = "读取失败")
        assertTrue(LoreActivation.select(listOf(avoid), rows).included.isEmpty())
        assertTrue(LoreActivation.select(listOf(avoid), listOf(message("旧港下雪了"))).included.isEmpty())
        assertTrue(LoreActivation.select(listOf(avoid), listOf(message("旧港刚到了"))).included.isNotEmpty())
        assertTrue(LoreActivation.select(listOf(avoid.copy(enabled = false)), listOf(message("旧港"))).included.isEmpty())
    }

    @Test fun constantsWinBudgetAndHigherOrderWinsWhenConstantsAreEqual() {
        val normal = entry(1).copy(position = 1000)
        val first = entry(2, LoreTrigger(constant = true)).copy(position = 3, content = "a".repeat(1200))
        val second = first.copy(id = 3, position = 5)
        val result = LoreActivation.select(listOf(normal, first, second), listOf(message("到了旧港")), budget = 1_020)
        assertEquals(listOf(3L), result.included.map { it.match.entry.id })
        assertEquals(listOf(2L, 1L), result.overBudget.map { it.entry.id })
        assertTrue(result.included.single().text.endsWith("…"))
    }

    @Test fun roleplaySceneIsOptionalAndScopedToOneConversationSnapshot() {
        val ta = CompanionEntity(id = 1, name = "守夜人", persona = "", apiBaseUrl = "", apiModel = "", createdAt = 0)
        val default = Json.decodeFromString<ConversationEntity>("""{"title":"旧会话","createdAt":0,"updatedAt":0}""")
        assertFalse(default.autoLore)
        assertFalse(default.roleplay)
        assertNull(default.scene)
        val a = default.copy(id = 1, roleplay = true, scene = RoleplayScene("旧港", "临时搭档", "刚找到地图").encode())
        val b = default.copy(id = 2, roleplay = true, scene = RoleplayScene("海上", "陌生人", "正在靠岸").encode())
        val snapshots = Json.decodeFromString<List<ConversationEntity>>(Json.encodeToString(listOf(a, b)))
        fun prompt(c: ConversationEntity) = Prompt.messages(AppSettings(), ta,
            listOf(message("继续走"), message("外部工具返回值", "tool")), ZonedDateTime.now(),
            tools = setOf(ToolGroup.Lore), scene = c.takeIf { it.roleplay }?.let { RoleplayScene.decode(it.scene) },
        ).joinToString { it.content }
        assertTrue(prompt(snapshots[0]).contains("旧港"))
        assertTrue(prompt(snapshots[0]).contains("临时搭档"))
        assertFalse(prompt(snapshots[0]).contains("海上"))
        assertFalse(prompt(snapshots[0]).contains("外部工具返回值"))
        assertTrue(prompt(snapshots[1]).contains("正在靠岸"))
        assertFalse(prompt(default).contains("角色扮演"))
    }
}
