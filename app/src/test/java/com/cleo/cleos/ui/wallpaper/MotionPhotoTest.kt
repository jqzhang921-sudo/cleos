package com.cleo.cleos.ui.wallpaper

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class MotionPhotoTest {
    private fun box(type: String, size: Int) = ByteBuffer.allocate(size).putInt(size).put(type.toByteArray()).array()
    private val header = box("ftyp",24)
    private fun sample(bytes: ByteArray, test: (File) -> Unit) {
        val file = File.createTempFile("motion", ".jpg")
        try { file.writeBytes(bytes); test(file) } finally { file.delete() }
    }

    @Test fun bothOrdersAndVendorTrailer() {
        val head = box("moov",64)
        val data = box("mdat",180000)
        for (mp4 in listOf(header + head + data, header + data + head)) {
            sample(ByteArray(65530) + mp4 + "trailer".toByteArray()) {
                MotionPhoto.extract(it)
                assertArrayEquals(mp4,it.readBytes())
            }
        }
    }

    @Test fun skipOuterHeifAndFalseSignatures() {
        val video = header + box("mdat",100) + box("moov",72)
        sample(header + box("mdat",80) + "junkftyp".toByteArray() + video) {
            MotionPhoto.extract(it)
            assertArrayEquals(video,it.readBytes())
        }
    }

    @Test fun rejectStaticPhotoAndTruncatedBoxesWithoutChangingInput() {
        for (bytes in listOf(header + box("mdat",42),ByteArray(30)+header+box("moov",80)+box("mdat",42).take(24).toByteArray())) {
            sample(bytes) {
                assertTrue(runCatching { MotionPhoto.extract(it) }.isFailure)
                assertArrayEquals(bytes,it.readBytes())
            }
        }
    }
}
