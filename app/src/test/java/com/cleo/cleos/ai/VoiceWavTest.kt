package com.cleo.cleos.ai

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceWavTest {
    @Test
    fun aStreamingPlaceholderCannotTurnThreeSecondsIntoElevenHours() {
        val bytes = Voice.wavHeader(144_000, rate = 24_000) + ByteArray(144_000)
        val streaming = bytes.copyOf()
        littleEndian(streaming).putInt(4, Int.MAX_VALUE).putInt(40, Int.MAX_VALUE)

        assertEquals(3000L, VoiceWav.duration(streaming))
        assertArrayEquals(bytes, VoiceWav.repair(streaming))
        assertEquals(Int.MAX_VALUE, littleEndian(streaming).getInt(40))
        assertSame(bytes, VoiceWav.repair(bytes))
    }

    @Test
    fun waveformUsesTheAudioSamplesAndSkipsOtherWavChunks() {
        val header = Voice.wavHeader(16, rate = 16_000)
        val junk = "JUNK".encodeToByteArray() + byteArrayOf(1, 0, 0, 0, 42, 0)
        val samples = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(4) { putShort(0) }
            repeat(4) { putShort(16384) }
        }.array()
        val bytes = header.copyOfRange(0, 36) + junk + header.copyOfRange(36, 44) + samples
        littleEndian(bytes).putInt(4, bytes.size - 8)

        assertArrayEquals(floatArrayOf(0f, 1f), VoiceWav.waveform(bytes, 2), 0.001f)
        assertSame(bytes, VoiceWav.repair(bytes))
        assertNull(VoiceWav.duration("not a wave file".encodeToByteArray()))
    }

    private fun littleEndian(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
}
