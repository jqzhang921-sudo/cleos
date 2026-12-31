package com.cleo.cleos.qa

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.cleo.cleos.ai.*
import java.io.File
import kotlinx.coroutines.*

/** Emulator only. Supply a moving clip with 3s stereo AAC and a still clip without audio. */
class VideoQaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val result = runCatching {
                    val movie = File(cacheDir, "video-qa.mp4")
                    val still = File(cacheDir, "static-qa.mp4")
                    val frames = VideoDecoder.frames(movie, FrameQuality.Balanced)
                    check(frames.pictures.size in 2..6)
                    check(frames.times == frames.times.sorted())
                    check(VideoDecoder.frames(still, FrameQuality.Detail).pictures.size == 1)
                    check(VideoDecoder.audio(still) == null)
                    val wav = checkNotNull(VideoDecoder.audio(movie))
                    check(wav.size in 94000..99000 && String(wav, 0, 4) == "RIFF") { wav.size }
                    check(wav.drop(44).any { it.toInt() != 0 })
                    "OK " + frames.timeline + " WAV bytes=" + wav.size
                }.getOrElse { it.stackTraceToString() }
                File(cacheDir, "video-result.txt").writeText(result)
            }
            finish()
        }
    }
}
