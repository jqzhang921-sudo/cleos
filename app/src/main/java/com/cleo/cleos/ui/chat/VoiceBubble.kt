package com.cleo.cleos.ui.chat

import android.util.LruCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.Pcm
import com.cleo.cleos.ai.Voice
import com.cleo.cleos.ai.VoiceWav
import com.cleo.cleos.data.MessageAudio
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

private const val BAR_COUNT = 30
private const val MAX_VOICE_MS = 10 * 60_000L
private const val MAX_WAVEFORM_BYTES = 24 * 1024 * 1024L
private val waveformThreads = Dispatchers.IO.limitedParallelism(2)
private val voiceShapes = LruCache<String, VoiceShape>(128)
private val emptyBars = FloatArray(BAR_COUNT)

private data class VoiceShape(val durationMs: Long, val bars: FloatArray)

private suspend fun readVoiceShape(file: File, storedMs: Long): VoiceShape? = withContext(waveformThreads) {
    val length = file.length()
    if (length !in 1..MAX_WAVEFORM_BYTES) return@withContext null
    val key = "${file.path}:${file.lastModified()}:$length"
    voiceShapes.get(key)?.let { return@withContext it }
    try {
        if (file.extension.equals("wav", ignoreCase = true)) {
            val bytes = file.readBytes()
            val duration = VoiceWav.duration(bytes)
            val bars = VoiceWav.waveform(bytes, BAR_COUNT)
            if (duration != null && bars != null) {
                return@withContext VoiceShape(duration, bars).also { voiceShapes.put(key, it) }
            }
        }
        if (storedMs > MAX_VOICE_MS) return@withContext null
        val decoding = currentCoroutineContext()
        val pcm = Pcm.mono(file) { decoding.ensureActive() }
        VoiceShape(pcm.samples.size * 1000L / pcm.rate, VoiceWav.waveform(pcm.samples, BAR_COUNT))
            .also { voiceShapes.put(key, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VoiceBubble(
    audio: MessageAudio,
    mine: Boolean,
    playback: VoicePlayback,
    transcript: String,
    transcribing: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    onSeek: (Float) -> Unit,
    onLongClick: () -> Unit,
) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    val shape by produceState<VoiceShape?>(null, audio.file, audio.ms) {
        value = null
        value = readVoiceShape(c.images.file(audio.file), audio.ms)
    }
    val selected = playback.file == audio.file
    val playing = selected && playback.playing
    val preparing = selected && playback.durationMs <= 0
    val duration = if (selected && playback.durationMs > 0) playback.durationMs else
        shape?.durationMs ?: audio.ms.takeIf { it in 1..MAX_VOICE_MS } ?: 0
    val action = when {
        preparing -> "取消播放"
        playing -> "暂停语音"
        else -> "播放语音"
    }
    val maxWidth = bubbleMaxWidth()
    val barWidth = minOf(maxWidth, (168f + 1.25f * (duration.coerceIn(0, 60_000) / 1000f)).dp)
    Column(Modifier.widthIn(max = maxWidth),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        ChatBubbleSurface(
            modifier = Modifier.width(barWidth).combinedClickable(
                interactionSource = null, indication = null, onClickLabel = action,
                onLongClickLabel = "语音操作", onClick = onClick, onLongClick = onLongClick),
            mine = mine, horizontalPadding = 12,
        ) { ink ->
            Row(Modifier.fillMaxWidth().heightIn(min = 30.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when {
                    preparing -> Icons.Rounded.Stop
                    playing -> Icons.Rounded.Pause
                    else -> Icons.Rounded.PlayArrow
                }, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                VoiceWaveform(
                    bars = shape?.bars ?: emptyBars, ink = ink, playing = playing, duration = duration,
                    position = { if (selected) playback.positionMs else 0 }, onSeek = onSeek,
                    modifier = Modifier.weight(1f).height(30.dp),
                )
                Text(if (duration > 0) Voice.duration(duration) else "—", color = ink, fontSize = 13.sp, maxLines = 1)
            }
        }
        when {
            transcribing -> Text("转文字中…", color = palette.contentSecondary, fontSize = 11.sp, lineHeight = 15.sp)
            expanded && transcript.isNotBlank() -> ChatBubbleSurface(
                modifier = Modifier.widthIn(max = maxWidth).combinedClickable(
                    interactionSource = null, indication = null, onClick = {}, onLongClick = onLongClick),
                mine = mine,
            ) { ink -> MessageText(transcript, color = ink, style = LocalChatType.current.small) }
            expanded -> Text("这段语音暂时没有文字", color = palette.contentSecondary, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun VoiceWaveform(
    bars: FloatArray, ink: Color, playing: Boolean, duration: Long,
    position: () -> Long, onSeek: (Float) -> Unit, modifier: Modifier,
) {
    var drag by remember { mutableFloatStateOf(-1f) }
    val seek by rememberUpdatedState(onSeek)
    val fraction = { if (drag >= 0f) drag else (position() / duration.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) }
    val pulse = if (playing) {
        rememberInfiniteTransition(label = "语音波形").animateFloat(
            initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(820, easing = LinearEasing)), label = "播放波动",
        )
    } else null
    val scrub = if (duration > 0) Modifier
        .semantics {
            contentDescription = "语音进度"
            progressBarRangeInfo = ProgressBarRangeInfo(fraction(), 0f..1f)
            setProgress { seek(it); true }
        }
        .pointerInput(Unit) {
            fun at(x: Float) = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            detectHorizontalDragGestures(
                onDragStart = { drag = at(it.x) },
                onDragCancel = { drag = -1f },
                onDragEnd = {
                    if (drag >= 0f) seek(drag)
                    drag = -1f
                },
            ) { change, _ ->
                drag = at(change.position.x)
            }
        } else Modifier
    Canvas(modifier.then(scrub)) {
        val segment = size.width / bars.size
        val progress = fraction()
        val phase = pulse?.value ?: 0f
        val thickness = minOf(2.dp.toPx(), segment * 0.55f)
        val middle = size.height / 2f
        bars.forEachIndexed { i, level ->
            val center = (i + 0.5f) / bars.size
            val distance = abs(center - progress) * bars.size
            val movement = if (pulse != null && distance < 3f) {
                1f + 0.22f * (1f - distance / 3f) * sin(phase + i * 0.8f)
            } else 1f
            val half = (1.dp.toPx() + level * size.height * 0.31f) * movement
            val x = segment * (i + 0.5f)
            drawLine(
                color = ink.copy(alpha = ink.alpha * if (center <= progress) 0.93f else 0.38f),
                start = Offset(x, middle - half), end = Offset(x, middle + half),
                strokeWidth = thickness, cap = StrokeCap.Round,
            )
        }
    }
}
