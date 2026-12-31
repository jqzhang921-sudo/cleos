package com.cleo.cleos.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** WAV voice services can send a streaming header with a placeholder for the final data length. */
internal object VoiceWav {
    private data class Header(
        val data: Int,
        val size: Int,
        val byteRate: Long,
        val align: Int,
        val pcm16: Boolean,
    )

    fun duration(bytes: ByteArray): Long? = header(bytes)?.let { it.size * 1000L / it.byteRate }

    /** Updates only overlong size fields, leaving the provider's audio samples and metadata intact. */
    fun repair(bytes: ByteArray): ByteArray {
        val header = header(bytes) ?: return bytes
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riffSize = bytes.size - 8
        val dataSize = header.data - 4
        val fixRiff = input.u32(4) > riffSize
        val fixData = input.u32(dataSize) > bytes.size - header.data
        if (!fixRiff && !fixData) return bytes
        return bytes.copyOf().also {
            val output = ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN)
            if (fixRiff) output.putInt(4, riffSize)
            if (fixData) output.putInt(dataSize, header.size)
        }
    }

    /** The normalized RMS of evenly spaced sections, with softer sounds still visible. */
    fun waveform(bytes: ByteArray, count: Int): FloatArray? {
        val header = header(bytes)?.takeIf { it.pcm16 } ?: return null
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = header.align / 2
        return levels(header.size / 2, count, stride = channels) { i ->
            input.getShort(header.data + i * 2) / 32768f
        }
    }

    fun waveform(samples: FloatArray, count: Int): FloatArray = levels(samples.size, count, stride = 1) { samples[it] }

    private inline fun levels(size: Int, count: Int, stride: Int, sample: (Int) -> Float): FloatArray {
        val values = FloatArray(count) { index ->
            val start = (size.toLong() * index / count / stride * stride).toInt()
            val end = (size.toLong() * (index + 1) / count / stride * stride).toInt()
            var sum = 0.0
            for (i in start until end) {
                val value = sample(i)
                sum += (value * value).toDouble()
            }
            sqrt(sum / (end - start).coerceAtLeast(1)).toFloat()
        }
        val peak = values.maxOrNull()?.coerceAtLeast(0.04f) ?: 1f
        return FloatArray(count) { sqrt(values[it] / peak).coerceIn(0f, 1f) }
    }

    private fun header(bytes: ByteArray): Header? {
        if (bytes.size < 12 || !bytes.matchesAt(0, "RIFF") || !bytes.matchesAt(8, "WAVE")) return null
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var byteRate = 0L
        var align = 0
        var pcm16 = false
        while (pos <= bytes.size - 8) {
            val declared = input.u32(pos + 4)
            val start = pos + 8
            val available = minOf(declared, (bytes.size - start).toLong()).toInt()
            if (bytes.matchesAt(pos, "fmt ") && available >= 16) {
                byteRate = input.u32(start + 8)
                align = input.getShort(start + 12).toInt() and 0xffff
                val channels = input.getShort(start + 2).toInt() and 0xffff
                pcm16 = input.getShort(start).toInt() == 1 && input.getShort(start + 14).toInt() == 16 &&
                    channels > 0 && align == channels * 2
            }
            if (bytes.matchesAt(pos, "data")) {
                if (byteRate <= 0 || align <= 0) return null
                return Header(start, available - available % align, byteRate, align, pcm16)
            }
            val next = start + declared + (declared and 1L)
            if (next > bytes.size) return null
            pos = next.toInt()
        }
        return null
    }

    private fun ByteBuffer.u32(offset: Int): Long = getInt(offset).toLong() and 0xffff_ffffL
    private fun ByteArray.matchesAt(offset: Int, tag: String): Boolean =
        tag.indices.all { this[offset + it] == tag[it].code.toByte() }
}
