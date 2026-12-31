package com.cleo.cleos.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit

internal const val CHATGPT_ROUTE = "cleos://chatgpt"
internal const val CHATGPT_RESOURCE = "https://api.openai.com/v1"
internal const val CHATGPT_ISSUER = "https://auth.openai.com"
internal const val CHATGPT_PLAN_SCOPE = "chatgpt.tokens.use.direct"
private const val DYNAMIC_CLIENT = "dynamic_agent_client"
private const val CALLBACK_PATH = "/auth/callback"
private val random = SecureRandom()
private val encoder = Base64.getUrlEncoder().withoutPadding()
private val decoder = Base64.getUrlDecoder()

internal class ChatGptAttempt(
    val state: String = randomValue(),
    val nonce: String = randomValue(),
    val verifier: String = randomValue(),
) {
    fun url(redirect: String, hostId: String, clientId: String?, idToken: String?, email: String?): String =
        "$CHATGPT_ISSUER/api/accounts/authorize".toHttpUrl().newBuilder().apply {
            addQueryParameter("client_id", clientId ?: DYNAMIC_CLIENT)
            if (clientId == null) addQueryParameter("agent_name_hint", "Cleos")
            addQueryParameter("ext_agent_host_id", hostId)
            if (!idToken.isNullOrBlank()) addQueryParameter("id_token_hint", idToken)
            if (!email.isNullOrBlank()) addQueryParameter("login_hint", email)
            addQueryParameter("response_type", "code")
            addQueryParameter("redirect_uri", redirect)
            addQueryParameter("resource", CHATGPT_RESOURCE)
            addQueryParameter("scope", "openid profile email offline_access resource.invoke $CHATGPT_PLAN_SCOPE")
            addQueryParameter("state", state)
            addQueryParameter("nonce", nonce)
            addQueryParameter("code_challenge_method", "S256")
            addQueryParameter("code_challenge", encoder.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            ))
        }.build().toString()

    fun callback(target: String, clientId: String?): ChatGptCallback? {
        if (!target.startsWith("$CALLBACK_PATH?")) return null
        val url = ("http://127.0.0.1$target").toHttpUrlOrNull() ?: return null
        val states = url.queryParameterValues("state")
        if (states.size != 1 || states.single() != state) return null
        for (parameter in listOf("error", "code", "client_id")) {
            if (url.queryParameterValues(parameter).size > 1) return ChatGptCallback.Rejected
        }
        if (url.queryParameter("error") != null) return ChatGptCallback.Rejected
        val returnedId = url.queryParameter("client_id")
        val resolvedId = returnedId ?: clientId ?: return ChatGptCallback.Rejected
        val code = url.queryParameter("code")?.takeIf { it.isNotBlank() } ?: return ChatGptCallback.Rejected
        if (!resolvedId.matches(Regex("[A-Za-z0-9._~-]{1,256}")) || resolvedId == DYNAMIC_CLIENT ||
            clientId != null && clientId != resolvedId
        ) return ChatGptCallback.Rejected
        return ChatGptCallback.Code(resolvedId, code)
    }
}

internal sealed interface ChatGptCallback {
    class Code(val clientId: String, val code: String) : ChatGptCallback
    data object Rejected : ChatGptCallback
}

internal class ChatGptLoopback : Closeable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 400 }
    val redirect = "http://127.0.0.1:${server.localPort}$CALLBACK_PATH"

    suspend fun await(attempt: ChatGptAttempt, clientId: String?): ChatGptCallback = withContext(Dispatchers.IO) {
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5)
        while (System.nanoTime() < deadline) {
            currentCoroutineContext().ensureActive()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                val result = try {
                    socket.soTimeout = 800
                    val source = socket.source().buffer()
                    source.timeout().deadline(2, TimeUnit.SECONDS)
                    val request = source.readUtf8LineStrict(8192)
                    val parts = request.split(' ', limit = 3)
                    var headerBudget = 8192L
                    while (true) {
                        val header = source.readUtf8LineStrict(headerBudget)
                        if (header.isEmpty()) break
                        headerBudget -= header.length + 2
                        if (headerBudget <= 0) throw IOException("Invalid callback headers")
                    }
                    if (parts.size == 3 && parts[0] == "GET") attempt.callback(parts[1], clientId) else null
                } catch (_: IOException) { null }
                val page = when (result) {
                    is ChatGptCallback.Code -> "已把授权交给 Cleos。请返回 Cleos 查看连接结果。"
                    ChatGptCallback.Rejected -> "授权没有完成。请返回 Cleos 查看。"
                    null -> "此请求无效。"
                }
                val body = ("<!doctype html><meta charset=utf-8><meta name=viewport " +
                    "content='width=device-width, initial-scale=1'><title>Cleos</title><p>$page</p>")
                    .toByteArray(Charsets.UTF_8)
                val status = if (result == null) "400 Bad Request" else "200 OK"
                val response = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
                    "Content-Security-Policy: default-src 'none'\r\nConnection: close\r\n\r\n"
                try { socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII) + body) }
                catch (_: IOException) { /* The browser can close after delivering the callback. */ }
                if (result != null) return@withContext result
            }
        }
        throw ChatException("ChatGPT 授权等待超时，请重新登录。")
    }

    override fun close() = server.close()
}

private fun randomValue(): String = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun validateChatGptIdentity(
    token: String,
    jwks: JsonObject,
    clientId: String,
    nonce: String,
    nowSeconds: Long,
): JsonObject {
    try {
        val parts = token.split('.')
        require(parts.size == 3)
        fun decode(index: Int) = Json.parseToJsonElement(decoder.decode(parts[index]).toString(Charsets.UTF_8)) as JsonObject
        val header = decode(0)
        val kid = requireNotNull(header.string("kid"))
        require(header.string("alg") == "RS256" && kid.isNotBlank())
        val key = (jwks["keys"] as JsonArray).filterIsInstance<JsonObject>().single {
            it.string("kid") == kid && it.string("kty") == "RSA" &&
                it.string("alg") in listOf(null, "RS256") && it.string("use") in listOf(null, "sig")
        }
        val modulus = BigInteger(1, decoder.decode(requireNotNull(key.string("n"))))
        val exponent = BigInteger(1, decoder.decode(requireNotNull(key.string("e"))))
        require(modulus.bitLength() >= 2048)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
        require(Signature.getInstance("SHA256withRSA").run {
            initVerify(publicKey)
            update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
            verify(decoder.decode(parts[2]))
        })
        val claims = decode(1)
        val audiences = when (val aud = claims["aud"]) {
            is JsonArray -> aud.map { (it as JsonPrimitive).takeIf { part -> part.isString }?.content }
            else -> listOf(claims.string("aud"))
        }
        val authorizedParty = claims.string("azp")
        require(claims.string("iss") == CHATGPT_ISSUER && clientId in audiences &&
            (audiences.size == 1 && authorizedParty == null || authorizedParty == clientId))
        require(claims.string("nonce") == nonce && !claims.string("sub").isNullOrBlank())
        require(((claims["exp"] as? JsonPrimitive)?.longOrNull ?: 0) > nowSeconds)
        val issued = (claims["iat"] as? JsonPrimitive)?.longOrNull
        require(issued != null && issued in 1..nowSeconds + 60)
        require(((claims["nbf"] as? JsonPrimitive)?.longOrNull ?: nowSeconds) <= nowSeconds + 60)
        return claims
    } catch (_: Exception) {
        throw ChatException("ChatGPT 身份校验失败，请重新登录。")
    }
}
