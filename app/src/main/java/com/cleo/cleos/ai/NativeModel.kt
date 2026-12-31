package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.db.CompanionEntity
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/** Only official API URLs opt in to these wire formats and share their key with Live. */
internal enum class NativeModel(val title: String, val realtimeModel: String) {
    Gemini("Gemini", "gemini-3.8-live"),
    Qwen("通义千问", "qwen3.8-omni-flash-realtime");

    fun audio(bytes: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(bytes)
        return if (this == Qwen) "data:audio/wav;base64,$encoded" else encoded
    }

    companion object {
        const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/openai"
        const val GEMINI_CHAT = "gemini-3.8-flash"
        const val QWEN_CHAT = "qwen3.8-omni-flash"
        private val workspace = Regex("[a-z0-9-]+\\.(?:cn-beijing|ap-southeast-1)\\.maas\\.aliyuncs\\.com")

        fun forChat(base: String, model: String): NativeModel? {
            val url = base.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
                    it.query == null && it.fragment == null
            } ?: return null
            val path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
            return when {
                model == GEMINI_CHAT && url.host == "generativelanguage.googleapis.com" &&
                    path == "/v1beta/openai" -> Gemini
                model == QWEN_CHAT && path == "/compatible-mode/v1" &&
                    (QwenCloud.chatBase(base) != null || workspace.matches(url.host) ||
                        url.host in setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com")) -> Qwen
                else -> null
            }
        }

        fun forTa(settings: AppSettings, ta: CompanionEntity): NativeModel? =
            if (key(ta.id, ta.createdAt) in settings.nativeMultimodal) forChat(ta.apiBaseUrl, ta.apiModel) else null

        fun key(id: Long, createdAt: Long) = "$id:$createdAt"
    }
}
