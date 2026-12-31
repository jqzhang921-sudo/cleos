package com.cleo.cleos.data

import org.junit.Assert.*
import org.junit.Test

class MovingStickerTest {
    @Test fun animatedContainersAreDetectedByHeader() {
        assertEquals("gif", movingExtension("GIF89a".toByteArray()))
        assertEquals("webp", movingExtension("RIFF1234WEBP".toByteArray()))
        assertNull(movingExtension("RIFF1234WAVE".toByteArray()))
        assertNull(movingExtension("GIF8".toByteArray()))
    }

    @Test fun readsOnlyOneExtraByteToDetectOversizedFiles() {
        val input = ByteArray(MAX_BYTES_STICKER + 42).inputStream()
        assertEquals(MAX_BYTES_STICKER + 1, input.readStickerBytes().size)
        assertEquals(41, input.available())
        val small = byteArrayOf(1, 2, 3)
        assertArrayEquals(small, small.inputStream().readStickerBytes())
    }
}
