package com.cleo.cleos.ai

internal enum class VideoMode(val label: String) {
    Auto("自动"), Native("原视频"), Frames("兼容"), Audio("抽帧＋原声")
}

internal enum class FrameQuality(val label: String, val limit: Int, val edge: Int) {
    Eco("省用量", 3, 480), Balanced("均衡", 6, 640), Detail("高清", 10, 896)
}

internal data class VideoPlan(
    val mode: VideoMode = VideoMode.Auto,
    val quality: FrameQuality = FrameQuality.Balanced,
    val transcribe: Boolean = false,
) {
    fun route(native: Boolean) = if (mode != VideoMode.Auto) mode
        else if (native) VideoMode.Native else VideoMode.Frames

    // Never base64-encode a large clip or silently opt into another audio service.
    fun forSize(native: Boolean, bytes: Long): VideoPlan =
        if (bytes > INLINE_LIMIT && route(native) == VideoMode.Native)
            copy(mode = VideoMode.Frames, transcribe = false)
        else this

    fun hint(native: Boolean, ready: Boolean, bytes: Long = 0L): String {
        val effective = forSize(native, bytes)
        if (effective != this) return "超过 5 MB，已改为仅发送关键画面，不含声音。原片可在聊天中回看。"
        return deliveryHint(native, ready)
    }

    private fun deliveryHint(native: Boolean, ready: Boolean) = when (route(native)) {
        VideoMode.Native -> "原视频（含音轨）将发送给聊天模型"
        VideoMode.Audio -> "发送关键画面和前 60 秒原声给聊天模型"
        else -> when {
            !transcribe -> "仅发送关键画面 · 可在模型设置开启视频语音转写"
            !ready -> "仅发送关键画面 · 尚未配置「发语音」的转写服务"
            else -> "发送关键画面 · 前 60 秒音轨交给「发语音」的服务转写"
        }
    }

    fun save(all: Set<String>, key: String) =
        all.filterNot { it.startsWith("$key/") }.toSet() + "$key/$mode/$quality/$transcribe"

    companion object {
        const val INLINE_LIMIT = 5L * 1024 * 1024

        fun read(all: Set<String>, key: String): VideoPlan {
            val parts = all.firstOrNull { it.startsWith("$key/") }?.split('/') ?: return VideoPlan()
            return VideoPlan(
                VideoMode.entries.find { it.name == parts.getOrNull(1) } ?: VideoMode.Auto,
                FrameQuality.entries.find { it.name == parts.getOrNull(2) } ?: FrameQuality.Balanced,
                parts.getOrNull(3) == "true",
            )
        }
    }
}

data class VideoExcerpt(val notice: String, val frames: List<String>, val sound: String? = null)
