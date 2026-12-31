package com.cleo.cleos.ui.wallpaper

import java.io.File
import java.io.RandomAccessFile

/** Locate a self-contained ISO video inside a photo. Reject the outer HEIF file and false signatures. */
internal object MotionPhoto {
    data class Clip(val start: Long, val end: Long)

    private fun inspect(f: RandomAccessFile, start: Long): Clip? {
        var at = start
        var movie = false
        var media = false
        repeat(256) {
            if (at + 8 > f.length()) return null
            f.seek(at)
            val size = f.readInt().toLong() and 0xffffffffL
            val type = f.readInt()
            val length = when (size) {
                0L -> f.length() - at
                1L -> if (at + 16 <= f.length()) f.readLong() else return null
                else -> size
            }
            val header = if (size == 1L) 16 else 8
            if (length < header || length > f.length() - at) return null
            if (at == start && (type != 0x66747970 || length < header + 8 || length > 4096)) return null
            if (type == 0x6d6f6f76 && length > header) movie = true // moov
            if (type == 0x6d646174 && length > header) media = true // mdat
            at += length
            if (movie && media) return Clip(start, at)
        }
        return null
    }

    fun locate(file: File): Clip? = RandomAccessFile(file, "r").use { f ->
        val block = ByteArray(65536)
        var offset = 0L
        var signature = 0
        var attempts = 0
        while (offset < f.length()) {
            f.seek(offset)
            val count = f.read(block)
            if (count <= 0) break
            for (i in 0 until count) {
                signature = (signature shl 8) or (block[i].toInt() and 255)
                if (signature == 0x66747970 && offset + i > 7) {
                    if (++attempts > 64) return null
                    inspect(f, offset + i - 7)?.let { return it }
                }
            }
            offset += count
        }
        null
    }

    fun extract(file: File) {
        val clip = locate(file) ?: error("没有找到动态片段。请选实况原图，或在相册导出视频后选择视频壁纸。")
        RandomAccessFile(file,"rw").use { f ->
            val chunk = ByteArray(65536)
            var written = 0L
            while (written < clip.end - clip.start) {
                val n = minOf(chunk.size.toLong(), clip.end - clip.start - written).toInt()
                f.seek(clip.start + written)
                f.readFully(chunk,0,n)
                f.seek(written)
                f.write(chunk,0,n)
                written += n
            }
            f.setLength(written)
        }
    }
}
