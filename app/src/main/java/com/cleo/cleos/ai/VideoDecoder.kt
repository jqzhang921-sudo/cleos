package com.cleo.cleos.ai

import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs

internal data class VideoFrames(val duration: Long, val pictures: List<String>, val times: List<Long>) {
    val timeline get() = "视频时长 ${duration} 毫秒，按顺序抽取的画面时间（毫秒）：${times.joinToString()}。"
}

internal object VideoDecoder {
    // Compare small RGB thumbnails so a static shot consumes only one image.
    private fun signature(bitmap: Bitmap): IntArray {
        val tiny = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
        return IntArray(144).also {
            tiny.getPixels(it, 0, 12, 0, 0, 12, 12)
            if (tiny !== bitmap) tiny.recycle()
        }
    }

    fun changed(a: IntArray, b: IntArray): Boolean {
        var delta = 0
        for (i in a.indices) for (shift in 0..16 step 8) {
            delta += abs(((a[i] shr shift) and 255) - ((b[i] shr shift) and 255))
        }
        return delta >= a.size * 3 * 5
    }

    suspend fun frames(file: File, quality: FrameQuality): VideoFrames = MediaMetadataRetriever().use { reader ->
        reader.setDataSource(file.path)
        val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()?.takeIf { it in 1..86_400_000 } ?: throw ChatException("读不到视频时长。")
        val pictures = mutableListOf<String>()
        val times = mutableListOf<Long>()
        var previous: IntArray? = null
        val count = minOf(quality.limit, (duration / 500 + 2).toInt())
        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            val time = (duration - minOf(100L, duration / 10)) * i / (count - 1)
            val frame = reader.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST,
                quality.edge, quality.edge) ?: continue
            try {
                val sig = signature(frame)
                if (previous?.let { !changed(it, sig) } == true) continue
                val bytes = ByteArrayOutputStream()
                if (!frame.compress(Bitmap.CompressFormat.JPEG, 78, bytes)) continue
                pictures += "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray())
                times += time
                previous = sig
            } finally { frame.recycle() }
        }
        if (pictures.isEmpty()) throw ChatException("没能提取画面，请换一个 MP4 视频。")
        VideoFrames(duration, pictures, times)
    }

    suspend fun audio(file: File): ByteArray? {
        val source = MediaExtractor()
        try {
            source.setDataSource(file.path)
            val track = (0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            source.selectTrack(track)
            val format = source.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                return decode(source, decoder)
            } finally { decoder.release() }
        } finally { source.release() }
    }

    private suspend fun decode(source: MediaExtractor, codec: MediaCodec): ByteArray {
        val pcm = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var ended = false
        var phase = 0
        var sum = 0L
        var samples = 0
        var idle = 0
        val limit = Voice.RATE * 2 * 60
        while (pcm.size() < limit) {
            currentCoroutineContext().ensureActive()
            check(++idle < 500)
            if (!ended) {
                val input = codec.dequeueInputBuffer(10_000)
                if (input >= 0) {
                    val time = source.sampleTime
                    // AAC priming may have a negative presentation timestamp. Only sampleTrackIndex
                    // reliably distinguishes the first such packet from the end of the stream.
                    val size = if (source.sampleTrackIndex >= 0 && time < 60_000_000L) source.readSampleData(codec.getInputBuffer(input)!!, 0) else -1
                    ended = size < 0
                    codec.queueInputBuffer(input, 0, size.coerceAtLeast(0), time.coerceAtLeast(0),
                        if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!ended) source.advance()
                }
            }
            val output = codec.dequeueOutputBuffer(info, 10_000)
            if (output < 0) continue
            idle = 0
            try {
                if (info.size > 0) {
                    val format = codec.outputFormat
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(rate in 8000..192000 && channels in 1..16)
                    require(format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_16BIT)
                    val data = codec.getOutputBuffer(output)!!.order(ByteOrder.LITTLE_ENDIAN)
                    while (data.remaining() >= channels * 2 && pcm.size() < limit) {
                        var mono = 0
                        repeat(channels) { mono += data.short.toInt() }
                        mono /= channels
                        sum += mono
                        samples++
                        phase += Voice.RATE
                        while (phase >= rate && pcm.size() < limit) {
                            val value = if (samples > 0) (sum / samples).toInt() else mono
                            pcm.write(value)
                            pcm.write(value shr 8)
                            phase -= rate
                            samples = 0
                            sum = 0
                        }
                    }
                }
            } finally { codec.releaseOutputBuffer(output, false) }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        check(pcm.size() > 0)
        return Voice.wavHeader(pcm.size()) + pcm.toByteArray()
    }
}
