package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ImageService
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class ImageGenerationTest {
    @Test fun theSelectedProviderGetsOnlyOneImageRequestWithItsOwnSizeParameter() {
        val openAi = ImageService.OpenAI.preset()
        val silicon = ImageService.SiliconFlow.preset()
        val prompt = "A bookshop in the rain"
        val openBody = ImageGenerationWire.body(openAi, prompt)
        val siliconBody = ImageGenerationWire.body(silicon, prompt)
        assertEquals(setOf("model", "prompt", "size", "n"), openBody.keys)
        assertEquals(setOf("model", "prompt", "image_size"), siliconBody.keys)
        assertEquals(prompt, openBody.getValue("prompt").jsonPrimitive.content)
        assertEquals("1", openBody.getValue("n").jsonPrimitive.content)
        assertEquals("https://api.openai.com/v1/images/generations", openAi.endpoint().toString())
        assertEquals(openAi.endpoint(), openAi.copy(baseUrl = openAi.endpoint().toString()).endpoint())
        assertNotEquals(openAi.secretName(), silicon.secretName())
        assertFalse(openAi.copy(baseUrl = "https://host.test/v1?secret=1").valid())
        assertFalse(ToolGroup.GenerateImage in AppSettings().tools)
    }

    @Test fun volcengineUsesTheSeedreamRequestAndAcceptsItsImageUrl() {
        val config = ImageService.Volcengine.preset()
        val request = ImageGenerationWire.body(config, "A bookshop in the rain")
        assertEquals("https://ark.cn-beijing.volces.com/api/v3/images/generations", config.endpoint().toString())
        assertEquals("doubao-seedream-5-5-261028", request.getValue("model").jsonPrimitive.content)
        assertEquals(setOf("model", "prompt", "size", "response_format"), request.keys)
        assertEquals("2048x2048", request.getValue("size").jsonPrimitive.content)
        assertEquals("url", request.getValue("response_format").jsonPrimitive.content)

        val reply = """{"data":[{"url":"https://images.example.com/seedream.jpg?signature=abc","size":"2048x2048"}]}"""
        val image = ImageGenerationWire.payload(reply) as ImageGenerationWire.Payload.Remote
        assertEquals("https://images.example.com/seedream.jpg?signature=abc", image.url.toString())
    }

    @Test fun generationErrorsDistinguishModelAndRouteFailuresWithoutEchoingProviderText() {
        val model = ImageGenerationWire.failure(404, """{"error":{"code":"model_not_found","message":"private text"}}""")
        assertTrue(model.message.orEmpty().contains("找不到当前生图模型"))
        assertFalse(model.message.orEmpty().contains("private text"))
        val path = ImageGenerationWire.failure(404, "404 page not found")
        assertTrue(path.message.orEmpty().contains("生图路径不存在"))
        val ambiguous = ImageGenerationWire.failure(404, "<html>Not Found</html>")
        assertTrue(ambiguous.message.orEmpty().contains("未标明"))
        val token = ImageGenerationWire.failure(401, """{"error":{"message":"Invalid token (request id: example)"}}""")
        assertTrue(token.message.orEmpty().contains("API 令牌无效"))
        assertFalse(token.message.orEmpty().contains("request id"))
    }

    @Test fun inlineImagesAndPublicImageUrlsAreAcceptedAndPrivateDestinationsRejected() {
        val pngSignature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        val encoded = Base64.getEncoder().encodeToString(pngSignature)
        val png = ImageGenerationWire.payload("""{"data":[{"b64_json":"$encoded"}]}""") as ImageGenerationWire.Payload.Inline
        assertArrayEquals(pngSignature, png.bytes)
        assertEquals("image/png", ImageGenerationWire.mime(png.bytes))
        val remote = ImageGenerationWire.payload("""{"images":[{"url":"https://cdn.example.com/img?signature=abc"}]}""")
        assertTrue(remote is ImageGenerationWire.Payload.Remote)
        for (url in listOf("http://cdn.example.com/image", "https://127.0.0.1/image", "https://cdn.example.com:8443/image")) {
            assertThrows(IllegalArgumentException::class.java) {
                ImageGenerationWire.payload("""{"images":[{"url":"$url"}]}""")
            }
        }
        for (ip in listOf("10.0.0.1", "127.0.0.1", "169.254.169.254", "100.64.0.1", "::1", "fc00::1")) {
            assertFalse(ImageGenerationWire.publicAddress(InetAddress.getByName(ip)))
        }
    }

    @Test fun anotherCallInTheSameTurnRetainsTheFirstFailureEvenAfterTheToolIsWithdrawn() {
        val enabled = AppSettings(tools = setOf(ToolGroup.GenerateImage))
        val turn = ImageGenerationTurn(requested = true)
        assertNull(turn.rejection(enabled, enabled, hasRoom = true))
        val failure = ImageGenerationWire.failure(404, """{"error":{"code":"model_not_found"}}""")
        turn.complete(failure.result)
        val noToolOffered = enabled.copy(tools = emptySet())
        val repeated = requireNotNull(turn.rejection(noToolOffered, enabled, hasRoom = true))
        assertTrue(repeated.result.contains("未再次提交"))
        assertTrue(repeated.result.contains(failure.result))
        assertEquals("画图 · 未重复提交", repeated.note)
        assertNull(ImageGenerationTurn(requested = true).rejection(enabled, enabled, hasRoom = true))
    }

    @Test fun aSkippedFirstCallExplainsWhyTheRequestWasNotSent() {
        val on = AppSettings(tools = setOf(ToolGroup.GenerateImage))
        val off = on.copy(tools = emptySet())
        val changed = on.copy(imageGeneration = ImageService.Volcengine.preset())
        val turn = ImageGenerationTurn(requested = true)
        assertEquals("画图没成：生图已关闭", turn.rejection(on, off, hasRoom = true)?.note)
        assertEquals("画图没成：配置已变更", turn.rejection(on, changed, hasRoom = true)?.note)
        assertEquals("画图没成：本轮工具不可用", turn.rejection(off, on, hasRoom = true)?.note)
        assertEquals("画图没成：已达图片上限", turn.rejection(on, on, hasRoom = false)?.note)
        assertEquals("画图没成：缺少画图请求", ImageGenerationTurn(requested = false).rejection(off, on, hasRoom = true)?.note)
        assertNull(turn.rejection(on, on, hasRoom = true))
    }

    @Test fun theToolIsOnlyUnlockedByADirectCurrentDrawingRequest() {
        fun message(text: String) = MessageEntity(conversationId = 1, role = "user", content = text, createdAt = 0)
        for (text in listOf("帮我画一张雨夜的书店", "画一只在月光下睡觉的猫", "请生成一张未来城市的图", "Please generate an image of a red kite")) {
            assertTrue(text, ImageGenerationIntent.requested(message(text)))
        }
        for (text in listOf("帮我搜一张照片", "你画得真好", "不要画一张图", "她说画一张图", "如何生成一张图")) {
            assertFalse(text, ImageGenerationIntent.requested(message(text)))
        }
        assertFalse(ImageGenerationIntent.requested(message("画一张图").copy(call = 1)))
    }
}
