package com.cleo.cleos.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class DesktopWorkbenchUiTest {
    @get:Rule val temp = TemporaryFolder()

    private fun DesktopComposeUiTest.snapshot(name: String) {
        val dir = Path.of("build/reports/desktop-ui")
        Files.createDirectories(dir)
        val roots = onAllNodes(isRoot())
        Image.makeFromBitmap(roots[roots.fetchSemanticsNodes().lastIndex].captureToImage().asSkiaBitmap())
            .use { Files.write(dir.resolve("$name.png"), it.encodeToData()!!.bytes) }
    }

    @Test
    fun `theme switching sidebar resizing markdown code blocks and provider presets work cleanly`() =
        runDesktopComposeUiTest(width = 1320, height = 850) {
            val folder = temp.newFolder().toPath()
            val ta = DesktopTa(
                name = "林雾",
                persona = "安静清晰的桌面陪伴伙伴，擅长整理思绪与日常对话。",
                endpoint = Endpoint("https://api.deepseek.com", "deepseek-chat"),
            )
            val second = DesktopTa(name = "阿澈", tone = 1, endpoint = Endpoint("https://open.bigmodel.cn/api/paas/v4", "glm-4.5-flash"))
            val chat = Conversation(
                memberIds = listOf(ta.id),
                messages = listOf(
                    Message(text = "帮我把今天的安排理一理，顺便贴一段示例配置。"),
                    Message(
                        speakerId = ta.id,
                        reasoning = "先梳理用户的核心节奏，再给出简洁清晰的桌面配置片段。",
                        text = "好的，今天可以先按 **三个节奏** 推进，遇到需要记录的参数用 `config.json` 保存：\n\n```json\n{\n  \"workspace\": \"Cleos Desktop\",\n  \"theme\": \"minimal-light\"\n}\n```\n\n忙完第一段随时叫我。",
                    ),
                ),
            )
            val group = Conversation(
                title = "周末读书群",
                memberIds = listOf(ta.id, second.id),
                group = true,
                messages = listOf(Message(speakerId = second.id, text = "这周大家读到哪一章了？")),
            )
            LocalStore(folder).use {
                it.save(DesktopData(companions = listOf(ta, second), conversations = listOf(chat, group), selectedId = chat.id))
            }
            val vm = runOnUiThread { DesktopController(LocalStore(folder), MemoryVault()) }
            try {
                setContent { DesktopApp(vm, libraryName = "我的电脑资料库") }
                waitForIdle()

                // Verify markdown code block renders with copy button
                onNodeWithText("复制代码").assertIsDisplayed()
                snapshot("desktop-workbench-light")

                // Toggle dark mode from navigation rail and verify persistence
                assertEquals("light", vm.uiPrefs.themeMode)
                onNodeWithContentDescription("切换深浅主题").performClick()
                waitForIdle()
                assertEquals("dark", vm.uiPrefs.themeMode)
                assertEquals("dark", loadUiPrefs(folder).themeMode)
                snapshot("desktop-workbench-dark")

                // Switch back to light via Settings page segmented control
                onNodeWithContentDescription("设置导航").performClick()
                waitForIdle()
                onNodeWithContentDescription("主题浅色").performClick()
                waitForIdle()
                assertEquals("light", vm.uiPrefs.themeMode)
                snapshot("desktop-workbench-settings")

                // Return to chat and open ModelDialog via top bar quick action to verify provider presets
                onNodeWithContentDescription("聊天导航").performClick()
                waitForIdle()
                onNodeWithText("模型设置").performClick()
                waitForIdle()
                onNodeWithText("常用服务商快捷填入").assertIsDisplayed()
                onNodeWithText("硅基流动").performClick()
                waitForIdle()
                snapshot("desktop-model-presets")
                onNodeWithText("取消").performClick()
                waitForIdle()

                // Verify sidebar width adjustment persists cleanly within bounds
                runOnIdle { vm.adjustSidebarWidth(40f) }
                waitForIdle()
                assertEquals(288, vm.uiPrefs.sidebarWidth)
            } finally {
                runOnIdle { vm.close() }
            }
        }
}
