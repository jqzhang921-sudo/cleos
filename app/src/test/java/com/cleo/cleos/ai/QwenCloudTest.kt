package com.cleo.cleos.ai

import kotlinx.serialization.json.*
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64

class QwenCloudTest {
    @Test
    fun recordedSpeechUsesTheEndpointAndJsonForEachQwenModel() {
        val file = File.createTempFile("qwen-asr-test", ".wav")
        try {
            val wav = Voice.silence()
            file.writeBytes(wav)
            listOf(QwenCloud.ASR, QwenCloud.AUDIO_ASR, QwenCloud.EARLIER_AUDIO_ASR).forEach { model ->
                val request = Voice.request(ApiEndpoint(QwenCloud.SINGAPORE, "fake-key", model), file)
                assertEquals("ap-southeast-1.maas.qwencloudapi.com", request.url.host)
                assertEquals("Bearer fake-key", request.header("Authorization"))
                val body = request.jsonBody()
                assertEquals(model, body.getValue("model").jsonPrimitive.content)
                val input = if (model == QwenCloud.ASR) {
                    assertEquals("/compatible-mode/v1/chat/completions", request.url.encodedPath)
                    assertFalse(body.getValue("stream").jsonPrimitive.boolean)
                    body
                } else {
                    assertEquals("/api/v1/services/aigc/multimodal-generation/generation", request.url.encodedPath)
                    assertEquals("wav", body.getValue("parameters").jsonObject.getValue("format").jsonPrimitive.content)
                    body.getValue("input").jsonObject
                }
                val message = input.getValue("messages").jsonArray.single().jsonObject
                assertEquals("user", message.getValue("role").jsonPrimitive.content)
                val audio = message.getValue("content").jsonArray.single().jsonObject.getValue("input_audio").jsonObject
                assertEquals("data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav),
                    audio.getValue("data").jsonPrimitive.content)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun bothRecognitionFormatsAcceptAnEmptyTranscriptAndRejectUnrelatedContent() {
        assertEquals("你好", QwenCloud.asrText("""{"choices":[{"message":{"content":"你好"}}]}""", QwenCloud.ASR))
        assertEquals("", QwenCloud.asrText("""{"choices":[{"message":{"content":""}}]}""", QwenCloud.ASR))
        assertEquals("你好", QwenCloud.asrText("""{"output":{"text":"你好"}}""", QwenCloud.AUDIO_ASR))
        assertEquals("", QwenCloud.asrText("""{"output":{"text":""}}""", QwenCloud.AUDIO_ASR))
        assertNull(QwenCloud.asrText("""{"output":{"text":null}}""", QwenCloud.AUDIO_ASR))
        assertNull(QwenCloud.asrText("""{"message":"Model not available"}""", QwenCloud.ASR))
    }

    @Test
    fun speechSynthesisUsesTheModelSpecificEndpointAndKeepsTheSignedMediaQuery() {
        val base = checkNotNull(QwenCloud.chatBase(QwenCloud.BEIJING))
        val tts = QwenCloud.ttsRequest(base, "fake-key", QwenCloud.TTS, "Cherry", "你好")
        assertEquals("/api/v1/services/aigc/multimodal-generation/generation", tts.url.encodedPath)
        val standard = tts.jsonBody().getValue("input").jsonObject
        assertEquals("Cherry", standard.getValue("voice").jsonPrimitive.content)
        assertEquals("你好", standard.getValue("text").jsonPrimitive.content)
        assertFalse("format" in standard)

        val audio = QwenCloud.ttsRequest(base, "fake-key", QwenCloud.AUDIO_TTS_PLUS, "longanhuan_v3.1", "你好")
        assertEquals("/api/v1/services/audio/tts/SpeechSynthesizer", audio.url.encodedPath)
        val settings = audio.jsonBody().getValue("input").jsonObject
        assertEquals("wav", settings.getValue("format").jsonPrimitive.content)
        assertEquals(24_000, settings.getValue("sample_rate").jsonPrimitive.int)
        val url = QwenCloud.ttsAudioUrl("""{"output":{"audio":{"url":"http://media.example.org/sample.wav?sig=a%2Fb"}}}""")
        assertEquals("https://media.example.org/sample.wav?sig=a%2Fb", url.toString())
        assertNull(QwenCloud.ttsAudioUrl("""{"output":{"audio":{"url":"file:///sample.wav"}}}"""))
    }

    @Test
    fun onlyOfficialCloudAddressesUseNativeSpeechAndRealtime() {
        for (base in listOf(QwenCloud.SINGAPORE, QwenCloud.BEIJING)) {
            assertNotNull(QwenCloud.chatBase("$base/chat/completions/"))
            assertEquals(NativeModel.Qwen, NativeModel.forChat(base, NativeModel.QWEN_CHAT))
            assertEquals(base.substringBefore("/compatible-mode") + "/api-ws/v1/realtime",
                NativeModel.Qwen.realtimeUrl(base))
        }
        val us = "https://us-east-1.maas.qwencloudapi.com/compatible-mode/v1"
        assertTrue(QwenCloud.supportsAsr(checkNotNull(QwenCloud.chatBase(us)), QwenCloud.ASR))
        assertFalse(QwenCloud.supportsAsr(checkNotNull(QwenCloud.chatBase(us)), QwenCloud.AUDIO_ASR))
        assertNull(NativeModel.Qwen.realtimeUrl(us))
        val relay = QwenCloud.SINGAPORE.replace(".com/", ".com.example.org/")
        assertNull(QwenCloud.chatBase(relay))
        assertNull(NativeModel.forChat(relay, NativeModel.QWEN_CHAT))
        assertNull(QwenCloud.chatBase(QwenCloud.SINGAPORE.replace("https:", "http:")))
    }

    private fun Request.jsonBody(): JsonObject =
        Json.parseToJsonElement(Buffer().also { checkNotNull(body).writeTo(it) }.readUtf8()).jsonObject
}
