package com.cleo.cleos.ai

import kotlinx.coroutines.async
import com.cleo.cleos.ui.settings.chatGptLoginError
import com.cleo.cleos.ui.settings.chatGptNetworkIssue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class ChatGptSignInTest {
    private val attempt = ChatGptAttempt("state", "nonce", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")

    @Test fun firstSignInHasExactBrowserParameters() {
        val redirect = "http://127.0.0.1:9010/auth/callback"
        val url = attempt.url(redirect, "urn:uuid:installation", null, null, null).toHttpUrl()
        assertEquals("auth.openai.com", url.host)
        assertEquals("dynamic_agent_client", url.queryParameter("client_id"))
        assertEquals("Cleos", url.queryParameter("agent_name_hint"))
        assertEquals("urn:uuid:installation", url.queryParameter("ext_agent_host_id"))
        assertEquals(redirect, url.queryParameter("redirect_uri"))
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", url.queryParameter("code_challenge"))
        assertTrue(url.queryParameter("scope").orEmpty().split(' ').contains(CHATGPT_PLAN_SCOPE))
        val returning = attempt.url(redirect, "urn:uuid:installation", "oaiapp_saved", "retained", "me@example.test").toHttpUrl()
        assertEquals("oaiapp_saved", returning.queryParameter("client_id"))
        assertEquals("retained", returning.queryParameter("id_token_hint"))
        assertNull(returning.queryParameter("agent_name_hint"))
    }

    @Test fun callbacksAreBoundToTheAttemptAndRegistration() {
        assertNull(attempt.callback("/other?state=state&code=x", "oaiapp_saved"))
        assertNull(attempt.callback("/auth/callback?state=wrong&code=x", "oaiapp_saved"))
        assertNull(attempt.callback("/auth/callback?state=state&state=state&code=x", "oaiapp_saved"))
        assertEquals(ChatGptCallback.Rejected, attempt.callback("/auth/callback?state=state&error=access_denied", null))
        assertEquals(ChatGptCallback.Rejected, attempt.callback("/auth/callback?state=state&code=x", null))
        assertEquals(ChatGptCallback.Rejected,
            attempt.callback("/auth/callback?state=state&code=x&client_id=oaiapp_other", "oaiapp_saved"))
        val code = attempt.callback("/auth/callback?state=state&code=abc%2B123", "oaiapp_saved") as ChatGptCallback.Code
        assertEquals("oaiapp_saved", code.clientId)
        assertEquals("abc+123", code.code)
    }

    @Test fun loginErrorNamesTheStepAndKeepsNetworkDetailsPrivate() {
        val issue = chatGptNetworkIssue(SocketTimeoutException("private request details"))
        assertEquals("换取登录凭据失败。请求 OpenAI 超时。", chatGptLoginError(ChatGptSignInStage.Exchange, issue))
        assertEquals("验证 ChatGPT 账号失败。请求 OpenAI 超时。", chatGptLoginError(ChatGptSignInStage.Verify, issue))
    }

    @Test fun failedOpenAiLookupRetriesOnTheCurrentResolverOnly() {
        val address = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))
        val originalFailure = UnknownHostException("cached failure")
        val retried = mutableListOf<String>()
        val dns = ChatGptDns(Dns { throw originalFailure }) { name ->
            retried += name
            if (name == "auth.openai.com") listOf(address) else emptyList()
        }
        assertEquals(listOf(address), dns.lookup("auth.openai.com"))
        assertEquals(originalFailure, assertThrows(UnknownHostException::class.java) { dns.lookup("api.openai.com") })
        assertEquals(originalFailure, assertThrows(UnknownHostException::class.java) { dns.lookup("example.com") })
        assertEquals(listOf("auth.openai.com", "api.openai.com"), retried)
        val working = ChatGptDns(Dns { listOf(address) }) { error("A successful lookup should not be repeated") }
        assertEquals(listOf(address), working.lookup("auth.openai.com"))
    }

    @Test fun browserCanReachBoundLoopbackCallback() = runBlocking {
        ChatGptLoopback().use { loopback ->
            val pending = async { loopback.await(attempt, null) }
            val connection = URL("${loopback.redirect}?state=state&code=x&client_id=oaiapp_new").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 2000
                connection.readTimeout = 2000
                val body = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                }
                assertEquals(200, connection.responseCode)
                assertTrue(body.contains("请返回 Cleos"))
                val code = pending.await() as ChatGptCallback.Code
                assertEquals("oaiapp_new", code.clientId)
                assertEquals("x", code.code)
            } finally { connection.disconnect() }
        }
    }

    @Test fun idTokenRequiresValidSignatureAndBoundClaims() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = pair.public as RSAPublicKey
        val jwk = buildJsonObject {
            put("kid", "signing-key")
            put("kty", "RSA")
            put("alg", "RS256")
            put("e", encode(key.publicExponent.toByteArray()))
            put("n", encode(key.modulus.toByteArray()))
        }
        val jwks = JsonObject(mapOf("keys" to JsonArray(listOf(jwk))))
        val header = encode("""{"kid":"signing-key","alg":"RS256"}""".toByteArray())
        val claims = encode("""{"iss":"$CHATGPT_ISSUER","aud":"oaiapp_saved","nonce":"nonce","sub":"account","iat":1000,"exp":2000}""".toByteArray())
        val signed = "$header.$claims"
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(signed.toByteArray())
            sign()
        }
        val token = "$signed.${encode(signature)}"
        assertEquals("account", validateChatGptIdentity(token, jwks, "oaiapp_saved", "nonce", 1500).string("sub"))
        assertThrows(ChatException::class.java) { validateChatGptIdentity(token, jwks, "oaiapp_other", "nonce", 1500) }
        assertThrows(ChatException::class.java) { validateChatGptIdentity(token, jwks, "oaiapp_saved", "wrong", 1500) }
        assertThrows(ChatException::class.java) { validateChatGptIdentity(token, jwks, "oaiapp_saved", "nonce", 2000) }
        signature[0] = (signature[0].toInt() xor 1).toByte()
        assertThrows(ChatException::class.java) {
            validateChatGptIdentity("$signed.${encode(signature)}", jwks, "oaiapp_saved", "nonce", 1500)
        }
    }

    @Test fun responsesSendTextContextAndRequireTerminalSuccess() {
        val payload = chatGptResponseBody("chosen-model", listOf(
            ApiMessage("system", "TA 的设定"), ApiMessage("tool", "local"),
            ApiMessage("user", "晚上好", images = listOf("private-image")),
        ))
        assertEquals("""{"model":"chosen-model","store":false,"stream":true,"input":[{"role":"developer","content":"TA 的设定"},{"role":"user","content":"晚上好"}]}""", payload.toString())
        val parts = mutableListOf<String>()
        readChatGptStream(Buffer().writeUtf8(
            "event: response.output_text.delta\r\ndata: {\"type\":\"response.output_text.delta\",\r\ndata: \"delta\":\"晚上好\"}\r\n\r\n" +
                "data: {\"type\":\"response.completed\"}\r\n\r\n",
        ), onText = parts::add)
        assertEquals(listOf("晚上好"), parts)
        for (type in listOf("response.incomplete", "response.failed", "response.created")) {
            assertThrows(ChatException::class.java) {
                readChatGptStream(Buffer().writeUtf8("data: {\"type\":\"$type\"}\n\n")) {}
            }
        }
    }

    @Test fun responsesIncludeAnImageWithoutSendingLocalPaths() {
        val dataUrl = "data:image/png;base64,iVBORw0KGgo="
        val body = chatGptResponseBody("model", listOf(ApiMessage("user", "", images = listOf(dataUrl, "/local/path.png"))))
        val message = (body["input"] as JsonArray).single() as JsonObject
        val image = (message["content"] as JsonArray).single() as JsonObject
        assertEquals("input_image", image.string("type"))
        assertEquals(dataUrl, image.string("image_url"))
    }

    @Test fun responsesToolRoundOnlyReplaysLiveCallsAndVerifiedResults() {
        val spec = ToolSpec("mcp_example_read", emptySet(), "读取", "Read a result", buildJsonObject { put("type", "object") })
        val output = """{"output":[
            {"type":"reasoning","id":"rs_fixture","summary":[],"encrypted_content":"opaque"},
            {"type":"function_call","id":"fc_fixture","name":"mcp_example_read","namespace":"cleos",
             "arguments":"{}","call_id":"call_fixture","status":"completed"}
        ]}"""
        val completed = readChatGptStream(Buffer().writeUtf8(
            "data: {\"type\":\"response.completed\",\"response\":" + output.replace("\n", "") + "}\n\n",
        )) { error("No response text expected") }
        val calls = chatGptToolCalls(completed, listOf(spec))
        assertEquals("mcp_example_read", calls.single().name)
        val body = chatGptResponseBody("model", listOf(
            ApiMessage("user", "查一下"),
            ApiMessage("tool", "orphan", toolCallId = "old"),
            ApiMessage("assistant", "", toolCalls = calls),
            ApiMessage("tool", "查询结果", toolCallId = calls.single().id),
        ), listOf(spec))
        val tools = (body["tools"] as JsonArray).single() as JsonObject
        assertEquals("namespace", tools.string("type"))
        assertEquals("cleos", tools.string("name"))
        val input = (body["input"] as JsonArray).filterIsInstance<JsonObject>()
        assertEquals(listOf("reasoning", "function_call", "function_call_output"), input.mapNotNull { it.string("type") })
        assertEquals("查询结果", input.last().string("output"))
        assertEquals("call_fixture", input.last().string("call_id"))
        assertTrue(!ToolCallCodec.encode(calls).orEmpty().contains("opaque"))
        assertThrows(ChatException::class.java) { chatGptToolCalls(Json.parseToJsonElement(output) as JsonObject, emptyList()) }
    }

    @Test fun groupReplyRunsAChatGptToolOnceAndReturnsItsResultWithTheImageContext() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val session = object : ChatGptSession {
            override suspend fun readyProfileId() = "fixture-account"
            override suspend fun <T> withAccess(expectedProfile: String, block: suspend (String) -> T): T {
                check(expectedProfile == readyProfileId())
                return block("fixture-token")
            }
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            requests += request.url.toString() to buffer.readUtf8()
            val sse = if (requests.size == 1) {
                """data: {"type":"response.completed","response":{"output":[{"type":"function_call","id":"fc_fixture","namespace":"cleos","name":"get_weather","call_id":"call_fixture","arguments":"{}"}]}}""" + "\n\n"
            } else {
                """data: {"type":"response.output_text.delta","delta":"测试天气是晴天。"}""" + "\n\n" +
                    """data: {"type":"response.completed","response":{"output":[]}}""" + "\n\n"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(sse.toResponseBody()).build()
        }.build()
        val client = ChatClient(http, chatGpt = ChatGptResponses(session, http))
        val endpoint = ApiEndpoint(CHATGPT_ROUTE, "", "fixture-model", session.readyProfileId())
        val image = "data:image/png;base64,iVBORw0KGgo="
        val seen = mutableListOf<String>()
        val reply = GroupToolReply.reply(listOf(ApiMessage("user", "看看图片并查天气", images = listOf(image))),
            listOf(ToolSpecs.getWeather), thinking = false,
            stream = { input, tools, thinking -> client.stream(endpoint, input, tools, thinking) },
            execute = { call ->
                seen += call.id
                ToolOutcome("测试天气：晴", "")
            }, onText = {},
        )
        assertEquals("测试天气是晴天。", reply)
        assertEquals(listOf("call_fixture"), seen)
        assertEquals(List(2) { "$CHATGPT_RESOURCE/responses" }, requests.map { it.first })
        assertTrue(requests.all { image in it.second })
        assertTrue("function_call_output" in requests.last().second && "测试天气：晴" in requests.last().second)
    }

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
