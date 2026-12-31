package com.cleo.cleos.ui.chat

import android.media.MediaPlayer
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cleo.cleos.ai.VoiceWav
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

@Composable
internal fun rememberVoicePlayback(identity: Any?, onHint: (String) -> Unit): VoicePlayback {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val hint by rememberUpdatedState(onHint)
    val playback = remember(identity, context, c, scope) {
        VoicePlayback(scope, c.images::file, context.cacheDir) { hint("这段语音放不了") }
    }
    DisposableEffect(owner, playback) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) playback.stop() }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            playback.stop()
        }
    }
    return playback
}

@Stable
internal class VoicePlayback(
    private val scope: CoroutineScope,
    private val source: (String) -> File,
    private val cacheDir: File,
    private val onError: () -> Unit,
) {
    var file by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var durationMs by mutableLongStateOf(0)
        private set
    var positionMs by mutableLongStateOf(0)
        private set

    private var player: MediaPlayer? = null
    private var task: Job? = null
    private var initialSeek = 0f
    private var seeking = false

    fun toggle(name: String, prepare: suspend (File) -> File? = { null }) {
        if (name != file) {
            open(name, 0f, prepare)
            return
        }
        val p = player
        if (p == null || durationMs <= 0) {
            stop()
            return
        }
        runCatching {
            if (playing) {
                p.pause()
                if (!seeking) positionMs = p.currentPosition.toLong()
            } else {
                p.start()
            }
            playing = !playing
        }.onFailure { fail() }
    }

    fun seek(name: String, fraction: Float, prepare: suspend (File) -> File? = { null }) {
        val target = fraction.coerceIn(0f, 1f)
        if (name != file) {
            open(name, target, prepare)
        } else if (durationMs <= 0) {
            initialSeek = target
        } else {
            player?.let { seekTo(it, target) }
        }
    }

    fun stop() {
        task?.cancel()
        task = null
        player = null
        file = null
        playing = false
        durationMs = 0
        positionMs = 0
        seeking = false
    }

    private fun open(name: String, fraction: Float, prepare: suspend (File) -> File?) {
        stop()
        file = name
        initialSeek = fraction
        task = scope.launch {
            val temporary = File(cacheDir, "voice-play-${UUID.randomUUID()}.wav")
            var media: MediaPlayer? = null
            try {
                val original = source(name)
                val playable = withContext(Dispatchers.IO) {
                    if (!original.extension.equals("wav", ignoreCase = true)) return@withContext original
                    val bytes = original.readBytes()
                    val fixed = VoiceWav.repair(bytes)
                    if (fixed === bytes) original else temporary.also { it.writeBytes(fixed) }
                }
                val input = prepare(playable) ?: playable
                val p = MediaPlayer()
                media = p
                player = p
                p.setDataSource(input.path)
                p.setOnPreparedListener {
                    if (player === p) runCatching {
                        durationMs = p.duration.toLong().coerceAtLeast(0)
                        if (initialSeek > 0 && durationMs > 0) seekTo(p, initialSeek)
                        if (player === p) {
                            p.start()
                            playing = true
                        }
                    }.onFailure { fail() }
                }
                p.setOnSeekCompleteListener {
                    if (player === p) {
                        seeking = false
                        runCatching { p.currentPosition.toLong() }.onSuccess { positionMs = it }
                    }
                }
                p.setOnCompletionListener { if (player === p) stop() }
                p.setOnErrorListener { _, _, _ ->
                    if (player === p) fail()
                    true
                }
                p.prepareAsync()
                while (isActive) {
                    if (playing && !seeking) positionMs = p.currentPosition.toLong()
                    delay(40)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail()
            } finally {
                media?.release()
                temporary.delete()
            }
        }
    }

    private fun seekTo(p: MediaPlayer, fraction: Float) {
        val target = (durationMs * fraction).toLong().coerceIn(0, (durationMs - 1).coerceAtLeast(0))
        seeking = true
        positionMs = target
        runCatching { p.seekTo(target, MediaPlayer.SEEK_CLOSEST) }.onFailure { fail() }
    }

    private fun fail() {
        stop()
        onError()
    }
}
