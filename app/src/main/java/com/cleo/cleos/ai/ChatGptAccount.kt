package com.cleo.cleos.ai

import com.cleo.cleos.data.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val SESSION_STORE = "chatgpt_registrations"
private const val HOST_STORE = "chatgpt_installation_id"
private const val NOTICE_STORE = "chatgpt_plan_notice_seen"
internal const val CHATGPT_USAGE_URL = "https://chatgpt.com/settings/usage"
private val expiredCredentials = setOf("invalid_grant", "invalid_refresh_token", "token_expired",
    "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")

@Serializable
private class Registration(
    val clientId: String,
    val subject: String,
    val email: String?,
    val access: String? = null,
    val refresh: String? = null,
    val idToken: String? = null,
    val expiresAt: Long = 0,
    val scopes: Set<String> = emptySet(),
) {
    val hasPlan get() = access != null && CHATGPT_PLAN_SCOPE in scopes

    fun withoutSession() = Registration(clientId, subject, email)
}

@Serializable
private class Registrations(val active: String? = null, val saved: List<Registration> = emptyList()) {
    fun selected() = saved.firstOrNull { it.clientId == active }
    fun put(registration: Registration, activeId: String?) =
        Registrations(activeId, saved.filterNot { it.clientId == registration.clientId } + registration)
}

internal data class ChatGptProfile(val id: String, val label: String, val signedIn: Boolean, val hasPlan: Boolean)
internal data class ChatGptProfiles(val active: ChatGptProfile? = null, val saved: List<ChatGptProfile> = emptyList())
internal enum class ChatGptSignInStage { Browser, ReturnToApp, Exchange, Verify }

internal interface ChatGptSession {
    suspend fun readyProfileId(): String?
    suspend fun <T> withAccess(expectedProfile: String, block: suspend (String) -> T): T
}

internal class ChatGptAccount(private val secrets: SecretStore, private val http: OkHttpClient) : ChatGptSession {
    private val mutex = Mutex()
    private val authorizing = Mutex()
    private val authHttp = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private var discovery: JsonObject? = null
    private val requests = mutableSetOf<Job>()

    val profiles = secrets.secret(SESSION_STORE).map { raw ->
        val records = decode(raw)
        val saved = records.saved.map { r ->
            ChatGptProfile(r.clientId, "${r.email ?: "ChatGPT"} · ${r.clientId.takeLast(6)}", r.access != null, r.hasPlan)
        }
        ChatGptProfiles(saved.firstOrNull { it.id == records.active }, saved)
    }.distinctUntilChanged()

    override suspend fun readyProfileId(): String? = records().selected()?.takeIf { it.hasPlan }?.clientId

    suspend fun planNoticeSeen() = secrets.secret(NOTICE_STORE).first() == "1"

    suspend fun markPlanNoticeSeen() = secrets.setSecret(NOTICE_STORE, "1")

    suspend fun signIn(
        id: String?,
        progress: (ChatGptSignInStage) -> Unit,
        awaitForeground: suspend () -> Unit,
        openBrowser: (String) -> Unit,
    ) = authorizing.withLock {
        val (saved, host) = mutex.withLock {
            val saved = id?.let { key -> records().saved.firstOrNull { it.clientId == key }
                ?: throw ChatException("找不到这条 ChatGPT 登录记录。") }
            val host = secrets.secret(HOST_STORE).first() ?: "urn:uuid:${UUID.randomUUID()}".also {
                secrets.setSecret(HOST_STORE, it)
            }
            saved to host
        }
        val attempt = ChatGptAttempt()
        val (result, redirect) = withContext(Dispatchers.IO) {
            ChatGptLoopback().use { listener ->
                withContext(Dispatchers.Main.immediate) {
                    openBrowser(attempt.url(listener.redirect, host, saved?.clientId, saved?.idToken, saved?.email))
                }
                listener.await(attempt, saved?.clientId) to listener.redirect
            }
        }
        if (result !is ChatGptCallback.Code) throw ChatException("ChatGPT 授权未完成。")
        progress(ChatGptSignInStage.ReturnToApp)
        if (withTimeoutOrNull(120_000) { awaitForeground(); true } != true) {
            throw ChatException("授权后等待返回超时，请重新登录。")
        }
        progress(ChatGptSignInStage.Exchange)
        val token = token(
            "grant_type" to "authorization_code",
            "client_id" to result.clientId,
            "code" to result.code,
            "code_verifier" to attempt.verifier,
            "redirect_uri" to redirect,
            "resource" to CHATGPT_RESOURCE,
        )
        val idToken = token.string("id_token") ?: throw ChatException("ChatGPT 没有返回身份凭据。")
        progress(ChatGptSignInStage.Verify)
        val jwks = json(Request.Builder().url(discover("jwks_uri")).build())
        val identity = validateChatGptIdentity(idToken, jwks, result.clientId, attempt.nonce, now())
        val subject = requireNotNull(identity.string("sub"))
        val registered = renewed(token, Registration(result.clientId, subject, identity.string("email")), idToken)
        mutex.withLock {
            val current = records()
            val previous = current.saved.firstOrNull { it.clientId == result.clientId }
            if (previous != null && previous.subject != subject) throw ChatException("ChatGPT 账号与原登录记录不匹配。")
            stopRequests()
            save(current.put(registered, registered.clientId))
        }
    }

    suspend fun select(id: String) = mutex.withLock {
        val current = records()
        val selected = current.saved.firstOrNull { it.clientId == id && it.access != null }
            ?: throw ChatException("请先登录这个 ChatGPT 账号。")
        if (current.active != id) stopRequests()
        save(Registrations(selected.clientId, current.saved))
    }

