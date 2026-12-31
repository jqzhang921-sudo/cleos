package com.cleo.cleos.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DesktopPhase2Test {
    @get:Rule val temp = TemporaryFolder()

    private fun DesktopComposeUiTest.snapshot(name: String) {
        val dir = Path.of("build/reports/desktop-ui")
        Files.createDirectories(dir)
        val roots = onAllNodes(isRoot())
        Image.makeFromBitmap(roots[roots.fetchSemanticsNodes().lastIndex].captureToImage().asSkiaBitmap())
            .use { Files.write(dir.resolve("$name.png"), it.encodeToData()!!.bytes) }
    }

    @Test
    fun `testConnection rejects HTTP 200 error body fetchModels sorts ids and deepThinking falls back on 400`() = runBlocking {
        val streamCalls = AtomicInteger()
        var okBodyMode = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/models") { ex ->
            val json = """{"data":[{"id":"zeta-model"},{"id":"alpha-vision"},{"id":"alpha-vision"}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, json.size.toLong())
            ex.responseBody.use { it.write(json) }
        }
        server.createContext("/v1/chat/completions") { ex ->
            val rawReq = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val parsed = Json.parseToJsonElement(rawReq).jsonObject
            if (parsed["stream"]?.jsonPrimitive?.booleanOrNull == false) {
                val body = if (okBodyMode) {
                    """{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}"""
                } else {
                    """{"code":1001,"error":{"code":"1001","message":"fake 200 error"}}"""
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else {
                val n = streamCalls.incrementAndGet()
                if (parsed["thinking"] != null && n == 1) {
                    val err = """{"error":{"message":"unknown field thinking"}}""".toByteArray()
                    ex.sendResponseHeaders(400, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                } else {
                    val reply = """{"choices":[{"message":{"content":"自动降级成功"},"finish_reason":"stop"}]}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, reply.size.toLong())
                    ex.responseBody.use { it.write(reply) }
                }
            }
        }
        server.start()
        try {
            val client = TextClient()
            val ep = Endpoint("http://127.0.0.1:${server.address.port}/v1", "alpha-vision", allowHttp = true)
            val list = client.fetchModels(ep, "test-key")
            assertEquals(listOf("alpha-vision", "zeta-model"), list.models)
            assertFalse(list.fromDocsFallback)

            // HTTP 200 without choices must fail probe
            assertThrows(TextFailure::class.java) { runBlocking { client.testConnection(ep, "test-key") } }
            okBodyMode = true
            val latency = client.testConnection(ep, "test-key")
            assertTrue(latency >= 1L)

            // Stream with deepThinking=true retries without thinking parameter on HTTP 400
            val events = mutableListOf<TextEvent>()
            client.stream(ep, "test-key", listOf(WireMessage("user", "hi")), deepThinking = true).collect { events += it }
            assertEquals(2, streamCalls.get())
            assertEquals("自动降级成功", events.filterIsInstance<TextEvent.Text>().joinToString("") { it.value })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `group mention targets only mentioned member pinning sorts top and companion deletion preserves group history`() = runBlocking(Dispatchers.Swing) {
        val calledModels = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            val req = Json.parseToJsonElement(ex.requestBody.readBytes().toString(Charsets.UTF_8)).jsonObject
            val m = req["model"]!!.jsonPrimitive.content
            synchronized(calledModels) { calledModels += m }
            val resp = """{"choices":[{"message":{"content":"我是 $m 的点名回答"},"finish_reason":"stop"}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()
        val folder = temp.newFolder().toPath()
        try {
            val vm = DesktopController(LocalStore(folder), MemoryVault())
            try {
                val baseEp = Endpoint("http://127.0.0.1:${server.address.port}/v1", "model-a", allowHttp = true)
                val a = vm.data.companions.first().copy(name = "林雾", endpoint = baseEp)
                assertTrue(vm.configure(a, "k", false))
                val b = vm.addCompanion("阿澈").copy(endpoint = baseEp.copy(model = "model-b"))
                assertTrue(vm.configure(b, "k", false))
                val c = vm.addCompanion("小夏").copy(endpoint = baseEp.copy(model = "model-c"))
                assertTrue(vm.configure(c, "k", false))

                assertTrue(vm.createGroup("三人讨论组", listOf(a.id, b.id, c.id)))
                val groupId = vm.selected.id

                // Pin group conversation and verify backup strips HTTP from savedEndpoints
                vm.togglePinConversation(groupId)
                assertTrue(vm.selected.pinned)
                assertTrue(vm.saveEndpointPreset("本地测试方案", baseEp))
                val backupZip = temp.newFolder().toPath().resolve("phase2.zip")
                val preview = DesktopBackupArchive().export(folder, vm.data, "测试库", backupZip)
                assertFalse(preview.data.savedEndpoints.single().endpoint.allowHttp)

                // Explicit @ mention chip targets ONLY 阿澈 (model-b)
                vm.toggleMention(b.id)
                vm.draft("这道题你怎么看？")
                vm.send()
                withTimeout(5000) { while (vm.busyThread != null) delay(20) }
                assertEquals(listOf("model-b"), calledModels)
                assertTrue(vm.selected.messages.first().text.contains("@阿澈"))
                assertEquals("我是 model-b 的点名回答", vm.selected.messages.last().text)

                // Delete 阿澈 & 小夏 -> group drops below 2 active members, becomes readOnly with attributed speakerName
                assertTrue(vm.deleteCompanion(b.id))
                assertEquals("阿澈", vm.data.conversations.first { it.id == groupId }.messages.last().speakerName)
                assertFalse(vm.data.conversations.first { it.id == groupId }.readOnly) // still 2 members (a & c)
                assertTrue(vm.deleteCompanion(c.id))
                val readonlyGroup = vm.data.conversations.first { it.id == groupId }
                assertTrue(readonlyGroup.readOnly)
            } finally {
                vm.close()
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `Ctrl K palette cross-chat jump model fetch UI group mention pills and avatar cropper work end to end`() =
        runDesktopComposeUiTest(width = 1320, height = 850) {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/v1/models") { ex ->
                val json = """{"data":[{"id":"deepseek-chat"},{"id":"deepseek-reasoner"},{"id":"qwen-vl-max"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, json.size.toLong())
                ex.responseBody.use { it.write(json) }
            }
            server.createContext("/v1/chat/completions") { ex ->
                val resp = """{"choices":[{"message":{"content":"pong"},"finish_reason":"stop"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            val folder = temp.newFolder().toPath()
            val sampleAvatarSource = temp.newFolder().toPath().resolve("avatar-src.png")
            syntheticImage(sampleAvatarSource)

            val ep = Endpoint("http://127.0.0.1:${server.address.port}/v1", "deepseek-chat", allowHttp = true)
            val ta1 = DesktopTa(name = "林雾", persona = "安静清晰的桌面伙伴", endpoint = ep)
            val ta2 = DesktopTa(name = "阿澈", tone = 1, endpoint = ep)
            val chat1 = Conversation(
                memberIds = listOf(ta1.id),
                messages = listOf(
                    Message(id = "old-1", text = "早安"),
                    Message(id = "special-hit", speakerId = ta1.id, text = "这里藏着跨会话关键词：极光观测站笔记"),
                ),
            )
            val groupChat = Conversation(
                title = "极简三人行",
                memberIds = listOf(ta1.id, ta2.id),
                group = true,
                pinned = true,
                messages = listOf(Message(speakerId = ta2.id, text = "今晚一起讨论桌面体验吧！")),
            )
            val vault = MemoryVault().apply { put(ep.baseUrl, "synthetic-key") }
            LocalStore(folder).use {
                it.save(DesktopData(companions = listOf(ta1, ta2), conversations = listOf(chat1, groupChat), selectedId = groupChat.id))
            }
            val vm = runOnUiThread { DesktopController(LocalStore(folder), vault) }
            try {
                setContent { DesktopApp(vm, libraryName = "我的电脑资料库", chooseImages = { listOf(sampleAvatarSource) }) }
                waitForIdle()

                // 1) Group chat @ mention bar is visible & interactive
                onNodeWithContentDescription("点名 林雾").performClick()
                waitForIdle()
                assertEquals(listOf(ta1.id), vm.selectedMentions)
                snapshot("desktop-phase2-group-mentions")

                // 2) Open Ctrl+K command palette via sidebar button, search message in another chat, and jump!
                onNodeWithContentDescription("全局快速跳转").performClick()
                waitForIdle()
                onNodeWithContentDescription("全局搜索与快速跳转输入框").performTextInput("极光观测站")
                mainClock.advanceTimeBy(150)
                awaitExternal { onAllNodesWithTag("全局面板项-msg-${chat1.id}-special-hit").fetchSemanticsNodes().isNotEmpty() }
                snapshot("desktop-phase2-command-palette")
                onNodeWithTag("全局面板项-msg-${chat1.id}-special-hit").performClick()
                waitForIdle()
                assertEquals(chat1.id, vm.selected.id)
                onNodeWithTag("消息-special-hit").assertIsDisplayed()

                // 3) Open ModelDialog, test connection & fetch model list
                onNodeWithText("模型设置").performClick()
                waitForIdle()
                onNodeWithContentDescription("测试模型连接").performClick()
                awaitExternal { onAllNodesWithText("✓ 连接可用", substring = true).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription("拉取模型列表").performClick()
                awaitExternal { onAllNodesWithText("qwen-vl-max").fetchSemanticsNodes().isNotEmpty() }
                snapshot("desktop-phase2-model-fetch")
                onNodeWithText("qwen-vl-max").performClick()
                onNodeWithText("保存配置").performClick()
                waitForIdle()
                assertEquals("qwen-vl-max", vm.data.companions.first { it.id == ta1.id }.endpoint.model)

                // 4) Open UserProfileDialog from personal menu & crop local avatar into 256x256 JPEG
                onNodeWithContentDescription("个人菜单").performClick()
                waitForIdle()
                onNodeWithContentDescription("个人资料菜单").performClick()
                waitForIdle()
                onNodeWithContentDescription("更换我的头像").performClick()
                awaitExternal { onAllNodesWithContentDescription("头像裁剪预览").fetchSemanticsNodes().isNotEmpty() }
                snapshot("desktop-phase2-avatar-crop")
                onNodeWithText("保存头像").performClick()
                awaitExternal { onAllNodesWithContentDescription("头像裁剪预览").fetchSemanticsNodes().isEmpty() }
                onNodeWithContentDescription("我的称呼输入框").performTextReplacement("小七")
                onNodeWithText("保存资料").performClick()
                waitForIdle()
                assertEquals("小七", vm.data.userName)
                assertNotNull(vm.data.userAvatar)
                val savedAvatarPath = localMedia(folder, vm.data.userAvatar)!!
                val savedImg = ImageIO.read(savedAvatarPath.toFile())
                assertEquals(256, savedImg.width)
                assertEquals(256, savedImg.height)
            } finally {
                runOnIdle { vm.close() }
                server.stop(0)
            }
        }
}