    /** True when OpenAI confirmed revocation, or there was no renewable session. */
    suspend fun signOut(): Boolean = authorizing.withLock {
        mutex.withLock signOut@{
            val current = records()
            val selected = current.selected() ?: return@signOut true
            stopRequests()
            val refresh = selected.refresh
            withContext(NonCancellable) {
                val revoked = if (refresh == null) true else {
                    try {
                        val url = discover("revocation_endpoint")
                        val request = form(url, "token" to refresh, "token_type_hint" to "refresh_token",
                            "client_id" to selected.clientId)
                        authHttp.fetch(request) { it.code == 200 }
                    } catch (_: IOException) { false }
                    catch (_: ChatException) { false }
                }
                save(current.put(selected.withoutSession(), selected.clientId))
                revoked
            }
        }
    }

    override suspend fun <T> withAccess(expectedProfile: String, block: suspend (String) -> T): T = coroutineScope {
        val job = requireNotNull(coroutineContext[Job])
        val token = mutex.withLock {
            accessToken(expectedProfile).also { requests.add(job) }
        }
        try {
            ensureActive()
            block(token)
        } finally {
            withContext(NonCancellable) { mutex.withLock { requests.remove(job) } }
        }
    }

    private fun stopRequests() {
        requests.forEach { it.cancel() }
        requests.clear()
    }

    private suspend fun accessToken(expectedProfile: String): String {
        val current = records()
        val selected = current.selected()
        if (selected?.clientId != expectedProfile) {
            throw ChatException("ChatGPT 账号已切换，请重新选择模型。")
        }
        if (selected.access == null) throw ChatException("请到「模型」用 ChatGPT 登录。")
        if (!selected.hasPlan) throw ChatException("当前 ChatGPT 登录未获得套餐使用权限。")
        if (selected.expiresAt > now() + 60) return selected.access
        val refresh = selected.refresh ?: throw ChatException("ChatGPT 会话已过期，请重新登录。")
        val replacement = try {
            token("grant_type" to "refresh_token", "client_id" to selected.clientId,
                "refresh_token" to refresh, "resource" to CHATGPT_RESOURCE)
        } catch (_: ExpiredChatGptGrant) {
            save(current.put(selected.withoutSession(), selected.clientId))
            throw ChatException("ChatGPT 会话已失效，请重新登录。")
        }
        val renewed = renewed(replacement, selected, selected.idToken)
        save(current.put(renewed, selected.clientId))
        if (!renewed.hasPlan) throw ChatException("当前 ChatGPT 登录未获得套餐使用权限。")
        return requireNotNull(renewed.access)
    }

    private suspend fun token(vararg fields: Pair<String, String>): JsonObject {
        val isRefresh = fields.any { it.first == "grant_type" && it.second == "refresh_token" }
        return json(form("$CHATGPT_ISSUER/api/accounts/oauth/token", *fields), isRefresh)
    }

    private suspend fun discover(field: String): String {
        val metadata = discovery ?: json(Request.Builder().url("$CHATGPT_ISSUER/.well-known/openid-configuration").build())
        val url = metadata.string(field)
        if (metadata.string("issuer") != CHATGPT_ISSUER || url == null || !url.startsWith("$CHATGPT_ISSUER/")) {
            throw ChatException("无法确认 ChatGPT 授权服务地址。")
        }
        discovery = metadata
        return url
    }

    private suspend fun json(request: Request, isRefresh: Boolean = false): JsonObject = authHttp.fetch(request) { response ->
        val raw = response.body.string()
        val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
        if (!response.isSuccessful) {
            val code = parsed?.string("error") ?: (parsed?.get("error") as? JsonObject)?.string("code")
            if (isRefresh && code in expiredCredentials) throw ExpiredChatGptGrant()
            throw ChatException("ChatGPT 授权服务请求失败（${response.code}）。", response.code)
        }
        parsed ?: throw ChatException("ChatGPT 授权服务返回了无法读取的数据。")
    }

    private fun renewed(reply: JsonObject, old: Registration, idToken: String?): Registration {
        val access = reply.string("access_token")?.takeIf { it.isNotBlank() }
        val expires = (reply["expires_in"] as? JsonPrimitive)?.longOrNull?.takeIf { it in 1..86400 }
        val type = reply.string("token_type")
        if (access == null || expires == null || !type.equals("Bearer", ignoreCase = true)) {
            throw ChatException("ChatGPT 返回的会话凭据不完整。")
        }
        val scopes = reply.string("scope")?.split(' ')?.filter { it.isNotBlank() }?.toSet() ?: old.scopes
        return Registration(old.clientId, old.subject, old.email, access, reply.string("refresh_token") ?: old.refresh,
            idToken, now() + expires, scopes)
    }

    private suspend fun records() = decode(secrets.secret(SESSION_STORE).first())

    private fun decode(raw: String?): Registrations =
        raw?.let { Json.decodeFromString<Registrations>(it) } ?: Registrations()

    private suspend fun save(records: Registrations) = withContext(NonCancellable) {
        secrets.setSecret(SESSION_STORE, Json.encodeToString(Registrations.serializer(), records))
    }
}

private class ExpiredChatGptGrant : RuntimeException()

private fun form(url: String, vararg fields: Pair<String, String>): Request = Request.Builder().url(url)
    .post(FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build()).build()

private fun now() = System.currentTimeMillis() / 1000
